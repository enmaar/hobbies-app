// P4-09b closeout (external review 7.8): one failing-first case per correction. Mock provider only, EUR 0.
// Every case asserts exact balances (cents), logical keys and provider-call counts where they apply.
import { freshJournal, test, run, eq, ok, rejects, approve, intent, balance, attemptState } from "./harness.mjs";
import { Gateway } from "../gateway.mjs";
import { mockProvider } from "../mock-provider.mjs";
import { reconcile } from "../reconcile.mjs";
import { exportRows, compareWithLive } from "../verify.mjs";

// fx 1.21 makes the journal's gross equal to the provider cost in cents (gross = ceil(cost x 1.21 x 100 / 1.21)).
const FX = "1.21";
const DIM10 = [{ name: "i", price: "0.10", max: "1" }];          // worst case = 0.10 x 1.05 x 1.21 / 1.21 -> 11 cents
const cents = (cost) => Math.round(Number(cost) * 100);
const lineOf = (u) => ({ idemKey: u.idemKey, grossCents: cents(u.cost), vatCents: 0, ref: u.ref, final: true });   // a complete invoice line
const money = async (db, attempt) => {
  const r = (await db.query("select reserved_cents, held_cents, spent_cents from fin.v_money where attempt = $1", [attempt])).rows[0];
  return { reserved: Number(r.reserved_cents), held: Number(r.held_cents), spent: Number(r.spent_cents) };
};
const ledgerTypes = async (j, where = "true", params = []) =>
  (await j.su.query(`select type from fin.ledger where ${where} order by seq`, params)).rows.map((r) => r.type);
const freezeReasons = async (j) => (await j.su.query("select payload->>'reason' r from fin.ledger where type = 'FREEZE' order by seq")).rows.map((r) => r.r);

test("credits: 5 cents settled from usage, then a lone 2-cent credit, with other spending in the account -> spent 3, account -2 exactly", async () => {
  const j = await freshJournal("fin_cl_credit");
  try {
    const gw = await j.as("fin_gateway");
    const rc = await j.as("fin_reconciler");
    const apr = await approve(j.admin);
    const prov = mockProvider([{ kind: "ok", cost: "0.05" }, { kind: "ok", cost: "0.08" }]);
    const g = new Gateway({ db: gw, provider: prov, worker: "w" });
    const a = await g.run(await intent(gw, apr, { key: "lab_image:credit-a:hd#1", dims: DIM10, fx: FX }));
    const b = await g.run(await intent(gw, apr, { key: "lab_image:credit-b:hd#1", dims: DIM10, fx: FX }));   // other spending
    eq(a.status, "settled", "a settled"); eq(b.status, "settled", "b settled");
    eq((await money(j.admin, a.attempt)).spent, 5, "a spent from usage");
    const before = await balance(j.admin, "INITIAL/LAB");
    eq(before.committed, 13, "LAB = 5 + 8");
    // The provider issues a lone credit of 2 cents for request a (no charge line seen yet).
    const credit = await reconcile(rc, { providerAccount: "mock-provider", source: "credit note",
      lines: [{ idemKey: prov.usageLog[0].idemKey, grossCents: -2, vatCents: 0, ref: "credit-1" }] });
    eq(credit.results.ADJUSTED, 1, "the credit is an adjustment");
    eq((await money(j.admin, a.attempt)).spent, 3, "5 settled + a 2 credit = 3 (the credit never replaces the charge)");
    eq((await money(j.admin, b.attempt)).spent, 8, "other spending untouched");
    const after = await balance(j.admin, "INITIAL/LAB");
    eq(after.committed, 11, "account reduced by exactly 2");
    eq(after.held, 0, "nothing held"); eq(after.reserved, 0, "nothing reserved");
    eq(after.frozen, false, "a 2-cent difference is under the tolerance: no freeze");
    // The charge line for a arrives later: invoiced = 5 - 2 = 3, nothing changes.
    const charge = await reconcile(rc, { providerAccount: "mock-provider", source: "invoice", lines: [lineOf(prov.usageLog[0])] });
    eq(charge.results.MATCHED, 1, "charge after the credit matches");
    eq((await money(j.admin, a.attempt)).spent, 3, "still 3");
    eq((await balance(j.admin, "INITIAL/LAB")).committed, 11, "still 11");
    eq(prov.calls, 2, "provider calls");
    eq((await compareWithLive(j.admin, await exportRows(j.admin))).length, 0, "rebuild equals live");
  } finally { await j.close(); }
});

test("credits: a credit above what was charged goes to the owner (frozen), nothing is booked below zero", async () => {
  const j = await freshJournal("fin_cl_credit2");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const prov = mockProvider([{ kind: "ok", cost: "0.05" }]);
    const a = await new Gateway({ db: gw, provider: prov, worker: "w" }).run(await intent(gw, apr, { key: "lab_image:credit-c:hd#1", dims: DIM10, fx: FX }));
    const r = await reconcile(await j.as("fin_reconciler"), { providerAccount: "mock-provider", source: "credit",
      lines: [{ idemKey: prov.usageLog[0].idemKey, grossCents: -7, vatCents: 0, ref: "credit-big" }] });
    eq(r.results.NEEDS_OWNER, 1, "owner decides");
    eq((await money(j.admin, a.attempt)).spent, 5, "nothing booked");
    eq((await balance(j.admin, "INITIAL/LAB")).frozen, true, "frozen");
  } finally { await j.close(); }
});

test("cumulative overcharge: two charge lines, each under the worst case, together above it -> journal frozen", async () => {
  const j = await freshJournal("fin_cl_overcharge");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const prov = mockProvider([{ kind: "ok", cost: "0.05" }]);
    const a = await new Gateway({ db: gw, provider: prov, worker: "w" }).run(await intent(gw, apr, { key: "lab_image:over:hd#1", dims: DIM10, fx: FX }));
    const idem = prov.usageLog[0].idemKey;
    const r = await reconcile(await j.as("fin_reconciler"), { providerAccount: "mock-provider", source: "invoice",
      lines: [{ idemKey: idem, grossCents: 6, ref: "over-1" }, { idemKey: idem, grossCents: 6, ref: "over-2" }] });
    eq(r.results.ADJUSTED, 2, "both booked");
    eq((await money(j.admin, a.attempt)).spent, 12, "12 invoiced against a worst case of 11");
    eq((await balance(j.admin, "INITIAL/LAB")).frozen, true, "frozen");
    ok((await freezeReasons(j)).some((x) => /overcharge \(cumulative\)/.test(x)), "frozen for the cumulative overcharge");
  } finally { await j.close(); }
});

test("standing envelope: a standing monthly approval of 5.00 passes 5.00 in a month, never more; it renews next month", async () => {
  const j = await freshJournal("fin_cl_standing");
  try {
    await j.admin.query("select fin.operational_start('test: go live')");
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin, { account: "OPERATIONAL", amount: 500, maxRequest: 200, standing: true, until: "+90 days" });
    const dims = [{ name: "i", price: "1.00", max: "1" }];   // worst 105 cents
    const res = [];
    for (let k = 0; k < 6; k++) {
      const i = await intent(gw, apr, { key: `lab_image:stand${k}:hd#1`, dims, fx: FX });
      res.push((await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [i])).rows[0].r);
    }
    eq(res.filter((r) => r.ok).length, 4, "4 x 105 = 420 fits 500; a 5th (525) does not (the month has 9.00 free)");
    ok(res.filter((r) => !r.ok).every((r) => r.deferred && /approval amount/.test(r.reason)), "refused by the approval amount, deferred");
    const used = (await j.admin.query("select sum(reserved_cents)::int s from fin.v_money where approval = $1", [apr])).rows[0].s;
    eq(used, 420, "exactly 4 reservations on the approval");
    // Next Brussels month: the standing approval has its 5.00 again (same approval).
    await gw.query("set fin.clock_offset = '32 days'");
    try {
      const fxDate = new Date(Date.now() + 32 * 86400000).toISOString().slice(0, 10);
      const i = await intent(gw, apr, { key: "lab_image:stand-next:hd#1", dims, fx: FX, fxDate });
      const nr = (await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [i])).rows[0].r;
      eq(nr.ok, true, "renews per month: " + JSON.stringify(nr));
    } finally { await gw.query("reset fin.clock_offset"); }
  } finally { await j.close(); }
});

test("after the operational transition: INITIAL takes no new reservation, approval or transfer", async () => {
  const j = await freshJournal("fin_cl_transition");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const i = await intent(gw, apr, { key: "lab_image:trans:hd#1", dims: DIM10, fx: FX });
    await j.admin.query("select fin.operational_start('test: go live')");
    const r = (await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [i])).rows[0].r;
    eq(r.ok, false, "INITIAL reservation refused");
    ok(/creation phase has ended/.test(r.reason), "reason: " + r.reason);
    await rejects(approve(j.admin), /creation phase has ended/, "INITIAL approval refused");
    await rejects(j.admin.query("select fin.transfer('INITIAL/LAB', 'INITIAL/CREATION', 100, 'test')"), /creation phase has ended/, "transfer refused");
    const lab = await balance(j.admin, "INITIAL/LAB");
    eq(lab.committed, 0, "nothing reserved on LAB"); eq(lab.ceiling, 4000, "LAB ceiling unchanged");
  } finally { await j.close(); }
});

test("two workers, one uncertain send: B can't reserve, release or vouch for A's attempt; one provider call; late answer kept", async () => {
  const j = await freshJournal("fin_cl_workers");
  try {
    const gwA = await j.as("fin_gateway");
    const gwB = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const provA = mockProvider([{ kind: "delayed", cost: "0.05", ms: 400 }]);
    const provB = mockProvider([{ kind: "ok", cost: "0.05" }]);
    const A = new Gateway({ db: gwA, provider: provA, worker: "worker-A", timeoutMs: 5000 });
    const B = new Gateway({ db: gwB, provider: provB, worker: "worker-B" });
    const i = await intent(gwA, apr, { key: "lab_image:two:hd#1", dims: DIM10, fx: FX });
    const runA = A.run(i);                                       // A sends; the answer is 400 ms away (uncertain)
    let att;
    for (let k = 0; k < 50 && !att; k++) {
      await new Promise((r) => setTimeout(r, 20));
      att = (await j.admin.query("select id from fin.v_attempt where intent = $1 and state = 'SENDING'", [i])).rows[0]?.id;
    }
    ok(att, "A's attempt is in flight");
    const b = await B.run(i);
    eq(b.status, "refused", "B's reserve is refused while A's attempt has not ended");
    await rejects(gwB.query("select fin.release($1, 'worker-B#test-lease-secret', true, 'B says free')", [att]), /only the worker that reserved/, "B can't release A's attempt");
    const c = (await gwB.query("select fin.cancel($1, 'worker-B#test-lease-secret', true) r", [i])).rows[0].r;
    eq(c[0][att], "HELD", "B's 'confirmed no charge' can't release A's sent attempt: held at worst case");
    eq((await money(j.admin, att)).held, 11, "held 11");
    const a = await runA;
    eq(a.status, "late_answer", "A's answer arrives after the hold: kept, no money moved");
    eq(provA.calls + provB.calls, 1, "exactly one provider call");
    eq((await j.admin.query("select count(*)::int n from fin.v_attempt where intent = $1", [i])).rows[0].n, 1, "one attempt");
    eq((await j.admin.query("select count(*)::int n from fin.v_intent where logical_key = 'lab_image:two:hd#1'")).rows[0].n, 1, "one logical key");
    const lab = await balance(j.admin, "INITIAL/LAB");
    eq(lab.held, 11, "LAB held"); eq(lab.committed, 11, "LAB committed");
    // Reconciliation ends the hold at the real 5 cents.
    await reconcile(await j.as("fin_reconciler"), { providerAccount: "mock-provider", source: "invoice", lines: [lineOf(provA.usageLog[0])] });
    const end = await balance(j.admin, "INITIAL/LAB");
    eq(end.held, 0, "no hold left"); eq(end.committed, 5, "settled at 5");
  } finally { await j.close(); }
});

