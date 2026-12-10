// P4-09b: enforcement (D134/D136), the chain-rebuild comparison (precondition 2), a random-interleaving property
// test (ledger sums = per-attempt states, no cap ever passed) and recovery from an export (C02/C03).
import { freshJournal, connect, test, run, eq, ok, rejects, approve, intent, balance, head } from "./harness.mjs";
import { Gateway } from "../gateway.mjs";
import { mockProvider } from "../mock-provider.mjs";
import { reconcile } from "../reconcile.mjs";
import { exportRows, verifyExport, rebuild, compareWithLive } from "../verify.mjs";

const LOGINS = ["fin_gateway", "fin_reconciler", "fin_owner_admin", "fin_reader"];

test("no login role can touch a table directly (insert, update, delete, truncate, even select)", async () => {
  const j = await freshJournal("fin_enf1");
  try {
    for (const r of LOGINS) {
      const c = await j.as(r);
      const denied = /permission denied/;
      await rejects(c.query("insert into fin.ledger (seq, type, actor, at, prev_hash, hash) values (99, 'SETTLE', 'x', now(), 'x', 'x')"), denied, r + " insert");
      await rejects(c.query("update fin.ledger set amount = 0"), denied, r + " update");
      await rejects(c.query("delete from fin.ledger"), denied, r + " delete");
      await rejects(c.query("truncate fin.ledger"), denied, r + " truncate");
      await rejects(c.query("select * from fin.ledger"), denied, r + " select ledger");
      await rejects(c.query("update fin.head set seq = 0"), denied, r + " head");
      await rejects(c.query("update fin.config set test_mode = false"), denied, r + " config");
      await rejects(c.query("select fin._append('SETTLE', null, null, null, null, null, 1, null, '{}')"), denied, r + " internal function");
      await rejects(c.query("select fin._lock()"), denied, r + " lock function");
      // Views are read-only.
      await rejects(c.query("delete from fin.v_attempt"), /cannot delete|permission denied|not automatically updatable/, r + " view");
    }
    const reader = await j.as("fin_reader");
    await rejects(reader.query("select fin.freeze(null, 'x')"), /permission denied/, "reader cannot freeze");
    ok((await reader.query("select count(*) n from fin.v_balance")).rows[0].n > 0, "reader reads the views");
  } finally { await j.close(); }
});

test("a role outside the journal (PUBLIC) can execute nothing", async () => {
  const j = await freshJournal("fin_enf2");
  try {
    await j.su.query("do $$ begin if not exists (select 1 from pg_roles where rolname = 'fin_stranger') then create role fin_stranger login password 'throwaway-stranger'; end if; end $$");
    const c = await connect(j.name, "fin_stranger", "throwaway-stranger");
    j.clients.push(c);
    await rejects(c.query("select fin.reserve('x', 'y')"), /permission denied/, "stranger");
    await rejects(c.query("select * from fin.v_balance"), /permission denied/, "stranger reads");
    const pub = (await j.su.query(`select count(*)::int n from pg_proc p join pg_namespace n on n.oid = p.pronamespace
      where n.nspname = 'fin' and has_function_privilege('public', p.oid, 'EXECUTE')`)).rows[0].n;
    eq(pub, 0, "no function is executable by PUBLIC");
    const definers = (await j.su.query(`select count(*)::int n from pg_proc p join pg_namespace n on n.oid = p.pronamespace
      where n.nspname = 'fin' and p.prosecdef and not exists (select 1 from unnest(p.proconfig) c where c like 'search_path=%')`)).rows[0].n;
    eq(definers, 0, "every SECURITY DEFINER function pins its search_path");
  } finally { await j.close(); }
});

test("writes refuse any isolation level other than READ COMMITTED", async () => {
  const j = await freshJournal("fin_enf3");
  try {
    const gw = await j.as("fin_gateway");
    for (const lvl of ["repeatable read", "serializable"]) {
      await gw.query(`begin isolation level ${lvl}`);
      await rejects(gw.query("select fin.sweep()"), /READ COMMITTED/, lvl);
      await gw.query("rollback");
    }
  } finally { await j.close(); }
});

