// P4-09b internal review round 2 (reviewers A 9.1 / B 8.8): one failing-first test per remaining finding.
// B-F1/A-M1 double or split invoice lines; B-F2 atomic runs; A-m2/B-F3 credit below zero; A-m3 run tolerance from the
// journal itself; A-m4/B-F5 answer after reconciliation; every line needs its own reference.
import { freshJournal, test, run, eq, ok, rejects, approve, intent, balance } from "./harness.mjs";
import { Gateway } from "../gateway.mjs";
import { mockProvider } from "../mock-provider.mjs";
import { reconcile } from "../reconcile.mjs";
import { exportRows, verifyExport, compareWithLive } from "../verify.mjs";

async function setup(name) {
  const j = await freshJournal(name);
  const gw = await j.as("fin_gateway");
  const rc = await j.as("fin_reconciler");
  const apr = await approve(j.admin, { amount: 3000 });
  const settled = async (cost = "0.40") => {
    const r = await new Gateway({ db: gw, provider: mockProvider([{ kind: "ok", cost }]), worker: "w" }).run(await intent(gw, apr, { dims: [{ name: "i", price: "2.50", max: "1" }] }));
    if (!r.attempt) throw new Error("setup: " + JSON.stringify(r));
    const a = (await gw.query("select a.idem_key, m.spent_cents from fin.v_attempt a join fin.v_money m on m.attempt = a.id where a.id = $1", [r.attempt])).rows[0];
    if ((await gw.query("select fin.frozen_of('INITIAL/LAB') f")).rows[0].f) throw new Error("setup froze the journal");
    return { attempt: r.attempt, idem: a.idem_key, spent: Number(a.spent_cents) };
  };
  const spent = async (att) => Number((await gw.query("select spent_cents from fin.v_money where attempt = $1", [att])).rows[0].spent_cents);
  const frozen = async () => (await gw.query("select fin.frozen_of('INITIAL/LAB') f")).rows[0].f;
  const sound = async () => {
    const rows = await exportRows(j.admin);
    eq(verifyExport(rows).ok, true, "chain verifies independently");
    eq((await compareWithLive(j.admin, rows)).length, 0, "rebuild equals live");
  };
  return { j, gw, rc, apr, settled, spent, frozen, sound };
}

test("F1: the provider bills one request twice (two lines, same key): both count and the journal freezes", async () => {
  const t = await setup("fin_r2_double");
  try {
    const s = await t.settled();
    const out = await reconcile(t.rc, { providerAccount: "mock-provider", source: "invoice", lines: [
      { idemKey: s.idem, grossCents: s.spent, vatCents: 0, ref: "line-1" },
      { idemKey: s.idem, grossCents: s.spent, vatCents: 0, ref: "line-2" }] });
    eq(await t.spent(s.attempt), 2 * s.spent, "spent = both lines");
    eq(out.results.ADJUSTED, 1, "the second line is an adjustment");
    eq(await t.frozen(), true, "a double charge above tolerance freezes");
    await t.sound();
  } finally { await t.j.close(); }
});

test("F1: split lines add up; replaying the same invoice books nothing again", async () => {
  const t = await setup("fin_r2_split");
  try {
    const s = await t.settled();
    const lines = [{ idemKey: s.idem, grossCents: s.spent - 3, vatCents: 0, ref: "a" }, { idemKey: s.idem, grossCents: 5, vatCents: 0, ref: "b" }];
    await reconcile(t.rc, { providerAccount: "mock-provider", source: "invoice", lines });
    eq(await t.spent(s.attempt), s.spent + 2, "spent = sum of the split lines");
    const again = await reconcile(t.rc, { providerAccount: "mock-provider", source: "invoice (replayed)", lines });
    eq(again.results.ALREADY_BOOKED, 2, "replay recognised");
    eq(await t.spent(s.attempt), s.spent + 2, "nothing booked twice");
    const un = { requestId: "req_unknown", grossCents: 30, vatCents: 0, ref: "u-1" };
    await reconcile(t.rc, { providerAccount: "mock-provider", source: "unmatched", lines: [un] });
    const r = await reconcile(t.rc, { providerAccount: "mock-provider", source: "unmatched again", lines: [un] });
    eq(r.results.ALREADY_BOOKED, 1, "an unmatched charge replayed is not booked twice");
    eq(Number((await t.j.su.query("select count(*) n from fin.ledger where type = 'UNMATCHED_CHARGE'")).rows[0].n), 1, "one unmatched charge");
    await t.sound();
  } finally { await t.j.close(); }
});