test("disposal: an explicit amount and reason are required; above the worst case freezes; both amounts are recorded", async () => {
  const j = await freshJournal("fin_cl_dispose");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const g = new Gateway({ db: gw, provider: mockProvider([{ kind: "timeout" }, { kind: "timeout" }]), worker: "w", timeoutMs: 50 });
    const h1 = await g.run(await intent(gw, apr, { key: "lab_image:disp1:hd#1", dims: DIM10, fx: FX }));
    const h2 = await g.run(await intent(gw, apr, { key: "lab_image:disp2:hd#1", dims: DIM10, fx: FX }));
    eq(h1.status, "held", "held"); eq(h2.status, "held", "held");
    await rejects(j.admin.query("select fin.dispose($1, null, 'reviewed')", [h1.attempt]), /explicit amount/, "no amount = refused");
    await rejects(j.admin.query("select fin.dispose($1, 4, '  ')", [h1.attempt]), /explicit amount/, "no reason = refused");
    await j.admin.query("select fin.dispose($1, 4, 'provider dashboard shows 4 cents')", [h1.attempt]);
    eq((await money(j.admin, h1.attempt)).spent, 4, "disposed at 4");
    const p = (await j.su.query("select payload from fin.ledger where type = 'DISPOSE' and attempt = $1", [h1.attempt])).rows[0].payload;
    eq(p.held_cents, 11, "held amount recorded"); eq(p.disposed_cents, 4, "disposed amount recorded");
    eq((await balance(j.admin, "INITIAL/LAB")).frozen, false, "not frozen");
    await j.admin.query("select fin.dispose($1, 12, 'owner typed 12')", [h2.attempt]);
    eq((await balance(j.admin, "INITIAL/LAB")).frozen, true, "above the worst case freezes");
    eq((await balance(j.admin, "INITIAL/LAB")).committed, 16, "4 + 12");
  } finally { await j.close(); }
});

test("provider identity: a send to another provider account or model is refused before any call", async () => {
  const j = await freshJournal("fin_cl_identity");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const wrongAcc = { ...mockProvider(), providerAccount: "other-provider" };
    const wrongModel = mockProvider();
    Object.defineProperty(wrongModel, "model", { value: "mock-image-2" });
    const base = mockProvider();
    let calls = 0;
    for (const p of [wrongAcc, wrongModel]) {
      const send = p.send; p.send = async (r) => { calls++; return send(r); };
      const r = await new Gateway({ db: gw, provider: p, worker: "w" }).run(await intent(gw, apr, { key: `lab_image:ident-${calls}-${p.model}:hd#1`, dims: DIM10, fx: FX }));
      eq(r.status, "not_sent", "refused before sending");
    }
    eq(calls, 0, "zero provider calls");
    eq(base.calls, 0, "zero");
    eq((await j.su.query("select count(*)::int n from fin.event_log where kind = 'SEND_REFUSED'")).rows[0].n, 2, "both refusals logged");
    eq((await j.su.query("select count(*)::int n from fin.ledger where type = 'MARK_SENDING'")).rows[0].n, 0, "nothing marked as sent");
  } finally { await j.close(); }
});

test("a send between the export and the database loss: recovered as a liability, the logical job is never sent again", async () => {
  const j = await freshJournal("fin_cl_recovery");
  let rows, prov;
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    prov = mockProvider([{ kind: "ok", cost: "0.05" }, { kind: "ok", cost: "0.07" }, { kind: "ok", cost: "0.04" }]);
    const g = new Gateway({ db: gw, provider: prov, worker: "w" });
    await g.run(await intent(gw, apr, { key: "lab_image:rec-0:hd#1", dims: DIM10, fx: FX }));     // before the export
    await intent(gw, apr, { key: "lab_image:rec-1:hd#1", dims: DIM10, fx: FX });                    // intent in the export
    rows = await exportRows(j.admin);                                                                // the last export
    const i1 = (await gw.query("select (fin.intent_by_key('lab_image:rec-1:hd#1'))->>'id' id")).rows[0].id;
    eq((await g.run(i1)).status, "settled", "rec-1 sent after the export");
    eq((await g.run(await intent(gw, apr, { key: "lab_image:rec-2:hd#1", dims: DIM10, fx: FX }))).status, "settled", "rec-2 created and sent after the export");
    eq(prov.calls, 3, "three provider calls before the loss");
  } finally { await j.close(); }

  const k = await freshJournal("fin_cl_recovery", { genesis: false });   // the database is lost; rebuild from the export
  try {
    await k.admin.query("select fin.begin_import()");
    for (const r of rows) await k.admin.query("select fin.import_row($1)", [r]);
    await k.admin.query("select fin.finish_import($1, $2, 'owner: recover from export')", [rows.at(-1).seq, rows.at(-1).hash]);
    eq((await balance(k.admin, "INITIAL/LAB")).committed, 5, "only rec-0 is in the export");
    await rejects(k.admin.query("select fin.unfreeze(null, 'too early')"), /after a recovery/, "no unfreeze before the covering reconciliation");
    // Reconciliation of the provider's usage since the export books the two post-export sends as liabilities.
    const rc = await k.as("fin_reconciler");
    const r = await reconcile(rc, { providerAccount: "mock-provider", source: "usage since the export",
      lines: prov.usageLog.map(lineOf), coversUntil: new Date().toISOString() });
    eq(r.results.MATCHED, 1, "rec-0 matched"); eq(r.results.UNMATCHED, 2, "rec-1 and rec-2 booked as unmatched charges");
    const ids = (await k.su.query("select payload->>'identified' i, approval from fin.ledger where type = 'UNMATCHED_CHARGE' order by seq")).rows;
    eq(ids.map((x) => x.i + ":" + (x.approval ? "apr" : "none")).join(","), "true:apr,false:none", "rec-1 identified with its approval; rec-2 (job unknown) not");
    const lab = await balance(k.admin, "INITIAL/LAB");
    eq(lab.committed, 5 + 7 + 4, "every cent the provider billed is on LAB"); eq(lab.held, 0, "no hold"); eq(lab.reserved, 0, "no reservation");
    await k.admin.query("select fin.unfreeze('INITIAL/LAB', 'owner: reviewed the unmatched charges')");
    await k.admin.query("select fin.unfreeze(null, 'owner: reconciled after recovery')");
    // The job runner retries the same logical jobs: never sent again.
    const gw = await k.as("fin_gateway");
    const apr = (await k.admin.query("select id from fin.v_approval_limits limit 1")).rows[0].id;
    const g = new Gateway({ db: gw, provider: prov, worker: "w" });
    const i1 = (await gw.query("select (fin.intent_by_key('lab_image:rec-1:hd#1'))->>'id' id")).rows[0].id;
    eq((await g.run(i1)).status, "already_done", "rec-1 (intent from the export) is not sent again");
    eq((await g.run(await intent(gw, apr, { key: "lab_image:rec-2:hd#1", dims: DIM10, fx: FX }))).status, "already_done", "rec-2 (intent rebuilt by the runner) is not sent again");
    eq(prov.calls, 3, "still three provider calls");
    const keys = (await k.admin.query("select logical_key, status from fin.v_intent order by logical_key")).rows;
    eq(JSON.stringify(keys.map((x) => x.logical_key + "=" + x.status)),
      JSON.stringify(["lab_image:rec-0:hd#1=DONE", "lab_image:rec-1:hd#1=DONE", "lab_image:rec-2:hd#1=DONE"]), "logical keys");
    // rec-2's job was not in the export when its charge was booked: unidentified, so new work waits for the owner.
    const i3 = await intent(gw, apr, { key: "lab_image:rec-3:hd#1", dims: DIM10, fx: FX });
    const blocked = await g.run(i3);
    eq(blocked.status, "refused", "new work waits"); ok(/unattributed provider charge/.test(blocked.reason), blocked.reason);
    eq(prov.calls, 3, "no call while it waits");
    await k.admin.query("select fin.resolve_charge('mock-provider', $1, 'lab_image:rec-2:hd#1', $2, false, 'owner: that was rec-2')", [prov.usageLog[2].ref, apr]);
    eq((await g.run(i3)).status, "settled", "new work goes on after the owner's resolution");
    eq(prov.calls, 4, "one new call");
    eq((await balance(k.admin, "INITIAL/LAB")).committed, 20, "5 + 7 + 4 + 4");
    eq((await compareWithLive(k.admin, await exportRows(k.admin))).length, 0, "rebuild equals live");
  } finally { await k.close(); }
});

test("a lost connection between the reconciliation rollback and the freeze: the journal stays frozen until the owner acts", async () => {
  const j = await freshJournal("fin_cl_disconnect");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const prov = mockProvider([{ kind: "ok", cost: "0.05" }]);
    await new Gateway({ db: gw, provider: prov, worker: "w" }).run(await intent(gw, apr, { key: "lab_image:disc:hd#1", dims: DIM10, fx: FX }));
    const raw = await j.as("fin_reconciler");
    let freezeTried = 0;
    // The connection dies right after the rollback: the explicit freeze never reaches the database.
    const dying = { async query(sql, p) {
      if (/^select fin\.freeze/.test(sql)) freezeTried++;
      const r = await raw.query(sql, p);
      if (sql === "rollback") await raw.end();
      return r;
    } };
    await rejects(reconcile(dying, { providerAccount: "mock-provider", source: "broken run",
      lines: [lineOf(prov.usageLog[0]), { idemKey: null, grossCents: 3 }] }), /line reference/, "the run fails");
    eq(freezeTried, 1, "the freeze was attempted on the dead connection");
    eq((await j.su.query("select count(*)::int n from fin.ledger where type in ('SETTLE','ADJUST','UNMATCHED_CHARGE') and recon is not null")).rows[0].n, 0, "nothing of the run booked");
    eq((await balance(j.admin, "INITIAL/LAB")).frozen, true, "still frozen (the run is open)");
    const i2 = await intent(gw, apr, { key: "lab_image:disc2:hd#1", dims: DIM10, fx: FX });
    eq((await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [i2])).rows[0].r.reason, "frozen", "no spending");
    await rejects(j.admin.query("select fin.unfreeze(null, 'too early')"), /still open/, "unfreeze waits for the owner to abort the run");
    const recon = (await j.su.query("select recon from fin.ledger where type = 'RECON_OPEN'")).rows[0].recon;
    await j.admin.query("select fin.recon_abort($1, 'owner: the run died, nothing booked')", [recon]);
    eq((await balance(j.admin, "INITIAL/LAB")).frozen, true, "abort alone keeps it frozen");
    await j.admin.query("select fin.unfreeze(null, 'owner: reviewed')");
    eq((await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [i2])).rows[0].r.ok, true, "spending again after the owner");
    eq(prov.calls, 1, "provider calls");
  } finally { await j.close(); }
});

