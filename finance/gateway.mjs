// P4-09b: the money-side gateway (design §5). Every paid request goes: journal check -> sweep -> reserve ->
// mark sending (COMMITTED before any network call) -> provider -> record answer -> settle / hold / release.
// Anything uncertain is held at its worst case; nothing is ever re-sent automatically.
import { createHmac, timingSafeEqual, randomBytes } from "node:crypto";
import { paidLabAllowed, OPENAI_PROVIDER_ACCOUNT } from "./openai-provider.mjs";
import { paidAppAllowed, APP_ACCOUNT, LAB_ACCOUNT } from "./openai-images.mjs";

export class FailClosed extends Error {}
export class Crash extends Error {}   // test-only: simulates the process being killed at a step

/**
 * db: a connected pg client logged in as fin_gateway (auto-commit: each call is its own transaction).
 * provider: { name, providerAccount, send(req) }: the mock, or (P4-10) the OpenAI adapter, which is accepted ONLY
 * inside an owner-started lab-send run on the owner-only lab branch (paidLabAllowed); everywhere else it fails closed.
 */
export class Gateway {
  constructor({ db, provider, worker, crashAfter = null, timeoutMs = 5000, env = process.env }) {
    // P5-PICb1: the route-driven product adapter: the lab twin only inside a lab-send run, the app route only behind the
    // function's own switch (PICTURES_PAID=1 + its key). Anything else still fails closed.
    const paid = (provider?.name === "openai" && provider.providerAccount === OPENAI_PROVIDER_ACCOUNT && paidLabAllowed(env))
      // P5-PICb2: the text adapter (finance/openai-text.mjs) sits behind exactly the same two switches.
      || (["openai-images", "openai-text"].includes(provider?.name) && ((provider.providerAccount === LAB_ACCOUNT && paidLabAllowed(env))
                                               || (provider.providerAccount === APP_ACCOUNT && paidAppAllowed(env))));
    if (!provider || (provider.name !== "mock" && !paid)) {
      throw new FailClosed("a paid provider is accepted only inside an owner-started lab-send run (D138, P4-10)");
    }
    this.db = db; this.provider = provider; this.worker = worker; this.crashAfter = crashAfter; this.timeoutMs = timeoutMs;
    this.lateAnswers = [];   // answers that arrive after the timeout are still recorded (LATE_ANSWER), never settle by themselves
    this.lateErrors = [];    // a late answer that could not be recorded (kept for the operator, never silently dropped)
    // The lease secret: the journal stores only its hash, so another gateway session can't act for this worker.
    this.lease = `${worker}#${randomBytes(16).toString("hex")}`;
  }

  async q(sql, params) {
    try { return await this.db.query(sql, params); }
    catch (e) { throw Object.assign(new FailClosed("journal: " + e.message), { cause: e }); }
  }

  /** Fail closed unless the whole chain verifies; then sweep. */
  async start() {
    const v = (await this.q("select fin.verify_chain() as v")).rows[0].v;
    if (!v.ok) {
      try { await this.db.query("select fin.freeze(null, $1)", ["hash chain broken at " + v.at]); } catch { /* chain broken: writes refused too */ }
      throw new FailClosed("hash chain does not verify (" + v.why + " at " + v.at + ")");
    }
    return (await this.q("select fin.sweep() as s")).rows[0].s;
  }

  crash(step) { if (this.crashAfter === step) throw new Crash("killed after " + step); }