test("even the database superuser can't append off the head, update, delete or truncate the ledger (triggers)", async () => {
  const j = await freshJournal("fin_enf4");
  try {
    const h = await head(j.admin);
    await rejects(j.su.query("insert into fin.ledger (seq, type, actor, at, prev_hash, hash) values ($1, 'SETTLE', 'x', now(), $2, '')", [h.seq + 5, h.head]), /not at head \+ 1/, "gap");
    await rejects(j.su.query("insert into fin.ledger (seq, type, actor, at, prev_hash, hash) values ($1, 'SETTLE', 'x', now(), $2, '')", [h.seq + 1, "0".repeat(64)]), /chain to the head/, "wrong prev");
    await rejects(j.su.query("update fin.ledger set amount = 0"), /append-only/, "update");
    await rejects(j.su.query("delete from fin.ledger"), /append-only/, "delete");
    await rejects(j.su.query("truncate fin.ledger"), /append-only/, "truncate");
    await rejects(j.su.query("update fin.config set test_mode = false"), /fixed at install/, "test mode is fixed");
  } finally { await j.close(); }
});

test("a REAL journal ignores the test clock and its timings can't change", async () => {
  const j = await freshJournal("fin_enf5", { testMode: false });
  try {
    const gw = await j.as("fin_gateway");
    await gw.query("set fin.clock_offset = '400 days'");
    const apr = await approve(j.admin);
    const i = await intent(gw, apr);
    const r = (await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [i])).rows[0].r;
    eq(r.ok, true, "the 400-day offset was ignored (approval still valid)");
    await rejects(j.su.query("update fin.config set lease_seconds = 1"), /fixed on a real journal/, "timings fixed");
  } finally { await j.close(); }
});

// Random interleavings: many workers, random outcomes, random owner/reconciler events.
test("property: after random interleavings the chain-only rebuild equals the live state, and no cap was passed", async () => {
  const j = await freshJournal("fin_prop");
  try {
    let seed = 20261209;
    const rnd = () => ((seed = (seed * 1103515245 + 12345) % 2147483648) / 2147483648);
    const pick = (a) => a[Math.floor(rnd() * a.length)];
    const rc = await j.as("fin_reconciler");
    const aprs = [await approve(j.admin, { amount: 3000, maxRequest: 600, maxAttempts: 3 }),
      await approve(j.admin, { account: "INITIAL/CREATION", amount: 6000, maxRequest: 600, maxAttempts: 3, categories: ["lab_image"] })];
    const kinds = [{ kind: "ok", cost: "0.50" }, { kind: "ok", cost: "2.00" }, { kind: "timeout" }, { kind: "free_refusal" },
      { kind: "charged_failure", cost: "0.10" }, { kind: "ok_no_usage" }, { kind: "unknown_failure", billed: "0.20" }];
    const prov = mockProvider(Array.from({ length: 400 }, () => pick(kinds)));
    const gws = [];
    for (let k = 0; k < 8; k++) gws.push(await j.as("fin_gateway"));
    const intents = [];
    for (let round = 0; round < 12; round++) {
      for (let k = 0; k < 8; k++) intents.push(await intent(gws[k], pick(aprs), { dims: [{ name: "i", price: pick(["0.50", "2.00", "4.00"]), max: "1" }], fx: "1.10" }));
      const jobs = gws.map((c, k) => new Gateway({ db: c, provider: prov, worker: "w" + k, timeoutMs: 2000,
        crashAfter: rnd() < 0.15 ? pick(["reserve", "mark_sending", "answer"]) : null }).run(pick(intents)).catch(() => null));
      await Promise.all(jobs);
      if (rnd() < 0.3) {
        const usage = prov.usageLog.splice(0, prov.usageLog.length);
        await reconcile(rc, { providerAccount: "mock-provider", source: "round " + round,
          lines: usage.map((u) => ({ idemKey: u.idemKey, grossCents: Math.ceil(Number(u.cost) * 121 / 1.10), vatCents: 0, ref: u.ref })) });
      }
      const held = (await j.admin.query("select id from fin.v_attempt where state = 'HELD' limit 1")).rows[0];
      if (held && rnd() < 0.3) await j.admin.query("select fin.dispose($1, 10, 'property test')", [held.id]);
      if (rnd() < 0.2) await j.admin.query("select fin.unfreeze(null, 'property test'), fin.unfreeze('INITIAL/LAB', 'p'), fin.unfreeze('INITIAL/CREATION', 'p')");
      // Caps (outside of honest overruns from reconciliation, which freeze): reservations alone never pass a cap.
      for (const acc of ["INITIAL/LAB", "INITIAL/CREATION", "INITIAL"]) {
        const b = await balance(j.admin, acc);
        const open = Number((await j.admin.query("select coalesce(sum(reserved_cents + held_cents), 0) s from fin.v_money where account = $1 or account like $1 || '/%'", [acc])).rows[0].s);
        ok(open <= b.ceiling, `${acc}: open liabilities ${open} above ceiling ${b.ceiling}`);
        // Review round 1 (A11): everything committed stays under the ceiling unless the account is frozen (an honest overrun).
        if (!b.frozen) ok(b.committed <= b.ceiling, `${acc}: committed ${b.committed} above ceiling ${b.ceiling} while not frozen`);
        ok(b.committed >= 0, `${acc}: negative committed`);
      }
    }
    const rows = await exportRows(j.admin);
    eq(verifyExport(rows).ok, true, "export verifies independently");
    eq((await head(j.admin)).head, verifyExport(rows).head, "same head as the database");
    const diffs = await compareWithLive(j.admin, rows);
    eq(diffs.length, 0, "rebuild differences: " + diffs.slice(0, 5).join("; "));
    ok(rebuild(rows).attempts.size > 20, "enough attempts exercised");
  } finally { await j.close(); }
});