test("a genuinely delayed answer: held at the timeout, the real answer is still recorded later (LATE_ANSWER), one call", async () => {
  const j = await freshJournal("fin_cl_delayed");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const prov = mockProvider([{ kind: "delayed", cost: "0.05", ms: 400 }]);
    const g = new Gateway({ db: gw, provider: prov, worker: "w", timeoutMs: 100 });
    const t0 = Date.now();
    const r = await g.run(await intent(gw, apr, { key: "lab_image:late:hd#1", dims: DIM10, fx: FX }));
    eq(r.status, "held", "held at the timeout");
    ok(Date.now() - t0 < 400, "the gateway did not wait for the answer");
    eq((await money(j.admin, r.attempt)).held, 11, "held at worst case");
    await Promise.all(g.lateAnswers);
    ok(Date.now() - t0 >= 400, "the answer really came later");
    eq(JSON.stringify(await ledgerTypes(j, "attempt = $1", [r.attempt])), JSON.stringify(["RESERVE", "MARK_SENDING", "HOLD", "LATE_ANSWER"]), "late answer kept");
    eq((await money(j.admin, r.attempt)).held, 11, "no money moved by the late answer");
    await reconcile(await j.as("fin_reconciler"), { providerAccount: "mock-provider", source: "invoice", lines: [lineOf(prov.usageLog[0])] });
    eq((await money(j.admin, r.attempt)).spent, 5, "reconciliation settles the real 5");
    eq(prov.calls, 1, "one provider call");
  } finally { await j.close(); }
});

test("the gateway can't read the owner's free text; it reads only the approval limits", async () => {
  const j = await freshJournal("fin_cl_privacy");
  try {
    await approve(j.admin);
    const gw = await j.as("fin_gateway");
    await rejects(gw.query("select owner_words from fin.v_approval"), /permission denied/, "gateway reads no owner words");
    const cols = (await gw.query("select * from fin.v_approval_limits")).fields.map((f) => f.name);
    ok(!cols.includes("owner_words") && !cols.includes("source"), "limits view has no free text: " + cols.join(","));
    eq((await gw.query("select count(*)::int n from fin.v_approval_limits")).rows[0].n, 1, "limits readable");
    // Owner words are also kept out of every other view the gateway can read.
    const leaks = (await j.su.query(`select c.relname from pg_attribute a join pg_class c on c.oid = a.attrelid
      join pg_namespace n on n.oid = c.relnamespace
      where n.nspname = 'fin' and a.attname in ('owner_words','source') and not a.attisdropped
        and has_table_privilege('fin_gateway', c.oid, 'SELECT')`)).rows;
    eq(leaks.length, 0, "no gateway-readable view exposes owner words: " + JSON.stringify(leaks));
  } finally { await j.close(); }
});

test("rebuild compares spent, reserved and held separately: 5 cents moved from held to spent with the same total is caught", async () => {
  const j = await freshJournal("fin_cl_rebuild");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const g = new Gateway({ db: gw, provider: mockProvider([{ kind: "timeout" }]), worker: "w", timeoutMs: 50 });
    const h = await g.run(await intent(gw, apr, { key: "lab_image:split:hd#1", dims: DIM10, fx: FX }));
    const rows = await exportRows(j.admin);
    eq((await compareWithLive(j.admin, rows)).length, 0, "honest chain equals live");
    // Same committed total on LAB, different split: held 11 -> 6 and a loose 5-cent charge on LAB.
    const bad = rows.map((r) => ({ ...r }));
    const hold = bad.find((r) => r.type === "HOLD" && r.attempt === h.attempt);
    hold.amount = "6";
    bad.push({ ...hold, seq: String(bad.length + 1), type: "UNMATCHED_CHARGE", attempt: null, intent: null, approval: null, amount: "5", payload_text: "{}" });
    const d = await compareWithLive(j.admin, bad);
    ok(d.some((x) => x.startsWith(`attempt ${h.attempt} money`)), "per-attempt split caught: " + d.join("; "));
    ok(d.some((x) => /balance INITIAL\/LAB .*live 4000\/11\/0\/11\/0\/.*chain 4000\/11\/0\/6\/5/.test(x)), "per-account split caught: " + d.join("; "));
  } finally { await j.close(); }
});

// ---- Internal review round 1 of the closeout (two fresh reviewers, 8.4 / 8.3): each case fails on 2df27e2. ----

test("recovery: the charged attempt was #2 (#1 a free refusal, or never sent and swept): the job is still never sent again", async () => {
  for (const variant of ["free refusal", "lease swept"]) {
    const name = variant === "free refusal" ? "fin_cl_rec2a" : "fin_cl_rec2b";
    const j = await freshJournal(name);
    let rows, prov;
    try {
      const gw = await j.as("fin_gateway");
      const apr = await approve(j.admin);
      const key = "lab_image:rec2:hd#1";
      const i = await intent(gw, apr, { key, dims: DIM10, fx: FX });
      rows = await exportRows(j.admin);                                    // the intent is in the export
      prov = mockProvider(variant === "free refusal" ? [{ kind: "free_refusal" }, { kind: "ok", cost: "0.05" }] : [{ kind: "ok", cost: "0.05" }]);
      const g = new Gateway({ db: gw, provider: prov, worker: "w" });
      if (variant === "free refusal") {
        eq((await g.run(i)).status, "released", "attempt 1: documented free refusal");
      } else {
        await j.su.query("update fin.config set lease_seconds = 0");
        eq((await gw.query("select fin.reserve($1, 'crashed-worker#test-lease-secret') r", [i])).rows[0].r.ok, true, "attempt 1 reserved, never sent");
        await gw.query("select fin.sweep()");
        await j.su.query("update fin.config set lease_seconds = 120");
      }
      eq((await g.run(i)).status, "settled", "attempt 2 sent and charged after the export");
    } finally { await j.close(); }
    const callsBefore = prov.calls;
    const k = await freshJournal(name, { genesis: false });
    try {
      await k.admin.query("select fin.begin_import()");
      for (const r of rows) await k.admin.query("select fin.import_row($1)", [r]);
      await k.admin.query("select fin.finish_import($1, $2, 'owner: recover')", [rows.at(-1).seq, rows.at(-1).hash]);
      const r = await reconcile(await k.as("fin_reconciler"), { providerAccount: "mock-provider", source: "usage since export",
        lines: prov.usageLog.map(lineOf), coversUntil: new Date().toISOString() });
      eq(r.results.UNMATCHED, 1, variant + ": the post-export charge is booked");
      await k.admin.query("select fin.unfreeze('INITIAL/LAB', 'owner: reviewed')");
      await k.admin.query("select fin.unfreeze(null, 'owner: reconciled')");
      const gw = await k.as("fin_gateway");
      const i = (await gw.query("select (fin.intent_by_key('lab_image:rec2:hd#1'))->>'id' id")).rows[0].id;
      eq((await new Gateway({ db: gw, provider: prov, worker: "w" }).run(i)).status, "already_done", variant + ": not sent again");
      eq(prov.calls, callsBefore, variant + ": provider calls unchanged");
      eq((await k.admin.query("select status from fin.v_intent where id = $1", [i])).rows[0].status, "DONE", variant + ": intent DONE");
      eq((await balance(k.admin, "INITIAL/LAB")).committed, 5, variant + ": paid once");
    } finally { await k.close(); }
  }
});

test("an interrupted run belongs to its session: another reconciler session can neither continue nor close it", async () => {
  const j = await freshJournal("fin_cl_runsession");
  try {
    const rc1 = await j.as("fin_reconciler");
    const recon = (await rc1.query("select fin.recon_open('run that dies') id")).rows[0].id;
    await rc1.end();                                                        // the opening session is gone
    const rc2 = await j.as("fin_reconciler");
    await rejects(rc2.query("select fin.recon_line($1, 'mock-provider', null, null, 3, 0, 'x-1')", [recon]), /belongs to the session/, "no line from another session");
    await rejects(rc2.query("select fin.recon_close($1, 'x', '{}', 'matched')", [recon]), /belongs to the session/, "no close from another session");
    await rc2.query("select set_config('fin.recon_token', 'guess', false)");
    await rejects(rc2.query("select fin.recon_close($1, 'x', '{}', 'matched')", [recon]), /belongs to the session/, "a guessed token does not help");
    eq((await balance(j.admin, "INITIAL/LAB")).frozen, true, "still frozen");
    await j.admin.query("select fin.recon_abort($1, 'owner: the run died')", [recon]);
    await j.admin.query("select fin.unfreeze(null, 'owner: reviewed')");
    eq((await balance(j.admin, "INITIAL/LAB")).frozen, false, "only the owner ends it");
  } finally { await j.close(); }
});

test("the lease is a secret: a second gateway session that reads lease_owner can't release, cancel or send for the worker", async () => {
  const j = await freshJournal("fin_cl_lease");
  try {
    const gwA = await j.as("fin_gateway");
    const gwB = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const i = await intent(gwA, apr, { key: "lab_image:lease:hd#1", dims: DIM10, fx: FX });
    const r = (await gwA.query("select fin.reserve($1, 'secret-of-A#test-lease-secret') r", [i])).rows[0].r;
    const seen = (await gwB.query("select lease_owner from fin.v_attempt where id = $1", [r.attempt])).rows[0].lease_owner;
    ok(seen !== "secret-of-A", "the view never shows the secret");
    eq((await gwB.query("select fin.mark_sending($1, $2, 'mock-provider', 'mock-image-1') ok", [r.attempt, seen])).rows[0].ok, false, "B can't send with what it read");
    eq((await gwA.query("select fin.mark_sending($1, 'secret-of-A#test-lease-secret', 'mock-provider', 'mock-image-1') ok", [r.attempt])).rows[0].ok, true, "A sends");
    await rejects(gwB.query("select fin.release($1, $2, true, 'B says free')", [r.attempt, seen]), /only the worker that reserved/, "B can't release with what it read");
    eq((await gwB.query("select fin.cancel($1, $2, true) r", [i, seen])).rows[0].r[0][r.attempt], "HELD", "B's vouching with what it read holds it");
    const lab = await balance(j.admin, "INITIAL/LAB");
    eq(lab.held, 11, "held at worst case"); eq(lab.committed, 11, "committed 11");
  } finally { await j.close(); }
});

test("covers_until must be a real time that is not in the future", async () => {
  const j = await freshJournal("fin_cl_covers");
  try {
    const rc = await j.as("fin_reconciler");
    await rejects(reconcile(rc, { providerAccount: "mock-provider", source: "x", lines: [], coversUntil: "2999-01-01T00:00:00Z" }), /future/, "future refused");
    await rejects(reconcile(rc, { providerAccount: "mock-provider", source: "x", lines: [], coversUntil: "yesterday-ish" }), /not a valid time/, "garbage refused");
  } finally { await j.close(); }
});

test("an INITIAL reservation made just before the operational transition is not sent after it", async () => {
  const j = await freshJournal("fin_cl_transition2");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const i = await intent(gw, apr, { key: "lab_image:trans2:hd#1", dims: DIM10, fx: FX });
    const r = (await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [i])).rows[0].r;
    await j.admin.query("select fin.operational_start('test: go live')");
    eq((await gw.query("select fin.mark_sending($1, 'w#test-lease-secret', 'mock-provider', 'mock-image-1') ok", [r.attempt])).rows[0].ok, false, "not sent");
  } finally { await j.close(); }
});

test("rebuild compares both ways: an intent only the chain knows is a difference", async () => {
  const j = await freshJournal("fin_cl_rebuild2");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    await intent(gw, apr, { key: "lab_image:only-live:hd#1", dims: DIM10, fx: FX });
    const rows = await exportRows(j.admin);
    const extra = { ...rows.find((r) => r.type === "INTENT"), seq: String(rows.length + 1), intent: "fint_" + "0".repeat(32),
      payload_text: JSON.stringify({ logical_key: "lab_image:chain-only:hd#1" }) };
    const d = await compareWithLive(j.admin, [...rows, extra]);
    ok(d.includes("intent count"), "chain-only intent caught: " + d.join("; "));
  } finally { await j.close(); }
});

test("a provider that throws at once (not even a promise) is held, never left in flight", async () => {
  const j = await freshJournal("fin_cl_syncthrow");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const p = mockProvider();
    p.send = () => { throw new Error("boom"); };
    const r = await new Gateway({ db: gw, provider: p, worker: "w" }).run(await intent(gw, apr, { key: "lab_image:sync:hd#1", dims: DIM10, fx: FX }));
    eq(r.status, "held", "held");
    eq((await money(j.admin, r.attempt)).held, 11, "at worst case");
  } finally { await j.close(); }
});

