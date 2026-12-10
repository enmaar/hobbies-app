// P4-09b: C02 F04 (reinstall, new phone, old history, provider switch, manual console, credential compromise),
// F05 (month and initial->operational changes, late invoice / VAT / FX, overrun, cancellation) and
// F06 (journal unreachable, broken chain, unknown price, stale rate, overcharge: fail closed).
import { freshJournal, connect, test, run, eq, ok, rejects, approve, intent, balance, attemptState, head, DIMS } from "./harness.mjs";
import { Gateway, FailClosed } from "../gateway.mjs";
import { mockProvider } from "../mock-provider.mjs";
import { reconcile } from "../reconcile.mjs";

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// ------------------------------------------------------------------------------------------------ F04
test("F04: reinstall / new phone re-submitting existing logical keys is deduplicated and resets nothing", async () => {
  const j = await freshJournal("fin_f04a");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const prov = mockProvider();
    const keys = ["lab_image:a:hd#1", "lab_image:b:hd#1"];
    for (const k of keys) await new Gateway({ db: gw, provider: prov, worker: "old-phone" }).run(await intent(gw, apr, { key: k }));
    const h = await head(gw), b = await balance(gw, "INITIAL/LAB");
    const fresh = await j.as("fin_gateway"); // a brand-new client: no local state at all
    for (const k of keys) await rejects(intent(fresh, apr, { key: k }), /duplicate logical key/, "dup " + k);
    const found = (await fresh.query("select fin.intent_by_key($1) i", [keys[0]])).rows[0].i;
    eq(found.status, "DONE", "the new client can look the old request up instead");
    eq((await head(fresh)).head, h.head, "journal unchanged");
    eq((await balance(fresh, "INITIAL/LAB")).committed, b.committed, "nothing reset");
    eq(prov.calls, 2, "no repeat calls");
  } finally { await j.close(); }
});

test("F04: an old save history's key is refused; a different save history is a different key (P4-13 adds the history id)", async () => {
  const j = await freshJournal("fin_f04b");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    await intent(gw, apr, { key: "lab_image:hist_aaaa/hero:hd#1" });
    await rejects(intent(gw, apr, { key: "lab_image:hist_aaaa/hero:hd#1" }), /duplicate/, "old history replays its key");
    await intent(gw, apr, { key: "lab_image:hist_bbbb/hero:hd#1" });
    await rejects(intent(gw, apr, { key: "no ordinal" }), /logical key must be/, "a key without an ordinal is refused");
  } finally { await j.close(); }
});

test("F04: a provider switch (other account or model) needs a new owner approval", async () => {
  const j = await freshJournal("fin_f04c");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    await rejects(intent(gw, apr, { provider: "other-provider" }), /new approval/, "other provider account");
    await rejects(intent(gw, apr, { model: "other-model" }), /new approval/, "other model");
    await rejects(intent(gw, apr, { category: "story_text" }), /outside the approval/, "other category");
    const apr2 = await approve(j.admin, { amount: 500, provider: "other-provider", model: "other-model", categories: ["lab_image"] });
    await intent(gw, apr2, { provider: "other-provider", model: "other-model" });
  } finally { await j.close(); }
});

test("F04: manual console use is recorded first (owner), reconciled; an unrecorded console charge freezes", async () => {
  const j = await freshJournal("fin_f04d");
  try {
    const rc = await j.as("fin_reconciler");
    const apr = await approve(j.admin);
    const m = (await j.admin.query(`select fin.manual_intent('manual:console-test:hd#1', $1, 'manual', 'mock-provider', 'mock-image-1',
      'q-2026-12', current_date, $2, 0, 1.16, current_date) r`, [apr, JSON.stringify(DIMS)])).rows[0].r;
    eq(m.ok, true, "manual request reserved and marked before the owner uses the console");
    const out = await reconcile(rc, { providerAccount: "mock-provider", source: "console usage", lines: [
      { idemKey: m.idem_key, grossCents: 4, vatCents: 1, ref: "console-1", final: true }] });
    eq(out.results.SETTLED, 1, "the recorded console use is settled at the invoiced amount");
    const out2 = await reconcile(rc, { providerAccount: "mock-provider", source: "console usage 2", lines: [
      { idemKey: m.idem_key, grossCents: 4, vatCents: 1, ref: "console-1", final: true },
      { requestId: "req_unrecorded", grossCents: 12, vatCents: 2, ref: "console-2" }] });
    eq(out2.results.ALREADY_BOOKED, 1, "the same line again is recognised, no double booking");
    eq(out2.results.UNMATCHED, 1, "unrecorded console use is booked");
    eq((await balance(j.admin, "INITIAL/LAB")).frozen, true, "and freezes the account it belongs to");
  } finally { await j.close(); }
});

