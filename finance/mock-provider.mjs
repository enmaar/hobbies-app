// P4-09b: the ONLY provider that exists in this batch. Scripted, offline, free. There is no real adapter:
// finance/run.mjs refuses any provider name other than "mock" (zero paid calls is structural, D138).
import { createHmac, createHash, randomBytes } from "node:crypto";

export const MOCK_PROVIDER_ACCOUNT = "mock-provider";
export const MOCK_MODEL = "mock-image-1";

/**
 * script: list of outcomes, used in order (then "ok"):
 *  { kind: "ok", cost: "0.04" }                   answer with usage (cost in provider currency)
 *  { kind: "ok_no_usage" }                         answer without usage numbers
 *  { kind: "timeout" }                             no answer (the gateway holds it)
 *  { kind: "free_refusal", ms? }                   provider-documented free refusal (optionally arriving after ms)
 *  { kind: "charged_failure", cost: "0.02" }       failed but billed (usage numbers present)
 *  { kind: "unknown_failure" }                     error without a documented meaning
 *  { kind: "overcharge", cost: "9.99" }            answer billed above the reserved worst case
 *  { kind: "delayed", cost: "0.04", ms: 400 }       a real answer that arrives only after ms milliseconds (billed)
 * Every call is counted; a request asking for more than its declared maxima is rejected (counted too).
 */
export function mockProvider(script = [], { secret = "mock-callback-secret" } = {}) {
  const steps = [...script];
  const sent = [];       // every request the provider received (idempotency key + maxima)
  const usageLog = [];   // what a provider usage export would show (for the reconciler)
  return {
    name: "mock",
    providerAccount: MOCK_PROVIDER_ACCOUNT,
    model: MOCK_MODEL,
    get calls() { return sent.length; },
    sent,
    usageLog,
    async send(req) {
      sent.push(req);
      const step = steps.shift() ?? { kind: "ok", cost: "0.04" };
      const requestId = "req_" + randomBytes(8).toString("hex");
      const output = createHash("sha256").update(req.idemKey + requestId).digest("hex");
      const bill = (cost) => usageLog.push({ idemKey: req.idemKey, requestId, cost, currency: "USD", ref: "line_" + randomBytes(8).toString("hex") });
      switch (step.kind) {
        case "ok": bill(step.cost); return { kind: "answer", requestId, usage: { cost: step.cost, currency: "USD" }, outputSha256: output };
        case "delayed": bill(step.cost ?? "0.04"); await new Promise((r) => setTimeout(r, step.ms ?? 400));
          return { kind: "answer", requestId, usage: { cost: step.cost ?? "0.04", currency: "USD" }, outputSha256: output };
        case "overcharge": bill(step.cost); return { kind: "answer", requestId, usage: { cost: step.cost, currency: "USD" }, outputSha256: output };
        case "ok_no_usage": bill(step.cost ?? "0.04"); return { kind: "answer", requestId, usage: null, outputSha256: output };
        case "charged_failure": bill(step.cost); return { kind: "charged_failure", requestId, usage: { cost: step.cost, currency: "USD" } };
        case "free_refusal": if (step.billedAnyway) bill(step.billedAnyway);
          if (step.ms) await new Promise((r) => setTimeout(r, step.ms));   // a refusal that arrives late (after an invoice)
          return { kind: "free_refusal", requestId };
        case "timeout": if (step.billed !== false) bill(step.cost ?? "0.04"); step.late && (step.late.requestId = requestId); throw Object.assign(new Error("timeout"), { code: "TIMEOUT" });
        case "unknown_failure": if (step.billed) bill(step.billed); throw Object.assign(new Error("provider error 500"), { code: "UNKNOWN" });
        default: throw new Error("mock: unknown step " + step.kind);
      }
    },
    /** A signed callback body as a real provider would post it. */
    signedCallback(body) {
      const raw = JSON.stringify(body);
      return { raw, signature: createHmac("sha256", secret).update(raw).digest("hex") };
    },
    secret,
  };
}