// ---- Internal correction round 2 (verifiers 8.8 / 8.5): each case fails on bbe6a7a. ----

test("recovery: a lower max_attempts on the re-approval can't hide a charged attempt #2 (approvals allow at most 10)", async () => {
  const j = await freshJournal("fin_cl_rec3");
  let rows, prov;
  try {
    rows = await exportRows(j.admin);                                        // export before approval and intent exist
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin, { maxAttempts: 3 });
    const i = await intent(gw, apr, { key: "lab_image:rec3:hd#1", dims: DIM10, fx: FX });
    prov = mockProvider([{ kind: "free_refusal" }, { kind: "ok", cost: "0.05" }]);
    const g = new Gateway({ db: gw, provider: prov, worker: "w" });
    eq((await g.run(i)).status, "released", "#1 free refusal");
    eq((await g.run(i)).status, "settled", "#2 charged");
    await rejects(approve(j.admin, { maxAttempts: 11 }), /at most 10 attempts/, "attempt cap");
  } finally { await j.close(); }
  const k = await freshJournal("fin_cl_rec3", { genesis: false });
  try {
    await k.admin.query("select fin.begin_import()");
    for (const r of rows) await k.admin.query("select fin.import_row($1)", [r]);
    await k.admin.query("select fin.finish_import($1, $2, 'owner: recover')", [rows.at(-1).seq, rows.at(-1).hash]);
    await reconcile(await k.as("fin_reconciler"), { providerAccount: "mock-provider", source: "usage", lines: prov.usageLog.map(lineOf), coversUntil: new Date().toISOString() });
    await k.admin.query("select fin.unfreeze('INITIAL', 'owner: reviewed (no approval existed, booked on INITIAL)')");
    await k.admin.query("select fin.unfreeze(null, 'owner')");
    const gw = await k.as("fin_gateway");
    const apr = await approve(k.admin, { maxAttempts: 1 });                  // re-approved with a lower attempt limit
    const calls = prov.calls;
    const r = await new Gateway({ db: gw, provider: prov, worker: "w" }).run(await intent(gw, apr, { key: "lab_image:rec3:hd#1", dims: DIM10, fx: FX }));
    eq(r.status, "already_done", "not sent again");
    eq(prov.calls, calls, "provider calls unchanged");
    eq((await balance(k.admin, "INITIAL")).committed, 5, "paid once (booked on INITIAL: the approval was lost too)");
  } finally { await k.close(); }
});

test("covers_until needs an explicit offset and is stored as UTC (a session time zone can't move it)", async () => {
  const j = await freshJournal("fin_cl_covers2");
  try {
    const rc = await j.as("fin_reconciler");
    for (const bad of ["2026-12-10 08:00:00", "now", "today", "-infinity", "epoch"]) {
      await rejects(reconcile(rc, { providerAccount: "mock-provider", source: "x", lines: [], coversUntil: bad }), /not a valid time/, "refused: " + bad);
      const open = (await j.su.query("select recon from fin.ledger o where type = 'RECON_OPEN' and not exists (select 1 from fin.ledger c where c.type = 'RECON' and c.recon = o.recon)")).rows;
      for (const o of open) await j.admin.query("select fin.recon_abort($1, 'owner: test cleanup')", [o.recon]);
    }
    await rc.query("set timezone = 'Pacific/Kiritimati'");
    const t = new Date(Date.now() - 60000);
    const iso = t.toISOString().replace("Z", "+00:00");
    await reconcile(rc, { providerAccount: "mock-provider", source: "x", lines: [], coversUntil: iso });
    const stored = (await j.su.query("select payload->'totals'->>'covers_until' c from fin.ledger where type = 'RECON' and payload->>'result' = 'matched'")).rows[0].c;
    eq(stored, t.toISOString().replace(/\.(\d{3})Z$/, ".$1000Z"), "stored normalized in UTC");
  } finally { await j.close(); }
});

test("an answer recorded without the lease never settles from its own numbers (another session, or a callback): held", async () => {
  const j = await freshJournal("fin_cl_answerlease");
  try {
    const gwA = await j.as("fin_gateway");
    const gwB = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const i = await intent(gwA, apr, { key: "lab_image:ans:hd#1", dims: DIM10, fx: FX });
    const r = (await gwA.query("select fin.reserve($1, 'secret-of-A-0123456') r", [i])).rows[0].r;
    await gwA.query("select fin.mark_sending($1, 'secret-of-A-0123456', 'mock-provider', 'mock-image-1')", [r.attempt]);
    await gwB.query(`select fin.record_answer($1, 'mock-provider', 'req_b', '{"cost":"0","currency":"USD"}', null)`, [r.attempt]);
    eq((await gwB.query("select fin.settle_from_usage($1) s", [r.attempt])).rows[0].s, "HELD", "B's zero-cost answer can't settle it");
    const m = await money(j.admin, r.attempt);
    eq(m.held, 11, "held at worst case"); eq(m.spent, 0, "nothing settled");
    eq((await gwA.query("select fin.reserve($1, 'short') r", [await intent(gwA, apr, { key: "lab_image:ans2:hd#1", dims: DIM10, fx: FX })])).rows[0].r.ok, false, "a short lease secret is refused");
  } finally { await j.close(); }
});

// ---- ChatGPT closeout verification (8.6, three corrections): each case fails on f8d6e26. ----

async function recover(name, rows, expected = rows.at(-1)) {
  const k = await freshJournal(name, { genesis: false });
  await k.admin.query("select fin.begin_import()");
  for (const r of rows) await k.admin.query("select fin.import_row($1)", [r]);
  await k.admin.query("select fin.finish_import($1, $2, 'owner: recover')", [expected.seq, expected.hash]);
  return k;
}
const avail = async (db, acc) => { const b = await balance(db, acc); return { committed: b.committed, available: b.ceiling - b.committed }; };

test("a zero or partial invoice line never removes a usage-settled liability until the invoice is final", async () => {
  const j = await freshJournal("fin_cv_partial");
  try {
    const gw = await j.as("fin_gateway");
    const rc = await j.as("fin_reconciler");
    const apr = await approve(j.admin);
    const prov = mockProvider([{ kind: "ok", cost: "0.05" }]);
    const a = await new Gateway({ db: gw, provider: prov, worker: "w" }).run(await intent(gw, apr, { key: "lab_image:partial:hd#1", dims: DIM10, fx: FX }));
    const idem = prov.usageLog[0].idemKey;
    eq(JSON.stringify(await avail(j.admin, "INITIAL/LAB")), JSON.stringify({ committed: 5, available: 3995 }), "5 settled from usage");
    const zero = { idemKey: idem, grossCents: 0, ref: "inv-0" };
    await reconcile(rc, { providerAccount: "mock-provider", source: "zero line", lines: [zero] });
    eq((await money(j.admin, a.attempt)).spent, 5, "zero line: still 5");
    eq(JSON.stringify(await avail(j.admin, "INITIAL/LAB")), JSON.stringify({ committed: 5, available: 3995 }), "zero line: available unchanged");
    const replay = await reconcile(rc, { providerAccount: "mock-provider", source: "replay", lines: [zero] });
    eq(replay.results.ALREADY_BOOKED, 1, "replay booked once");
    eq((await money(j.admin, a.attempt)).spent, 5, "replay: still 5");
    eq(JSON.stringify(await avail(j.admin, "INITIAL/LAB")), JSON.stringify({ committed: 5, available: 3995 }), "replay: available unchanged");
    await reconcile(rc, { providerAccount: "mock-provider", source: "partial", lines: [{ idemKey: idem, grossCents: 3, ref: "inv-1" }] });
    eq((await money(j.admin, a.attempt)).spent, 5, "partial 3: still 5");
    eq(JSON.stringify(await avail(j.admin, "INITIAL/LAB")), JSON.stringify({ committed: 5, available: 3995 }), "partial: available unchanged");
    const fin = await reconcile(rc, { providerAccount: "mock-provider", source: "complete invoice", lines: [{ idemKey: idem, grossCents: 1, ref: "inv-2", final: true }] });
    eq(fin.results.ADJUSTED, 1, "final line adjusts");
    eq((await money(j.admin, a.attempt)).spent, 4, "complete invoice 0 + 3 + 1 = 4 replaces the usage amount");
    eq(JSON.stringify(await avail(j.admin, "INITIAL/LAB")), JSON.stringify({ committed: 4, available: 3996 }), "complete: available");
    eq((await balance(j.admin, "INITIAL/LAB")).frozen, false, "no freeze for a 1-cent difference");
    eq(prov.calls, 1, "one provider call");
  } finally { await j.close(); }
});

test("invoice first, free refusal second (through the gateway): charge kept, contradiction chained, frozen, one call", async () => {
  const j = await freshJournal("fin_cv_refusal");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const prov = mockProvider([{ kind: "free_refusal", ms: 400 }]);
    const g = new Gateway({ db: gw, provider: prov, worker: "w", timeoutMs: 5000 });
    const i = await intent(gw, apr, { key: "lab_image:inv-first:hd#1", dims: DIM10, fx: FX });
    const runP = g.run(i);
    let att;
    for (let k = 0; k < 50 && !att; k++) {
      await new Promise((r) => setTimeout(r, 20));
      att = (await j.admin.query("select id, idem_key from fin.v_attempt where intent = $1 and state = 'SENDING'", [i])).rows[0];
    }
    ok(att, "in flight");
    const inv = await reconcile(await j.as("fin_reconciler"), { providerAccount: "mock-provider", source: "invoice",
      lines: [{ idemKey: att.idem_key, grossCents: 4, ref: "inv-first-1", final: true }] });
    eq(inv.results.SETTLED, 1, "the invoice settles the in-flight attempt");
    const r = await runP;
    eq(r.status, "contradiction", "the refusal contradicts the booked charge");
    eq((await money(j.admin, att.id)).spent, 4, "booked charge preserved");
    eq((await balance(j.admin, "INITIAL/LAB")).frozen, true, "frozen for the owner");
    const c = (await j.su.query("select payload from fin.ledger where type = 'CONTRADICTION' and attempt = $1", [att.id])).rows;
    eq(c.length, 1, "contradiction chained once"); eq(c[0].payload.spent_cents, 4, "with the booked amount");
    eq(prov.calls, 1, "one provider call");
    eq((await compareWithLive(j.admin, await exportRows(j.admin))).length, 0, "rebuild equals live");
  } finally { await j.close(); }
});

test("refusal first, invoice second still works: released, then the bill freezes", async () => {
  const j = await freshJournal("fin_cv_refusal2");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const prov = mockProvider([{ kind: "free_refusal" }]);
    const r = await new Gateway({ db: gw, provider: prov, worker: "w" }).run(await intent(gw, apr, { key: "lab_image:ref-first:hd#1", dims: DIM10, fx: FX }));
    eq(r.status, "released", "released");
    const idem = (await j.admin.query("select idem_key from fin.v_attempt where id = $1", [r.attempt])).rows[0].idem_key;
    await reconcile(await j.as("fin_reconciler"), { providerAccount: "mock-provider", source: "invoice", lines: [{ idemKey: idem, grossCents: 4, ref: "rf-1" }] });
    eq((await money(j.admin, r.attempt)).spent, 4, "billed amount booked");
    eq((await balance(j.admin, "INITIAL/LAB")).frozen, true, "billed free refusal freezes");
    eq(prov.calls, 1, "one call");
  } finally { await j.close(); }
});