test("F04: credential compromise drill: freeze, nothing new; the gateway cannot unfreeze or write owner events", async () => {
  const j = await freshJournal("fin_f04e");
  try {
    const gw = await j.as("fin_gateway");
    const rc = await j.as("fin_reconciler");
    const apr = await approve(j.admin);
    const i = await intent(gw, apr);
    await gw.query("select fin.freeze(null, 'suspected provider key leak')");
    const prov = mockProvider();
    eq((await new Gateway({ db: gw, provider: prov, worker: "w" }).run(i)).status, "refused", "frozen");
    eq(prov.calls, 0, "nothing sent");
    const denied = /permission denied/;
    await rejects(gw.query("select fin.unfreeze(null, 'x')"), denied, "gateway unfreeze");
    await rejects(gw.query("select fin.approve('INITIAL/LAB', 10, 'p', 'm', '{x}', 10, 1, 1, now(), now() + '1 day', 'x', 'x', false)"), denied, "gateway approve");
    await rejects(gw.query("select fin.transfer('INITIAL/LAB', 'INITIAL/CREATION', 1, 'x')"), denied, "gateway transfer");
    await rejects(gw.query("select fin.dispose('fatt_x', 0, 'x')"), denied, "gateway dispose");
    await rejects(gw.query("select fin.raise_month('2027-01', 2000, 'x')"), denied, "gateway raise");
    await rejects(gw.query("select fin.revoke($1, 'x')", [apr]), denied, "gateway revoke");
    await rejects(gw.query("select fin.recon_line('frec_x', 'p', null, null, 1, 0, 'x')"), denied, "gateway reconcile");
    await rejects(rc.query("select fin.reserve($1, 'w#test-lease-secret')", [i]), denied, "reconciler reserve");
    await rejects(rc.query("select fin.unfreeze(null, 'x')"), denied, "reconciler unfreeze");
    await j.admin.query("select fin.revoke($1, 'key leak: old approval revoked')", [apr]);
    await j.admin.query("select fin.unfreeze(null, 'owner: key rotated, reconciled')");
    eq((await new Gateway({ db: gw, provider: prov, worker: "w" }).run(i)).status, "refused", "revoked approval stays refused");
    const apr2 = await approve(j.admin, { amount: 500 });
    eq((await new Gateway({ db: gw, provider: prov, worker: "w" }).run(await intent(gw, apr2))).status, "settled", "a new approval works");
  } finally { await j.close(); }
});

// ------------------------------------------------------------------------------------------------ F05
test("F05: a lock wait across Brussels midnight books the reservation in the NEW month (time read after the lock)", async () => {
  const j = await freshJournal("fin_f05a");
  try {
    await j.admin.query("select fin.operational_start('test: go live')");
    const st = await approve(j.admin, { account: "OPERATIONAL", amount: 1000, maxRequest: 300, standing: true, until: "+800 days" });
    const gw = await j.as("fin_gateway");
    // 2027-01-31 23:59:59.400 Brussels = 22:59:59.400 UTC
    const offsetMs = Date.parse("2027-01-31T22:59:59.400Z") - Date.now();
    await gw.query(`set fin.clock_offset = '${offsetMs - 60000} milliseconds'`);
    const i = await intent(gw, st, { fxDate: "2027-01-31" });
    const holder = await connect(j.name, "fin_owner_admin", "throwaway-fin_owner_admin");
    j.clients.push(holder);
    await holder.query("begin");
    await holder.query("select fin.freeze('OPERATIONAL/2099-01', 'lock holder')"); // takes the journal lock
    await gw.query(`set fin.clock_offset = '${offsetMs} milliseconds'`);
    const p = gw.query("select fin.reserve($1, 'midnight#test-lease-secret') r", [i]);
    await sleep(1500);
    await holder.query("rollback");
    const r = (await p).rows[0].r;
    eq(r.ok, true, "reserved");
    const row = (await j.su.query("select win, at from fin.ledger where attempt = $1 and type = 'RESERVE'", [r.attempt])).rows[0];
    eq(row.win, "2027-02", "February, not January");
    ok(new Date(row.at) >= new Date("2027-01-31T23:00:00Z"), "booked after midnight");
    await gw.query("reset fin.clock_offset");
  } finally { await j.close(); }
});