test("F1: a line without its own reference is refused", async () => {
  const t = await setup("fin_r2_noref");
  try {
    const s = await t.settled();
    await rejects(reconcile(t.rc, { providerAccount: "mock-provider", source: "x", lines: [{ idemKey: s.idem, grossCents: 5, vatCents: 0 }] }),
      /line reference/, "no reference");
  } finally { await t.j.close(); }
});

test("F2: a reconciliation run is all-or-nothing: an error books nothing, and a fixed re-run books once", async () => {
  const t = await setup("fin_r2_atomic");
  try {
    const h = await new Gateway({ db: t.gw, provider: mockProvider([{ kind: "timeout" }]), worker: "w", timeoutMs: 200 }).run(await intent(t.gw, t.apr));
    const idem = (await t.gw.query("select idem_key from fin.v_attempt where id = $1", [h.attempt])).rows[0].idem_key;
    const before = (await t.j.su.query("select max(seq) s from fin.ledger")).rows[0].s;
    await rejects(reconcile(t.rc, { providerAccount: "mock-provider", source: "bad", lines: [
      { requestId: "req_x", grossCents: 300, vatCents: 0, ref: "u-300" },
      { idemKey: idem, grossCents: 5, vatCents: 0 }] }), /line reference/, "bad line");
    const after = (await t.j.su.query("select type from fin.ledger where seq > $1 order by seq", [before])).rows.map((r) => r.type);
    eq(after.join(), "RECON_OPEN,FREEZE", "nothing of the failed run booked; the open run + a freeze for the owner (V3 F-2, closeout)");
    eq((await t.gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [await intent(t.gw, t.apr)])).rows[0].r.ok, false, "spending stops after a failed run");
    const open = (await t.j.su.query("select recon from fin.ledger where type = 'RECON_OPEN'")).rows[0].recon;
    await rejects(t.j.admin.query("select fin.unfreeze(null, 'too early')"), /still open/, "no unfreeze while the run is open");
    await t.j.admin.query("select fin.recon_abort($1, 'owner looked')", [open]);
    await t.j.admin.query("select fin.unfreeze(null, 'owner looked')");
    await reconcile(t.rc, { providerAccount: "mock-provider", source: "fixed", lines: [{ requestId: "req_x", grossCents: 300, vatCents: 0, ref: "u-300" }] });
    eq(Number((await t.j.su.query("select coalesce(sum(amount), 0) s from fin.ledger where type = 'UNMATCHED_CHARGE'")).rows[0].s), 300, "booked once");
    await t.sound();
  } finally { await t.j.close(); }
});

test("A-m2/B-F3 (closeout semantics): credits above what was charged go to the owner (frozen), never below zero", async () => {
  const t = await setup("fin_r2_credit");
  try {
    const s = await t.settled("0.04");
    ok(s.spent < 8, "small settled amount (setup)");
    const out = await reconcile(t.rc, { providerAccount: "mock-provider", source: "credit", lines: [{ idemKey: s.idem, grossCents: -(s.spent + 3), vatCents: 0, ref: "credit-1" }] });
    eq(out.results.NEEDS_OWNER, 1, "needs the owner");
    ok((await balance(t.gw, "INITIAL/LAB")).committed >= 0, "never below zero");
    eq(await t.spent(s.attempt), s.spent, "nothing booked");
    eq(await t.frozen(), true, "frozen at once");
  } finally { await t.j.close(); }
});