test("import is bound to the export's kept sequence and head: a valid but shorter export is refused", async () => {
  const j = await freshJournal("fin_cv_import");
  let rows;
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    await new Gateway({ db: gw, provider: mockProvider(), worker: "w" }).run(await intent(gw, apr, { key: "lab_image:imp:hd#1", dims: DIM10, fx: FX }));
    rows = await exportRows(j.admin);
  } finally { await j.close(); }
  const kept = rows.at(-1);                                  // printed by the export run, kept by the owner
  const short = rows.slice(0, rows.length - 3);              // an older, internally valid prefix
  const k = await freshJournal("fin_cv_import", { genesis: false });
  try {
    await k.admin.query("select fin.begin_import()");
    for (const r of short) await k.admin.query("select fin.import_row($1)", [r]);
    await rejects(k.admin.query("select fin.finish_import($1, $2, 'owner')", [kept.seq, kept.hash]), /not at the export you kept/, "shorter export refused");
    await rejects(k.admin.query("select fin.finish_import($1, $2, 'owner')", [short.at(-1).seq, "0".repeat(64)]), /not at the export you kept/, "wrong head refused");
    const gw = await k.as("fin_gateway");
    eq((await gw.query("select fin.frozen_of('INITIAL/LAB') f")).rows[0].f === true || (await k.su.query("select importing from fin.head")).rows[0].importing, true, "still importing: nothing unlocked");
  } finally { await k.close(); }
  const ok2 = await recover("fin_cv_import", rows, kept);
  try { eq((await balance(ok2.admin, "INITIAL/LAB")).frozen, true, "full export with the kept head: imported (frozen as usual)"); } finally { await ok2.close(); }
});

test("after recovery, post-export spending counts against its original approval (allowance used up after the export)", async () => {
  const j = await freshJournal("fin_cv_allow");
  let rows, prov, apr;
  try {
    const gw = await j.as("fin_gateway");
    apr = await approve(j.admin, { amount: 15, maxRequest: 15 });                      // room for one 11-cent worst case
    await intent(gw, apr, { key: "lab_image:allow-a:hd#1", dims: DIM10, fx: FX });
    rows = await exportRows(j.admin);
    prov = mockProvider([{ kind: "ok", cost: "0.07" }]);
    const ia = (await gw.query("select (fin.intent_by_key('lab_image:allow-a:hd#1'))->>'id' id")).rows[0].id;
    eq((await new Gateway({ db: gw, provider: prov, worker: "w" }).run(ia)).status, "settled", "allow-a sent after the export: 7 cents");
  } finally { await j.close(); }
  const k = await recover("fin_cv_allow", rows);
  try {
    const r = await reconcile(await k.as("fin_reconciler"), { providerAccount: "mock-provider", source: "usage", lines: prov.usageLog.map(lineOf), coversUntil: new Date().toISOString() });
    eq(r.results.UNMATCHED, 1, "booked");
    const u = (await k.su.query("select approval, intent, account, amount from fin.ledger where type = 'UNMATCHED_CHARGE'")).rows[0];
    eq(u.approval, apr, "attributed to the original approval"); eq(u.account, "INITIAL/LAB", "on its account"); eq(Number(u.amount), 7, "7 cents");
    await k.admin.query("select fin.unfreeze('INITIAL/LAB', 'owner')");
    await k.admin.query("select fin.unfreeze(null, 'owner')");
    const gw = await k.as("fin_gateway");
    const b = (await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [await intent(gw, apr, { key: "lab_image:allow-b:hd#1", dims: DIM10, fx: FX })])).rows[0].r;
    eq(b.ok, false, "7 used + 11 worst case > 15: refused");
    ok(/approval amount/.test(b.reason), "by the approval amount: " + b.reason);
    eq(prov.calls, 1, "no new call");
  } finally { await k.close(); }
});

test("a provider line without idempotency key after recovery blocks retries until the owner resolves it", async () => {
  const j = await freshJournal("fin_cv_nokey");
  let rows, prov;
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    await intent(gw, apr, { key: "lab_image:nokey:hd#1", dims: DIM10, fx: FX });
    await intent(gw, apr, { key: "lab_image:other:hd#1", dims: DIM10, fx: FX });
    rows = await exportRows(j.admin);
    prov = mockProvider([{ kind: "ok", cost: "0.05" }]);
    const i = (await gw.query("select (fin.intent_by_key('lab_image:nokey:hd#1'))->>'id' id")).rows[0].id;
    await new Gateway({ db: gw, provider: prov, worker: "w" }).run(i);
  } finally { await j.close(); }
  const k = await recover("fin_cv_nokey", rows);
  try {
    const line = { requestId: prov.usageLog[0].requestId, grossCents: 5, ref: "nokey-1" };      // no idempotency key
    const r = await reconcile(await k.as("fin_reconciler"), { providerAccount: "mock-provider", source: "usage", lines: [line], coversUntil: new Date().toISOString() });
    eq(r.results.UNMATCHED, 1, "booked (spending kept)");
    eq((await balance(k.admin, "INITIAL/LAB")).committed, 5, "5 cents kept");
    await k.admin.query("select fin.unfreeze('INITIAL/LAB', 'owner')");
    await k.admin.query("select fin.unfreeze(null, 'owner')");
    const gw = await k.as("fin_gateway");
    const g = new Gateway({ db: gw, provider: prov, worker: "w" });
    const idOf = async (key) => (await gw.query("select (fin.intent_by_key($1))->>'id' id", [key])).rows[0].id;
    const blocked = await g.run(await idOf("lab_image:nokey:hd#1"));
    eq(blocked.status, "refused", "retry blocked"); ok(/unattributed provider charge/.test(blocked.reason), blocked.reason);
    eq((await g.run(await idOf("lab_image:other:hd#1"))).status, "refused", "every send to that provider waits for the owner");
    eq(prov.calls, 1, "no new call");
    await k.admin.query("select fin.resolve_charge('mock-provider', 'nokey-1', 'lab_image:nokey:hd#1', null, false, 'owner: that was the nokey image')");
    eq((await g.run(await idOf("lab_image:nokey:hd#1"))).status, "refused", "the resolved job is DONE, never sent again");
    eq((await k.admin.query("select status from fin.v_intent where logical_key = 'lab_image:nokey:hd#1'")).rows[0].status, "DONE", "DONE");
    eq((await g.run(await idOf("lab_image:other:hd#1"))).status, "settled", "other work goes on");
    eq(prov.calls, 2, "one new call, for the other job only");
    eq((await balance(k.admin, "INITIAL/LAB")).committed, 9, "5 kept + 4 new");
    eq((await compareWithLive(k.admin, await exportRows(k.admin))).length, 0, "rebuild equals live");
  } finally { await k.close(); }
});

test("in flight: a zero or partial non-final line never ends a held or answered attempt; the final line settles the total", async () => {
  const j = await freshJournal("fin_cv_partial_flight");
  try {
    const gw = await j.as("fin_gateway");
    const rc = await j.as("fin_reconciler");
    const apr = await approve(j.admin);
    // (a) timed out -> HELD at the 11-cent worst case
    const prov = mockProvider([{ kind: "timeout", cost: "0.05" }]);
    const h = await new Gateway({ db: gw, provider: prov, worker: "w" }).run(await intent(gw, apr, { key: "lab_image:pf-held:hd#1", dims: DIM10, fx: FX }));
    eq(h.status, "held", "held");
    const idem = prov.usageLog[0].idemKey;
    const st = async (id) => JSON.stringify({ state: await attemptState(j.admin, id), ...(await avail(j.admin, "INITIAL/LAB")) });
    eq(await st(h.attempt), JSON.stringify({ state: "HELD", committed: 11, available: 3989 }), "held 11");
    const zero = { idemKey: idem, grossCents: 0, ref: "pf-0" };
    eq((await reconcile(rc, { providerAccount: "mock-provider", source: "zero", lines: [zero] })).results.PENDING, 1, "zero line pending");
    eq(await st(h.attempt), JSON.stringify({ state: "HELD", committed: 11, available: 3989 }), "zero: still held 11");
    eq((await reconcile(rc, { providerAccount: "mock-provider", source: "replay", lines: [zero] })).results.ALREADY_BOOKED, 1, "replay once");
    eq(await st(h.attempt), JSON.stringify({ state: "HELD", committed: 11, available: 3989 }), "replay: still held 11");
    await reconcile(rc, { providerAccount: "mock-provider", source: "partial", lines: [{ idemKey: idem, grossCents: 3, ref: "pf-1" }] });
    eq(await st(h.attempt), JSON.stringify({ state: "HELD", committed: 11, available: 3989 }), "partial 3: still held 11");
    eq((await reconcile(rc, { providerAccount: "mock-provider", source: "complete", lines: [{ idemKey: idem, grossCents: 2, ref: "pf-2", final: true }] })).results.SETTLED, 1, "final settles");
    eq(await st(h.attempt), JSON.stringify({ state: "SETTLED", committed: 5, available: 3995 }), "complete 0 + 3 + 2 = 5");
    // (b) answered (usage 5) but not settled yet (crash after the answer): a zero line keeps the usage settlement
    const prov2 = mockProvider([{ kind: "ok", cost: "0.05" }]);
    await rejects(new Gateway({ db: gw, provider: prov2, worker: "w", crashAfter: "answer" }).run(await intent(gw, apr, { key: "lab_image:pf-recv:hd#1", dims: DIM10, fx: FX })), /killed/, "crash after answer");
    const b = (await j.admin.query("select id, idem_key from fin.v_attempt where idem_key = $1", [prov2.usageLog[0].idemKey])).rows[0];
    await reconcile(rc, { providerAccount: "mock-provider", source: "zero", lines: [{ idemKey: b.idem_key, grossCents: 0, ref: "pr-0" }] });
    eq(await st(b.id), JSON.stringify({ state: "RECEIVED", committed: 16, available: 3984 }), "zero: still RECEIVED, 11 reserved");
    eq((await gw.query("select fin.settle_from_usage($1) s", [b.id])).rows[0].s, "SETTLED", "settles from its usage");
    eq(await st(b.id), JSON.stringify({ state: "SETTLED", committed: 10, available: 3990 }), "usage 5 kept");
    await reconcile(rc, { providerAccount: "mock-provider", source: "complete", lines: [{ idemKey: b.idem_key, grossCents: 5, ref: "pr-1", final: true }] });
    eq(await st(b.id), JSON.stringify({ state: "SETTLED", committed: 10, available: 3990 }), "complete 0 + 5 = 5");
    eq(prov.calls + prov2.calls, 2, "one provider call each");
    eq((await compareWithLive(j.admin, await exportRows(j.admin))).length, 0, "rebuild equals live");
  } finally { await j.close(); }
});

test("a free refusal after a pending (non-final) charge line is a contradiction too: held, frozen, one call", async () => {
  const j = await freshJournal("fin_cv_refusal_pending");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const prov = mockProvider([{ kind: "free_refusal", ms: 400 }]);
    const i = await intent(gw, apr, { key: "lab_image:inv-pend:hd#1", dims: DIM10, fx: FX });
    const runP = new Gateway({ db: gw, provider: prov, worker: "w", timeoutMs: 5000 }).run(i);
    let att;
    for (let k = 0; k < 50 && !att; k++) {
      await new Promise((r) => setTimeout(r, 20));
      att = (await j.admin.query("select id, idem_key from fin.v_attempt where intent = $1 and state = 'SENDING'", [i])).rows[0];
    }
    ok(att, "in flight");
    eq((await reconcile(await j.as("fin_reconciler"), { providerAccount: "mock-provider", source: "partial",
      lines: [{ idemKey: att.idem_key, grossCents: 4, ref: "ip-1" }] })).results.PENDING, 1, "pending");
    eq((await runP).status, "contradiction", "refusal contradicts the pending charge");
    eq(await attemptState(j.admin, att.id), "HELD", "held at the worst case, not released");
    eq(JSON.stringify(await avail(j.admin, "INITIAL/LAB")), JSON.stringify({ committed: 11, available: 3989 }), "11 held");
    eq((await balance(j.admin, "INITIAL/LAB")).frozen, true, "frozen");
    eq((await j.su.query("select count(*)::int n from fin.ledger where type = 'CONTRADICTION' and attempt = $1", [att.id])).rows[0].n, 1, "chained once");
    eq(prov.calls, 1, "one provider call");
  } finally { await j.close(); }
});