test("F05: initial -> operational transition keeps open holds in their original window; month notices start fresh", async () => {
  const j = await freshJournal("fin_f05b");
  try {
    const gw = await j.as("fin_gateway");
    const rc = await j.as("fin_reconciler");
    const apr = await approve(j.admin);
    const prov = mockProvider([{ kind: "timeout" }]);
    const i = await intent(gw, apr);
    eq((await new Gateway({ db: gw, provider: prov, worker: "w" }).run(i)).status, "held", "held on LAB");
    await j.admin.query("select fin.operational_start('test: go live')");
    const a = (await gw.query("select * from fin.v_attempt where intent = $1", [i])).rows[0];
    eq(a.win, "INITIAL", "the hold stays in the initial window");
    await reconcile(rc, { providerAccount: "mock-provider", source: "invoice", lines: [{ idemKey: a.idem_key, grossCents: 5, vatCents: 1, ref: "inv-1", final: true }] });
    const s = (await j.su.query("select win, account from fin.ledger where attempt = $1 and type = 'SETTLE'", [a.id])).rows[0];
    eq(s.win + "|" + s.account, "INITIAL|INITIAL/LAB", "settled into its original window after the transition");
    await rejects(j.admin.query("select fin.operational_start('again')"), /already operational/, "only once");
  } finally { await j.close(); }
});

test("F05: late invoice, VAT and FX differences become ADJUST in the original window; a billed 'free' refusal and a charge after DISPOSE too", async () => {
  const j = await freshJournal("fin_f05c");
  try {
    const gw = await j.as("fin_gateway");
    const rc = await j.as("fin_reconciler");
    const apr = await approve(j.admin);
    const prov = mockProvider([{ kind: "ok", cost: "0.04" }, { kind: "free_refusal", billedAnyway: "0.01" }, { kind: "timeout" }]);
    const g = new Gateway({ db: gw, provider: prov, worker: "w" });
    const A = await g.run(await intent(gw, apr));
    const B = await g.run(await intent(gw, apr));
    const C = await g.run(await intent(gw, apr));
    eq([A.status, B.status, C.status].join(), "settled,released,held", "setup");
    await j.admin.query("select fin.dispose($1, 0, 'owner: provider says the timeout was not billed')", [C.attempt]);
    const idem = async (att) => (await gw.query("select idem_key from fin.v_attempt where id = $1", [att])).rows[0].idem_key;
    // Next month's invoice (clock moved): real gross differs a little (VAT/FX), B was billed, C was billed after all.
    await rc.query("set fin.clock_offset = '40 days'");
    const out = await reconcile(rc, { providerAccount: "mock-provider", source: "invoice 2", lines: [
      { idemKey: await idem(A.attempt), grossCents: 6, vatCents: 1, ref: "inv2-a" },
      { idemKey: await idem(B.attempt), grossCents: 2, vatCents: 0, ref: "inv2-b" },
      { idemKey: await idem(C.attempt), grossCents: 5, vatCents: 1, ref: "inv2-c" }] });
    eq(out.results.ADJUSTED, 3, "three adjustments");
    const adj = (await j.su.query("select attempt, amount, win from fin.ledger where type = 'ADJUST' order by seq")).rows;
    ok(adj.every((r) => r.win === "INITIAL"), "all in the original window");
    eq(adj.map((r) => Number(r.amount)).join(), "1,2,5", "signed differences");
    eq((await balance(gw, "INITIAL/LAB")).frozen || (await gw.query("select fin.frozen_of('INITIAL/LAB') f")).rows[0].f, true, "a billed 'free' refusal freezes");
    await rc.query("reset fin.clock_offset");
  } finally { await j.close(); }
});

