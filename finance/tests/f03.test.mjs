// P4-09b: C02 F03: kills between intent / send / receipt, ambiguous delivery, duplicate and fake callbacks,
// expired approvals and attempt limits never start an uncontrolled retry; every illegal state move is refused.
import { freshJournal, test, run, eq, ok, rejects, approve, intent, balance, attemptState } from "./harness.mjs";
import { Gateway, Crash } from "../gateway.mjs";
import { mockProvider } from "../mock-provider.mjs";
import { reconcile } from "../reconcile.mjs";

const j = await freshJournal("fin_f03");
const gw = await j.as("fin_gateway");
const rc = await j.as("fin_reconciler");
const apr = await approve(j.admin, { maxAttempts: 2 });
const timing = (lease, hold) => j.su.query("update fin.config set lease_seconds = $1, sending_hold_seconds = $2", [lease, hold]);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const sweep = async () => (await gw.query("select fin.sweep() s")).rows[0].s;
const ledgerCount = async () => (await j.admin.query("select count(*)::int n from fin.v_attempt")).rows[0].n;

test("killed after reserve: the sweep does NOT release before the lease ends, then releases; nothing was sent", async () => {
  await timing(2, 600);
  const prov = mockProvider();
  const i = await intent(gw, apr);
  const g = new Gateway({ db: gw, provider: prov, worker: "w-crash1", crashAfter: "reserve" });
  await rejects(g.run(i), /killed after reserve/, "crash");
  const att = (await gw.query("select id from fin.v_attempt where intent = $1", [i])).rows[0].id;
  await sweep();
  eq(await attemptState(gw, att), "RESERVED", "still reserved inside its lease");
  await sleep(2200);
  await sweep();
  eq(await attemptState(gw, att), "RELEASED", "released after the lease");
  eq(prov.calls, 0, "never sent");
  await timing(120, 600);
});

test("sweep racing a live worker: the worker's late 'mark sending' is refused, so nothing is sent twice or at all", async () => {
  await timing(1, 600);
  const i = await intent(gw, apr);
  const r = (await gw.query("select fin.reserve($1, 'w-slow#test-lease-secret') r", [i])).rows[0].r;
  await sleep(1200);
  await sweep(); // lease over: released
  eq((await gw.query("select fin.mark_sending($1, 'w-slow#test-lease-secret', 'mock-provider', 'mock-image-1') ok", [r.attempt])).rows[0].ok, false, "worker may not send");
  eq(await attemptState(gw, r.attempt), "RELEASED", "released once");
  // Another worker can't steal a live lease either.
  await timing(120, 600);
  const i2 = await intent(gw, apr);
  const r2 = (await gw.query("select fin.reserve($1, 'w-owner#test-lease-secret') r", [i2])).rows[0].r;
  eq((await gw.query("select fin.mark_sending($1, 'w-thief#test-lease-secret', 'mock-provider', 'mock-image-1') ok", [r2.attempt])).rows[0].ok, false, "other worker refused");
  await sweep();
  eq(await attemptState(gw, r2.attempt), "RESERVED", "a live lease is never swept");
  eq((await gw.query("select fin.mark_sending($1, 'w-owner#test-lease-secret', 'mock-provider', 'mock-image-1') ok", [r2.attempt])).rows[0].ok, true, "owner of the lease sends");
  await gw.query("select fin.hold($1, 'test cleanup')", [r2.attempt]);
});

test("killed after 'sending' with no answer: held at worst case, never re-sent", async () => {
  const prov = mockProvider();
  const i = await intent(gw, apr);
  const g = new Gateway({ db: gw, provider: prov, worker: "w-crash2", crashAfter: "mark_sending" });
  await rejects(g.run(i), /killed after mark_sending/, "crash");
  eq(prov.calls, 0, "crashed before the call");
  await timing(120, 0);
  await sweep();
  const a = (await gw.query("select * from fin.v_attempt where intent = $1", [i])).rows[0];
  eq(a.state, "HELD", "held");
  eq(Number(a.held_cents), Number(a.worst_cents), "at the full worst case");
  const again = await new Gateway({ db: gw, provider: prov, worker: "w-restart" }).run(i);
  eq(again.status, "refused", "no automatic re-send");
  eq(prov.calls, 0, "still never sent by the gateway");
  await timing(120, 600);
});

test("killed after the answer, before settling: the sweep settles from the stored usage (or holds without usage)", async () => {
  const prov = mockProvider([{ kind: "ok", cost: "0.04" }, { kind: "ok_no_usage" }]);
  const i1 = await intent(gw, apr), i2 = await intent(gw, apr);
  await rejects(new Gateway({ db: gw, provider: prov, worker: "w3", crashAfter: "answer" }).run(i1), /killed after answer/, "crash 1");
  await rejects(new Gateway({ db: gw, provider: prov, worker: "w4", crashAfter: "answer" }).run(i2), /killed after answer/, "crash 2");
  await sweep();
  const s1 = (await gw.query("select state from fin.v_attempt where intent = $1", [i1])).rows[0].state;
  const s2 = (await gw.query("select state from fin.v_attempt where intent = $1", [i2])).rows[0].state;
  eq(s1, "SETTLED", "settled from stored usage");
  eq(s2, "HELD", "no usage numbers: held");
  eq(prov.calls, 2, "each sent exactly once");
});