test("an unidentified post-export charge is attributed only by the owner, to an approval, and then counts against it", async () => {
  const j = await freshJournal("fin_cv_resolve");
  let rows, prov, apr, other;
  try {
    const gw = await j.as("fin_gateway");
    apr = await approve(j.admin, { amount: 15, maxRequest: 15 });
    other = await approve(j.admin, { provider: "other-provider" });
    rows = await exportRows(j.admin);
    prov = mockProvider([{ kind: "ok", cost: "0.07" }]);
    // created AND sent after the export: the recovered journal has never heard of this job
    eq((await new Gateway({ db: gw, provider: prov, worker: "w" }).run(await intent(gw, apr, { key: "lab_image:ghost:hd#1", dims: DIM10, fx: FX }))).status, "settled", "sent after export");
  } finally { await j.close(); }
  const k = await recover("fin_cv_resolve", rows);
  try {
    const r = await reconcile(await k.as("fin_reconciler"), { providerAccount: "mock-provider", source: "usage", lines: prov.usageLog.map(lineOf), coversUntil: new Date().toISOString() });
    eq(r.results.UNMATCHED, 1, "booked");
    const u = (await k.su.query("select approval, payload->>'identified' i from fin.ledger where type = 'UNMATCHED_CHARGE'")).rows[0];
    eq(u.approval, null, "no approval known"); eq(u.i, "false", "not identified");
    await k.admin.query("select fin.unfreeze('INITIAL/LAB', 'owner')");
    await k.admin.query("select fin.unfreeze(null, 'owner')");
    const gw = await k.as("fin_gateway");
    const g = new Gateway({ db: gw, provider: prov, worker: "w" });
    const x = await intent(gw, apr, { key: "lab_image:next:hd#1", dims: DIM10, fx: FX });
    eq((await g.run(x)).status, "refused", "blocked until resolved");
    const ref = prov.usageLog[0].ref;
    await rejects(k.admin.query("select fin.resolve_charge('mock-provider', $1, 'lab_image:wrong:hd#1', $2, false, 'owner')", [ref, apr]), /does not match the charge's idempotency key/, "wrong job refused");
    await rejects(k.admin.query("select fin.resolve_charge('mock-provider', $1, null, $2, false, 'owner')", [ref, apr]), /name the job this charge was, or state explicitly/, "neither a job nor 'unrelated': refused");
    await rejects(k.admin.query("select fin.resolve_charge('mock-provider', $1, 'lab_image:ghost:hd#1', $2, true, 'owner')", [ref, apr]), /either a named job or unrelated/, "both: refused");
    await rejects(k.admin.query("select fin.resolve_charge('mock-provider', $1, 'lab_image:ghost:hd#1', null, false, 'owner')", [ref]), /name the approval/, "an approval is required");
    await rejects(k.admin.query("select fin.resolve_charge('mock-provider', $1, 'lab_image:ghost:hd#1', 'fapr_00000000000000000000000000000000', false, 'owner')", [ref]), /unknown approval/, "unknown approval refused");
    await rejects(k.admin.query("select fin.resolve_charge('mock-provider', $1, 'lab_image:ghost:hd#1', $2, false, 'owner')", [ref, other]), /another provider account/, "another provider's approval refused");
    const dead = await approve(k.admin, { amount: 100, maxRequest: 15 }); await k.admin.query("select fin.revoke($1, 'owner: test')", [dead]);
    await rejects(k.admin.query("select fin.resolve_charge('mock-provider', $1, 'lab_image:ghost:hd#1', $2, false, 'owner')", [ref, dead]), /revoked/, "a revoked approval refused");
    await k.admin.query("select fin.resolve_charge('mock-provider', $1, 'lab_image:ghost:hd#1', $2, false, 'owner: that was ghost')", [ref, apr]);
    await rejects(k.admin.query("select fin.resolve_charge('mock-provider', $1, 'lab_image:ghost:hd#1', $2, false, 'owner')", [ref, apr]), /already resolved/, "once");
    const b = await g.run(x);
    eq(b.status, "deferred", "7 resolved + 11 worst case > 15: deferred by the approval"); ok(/approval amount/.test(b.reason ?? ""), String(b.reason));
    eq((await g.run(await intent(gw, apr, { key: "lab_image:ghost:hd#1", dims: DIM10, fx: FX }))).status, "already_done", "the resolved job never again");
    eq(prov.calls, 1, "no new call");
    eq((await compareWithLive(k.admin, await exportRows(k.admin))).length, 0, "rebuild equals live");
  } finally { await k.close(); }
});

test("a pending (non-final) line counts at once: above the worst case it freezes; usage settlement and disposal never go below it", async () => {
  const j = await freshJournal("fin_cv_pending_count");
  try {
    const gw = await j.as("fin_gateway");
    const rc = await j.as("fin_reconciler");
    const apr = await approve(j.admin);
    const st = async (id) => JSON.stringify({ state: await attemptState(j.admin, id), ...(await money(j.admin, id)), ...(await avail(j.admin, "INITIAL/LAB")) });
    // (a) held at 11, a pending 900 line: counted at once and frozen
    const p1 = mockProvider([{ kind: "timeout", cost: "0.05" }]);
    const h = await new Gateway({ db: gw, provider: p1, worker: "w" }).run(await intent(gw, apr, { key: "lab_image:pc-over:hd#1", dims: DIM10, fx: FX }));
    eq((await reconcile(rc, { providerAccount: "mock-provider", source: "partial", lines: [{ idemKey: p1.usageLog[0].idemKey, grossCents: 900, ref: "pc-1" }] })).results.PENDING, 1, "pending");
    eq(await st(h.attempt), JSON.stringify({ state: "HELD", reserved: 0, held: 900, spent: 0, committed: 900, available: 3100 }), "900 counted while pending");
    eq((await balance(j.admin, "INITIAL/LAB")).frozen, true, "pending overcharge freezes");
    await j.admin.query("select fin.unfreeze(null, 'owner: seen')");
    // (b) answered (usage 5), a pending 8 line, then the usage settlement: 8, never 5
    const p2 = mockProvider([{ kind: "ok", cost: "0.05" }]);
    await rejects(new Gateway({ db: gw, provider: p2, worker: "w", crashAfter: "answer" }).run(await intent(gw, apr, { key: "lab_image:pc-recv:hd#1", dims: DIM10, fx: FX })), /killed/, "crash after answer");
    const b = (await j.admin.query("select id from fin.v_attempt where idem_key = $1", [p2.usageLog[0].idemKey])).rows[0].id;
    await reconcile(rc, { providerAccount: "mock-provider", source: "partial", lines: [{ idemKey: p2.usageLog[0].idemKey, grossCents: 8, ref: "pc-2" }] });
    eq(await st(b), JSON.stringify({ state: "RECEIVED", reserved: 11, held: 0, spent: 0, committed: 911, available: 3089 }), "pending 8 inside the 11 reserved");
    eq((await gw.query("select fin.settle_from_usage($1) s", [b])).rows[0].s, "SETTLED", "settles");
    eq(await st(b), JSON.stringify({ state: "SETTLED", reserved: 0, held: 0, spent: 8, committed: 908, available: 3092 }), "the larger of usage 5 and lines 8");
    // (c) held, a pending 6 line, the owner disposes 0: 6 stays
    const p3 = mockProvider([{ kind: "timeout", cost: "0.06" }]);
    const d = await new Gateway({ db: gw, provider: p3, worker: "w" }).run(await intent(gw, apr, { key: "lab_image:pc-disp:hd#1", dims: DIM10, fx: FX }));
    await reconcile(rc, { providerAccount: "mock-provider", source: "partial", lines: [{ idemKey: p3.usageLog[0].idemKey, grossCents: 6, ref: "pc-3" }] });
    await j.admin.query("select fin.dispose($1, 0, 'owner: thought it was free')", [d.attempt]);
    eq(await st(d.attempt), JSON.stringify({ state: "DISPOSED", reserved: 0, held: 0, spent: 6, committed: 914, available: 3086 }), "disposal never below the pending 6");
    eq(p1.calls + p2.calls + p3.calls, 3, "one provider call each");
    eq((await compareWithLive(j.admin, await exportRows(j.admin))).length, 0, "rebuild equals live");
  } finally { await j.close(); }
});

test("a free refusal arriving after the gateway's timeout goes through the same locked contradiction: 4 kept, one contradiction, frozen, one call", async () => {
  const j = await freshJournal("fin_cv3_late_refusal");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const prov = mockProvider([{ kind: "free_refusal", ms: 1500 }]);
    const g = new Gateway({ db: gw, provider: prov, worker: "w", timeoutMs: 100 });
    const i = await intent(gw, apr, { key: "lab_image:late-ref:hd#1", dims: DIM10, fx: FX });
    const r = await g.run(i);
    eq(r.status, "held", "timeout -> held");
    const idem = (await j.admin.query("select idem_key from fin.v_attempt where id = $1", [r.attempt])).rows[0].idem_key;
    eq((await reconcile(await j.as("fin_reconciler"), { providerAccount: "mock-provider", source: "invoice",
      lines: [{ idemKey: idem, grossCents: 4, ref: "late-ref-1", final: true }] })).results.SETTLED, 1, "the invoice settles 4");
    await Promise.all(g.lateAnswers);
    eq(g.lateErrors.length, 0, "the late refusal was handled: " + JSON.stringify(g.lateErrors));
    eq(await attemptState(j.admin, r.attempt), "SETTLED", "still SETTLED");
    eq((await money(j.admin, r.attempt)).spent, 4, "4 still booked");
    eq((await j.su.query("select count(*)::int n from fin.ledger where type = 'CONTRADICTION' and attempt = $1", [r.attempt])).rows[0].n, 1, "one contradiction");
    eq((await balance(j.admin, "INITIAL/LAB")).frozen, true, "journal frozen");
    eq(prov.calls, 1, "exactly one provider call");
    eq((await compareWithLive(j.admin, await exportRows(j.admin))).length, 0, "rebuild equals live");
  } finally { await j.close(); }
});

test("a reservation made before an unidentified charge arrives sends nothing after an ordinary unfreeze, until the owner attributes it", async () => {
  const j = await freshJournal("fin_cv3_markblock");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const i = await intent(gw, apr, { key: "lab_image:early-res:hd#1", dims: DIM10, fx: FX });
    const res = (await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [i])).rows[0].r;
    eq(res.ok, true, "reserved before the charge");
    eq((await reconcile(await j.as("fin_reconciler"), { providerAccount: "mock-provider", source: "console",
      lines: [{ requestId: "console-req-1", grossCents: 6, ref: "mb-1" }] })).results.UNMATCHED, 1, "unidentified charge booked");
    await j.admin.query("select fin.unfreeze('INITIAL/LAB', 'owner: ordinary unfreeze')").catch(() => {});
    await j.admin.query("select fin.unfreeze(null, 'owner: ordinary unfreeze')");
    eq((await balance(j.admin, "INITIAL/LAB")).frozen, false, "unfrozen");
    eq((await gw.query("select fin.mark_sending($1, 'w#test-lease-secret', 'mock-provider', 'mock-image-1') ok", [res.attempt])).rows[0].ok, false, "the early reservation is not sent");
    const prov = mockProvider();
    eq((await new Gateway({ db: gw, provider: prov, worker: "w2" }).run(await intent(gw, apr, { key: "lab_image:other2:hd#1", dims: DIM10, fx: FX }))).status, "refused", "new work refused too");
    eq(prov.calls, 0, "zero sends before attribution");
    await j.admin.query("select fin.resolve_charge('mock-provider', 'mb-1', null, $1, true, 'owner: my own console test, not an app job')", [apr]);
    eq((await gw.query("select fin.mark_sending($1, 'w#test-lease-secret', 'mock-provider', 'mock-image-1') ok", [res.attempt])).rows[0].ok, true, "sent only after attribution");
    eq((await compareWithLive(j.admin, await exportRows(j.admin))).length, 0, "rebuild equals live");
  } finally { await j.close(); }
});