test("F05: a transfer below what is committed is refused; LAB + CREATION never exceed INITIAL; overrun shows and freezes", async () => {
  const j = await freshJournal("fin_f05d");
  try {
    const gw = await j.as("fin_gateway");
    const rc = await j.as("fin_reconciler");
    const apr = await approve(j.admin, { amount: 3800, maxRequest: 600 });
    const dims = [{ name: "i", price: "5.00", max: "1" }];
    const prov = mockProvider(Array(7).fill({ kind: "ok", cost: "5.00" }));
    const atts = [];
    for (let k = 0; k < 7; k++) atts.push((await new Gateway({ db: gw, provider: prov, worker: "w" }).run(await intent(gw, apr, { dims, fx: "1.21" }))).attempt);
    eq((await balance(gw, "INITIAL/LAB")).committed, 3500, "35.00 spent");
    await rejects(j.admin.query("select fin.transfer('INITIAL/LAB', 'INITIAL/CREATION', 600, 'x')"), /below what is already/, "transfer below committed");
    await j.admin.query("select fin.transfer('INITIAL/LAB', 'INITIAL/CREATION', 500, 'owner: move 5')");
    eq((await balance(gw, "INITIAL/LAB")).ceiling, 3500, "LAB 35.00");
    eq((await balance(gw, "INITIAL/CREATION")).ceiling, 10500, "CREATION 105.00");
    await rejects(j.admin.query("select fin.transfer('INITIAL/LAB', 'INITIAL/LAB', 1, 'x')"), /only between/, "same account");
    const idem = (await gw.query("select idem_key from fin.v_attempt where id = $1", [atts[0]])).rows[0].idem_key;
    await reconcile(rc, { providerAccount: "mock-provider", source: "late invoice", lines: [{ idemKey: idem, grossCents: 560, vatCents: 97, ref: "late-1" }] });
    const lab = await balance(gw, "INITIAL/LAB");
    ok(lab.committed > lab.ceiling, "overrun shown honestly: " + lab.committed + " > " + lab.ceiling);
    eq(lab.frozen, true, "and frozen until the owner decides");
  } finally { await j.close(); }
});

test("F05: cancellation: never sent -> released; sent and unconfirmed -> held; confirmed no charge -> released", async () => {
  const j = await freshJournal("fin_f05e");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const i1 = await intent(gw, apr), i2 = await intent(gw, apr), i3 = await intent(gw, apr);
    const r1 = (await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [i1])).rows[0].r;
    const r2 = (await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [i2])).rows[0].r;
    const r3 = (await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [i3])).rows[0].r;
    await gw.query("select fin.mark_sending($1, 'w#test-lease-secret', 'mock-provider', 'mock-image-1'), fin.mark_sending($2, 'w#test-lease-secret', 'mock-provider', 'mock-image-1')", [r2.attempt, r3.attempt]);
    await gw.query("select fin.cancel($1, 'w#test-lease-secret', false)", [i1]);
    await gw.query("select fin.cancel($1, 'w#test-lease-secret', false)", [i2]);
    await gw.query("select fin.cancel($1, 'w#test-lease-secret', true)", [i3]);
    eq(await attemptState(gw, r1.attempt), "RELEASED", "never sent");
    eq(await attemptState(gw, r2.attempt), "HELD", "uncertain liability kept");
    eq(await attemptState(gw, r3.attempt), "RELEASED", "provider confirmed no charge");
    eq((await gw.query("select status from fin.v_intent where id = $1", [i2])).rows[0].status, "ABANDONED", "intent abandoned");
    eq((await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [i2])).rows[0].r.ok, false, "a cancelled intent never sends again");
  } finally { await j.close(); }
});

