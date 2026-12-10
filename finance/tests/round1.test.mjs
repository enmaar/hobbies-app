// P4-09b internal review round 1 (reviewers A 8.3 / B 8.6): one failing-first test per money/integrity finding.
import { freshJournal, test, run, eq, ok, rejects, approve, intent, balance, head, DIMS } from "./harness.mjs";
import { Gateway } from "../gateway.mjs";
import { mockProvider } from "../mock-provider.mjs";
import { reconcile } from "../reconcile.mjs";
import { exportRows, verifyExport } from "../verify.mjs";

const j = await freshJournal("fin_r1");
const gw = await j.as("fin_gateway");
const rc = await j.as("fin_reconciler");
const apr = await approve(j.admin, { amount: 3000 });
const idemOf = async (att) => (await gw.query("select idem_key from fin.v_attempt where id = $1", [att])).rows[0]?.idem_key ?? "idem_" + att.slice(5);

test("A1/B4: recovery HOLDS an attempt that was only RESERVED at export time (it may have been sent later); no second send", async () => {
  const i = await intent(gw, apr, { key: "lab_image:r1-reserved:hd#1" });
  const r = (await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [i])).rows[0].r;
  const rows = await exportRows(j.admin);
  const k = await freshJournal("fin_r1_rec", { genesis: false });
  try {
    await k.admin.query("select fin.begin_import()");
    for (const x of rows) await k.admin.query("select fin.import_row($1)", [x]);
    await k.admin.query("select fin.finish_import($1, $2, 'owner: recover')", [rows.at(-1).seq, rows.at(-1).hash]);
    eq((await k.admin.query("select state from fin.v_attempt where id = $1", [r.attempt])).rows[0].state, "HELD", "held, not released");
    const krc = await k.as("fin_reconciler");
    await reconcile(krc, { providerAccount: "mock-provider", source: "usage since the export (none yet)", lines: [], coversUntil: new Date().toISOString() });
    await k.admin.query("select fin.unfreeze(null, 'owner: ok')");
    const kgw = await k.as("fin_gateway");
    const prov = mockProvider();
    eq((await new Gateway({ db: kgw, provider: prov, worker: "w2" }).run(i)).status, "refused", "no second send");
    eq(prov.calls, 0, "no call");
    // The provider's record (made after the export) settles the hold through its idempotency key.
    const out = await reconcile(krc, { providerAccount: "mock-provider", source: "after recovery", lines: [{ idemKey: r.idem_key, grossCents: 5, vatCents: 1, ref: "r1-1", final: true }] });
    eq(out.results.SETTLED, 1, "settled from the provider record");
  } finally { await k.close(); }
  await gw.query("select fin.release($1, 'w#test-lease-secret', false, 'cleanup')", [r.attempt]);
});

test("A2: an invoice line for an attempt still SENDING or RECEIVED is booked (invoice is authoritative), never dropped as 'matched'", async () => {
  const late = {};
  const prov = mockProvider([{ kind: "ok", cost: "0.01" }]);
  const i = await intent(gw, apr, { dims: [{ name: "i", price: "2.50", max: "1" }] });
  await rejects(new Gateway({ db: gw, provider: prov, worker: "w", crashAfter: "answer" }).run(i), /killed/, "crash after answer");
  const a = (await gw.query("select * from fin.v_attempt where intent = $1", [i])).rows[0];
  eq(a.state, "RECEIVED", "received");
  const out = await reconcile(rc, { providerAccount: "mock-provider", source: "invoice", lines: [{ idemKey: a.idem_key, grossCents: 200, vatCents: 35, ref: "r1-2", final: true }] });
  eq(out.results.SETTLED, 1, "settled by the invoice");
  eq(Number((await gw.query("select spent_cents from fin.v_money where attempt = $1", [a.id])).rows[0].spent_cents), 200, "real 2.00 booked");
  const i2 = await intent(gw, apr);
  const r2 = (await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [i2])).rows[0].r;
  await gw.query("select fin.mark_sending($1, 'w#test-lease-secret', 'mock-provider', 'mock-image-1')", [r2.attempt]);
  await reconcile(rc, { providerAccount: "mock-provider", source: "invoice", lines: [{ idemKey: await idemOf(r2.attempt), grossCents: 4, vatCents: 1, ref: "r1-3", final: true }] });
  eq((await gw.query("select state from fin.v_attempt where id = $1", [r2.attempt])).rows[0].state, "SETTLED", "SENDING settled by the invoice");
  void late;
});

test("B1: negative invoice amounts can't settle or open headroom; a credit is only an ADJUST and freezes above tolerance", async () => {
  const prov = mockProvider([{ kind: "timeout" }, { kind: "ok", cost: "0.40" }]);
  const h = await new Gateway({ db: gw, provider: prov, worker: "w" }).run(await intent(gw, apr));
  const recon = (await rc.query("select fin.recon_open('x') id")).rows[0].id;
  // Closeout: a credit that can't be booked is returned to the owner (journal frozen), never raised (a raise would roll back the freeze).
  eq((await rc.query("select fin.recon_line($1, 'mock-provider', $2, null, -3000, 0, 'credit') r", [recon, await idemOf(h.attempt)])).rows[0].r, "NEEDS_OWNER", "negative settle");
  eq((await rc.query("select fin.recon_line($1, 'mock-provider', null, 'req_nope', -5000, 0, 'credit2') r", [recon])).rows[0].r, "NEEDS_OWNER", "negative unmatched");
  await rc.query("select fin.recon_close($1, 'x', '{}', 'x')", [recon]);
  await j.admin.query("select fin.unfreeze(null, 'test')");
  ok((await balance(gw, "INITIAL/LAB")).committed >= 0, "committed never negative");
  const s = await new Gateway({ db: gw, provider: prov, worker: "w" }).run(await intent(gw, apr));
  const recon2 = (await rc.query("select fin.recon_open('x2') id")).rows[0].id;
  await rc.query("select fin.recon_line($1, 'mock-provider', $2, null, 0, 0, 'credit note')", [recon2, await idemOf(s.attempt)]);
  await rc.query("select fin.recon_close($1, 'x2', '{}', 'x')", [recon2]);
  eq((await gw.query("select fin.frozen_of('INITIAL/LAB') f")).rows[0].f, true, "a large credit freezes for the owner");
  await j.admin.query("select fin.unfreeze('INITIAL/LAB', 'test'), fin.unfreeze(null, 'test')");
});