test("an unkeyed recovered charge on a provider shared by LAB and CREATION: blocked until the owner says what it was, then counted once on the chosen approval's account", async () => {
  const j = await freshJournal("fin_cv3_shared");
  let rows, prov, lab, cre;
  try {
    const gw = await j.as("fin_gateway");
    lab = await approve(j.admin, { account: "INITIAL/LAB", amount: 15, maxRequest: 15 });
    cre = await approve(j.admin, { account: "INITIAL/CREATION", amount: 500 });
    await intent(gw, lab, { key: "lab_image:shared-a:hd#1", dims: DIM10, fx: FX });
    rows = await exportRows(j.admin);
    prov = mockProvider([{ kind: "ok", cost: "0.07" }]);
    const ia = (await gw.query("select (fin.intent_by_key('lab_image:shared-a:hd#1'))->>'id' id")).rows[0].id;
    eq((await new Gateway({ db: gw, provider: prov, worker: "w" }).run(ia)).status, "settled", "sent after the export");
  } finally { await j.close(); }
  const k = await recover("fin_cv3_shared", rows);
  try {
    const bal = async () => {
      const o = {};
      for (const a of ["INITIAL", "INITIAL/LAB", "INITIAL/CREATION"]) o[a] = (await balance(k.admin, a)).committed;
      return JSON.stringify(o);
    };
    const lines = [{ requestId: prov.usageLog[0].requestId, grossCents: 7, ref: "shared-1" },      // no idempotency key
                   { requestId: "console-req-9", grossCents: 5, ref: "shared-2" }];                  // the owner's own console try
    eq((await reconcile(await k.as("fin_reconciler"), { providerAccount: "mock-provider", source: "usage", lines, coversUntil: new Date().toISOString() })).results.UNMATCHED, 2, "booked");
    eq(await bal(), JSON.stringify({ "INITIAL": 12, "INITIAL/LAB": 0, "INITIAL/CREATION": 0 }), "booked on the parent: two accounts use this provider");
    await k.admin.query("select fin.unfreeze('INITIAL', 'owner: ordinary unfreeze')");
    await k.admin.query("select fin.unfreeze(null, 'owner: ordinary unfreeze')");
    const gw = await k.as("fin_gateway");
    const g = new Gateway({ db: gw, provider: prov, worker: "w" });
    const idOf = async (key) => (await gw.query("select (fin.intent_by_key($1))->>'id' id", [key])).rows[0].id;
    const retry = await g.run(await idOf("lab_image:shared-a:hd#1"));
    eq(retry.status, "refused", "the job's retry is protected"); ok(/unattributed provider charge/.test(retry.reason), retry.reason);
    eq(prov.calls, 1, "no retry");
    await rejects(k.admin.query("select fin.resolve_charge('mock-provider', 'shared-1', null, $1, false, 'owner')", [lab]), /state explicitly/, "a null job needs an explicit 'unrelated'");
    // The owner identifies it as the LAB job: counted once, moved to LAB, and the job never runs again.
    await k.admin.query("select fin.resolve_charge('mock-provider', 'shared-1', 'lab_image:shared-a:hd#1', $1, false, 'owner: that was shared-a')", [lab]);
    eq(await bal(), JSON.stringify({ "INITIAL": 12, "INITIAL/LAB": 7, "INITIAL/CREATION": 0 }), "shared-1 moved to LAB, parent counts it once");
    eq((await g.run(await idOf("lab_image:shared-a:hd#1"))).status, "refused", "still blocked: shared-2 is not resolved yet");
    eq(prov.calls, 1, "no send while shared-2 waits");
    // A null-job resolution: the owner states it was unrelated to any app job and counts it against CREATION.
    await k.admin.query("select fin.resolve_charge('mock-provider', 'shared-2', null, $1, true, 'owner: my own console try, not an app job')", [cre]);
    eq(await bal(), JSON.stringify({ "INITIAL": 12, "INITIAL/LAB": 7, "INITIAL/CREATION": 5 }), "shared-2 moved to CREATION, parent still 12");
    const r2 = (await k.su.query("select account, approval, amount, win, payload->>'from_account' f from fin.ledger where type = 'RESOLVE' order by seq")).rows;
    eq(JSON.stringify(r2.map((x) => [x.account, x.approval === lab ? "lab" : x.approval === cre ? "cre" : "?", Number(x.amount), x.win, x.f])),
      JSON.stringify([["INITIAL/LAB", "lab", 7, "INITIAL", "INITIAL"], ["INITIAL/CREATION", "cre", 5, "INITIAL", "INITIAL"]]), "each resolution once, on its approval, account and window");
    const again = await g.run(await idOf("lab_image:shared-a:hd#1"));
    eq(again.status, "refused", "the identified job is never sent again"); ok(/DONE/.test(again.reason), again.reason);
    const nb = await g.run(await intent(gw, lab, { key: "lab_image:shared-b:hd#1", dims: DIM10, fx: FX }));
    eq(nb.status, "deferred", "LAB approval 15: 7 resolved + 11 worst case is over it: " + nb.reason); ok(/approval amount/.test(nb.reason ?? ""), String(nb.reason));
    const c = await g.run(await intent(gw, cre, { key: "lab_image:shared-c:hd#1", dims: DIM10, fx: FX }));
    eq(c.status, "settled", "CREATION work goes on");
    eq(prov.calls, 2, "exactly one new provider call");
    eq((await money(k.admin, c.attempt)).spent, 4, "the new CREATION request costs 4");
    eq(await bal(), JSON.stringify({ "INITIAL": 16, "INITIAL/LAB": 7, "INITIAL/CREATION": 9 }), "child and parent balances");
    eq((await compareWithLive(k.admin, await exportRows(k.admin))).length, 0, "rebuild equals live");
  } finally { await k.close(); }
});

test("a reservation of the very job the owner identifies as an unattributed charge is never sent", async () => {
  const j = await freshJournal("fin_cv3_named_res");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    const ix = await intent(gw, apr, { key: "lab_image:named-x:hd#1", dims: DIM10, fx: FX });
    const res = (await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [ix])).rows[0].r;
    eq(res.ok, true, "reserved first");
    await reconcile(await j.as("fin_reconciler"), { providerAccount: "mock-provider", source: "console", lines: [{ requestId: "c-x", grossCents: 6, ref: "nx-1" }] });
    await j.admin.query("select fin.unfreeze('INITIAL/LAB', 'owner')").catch(() => {});
    await j.admin.query("select fin.unfreeze(null, 'owner')");
    await j.admin.query("select fin.resolve_charge('mock-provider', 'nx-1', 'lab_image:named-x:hd#1', $1, false, 'owner: that was named-x')", [apr]);
    eq((await gw.query("select fin.mark_sending($1, 'w#test-lease-secret', 'mock-provider', 'mock-image-1') ok", [res.attempt])).rows[0].ok, false, "the earlier reservation of the resolved job never sends");
    const other = (await gw.query("select fin.reserve($1, 'w2#test-lease-secret') r", [await intent(gw, apr, { key: "lab_image:named-y:hd#1", dims: DIM10, fx: FX })])).rows[0].r;
    eq((await gw.query("select fin.mark_sending($1, 'w2#test-lease-secret', 'mock-provider', 'mock-image-1') ok", [other.attempt])).rows[0].ok, true, "other jobs send again");
    // "unrelated" is refused for a line carrying an app idempotency key
    await reconcile(await j.as("fin_reconciler"), { providerAccount: "mock-provider", source: "usage", lines: [{ idemKey: "idem_" + "ab".repeat(16), grossCents: 3, ref: "nx-2" }] });
    await rejects(j.admin.query("select fin.resolve_charge('mock-provider', 'nx-2', null, $1, true, 'owner')", [apr]), /app idempotency key/, "an app key is never 'unrelated'");
    eq((await compareWithLive(j.admin, await exportRows(j.admin))).length, 0, "rebuild equals live");
  } finally { await j.close(); }
});

async function attribution(name, amount) {
  const j = await freshJournal(name);
  const gw = await j.as("fin_gateway");
  const apr = await approve(j.admin, { amount, maxRequest: 15 });
  const ib = await intent(gw, apr, { key: "lab_image:job-b:hd#1", dims: DIM10, fx: FX });
  const res = (await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [ib])).rows[0].r;
  eq(res.ok, true, "B reserved first (11)");
  eq((await reconcile(await j.as("fin_reconciler"), { providerAccount: "mock-provider", source: "recovered",
    lines: [{ requestId: "rec-a", grossCents: 7, ref: "att-a" }] })).results.UNMATCHED, 1, "7 recovered, unidentified");
  await j.admin.query("select fin.unfreeze('INITIAL/LAB', 'owner')").catch(() => {});
  await j.admin.query("select fin.unfreeze(null, 'owner')");
  await j.admin.query("select fin.resolve_charge('mock-provider', 'att-a', 'lab_image:job-a:hd#1', $1, false, 'owner: that was job A')", [apr]);
  return { j, gw, apr, res, ib };
}

test("an attribution after a reservation is enforced again before sending: approval 15, B reserved 11, 7 attributed to A -> B never sent, 7 kept", async () => {
  const { j, gw, apr, res, ib } = await attribution("fin_cv4_att_over", 15);
  try {
    const prov = mockProvider();
    eq((await gw.query("select fin.mark_sending($1, 'w#test-lease-secret', 'mock-provider', 'mock-image-1') ok", [res.attempt])).rows[0].ok, false, "B is not sent: 7 + 11 > 15");
    eq(await attemptState(j.admin, res.attempt), "RELEASED", "B's reservation released at once (nothing was sent)");
    eq((await j.admin.query("select status from fin.v_intent where id = $1", [ib])).rows[0].status, "DEFERRED_BUDGET", "B waits");
    eq((await new Gateway({ db: gw, provider: prov, worker: "w2" }).run(ib)).status, "deferred", "B retried: deferred");
    eq(prov.calls, 0, "zero sends for B");
    eq(JSON.stringify(await avail(j.admin, "INITIAL/LAB")), JSON.stringify({ committed: 7, available: 3993 }), "the 7 charge is kept, B's 11 freed");
    const u = (await j.su.query("select used_cents, requests from fin._approval_usage($1, 'INITIAL')", [apr])).rows[0];
    eq(Number(u.used_cents) + "|" + u.requests, "7|2", "approval: 7; requests A + B (a released attempt keeps counting as a request, as before)");
    eq((await compareWithLive(j.admin, await exportRows(j.admin))).length, 0, "rebuild equals live");
  } finally { await j.close(); }
});

test("an attribution within the approval's limits still lets the earlier reservation send (counted once)", async () => {
  const { j, gw, apr, res } = await attribution("fin_cv4_att_within", 18);
  try {
    eq((await gw.query("select fin.mark_sending($1, 'w#test-lease-secret', 'mock-provider', 'mock-image-1') ok", [res.attempt])).rows[0].ok, true, "7 + 11 = 18 <= 18: sent");
    const u = (await j.su.query("select used_cents, requests from fin._approval_usage($1, 'INITIAL')", [apr])).rows[0];
    eq(Number(u.used_cents) + "|" + u.requests, "18|2", "reservation counted once: 7 + 11, two requests");
  } finally { await j.close(); }
});