test("recovery: drop the journal, import the last export: verified, frozen, in-flight held at worst case, owner unfreezes", async () => {
  const j = await freshJournal("fin_rec1");
  let rows, before;
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const prov = mockProvider([{ kind: "ok", cost: "0.04" }, { kind: "timeout" }]);
    const g = new Gateway({ db: gw, provider: prov, worker: "w" });
    await g.run(await intent(gw, apr, { key: "lab_image:r1:hd#1" }));
    await g.run(await intent(gw, apr, { key: "lab_image:r2:hd#1" }));
    const i3 = await intent(gw, apr, { key: "lab_image:r3:hd#1" });
    const r3 = (await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [i3])).rows[0].r;
    await gw.query("select fin.mark_sending($1, 'w#test-lease-secret', 'mock-provider', 'mock-image-1')", [r3.attempt]); // in flight when the database is lost
    rows = await exportRows(j.admin);
    before = await balance(j.admin, "INITIAL/LAB");
  } finally { await j.close(); }

  // A tampered export is refused row by row.
  const bad = rows.map((r) => ({ ...r }));
  bad[3].amount = Number(bad[3].amount) + 1;
  eq(verifyExport(bad).ok, false, "tampered export detected offline");
  const t = await freshJournal("fin_rec_bad", { genesis: false });
  try {
    await t.admin.query("select fin.begin_import()");
    let refused = false;
    for (const r of bad) { try { await t.admin.query("select fin.import_row($1)", [r]); } catch { refused = true; break; } }
    eq(refused, true, "database refuses the tampered row");
  } finally { await t.close(); }

  const k = await freshJournal("fin_rec1", { genesis: false }); // same name: the old database is dropped
  try {
    await k.admin.query("select fin.begin_import()");
    for (const r of rows) await k.admin.query("select fin.import_row($1)", [r]);
    const fin = (await k.admin.query("select fin.finish_import($1, $2, 'owner: recover from export') r", [rows.at(-1).seq, rows.at(-1).hash])).rows[0].r;
    eq(fin.verify.ok, true, "chain verifies after import");
    eq(fin.held, 1, "the in-flight attempt is held at worst case");
    const after = await balance(k.admin, "INITIAL/LAB");
    eq(after.committed, before.committed, "liability kept (reserved -> held, same amount)");
    eq(after.frozen, true, "dispatch frozen");
    const gw = await k.as("fin_gateway");
    const i4 = await intent(gw, (await k.admin.query("select id from fin.v_approval limit 1")).rows[0].id, { key: "lab_image:r4:hd#1" });
    eq((await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [i4])).rows[0].r.ok, false, "nothing new before the owner unfreezes");
    await rejects(intent(gw, (await k.admin.query("select id from fin.v_approval limit 1")).rows[0].id, { key: "lab_image:r1:hd#1" }), /duplicate/, "old keys still protected after recovery");
    // Closeout: no unfreeze before a reconciliation run that covers the provider's usage up to the import.
    await rejects(k.admin.query("select fin.unfreeze(null, 'owner: too early')"), /after a recovery/, "unfreeze needs the recovery reconciliation");
    await reconcile(await k.as("fin_reconciler"), { providerAccount: "mock-provider", source: "usage since the export", lines: [], coversUntil: new Date().toISOString() });
    await k.admin.query("select fin.unfreeze(null, 'owner: reconciled after recovery')");
    eq((await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [i4])).rows[0].r.ok, true, "owner unfroze");
    await rejects(k.admin.query("select fin.begin_import()"), /empty journal/, "never import over a live journal");
    eq((await compareWithLive(k.admin, await exportRows(k.admin))).length, 0, "rebuild equals live after recovery");
  } finally { await k.close(); }
});

await run("enforcement");