test("A3/B3: hash encoding: NULL vs '' and text moved across a field border are detected (database and independent check)", async () => {
  const k = await freshJournal("fin_r1_hash");
  try {
    await k.admin.query("select fin.freeze(null, 'journal freeze')");
    await k.su.query("alter table fin.ledger disable trigger ledger_no_update");
    await k.su.query("update fin.ledger set account = '' where type = 'FREEZE' and account is null");
    await k.su.query("alter table fin.ledger enable trigger ledger_no_update");
    eq((await head(k.admin)).ok, false, "database detects NULL -> ''");
    eq(verifyExport(await exportRows(k.admin)).ok, false, "independent check detects it");
  } finally { await k.close(); }
  const m = await freshJournal("fin_r1_hash2");
  try {
    const a = await approve(m.admin);
    await m.su.query("alter table fin.ledger disable trigger ledger_no_update");
    // Move the approval id into the account field and the account into the approval field ("a|b" vs "b|a" shifts).
    await m.su.query("update fin.ledger set approval = account, account = approval where type = 'APPROVE'");
    await m.su.query("alter table fin.ledger enable trigger ledger_no_update");
    eq((await head(m.admin)).ok, false, "field swap detected");
    void a;
  } finally { await m.close(); }
});

test("A6: bad money inputs are refused: negative fee, absurd exchange rate, missing approval limits or times, empty categories", async () => {
  await rejects(intent(gw, apr, { dims: [{ name: "i", price: "5.00", max: "1" }], fee: "-4.99" }), /negative/, "negative fee");
  await rejects(intent(gw, apr, { fx: "1000000" }), /exchange rate/, "absurd rate");
  await rejects(intent(gw, apr, { fx: "0.001" }), /exchange rate/, "absurd rate low");
  const base = ["INITIAL/LAB", 100, "mock-provider", "mock-image-1", ["lab_image"], 50, 5, 2, "-1 day", "30 days"];
  const call = (args) => j.admin.query("select fin.approve($1, $2, $3, $4, $5, $6, $7, $8, now() + $9::interval, now() + $10::interval, 'w', 's', false)", args);
  for (const idx of [5, 6, 7]) { const a = [...base]; a[idx] = null; await rejects(call(a), /must be given|positive/, "null limit " + idx); }
  { const a = [...base]; a[8] = null; await rejects(call(a), /must be given|expires/, "null valid_from"); }
  { const a = [...base]; a[9] = null; await rejects(call(a), /must be given|expires/, "null valid_until"); }
  { const a = [...base]; a[4] = []; await rejects(call(a), /categor/, "empty categories"); }
  { const a = [...base]; a[4] = null; await rejects(call(a), /categor/, "null categories"); }
  { const a = [...base]; a[5] = 500; await rejects(call(a), /per-request maximum/, "per-request max above the amount"); }
});

test("B7: freeze/unfreeze accept only a known account (a typo can't silently freeze nothing)", async () => {
  await rejects(gw.query("select fin.freeze('', 'x')"), /unknown account/, "empty");
  await rejects(gw.query("select fin.freeze('INITIAL/LABB', 'x')"), /unknown account/, "typo");
  await rejects(j.admin.query("select fin.unfreeze('nope', 'x')"), /unknown account/, "unfreeze typo");
  await gw.query("select fin.freeze('INITIAL/CREATION', 'ok')");
  await j.admin.query("select fin.unfreeze('INITIAL/CREATION', 'ok')");
});

test("A12/B9: a reconciliation run closes once; an idempotency key from another provider account does not match", async () => {
  const prov = mockProvider([{ kind: "timeout" }]);
  const h = await new Gateway({ db: gw, provider: prov, worker: "w" }).run(await intent(gw, apr));
  const out = await reconcile(rc, { providerAccount: "other-provider", source: "x", lines: [{ idemKey: await idemOf(h.attempt), grossCents: 5, vatCents: 1, ref: "r1-4" }] });
  eq(out.results.UNMATCHED, 1, "another provider's line never settles our attempt");
  eq((await gw.query("select state from fin.v_attempt where id = $1", [h.attempt])).rows[0].state, "HELD", "still held");
  await rejects(rc.query("select fin.recon_close($1, 'x', '{}', 'x')", [out.recon]), /already closed/, "closed twice");
  await j.admin.query("select fin.unfreeze(null, 'test'), fin.unfreeze('INITIAL', 'test')");
});

test("A10: minted journal ids carry 32 random hex digits (not a UUID with fixed bits)", async () => {
  const ids = (await j.su.query("select fin._mint('fatt') id from generate_series(1, 200)")).rows.map((r) => r.id);
  ok(ids.every((x) => /^fatt_[0-9a-f]{32}$/.test(x)), "format");
  ok(ids.some((x) => x[5 + 12] !== "4"), "no fixed UUID version digit");
});

test("B8: the runner's self-check can see whether the journal is a real one", async () => {
  eq((await gw.query("select fin.is_test_mode() t")).rows[0].t, true, "this one is a test journal");
});

await run("round1");
await j.close();