test("resolve_charge checks a named job like create_intent: empty, blank or malformed names are refused and the provider stays blocked", async () => {
  const j = await freshJournal("fin_cv4_keysyntax");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin);
    await reconcile(await j.as("fin_reconciler"), { providerAccount: "mock-provider", source: "console", lines: [{ requestId: "c-1", grossCents: 5, ref: "ks-1" }] });
    await j.admin.query("select fin.unfreeze('INITIAL/LAB', 'owner')").catch(() => {});
    await j.admin.query("select fin.unfreeze(null, 'owner')");
    const prov = mockProvider();
    const g = new Gateway({ db: gw, provider: prov, worker: "w" });
    const job = await intent(gw, apr, { key: "lab_image:after:hd#1", dims: DIM10, fx: FX });
    for (const bad of ["", "   ", "not a key", "Lab_Image:X:hd#1", "lab_image:x:hd", "lab_image:x:hd#", "lab_image:x:hd#1 "]) {
      await rejects(j.admin.query("select fin.resolve_charge('mock-provider', 'ks-1', $1, $2, false, 'owner')", [bad, apr]), /logical key must be/, "refused: " + JSON.stringify(bad));
      const r = await g.run(job);
      eq(r.status, "refused", "still blocked after " + JSON.stringify(bad)); ok(/unattributed provider charge/.test(r.reason), r.reason);
      eq(prov.calls, 0, "no call after " + JSON.stringify(bad));
    }
    eq((await j.su.query("select count(*)::int n from fin.ledger where type = 'RESOLVE'")).rows[0].n, 0, "nothing resolved");
    // Both valid choices still work: a well-formed job name, or an explicit "unrelated".
    await j.admin.query("select fin.resolve_charge('mock-provider', 'ks-1', 'lab_image:earlier:hd#1', $1, false, 'owner: that was earlier')", [apr]);
    eq((await g.run(job)).status, "settled", "sends again"); eq(prov.calls, 1, "one call");
    await reconcile(await j.as("fin_reconciler"), { providerAccount: "mock-provider", source: "console", lines: [{ requestId: "c-2", grossCents: 3, ref: "ks-2" }] });
    await j.admin.query("select fin.unfreeze('INITIAL/LAB', 'owner')").catch(() => {});
    await j.admin.query("select fin.unfreeze(null, 'owner')");
    await j.admin.query("select fin.resolve_charge('mock-provider', 'ks-2', null, $1, true, 'owner: my console test')", [apr]);
    eq((await g.run(await intent(gw, apr, { key: "lab_image:after2:hd#1", dims: DIM10, fx: FX }))).status, "settled", "unrelated: sends again");
    eq(prov.calls, 2, "two calls");
    eq((await compareWithLive(j.admin, await exportRows(j.admin))).length, 0, "rebuild equals live");
  } finally { await j.close(); }
});

test("a charge moved onto a child account above its ceiling freezes the child; the parent counts it once; the rebuild agrees", async () => {
  const j = await freshJournal("fin_cv4_ceiling");
  try {
    await j.admin.query("select fin.transfer('INITIAL/LAB', 'INITIAL/CREATION', 3880, 'owner: LAB keeps 120')");
    const lab = await approve(j.admin, { account: "INITIAL/LAB", amount: 20, maxRequest: 15 });
    await approve(j.admin, { account: "INITIAL/CREATION", amount: 500 });
    eq((await balance(j.admin, "INITIAL/LAB")).ceiling, 120, "LAB ceiling 120");
    eq((await reconcile(await j.as("fin_reconciler"), { providerAccount: "mock-provider", source: "recovered",
      lines: [{ requestId: "c-big", grossCents: 130, ref: "ce-1" }] })).results.UNMATCHED, 1, "booked");
    await j.admin.query("select fin.unfreeze('INITIAL', 'owner')").catch(() => {});
    await j.admin.query("select fin.unfreeze(null, 'owner')");
    const before = async () => ({ lab: await balance(j.admin, "INITIAL/LAB"), cre: await balance(j.admin, "INITIAL/CREATION"), ini: await balance(j.admin, "INITIAL") });
    let b = await before();
    eq([b.ini.committed, b.lab.committed, b.cre.committed, b.lab.frozen].join("|"), "130|0|0|false", "on the parent, LAB not frozen");
    await j.admin.query("select fin.resolve_charge('mock-provider', 'ce-1', null, $1, true, 'owner: my console try, on LAB')", [lab]);
    b = await before();
    eq(b.lab.committed, 130, "LAB holds the 130"); eq(b.lab.frozen, true, "LAB frozen: 130 > ceiling 120");
    eq(b.ini.committed, 130, "the parent counts it once"); eq(b.cre.committed, 0, "CREATION untouched"); eq(b.cre.frozen, false, "CREATION not frozen");
    eq((await j.su.query("select count(*)::int n from fin.ledger where type = 'FREEZE' and account = 'INITIAL/LAB' and payload->>'reason' like '%above its ceiling%'")).rows[0].n, 1, "the ceiling freeze is chained");
    eq((await compareWithLive(j.admin, await exportRows(j.admin))).length, 0, "rebuild equals live (child, parent, frozen)");
  } finally { await j.close(); }
});

test("the request limit is re-checked before sending too, and a retry waits instead of using up attempts", async () => {
  const j = await freshJournal("fin_cv4_reqs");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin, { maxRequests: 1, maxAttempts: 3 });
    const ib = await intent(gw, apr, { key: "lab_image:req-b:hd#1", dims: DIM10, fx: FX });
    const res = (await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [ib])).rows[0].r;
    await reconcile(await j.as("fin_reconciler"), { providerAccount: "mock-provider", source: "console", lines: [{ requestId: "c-r", grossCents: 3, ref: "rq-1" }] });
    await j.admin.query("select fin.unfreeze('INITIAL/LAB', 'owner')").catch(() => {});
    await j.admin.query("select fin.unfreeze(null, 'owner')");
    await j.admin.query("select fin.resolve_charge('mock-provider', 'rq-1', null, $1, true, 'owner: console test')", [apr]);
    eq((await gw.query("select fin.mark_sending($1, 'w#test-lease-secret', 'mock-provider', 'mock-image-1') ok", [res.attempt])).rows[0].ok, false, "2 requests > 1: not sent");
    const prov = mockProvider();
    const g = new Gateway({ db: gw, provider: prov, worker: "w2" });
    for (let k = 0; k < 3; k++) eq((await g.run(ib)).status, "deferred", "retry " + k + " waits");
    eq((await j.admin.query("select count(*)::int n from fin.v_attempt where intent = $1", [ib])).rows[0].n, 1, "no attempt burnt by retries");
    eq(prov.calls, 0, "zero sends");
  } finally { await j.close(); }
});

test("a reservation of the job the owner names as the charge stays DONE (never reported as a budget wait)", async () => {
  const j = await freshJournal("fin_cv4_selfattr");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin, { amount: 15, maxRequest: 15 });
    const ib = await intent(gw, apr, { key: "lab_image:self-b:hd#1", dims: DIM10, fx: FX });
    const res = (await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [ib])).rows[0].r;
    await reconcile(await j.as("fin_reconciler"), { providerAccount: "mock-provider", source: "console", lines: [{ requestId: "c-s", grossCents: 7, ref: "sa-1" }] });
    await j.admin.query("select fin.unfreeze('INITIAL/LAB', 'owner')").catch(() => {});
    await j.admin.query("select fin.unfreeze(null, 'owner')");
    await j.admin.query("select fin.resolve_charge('mock-provider', 'sa-1', 'lab_image:self-b:hd#1', $1, false, 'owner: that was B')", [apr]);
    eq((await gw.query("select fin.mark_sending($1, 'w#test-lease-secret', 'mock-provider', 'mock-image-1') ok", [res.attempt])).rows[0].ok, false, "not sent");
    eq((await j.admin.query("select status from fin.v_intent where id = $1", [ib])).rows[0].status, "DONE", "still DONE");
  } finally { await j.close(); }
});

test("a standing monthly approval counts a recovered job's request in the month of its charge, even if the job had an attempt in an earlier month", async () => {
  const j = await freshJournal("fin_cv5_month_req");
  let rows, apr, ia, idem2, win;
  const fxDate = (days) => new Date(Date.now() + days * 86400000).toISOString().slice(0, 10);
  try {
    await j.admin.query("select fin.operational_start('test: go live')");
    const gw = await j.as("fin_gateway");
    apr = await approve(j.admin, { account: "OPERATIONAL", amount: 500, maxRequest: 200, maxRequests: 1, standing: true, from: "-60 days", until: "+60 days" });
    // A: one attempt in the previous month (clock 31 days back), released without sending.
    await gw.query("set fin.clock_offset = '-31 days'");
    try {
      ia = await intent(gw, apr, { key: "lab_image:month-a:hd#1", dims: DIM10, fx: FX, fxDate: fxDate(-31) });
      const r = (await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [ia])).rows[0].r;
      eq(r.ok, true, "A reserved last month");
      await gw.query("select fin.release($1, 'w#test-lease-secret', false, 'not sent')", [r.attempt]);
    } finally { await gw.query("reset fin.clock_offset"); }
    const a1 = (await j.admin.query("select win, state from fin.v_attempt where intent = $1", [ia])).rows[0];
    win = (await j.su.query("select fin.brussels_month(now()) w")).rows[0].w;
    ok(a1.win !== win && a1.state === "RELEASED", "A's attempt is RELEASED in " + a1.win + ", not in " + win);
    idem2 = (await j.su.query("select fin._idem('lab_image:month-a:hd#1', 2) k")).rows[0].k;
    rows = await exportRows(j.admin);
  } finally { await j.close(); }
  const k = await recover("fin_cv5_month_req", rows);
  try {
    // This month, after the export: A's second attempt was sent and billed 7; recovered by its idempotency key.
    const r = await reconcile(await k.as("fin_reconciler"), { providerAccount: "mock-provider", source: "usage since the export",
      lines: [{ idemKey: idem2, grossCents: 7, ref: "month-a-2", final: true }], coversUntil: new Date().toISOString() });
    eq(r.results.UNMATCHED, 1, "recovered");
    await k.admin.query("select fin.unfreeze($1, 'owner')", ["OPERATIONAL/" + win]);
    await k.admin.query("select fin.unfreeze(null, 'owner: reconciled after recovery')");
    const u = (await k.su.query("select used_cents, requests from fin._approval_usage($1, $2)", [apr, win])).rows[0];
    eq(Number(u.used_cents) + "|" + u.requests, "7|1", "this month: A's charge and one request");
    const gw = await k.as("fin_gateway");
    const prov = mockProvider();
    const g = new Gateway({ db: gw, provider: prov, worker: "w" });
    const ib = await intent(gw, apr, { key: "lab_image:month-b:hd#1", dims: DIM10, fx: FX });
    for (let n = 0; n < 3; n++) {
      const b = await g.run(ib);
      eq(b.status, "deferred", "B deferred (" + n + "): " + b.reason); ok(/request count/.test(b.reason), b.reason);
    }
    eq((await k.admin.query("select count(*)::int n from fin.v_attempt where intent = $1", [ib])).rows[0].n, 0, "no attempt for B");
    eq(prov.calls, 0, "no provider call");
    eq((await k.su.query("select count(*)::int n, sum(amount)::int s from fin.ledger where type = 'UNMATCHED_CHARGE'")).rows[0].n, 1, "A's charge booked once");
    eq((await balance(k.admin, "OPERATIONAL/" + win)).committed, 7, "the month holds A's 7 once");
    eq((await compareWithLive(k.admin, await exportRows(k.admin))).length, 0, "rebuild equals live");
  } finally { await k.close(); }
});

await run("closeout");