  /**
   * Runs one attempt of an existing intent. Returns { status, attempt?, reason? }. opts.t1Seen (P4-13a, a product try 2):
   * the journal position at which the runner checked try 1; the journal then refuses to reserve or send if try 1's
   * picture was recorded after it.
   */
  async run(intentId, opts = {}) {
    await this.start();
    const r = ("t1Seen" in opts
      ? await this.q("select fin.reserve_try($1, $2, $3) as r", [intentId, this.lease, opts.t1Seen])
      : await this.q("select fin.reserve($1, $2) as r", [intentId, this.lease])).rows[0].r;
    if (!r.ok) return { status: r.already_done ? "already_done" : r.deferred ? "deferred" : "refused", reason: r.reason };
    const attempt = r.attempt;
    this.crash("reserve");
    // The journal checks that the provider account and model about to be called are the intent's and the approval's.
    const ok = (await this.q("select fin.mark_sending($1, $2, $3, $4) as ok",
      [attempt, this.lease, this.provider.providerAccount, this.provider.model])).rows[0].ok;
    if (!ok) return { status: "not_sent", attempt };
    this.crash("mark_sending");
    const intent = (await this.q("select * from fin.v_intent where id = $1", [intentId])).rows[0];
    // The request carries exactly the maxima declared on the intent, never more, and the reserve's idempotency key.
    const req = { idemKey: r.idem_key, model: intent.model, maxima: Object.fromEntries(intent.dims.map((d) => [d.name, d.max])) };
    let res;
    const sent = Promise.resolve().then(() => this.provider.send(req));   // a synchronous throw is a failure too
    let timer;
    try {
      res = await Promise.race([
        sent,
        new Promise((_, rej) => { timer = setTimeout(() => rej(Object.assign(new Error("timeout"), { code: "TIMEOUT" })), this.timeoutMs); }),
      ]);
    } catch (e) {
      // Timeout or unknown error: "it timed out" is never "it cost nothing".
      try {
        await this.q("select fin.hold($1, $2)", [attempt, e.code === "TIMEOUT" ? "timeout without an answer" : "unknown provider failure"]);
      } catch (h) {
        // Already held by someone else (a cancel, the sweep, reconciliation): fine; anything else fails closed.
        const st = (await this.q("select state from fin.v_attempt where id = $1", [attempt])).rows[0]?.state;
        if (!["HELD", "SETTLED", "DISPOSED"].includes(st)) throw h;
      }
      if (e.code === "TIMEOUT") {
        // The provider may still answer: keep the answer as a LATE_ANSWER (no money moves; only reconciliation ends the hold).
        // A late documented free refusal goes through the same locked release() as an on-time one: after a hold or an
        // invoice it is a contradiction (charge kept, chained once, journal frozen), never a release of booked money.
        this.lateAnswers.push(sent.then((x) => x, () => null).then((late) => {
          if (late?.kind === "free_refusal") return this.db.query("select fin.release($1, $2, true, 'documented free refusal (after the timeout)')", [attempt, this.lease]);
          return late?.requestId && this.db.query("select fin.record_answer($1, $2, $3, $4, $5, $6)",
            [attempt, this.provider.providerAccount, late.requestId, late.usage ? JSON.stringify(late.usage) : null, late.outputSha256 ?? null, this.lease]);
        }).catch((err) => { this.lateErrors.push({ attempt, error: String(err?.message ?? err) }); }));
      }
      // Provider status and error code are not secret; they tell the owner why (bad key, quota, moderation).
      return { status: "held", attempt, why: e.code === "TIMEOUT" ? "timeout" : (e.status ? `status ${e.status}${e.errorCode ? " " + e.errorCode : ""}` : "no answer") };
    } finally { clearTimeout(timer); }
    if (res.kind === "free_refusal") {
      // One locked step decides (no separate state read first): still in flight -> released; already HELD, SETTLED or
      // DISPOSED by reconciliation (invoice first, refusal second) -> the charge stays booked, the contradiction is
      // chained and the journal freezes for the owner.
      const r = (await this.q("select fin.release($1, $2, true, 'documented free refusal') as r", [attempt, this.lease])).rows[0].r;
      return { status: r === "RELEASED" ? "released" : "contradiction", attempt };
    }
    const rec = (await this.q("select fin.record_answer($1, $2, $3, $4, $5, $6) as r",
      [attempt, this.provider.providerAccount, res.requestId, res.usage ? JSON.stringify(res.usage) : null, res.outputSha256 ?? null, this.lease])).rows[0].r;
    this.crash("answer");
    // Reconciliation may already have settled or held it while the provider was answering: the answer is kept, no money moves.
    if (rec === "LATE_ANSWER") return { status: "late_answer", attempt };
    if (rec === "DUPLICATE") {
      const st = (await this.q("select state from fin.v_attempt where id = $1", [attempt])).rows[0].state;
      if (st !== "RECEIVED") return { status: st === "SETTLED" ? "settled" : "held", attempt };
    }
    const s = (await this.q("select fin.settle_from_usage($1) as s", [attempt])).rows[0].s;
    return { status: s === "SETTLED" ? (res.kind === "charged_failure" ? "charged_failure" : "settled") : "held", attempt };
  }

  /** A provider callback: authenticated by HMAC, matched by idempotency key, a repeat is a no-op. */
  async callback({ raw, signature }, secret) {
    let authenticated = false;
    try {
      const want = createHmac("sha256", secret).update(raw).digest();
      const got = Buffer.from(String(signature ?? ""), "hex");
      authenticated = got.length === want.length && timingSafeEqual(got, want);
    } catch { authenticated = false; }
    let body = {};
    try { body = JSON.parse(raw); } catch { authenticated = false; }
    return (await this.q("select fin.callback($1, $2, $3, $4, $5, $6) as r",
      [body.idemKey ?? null, authenticated, this.provider.providerAccount, body.requestId ?? null,
       body.usage ? JSON.stringify(body.usage) : null, body.outputSha256 ?? null])).rows[0].r;
  }
}