test("timeout -> held; the real answer arriving later is stored but only reconciliation ends the hold", async () => {
  const late = {};
  const prov = mockProvider([{ kind: "timeout", cost: "0.04", late }]);
  const i = await intent(gw, apr);
  const g = new Gateway({ db: gw, provider: prov, worker: "w5" });
  eq((await g.run(i)).status, "held", "timeout is held, never 'free'");
  const a = (await gw.query("select * from fin.v_attempt where intent = $1", [i])).rows[0];
  eq(await gw.query("select fin.record_answer($1, 'mock-provider', $2, '{\"cost\":\"0.04\",\"currency\":\"USD\"}', 'abc') r", [a.id, late.requestId]).then((x) => x.rows[0].r), "LATE_ANSWER", "late answer stored");
  eq(await attemptState(gw, a.id), "HELD", "still held");
  eq(await gw.query("select fin.record_answer($1, 'mock-provider', $2, null, null) r", [a.id, late.requestId]).then((x) => x.rows[0].r), "DUPLICATE", "repeat is a no-op");
  const out = await reconcile(rc, { providerAccount: "mock-provider", source: "mock usage", lines: [{ idemKey: a.idem_key, grossCents: 5, vatCents: 1, ref: "u1", final: true }] });
  eq(out.results.SETTLED, 1, "matched");
  eq(await attemptState(gw, a.id), "SETTLED", "settled by reconciliation");
});

test("callbacks: authentic duplicate is a no-op; fake signature and unknown attempt are refused and logged; no money moves", async () => {
  const prov = mockProvider([{ kind: "timeout", billed: true }]);
  // A provider that answers only by callback: the call itself times out, the attempt is SENDING -> HELD.
  const i = await intent(gw, apr);
  await j.su.query("update fin.config set sending_hold_seconds = 3600");
  const r = (await gw.query("select fin.reserve($1, 'w6#test-lease-secret') r", [i])).rows[0].r;
  await gw.query("select fin.mark_sending($1, 'w6#test-lease-secret', 'mock-provider', 'mock-image-1')", [r.attempt]);
  const idem = (await gw.query("select idem_key from fin.v_attempt where id = $1", [r.attempt])).rows[0].idem_key;
  const g = new Gateway({ db: gw, provider: prov, worker: "w6" });
  const body = { idemKey: idem, requestId: "req_cb1", usage: { cost: "0.04", currency: "USD" }, outputSha256: "f".repeat(64) };
  const cb = prov.signedCallback(body);
  eq(await g.callback(cb, prov.secret), "RECEIVED", "first authentic callback");
  eq(await g.callback(cb, prov.secret), "DUPLICATE", "same callback again: no-op");
  eq(await g.callback({ raw: cb.raw, signature: "00".repeat(32) }, prov.secret), "REFUSED", "fake signature");
  eq(await g.callback(prov.signedCallback({ ...body, idemKey: "idem_" + "0".repeat(32) }), prov.secret), "REFUSED", "unknown attempt");
  eq(await g.callback({ raw: "not json", signature: "x" }, prov.secret), "REFUSED", "garbage");
  const n = (await j.su.query("select count(*)::int n from fin.event_log where kind = 'CALLBACK_REFUSED'")).rows[0].n;
  ok(n >= 3, "refusals logged: " + n);
  eq((await gw.query("select count(*)::int n from fin.v_attempt where id = $1 and state = 'RECEIVED'", [r.attempt])).rows[0].n, 1, "one answer");
  // Closeout r2: the database can't check a callback's signature itself (the gateway role asserts it), so a callback
  // answer never settles from its own usage numbers: it holds at the worst case and reconciliation decides.
  await gw.query("select fin.settle_from_usage($1)", [r.attempt]);
  eq(await attemptState(gw, r.attempt), "HELD", "held until reconciliation");
  await reconcile(await j.as("fin_reconciler"), { providerAccount: "mock-provider", source: "invoice", lines: [{ idemKey: idem, grossCents: 4, vatCents: 1, ref: "cb-line-1", final: true }] });
  eq(await attemptState(gw, r.attempt), "SETTLED", "settled once, by reconciliation");
  await timing(120, 600);
});