test("A-m3: the run's tolerance uses the gross the journal booked, never a total the caller claims", async () => {
  const t = await setup("fin_r2_claim");
  try {
    const xs = [];
    for (let k = 0; k < 5; k++) xs.push(await t.settled());
    const recon = (await t.rc.query("select fin.recon_open('x') id")).rows[0].id;
    for (const [k, s] of xs.entries()) await t.rc.query("select fin.recon_line($1, 'mock-provider', $2, null, $3, 0, $4)", [recon, s.idem, s.spent + 9, "c-" + k]);
    eq(Number((await t.j.su.query("select count(*) n from fin.ledger where type = 'FREEZE'")).rows[0].n), 0, "each line under the per-request threshold (no freeze written)");
    await t.rc.query("select fin.recon_close($1, 'x', '{\"gross_cents\": 100000}', 'x')", [recon]);
    eq(await t.frozen(), true, "45 cents in total freezes despite the claimed gross");
  } finally { await t.j.close(); }
});

test("A-m4/B-F5: an answer arriving after reconciliation settled the attempt is kept as a LATE_ANSWER (money unchanged)", async () => {
  const t = await setup("fin_r2_late");
  try {
    const i = await intent(t.gw, t.apr);
    const r = (await t.gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [i])).rows[0].r;
    await t.gw.query("select fin.mark_sending($1, 'w#test-lease-secret', 'mock-provider', 'mock-image-1')", [r.attempt]);
    const idem = (await t.gw.query("select idem_key from fin.v_attempt where id = $1", [r.attempt])).rows[0].idem_key;
    await reconcile(t.rc, { providerAccount: "mock-provider", source: "invoice", lines: [{ idemKey: idem, grossCents: 7, vatCents: 1, ref: "l-1", final: true }] });
    const res = (await t.gw.query("select fin.record_answer($1, 'mock-provider', 'req_late', '{\"cost\":\"0.05\",\"currency\":\"USD\"}', 'abc') r", [r.attempt])).rows[0].r;
    eq(res, "LATE_ANSWER", "kept");
    eq(await t.spent(r.attempt), 7, "money unchanged");
    await t.sound();
  } finally { await t.j.close(); }
});

test("V3 F-1: a line reference reused with different content is never dropped: REF_CONFLICT and the journal freezes", async () => {
  const t = await setup("fin_r2_refconf");
  try {
    const A = await t.settled(), B = await t.settled();
    await reconcile(t.rc, { providerAccount: "mock-provider", source: "invoice 1", lines: [{ idemKey: A.idem, grossCents: A.spent, vatCents: 0, ref: "1" }] });
    eq(await t.frozen(), false, "first invoice matches");
    const out = await reconcile(t.rc, { providerAccount: "mock-provider", source: "invoice 2 (numbering restarts)",
      lines: [{ idemKey: B.idem, grossCents: B.spent + 500, vatCents: 0, ref: "1" }] });
    eq(out.results.REF_CONFLICT, 1, "conflict reported");
    eq(await t.frozen(), true, "frozen for the owner");
    const same = await reconcile(t.rc, { providerAccount: "mock-provider", source: "invoice 1 replayed",
      lines: [{ idemKey: A.idem, grossCents: A.spent, vatCents: 0, ref: "1" }] });
    eq(same.results.ALREADY_BOOKED, 1, "an identical replay is still just recognised");
    await t.sound();
  } finally { await t.j.close(); }
});

test("V3 F-5: the gateway handles an answer that arrives after the invoice settled the attempt", async () => {
  const t = await setup("fin_r2_gwlate");
  try {
    const inner = mockProvider([{ kind: "ok", cost: "0.05" }]);
    const prov = { ...inner, providerAccount: inner.providerAccount, model: inner.model, async send(req) {
      await reconcile(t.rc, { providerAccount: "mock-provider", source: "early invoice", lines: [{ idemKey: req.idemKey, grossCents: 7, vatCents: 1, ref: "early-1", final: true }] });
      return inner.send(req);
    } };
    const r = await new Gateway({ db: t.gw, provider: prov, worker: "w" }).run(await intent(t.gw, t.apr));
    eq(r.status, "late_answer", "no exception, answer kept");
    eq(await t.spent(r.attempt), 7, "invoice amount stands");
    await t.sound();
  } finally { await t.j.close(); }
});

await run("round2");