test("F05: many small differences, each under the per-line threshold, still freeze when the run's total passes it", async () => {
  const j = await freshJournal("fin_f05f");
  try {
    const gw = await j.as("fin_gateway");
    const rc = await j.as("fin_reconciler");
    const apr = await approve(j.admin);
    const prov = mockProvider(Array(6).fill({ kind: "ok", cost: "0.40" }));
    const lines = [];
    for (let k = 0; k < 6; k++) {
      const r = await new Gateway({ db: gw, provider: prov, worker: "w" }).run(await intent(gw, apr, { dims: [{ name: "i", price: "0.50", max: "1" }] }));
      const spent = Number((await gw.query("select spent_cents from fin.v_money where attempt = $1", [r.attempt])).rows[0].spent_cents);
      const idem = (await gw.query("select idem_key from fin.v_attempt where id = $1", [r.attempt])).rows[0].idem_key;
      lines.push({ idemKey: idem, grossCents: spent + 4, vatCents: 0, ref: "small-" + lines.length }); // +4 cents each: under 10 per line, 24 in total
    }
    await reconcile(rc, { providerAccount: "mock-provider", source: "invoice", lines });
    eq((await gw.query("select fin.frozen_of('INITIAL/LAB') f")).rows[0].f, true, "the run's total froze the journal");
  } finally { await j.close(); }
});

// ------------------------------------------------------------------------------------------------ F06
test("F06: journal unreachable or compute suspended: fail closed, zero provider calls", async () => {
  const prov = mockProvider();
  const pgmod = (await import("./harness.mjs")).pg;
  const dead = new pgmod.Client({ host: "127.0.0.1", port: 1, user: "x", database: "x", connectionTimeoutMillis: 500 });
  await rejects(dead.connect(), null, "suspended compute: connection refused");
  const j = await freshJournal("fin_f06a");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const i = await intent(gw, apr);
    const g = new Gateway({ db: gw, provider: prov, worker: "w" });
    await gw.end(); // the journal goes away mid-session
    await rejects(g.run(i), /journal:/, "fails closed");
    eq(prov.calls, 0, "nothing sent");
  } finally { await j.close(); }
});

test("F06: a broken hash chain (tampered old row or tip) stops everything; the gateway refuses to send", async () => {
  const j = await freshJournal("fin_f06b");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const prov = mockProvider();
    await new Gateway({ db: gw, provider: prov, worker: "w" }).run(await intent(gw, apr));
    const i = await intent(gw, apr);
    // Tamper as the database superuser (the "console" case of design §7): disable the guard, change history.
    await j.su.query("alter table fin.ledger disable trigger ledger_no_update");
    await j.su.query("update fin.ledger set amount = 1 where type = 'SETTLE'");
    await j.su.query("alter table fin.ledger enable trigger ledger_no_update");
    await rejects(new Gateway({ db: gw, provider: prov, worker: "w" }).run(i), /does not verify/, "detected at start");
    eq(prov.calls, 1, "no new call");
    // Tampering with the tip is refused by every write, too.
    await j.su.query("alter table fin.ledger disable trigger ledger_no_update");
    await j.su.query("update fin.ledger set amount = amount + 1 where seq = (select max(seq) from fin.ledger)");
    await j.su.query("alter table fin.ledger enable trigger ledger_no_update");
    await rejects(gw.query("select fin.reserve($1, 'w#test-lease-secret')", [i]), /hash chain broken/, "write refused");
  } finally { await j.close(); }
});

test("F06: unknown price or stale exchange rate at reservation time: refused, nothing sent", async () => {
  const j = await freshJournal("fin_f06c");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    await rejects(intent(gw, apr, { dims: [{ name: "image", max: "1" }] }), /unpriced/, "unknown price");
    const i = await intent(gw, apr);
    await gw.query("set fin.clock_offset = '6 days'");
    const prov = mockProvider();
    const r = await new Gateway({ db: gw, provider: prov, worker: "w" }).run(i);
    eq(r.status, "refused", "stale rate");
    ok(/exchange rate/.test(r.reason), r.reason);
    eq(prov.calls, 0, "nothing sent");
    await gw.query("reset fin.clock_offset");
  } finally { await j.close(); }
});

test("F06: an overcharge settles the real amount and freezes the journal; next request refused", async () => {
  const j = await freshJournal("fin_f06d");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const prov = mockProvider([{ kind: "overcharge", cost: "3.00" }]);
    const g = new Gateway({ db: gw, provider: prov, worker: "w" });
    eq((await g.run(await intent(gw, apr))).status, "settled", "real amount booked");
    eq((await g.run(await intent(gw, apr))).status, "refused", "frozen");
    eq(prov.calls, 1, "no second call");
  } finally { await j.close(); }
});

await run("f04-f06");