test("expired approval: no new attempt starts; a reserved one is not sent after expiry", async () => {
  const short = await approve(j.admin, { amount: 500, until: "+1 hour" });
  const i = await intent(gw, short);
  const r = (await gw.query("select fin.reserve($1, 'w7#test-lease-secret') r", [i])).rows[0].r;
  await gw.query("set fin.clock_offset = '2 hours'");
  try {
    eq((await gw.query("select fin.mark_sending($1, 'w7#test-lease-secret', 'mock-provider', 'mock-image-1') ok", [r.attempt])).rows[0].ok, false, "not sent after expiry");
    const i2 = (await gw.query("select fin.reserve($1, 'w7#test-lease-secret') r", [await intent(gw, apr)])).rows[0].r;
    eq(i2.ok, true, "other, valid approvals still work (sanity)");
    await gw.query("select fin.release($1, 'w7#test-lease-secret', false, 'test cleanup')", [i2.attempt]);
    await gw.query("select fin.release($1, 'w7#test-lease-secret', false, 'expired before sending')", [r.attempt]);
    const again = (await gw.query("select fin.reserve($1, 'w7#test-lease-secret') r", [i])).rows[0].r;
    eq(again.ok, false, "expired: refused");
    ok(/expired/.test(again.reason), again.reason);
  } finally { await gw.query("reset fin.clock_offset"); }
});

test("attempt limit: after 2 attempts (free refusals) only the owner re-queues with the next ordinal", async () => {
  const prov = mockProvider([{ kind: "free_refusal" }, { kind: "free_refusal" }, { kind: "ok", cost: "0.04" }]);
  const i = await intent(gw, apr, { key: "lab_image:limit:hd#1" });
  const g = new Gateway({ db: gw, provider: prov, worker: "w8" });
  eq((await g.run(i)).status, "released", "1st");
  eq((await g.run(i)).status, "released", "2nd (retry only after a known end state)");
  const third = await g.run(i);
  eq(third.status, "refused", "3rd refused");
  ok(/attempt limit/.test(third.reason), third.reason);
  eq(prov.calls, 2, "no 3rd call");
  const requeue = await intent(gw, apr, { key: "lab_image:limit:hd#2" });
  eq((await g.run(requeue)).status, "settled", "owner re-queue = new ordinal, new intent");
});

test("a retry needs the previous attempt to have ENDED: a held attempt blocks a new one", async () => {
  const prov = mockProvider([{ kind: "unknown_failure" }]);
  const i = await intent(gw, apr);
  const g = new Gateway({ db: gw, provider: prov, worker: "w9" });
  eq((await g.run(i)).status, "held", "unknown failure is held");
  const r = await g.run(i);
  eq(r.status, "refused", "no retry while uncertain");
  eq(prov.calls, 1, "one call");
});

test("every illegal state move is refused by the database", async () => {
  const prov = mockProvider([{ kind: "ok", cost: "0.04" }]);
  const i = await intent(gw, apr);
  const r = (await gw.query("select fin.reserve($1, 'w10#test-lease-secret') r", [i])).rows[0].r;
  const A = r.attempt;
  await rejects(gw.query("select fin.hold($1, 'x')", [A]), /only SENDING or RECEIVED/, "RESERVED -> HELD");
  await rejects(gw.query("select fin.record_answer($1, 'mock-provider', 'r', null, null)", [A]), /not expected in state RESERVED/, "answer before send");
  await rejects(gw.query("select fin.settle_from_usage($1)", [A]), /only a RECEIVED/, "settle before answer");
  await rejects(j.admin.query("select fin.dispose($1, 0, 'x')", [A]), /only a HELD/, "dispose RESERVED");
  eq((await gw.query("select fin.mark_sending($1, 'w10#test-lease-secret', 'mock-provider', 'mock-image-1') ok", [A])).rows[0].ok, true, "send");
  eq((await gw.query("select fin.mark_sending($1, 'w10#test-lease-secret', 'mock-provider', 'mock-image-1') ok", [A])).rows[0].ok, false, "send twice");
  await rejects(gw.query("select fin.release($1, 'w10#test-lease-secret', false, 'x')", [A]), /cannot be released/, "SENDING -> RELEASED without documented free refusal");
  await gw.query("select fin.hold($1, 'x')", [A]);
  await rejects(gw.query("select fin.release($1, 'w10#test-lease-secret', false, 'x')", [A]), /cannot be released/, "HELD -> RELEASED");
  eq((await gw.query("select fin.release($1, 'w10#test-lease-secret', true, 'x') r", [A])).rows[0].r, "CONTRADICTION", "HELD + documented free refusal = contradiction, never released");
  eq((await gw.query("select state from fin.v_attempt where id = $1", [A])).rows[0].state, "HELD", "still HELD");
  await rejects(gw.query("select fin.hold($1, 'x')", [A]), /only SENDING or RECEIVED/, "HELD -> HELD");
  await j.admin.query("select fin.dispose($1, 3, 'owner: charged 0.03')", [A]);
  await rejects(j.admin.query("select fin.dispose($1, 0, 'x')", [A]), /only a HELD/, "DISPOSED -> DISPOSED");
  await rejects(gw.query("select fin.record_answer($1, 'other-provider', 'r', null, null)", [A]), /another provider account/, "answer from another provider");
  void prov;
});

await run("f03");
await j.close();
