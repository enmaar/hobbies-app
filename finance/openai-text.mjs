// P5-PICb2 (D660-D668, design master-kit/reports/P5-PICb2_design.md §5): the route-driven OpenAI TEXT adapter of the
// product gateway (Responses API, optional web search). Everything about money comes from the approved route: model,
// provider account, the billable maxima (text_in, text_out, web_search) and the owner-approved list of provider refusals
// that are documented as free. What to ask comes from the job's brief through its recipe (finance/recipes.mjs).
// It is accepted by finance/gateway.mjs only behind the same switch as the picture adapter (in-app: PICTURES_PAID=1
// with a key; lab: an owner-started lab-send run).
//
// Outcomes (design §5 table):
//   200 + a text that passes the recipe check, stored in the bucket  -> answer (settled from usage, DELIVERED)
//   200 + a model refusal / incomplete / a text that fails the check / the bucket write failed -> billed failure (try 2 may run)
//   an error whose "<status>:<code>" is on the route's free_refusals list, WITH a request id and a real provider error
//   (message + type or code; closeout F01) -> free refusal (RELEASED in one locked step)
//   anything else (other errors, no request id, network failure) -> thrown: HELD at the worst case, never sent again
// The recipe check runs here ONCE, before the bytes are stored and before the answer is recorded (design check M5).
// Nothing here logs or returns the request text, the answer, a search query, the provider's error message or a key.
import { APP_ACCOUNT, LAB_ACCOUNT } from "./openai-images.mjs";
import { RECIPES, textFromAnswer, textRouteProblem } from "./recipes.mjs";

const ACCOUNTS = Object.freeze([APP_ACCOUNT, LAB_ACCOUNT]);
const count = (v) => (typeof v === "number" && Number.isSafeInteger(v) && v >= 0 ? v : null);
const plain = (v) => v !== null && typeof v === "object" && !Array.isArray(v);
/** integer nano-dollars from a decimal price string (no floating point) */
const nano = (p) => { const [w, f = ""] = String(p).split("."); return BigInt(w) * 1_000_000_000n + BigInt((f + "000000000").slice(0, 9)); };

/** The output item kinds this adapter understands (closeout F03): anything else may be billable in a way we can't price. */
export const OUTPUT_TYPES = Object.freeze(["message", "web_search_call", "reasoning"]);
/** Is every output item a plain object of a known kind? (closeout F03: never filter malformed items away silently) */
export function outputKnown(body) {
  return Array.isArray(body?.output) && body.output.every((x) => plain(x) && OUTPUT_TYPES.includes(x.type));
}

/** How many web searches an answer made: every `web_search_call` output item counts (over-booking only, design §5).
 * null when any output item is malformed or of an unknown kind (closeout F03): then the cost is unknown and stays held. */
export function searchCalls(body) {
  return outputKnown(body) ? body.output.filter((x) => x.type === "web_search_call").length : null;
}

/**
 * Exact decimal cost (USD, 9 places) of a Responses answer at the route's own prices; null when not attributable
 * (then the Gateway holds the try at its full worst case: unknown usage never settles as a small cost).
 * Strict, never coercing: input_tokens and output_tokens are JSON non-negative safe integers; total_tokens, when present,
 * is their sum; the details objects may hold only cached_tokens (<= input) and reasoning_tokens (<= output); any other
 * "*_tokens" count is a kind this route has no price for. Cached input is priced as input (never under-booked).
 */
export function costFromTextUsage(route, body) {
  const u = body?.usage;
  const calls = searchCalls(body);
  if (!plain(u) || calls === null) return null;
  const i = count(u.input_tokens), o = count(u.output_tokens);
  if (i === null || o === null) return null;
  if (u.total_tokens !== undefined && count(u.total_tokens) !== i + o) return null;
  const details = (d, key, cap) => d === undefined || (plain(d) && Object.keys(d).every((k) => k === key) && (d[key] === undefined || (count(d[key]) !== null && d[key] <= cap)));
  // Media cards C3b rehearsal (2026-12-18, the real usage shape): input_tokens_details also reports cache writes
  // (`cache_write_tokens`, optionally `cache_write_tokens_details` {ttl_30m_tokens, ttl_12h_tokens}). They are billed
  // above the input price, so only an answer with NO cache writes (every write count exactly 0) is priced here; any
  // write, or any other key, leaves the cost unknown (held at the worst case). Cached reads stay priced as input.
  const zero = (v) => v === 0;
  const inputDetails = (d) => {
    if (d === undefined) return true;
    if (!plain(d) || Object.keys(d).some((k) => !["cached_tokens", "cache_write_tokens", "cache_write_tokens_details"].includes(k))) return false;
    if (d.cached_tokens !== undefined && (count(d.cached_tokens) === null || d.cached_tokens > i)) return false;
    if (d.cache_write_tokens !== undefined && !zero(d.cache_write_tokens)) return false;
    const w = d.cache_write_tokens_details;
    return w === undefined || (plain(w) && Object.keys(w).every((k) => ["ttl_30m_tokens", "ttl_12h_tokens"].includes(k) && zero(w[k])));
  };
  if (!inputDetails(u.input_tokens_details) || !details(u.output_tokens_details, "reasoning_tokens", o)) return null;
  // Review (C3b usage fix): search results feed the input, so the provider does not cap it. Above the route's own
  // text_in maximum the provider's long-context rates may apply (gpt-6.1-terra, pricing page read 2026-12-18: $2 in /
  // $7.50 out against $1 / $5), so such an answer is priced at those multiples (never under-booked); it is above the
  // worst case anyway, so the journal settles it and freezes (D134).
  const maxIn = Number(route.dims?.find((d) => d.name === "text_in")?.max);
  if (!Number.isFinite(maxIn)) return null;
  const long = i > maxIn;
  if (Object.keys(u).some((k) => !["input_tokens", "output_tokens", "total_tokens", "input_tokens_details", "output_tokens_details"].includes(k))) return null;
  const price = Object.fromEntries(route.dims.map((x) => [x.name, x.price]));
  const total = (long ? 2n * BigInt(i) * nano(price.text_in) + 3n * BigInt(o) * nano(price.text_out) / 2n : BigInt(i) * nano(price.text_in) + BigInt(o) * nano(price.text_out))
    + BigInt(calls) * nano(price.web_search);
  const s = total.toString().padStart(10, "0");
  return `${s.slice(0, -9)}.${s.slice(-9)}`;
}

/** A provider request id we accept as evidence (closeout F01): a header value, not empty, no odd characters. */
export const REQUEST_ID = /^[A-Za-z0-9_-]{6,128}$/;

/**
 * Is this provider error on the route's owner-approved free list? Needs real evidence, never a guess (closeout F01):
 * a valid request id from the response header AND a provider error object with a non-empty message and a type or code.
 * An empty or partial error object, or no request id, is ambiguous: the caller holds it at the worst case.
 * (Local refusals found before anything is sent do not come through here.)
 */
export function freeRefusal(route, status, body, requestId) {
  if (typeof requestId !== "string" || !REQUEST_ID.test(requestId)) return false;
  const e = body?.error;
  if (!plain(e) || typeof e.message !== "string" || !e.message.trim()) return false;
  if (!(typeof e.type === "string" && e.type.trim()) && !(typeof e.code === "string" && e.code.trim())) return false;
  const code = typeof body.error.code === "string" && /^[a-z0-9_]{1,60}$/.test(body.error.code) ? body.error.code : null;
  const list = route.text?.free_refusals ?? [];
  return list.includes(`${status}:*`) || (code !== null && list.includes(`${status}:${code}`));
}

/** The request body for one job (exported for the golden test: pins the maxima and that nothing else is sent). */
export function textRequest(route, brief, extra = {}) {
  const maxima = Object.fromEntries(route.dims.map((d) => [d.name, Number(d.max)]));
  const q = RECIPES[route.recipe].request(brief, extra);
  return {
    model: route.model, instructions: q.instructions, input: q.input, max_output_tokens: maxima.text_out, store: false,
    // Media cards C3b rehearsal (2026-12-18): the provider now bills prompt-cache WRITES above the input price ($1.25 /
    // $2.50 per million against $1 for gpt-6.1-terra), so the route's worst case would not hold them. Explicit cache mode
    // with no breakpoints = no cache writes; an answer that still reports any is held (costFromTextUsage). The field is
    // in OpenAI's POST /v1/responses reference (read 2026-12-18: "Supported for gpt-5.6 and later models"; mode
    // `explicit` disables the implicit breakpoint). If it were refused, the request is held and the run stops (fail closed).
    prompt_cache_options: { mode: "explicit" },
    reasoning: { effort: route.text.reasoning },
    text: { format: { type: "json_schema", name: q.schemaName, schema: q.schema, strict: true } },
    ...(maxima.web_search > 0 ? { tools: [{ type: "web_search", search_context_size: route.text.search_context }], max_tool_calls: maxima.web_search } : {}),
  };
}

/**
 * route: an approved paid text route (recipe + text block); job: the wire job with its brief; extra: what the recipe
 * needs beside the brief (cardcheck: the draft); store: { set(sha, bytes) } (awaited; the bucket).
 * @param {any} route @param {any} job @param {any} extra
 * @param {{ set: (sha: string, bytes: Uint8Array) => any }} store
 * @param {{ apiKey?: string, fetchImpl?: typeof fetch, storeTries?: number }} [opts]
 */
export function openaiText(route, job, extra, store, { apiKey, fetchImpl = globalThis.fetch, storeTries = 3 } = {}) {
  if (!apiKey || apiKey.length < 20) throw new Error("openai: no key for this route");
  if (!route?.paid || !ACCOUNTS.includes(route.provider_account)) throw new Error("openai: not a paid OpenAI route");
  const bad = route.recipe === undefined ? "not a text route" : textRouteProblem(route);
  if (bad) throw new Error("openai: " + bad);
  if (job?.brief?.kind !== route.recipe) throw new Error("openai: the job's brief is not this route's recipe");
  const maxima = Object.fromEntries(route.dims.map((d) => [d.name, Number(d.max)]));
  const body = textRequest(route, job.brief, extra);
  const ownBytes = new TextEncoder().encode(body.instructions + body.input + JSON.stringify(body.text?.format ?? {})).length;
  const sent = [];
  return {
    name: "openai-text",
    providerAccount: route.provider_account,
    model: route.model,
    sent,
    get calls() { return sent.length; },
    async send(req) {
      // Found before anything leaves (so: a documented free refusal, the reservation is released in one locked step):
      // a model or maxima mismatch, or our own request (instructions, input and output schema, counted in UTF-8 bytes:
      // a token is at least one byte, review A-F4) above half the declared input maximum; the other half is the room
      // for search results. The rehearsal measures the real numbers (DEFERRED "P5-PICb2"). D704: a route without web search
      // has no search results, so its own request may use the whole input maximum.
      if (req.model !== route.model) return { kind: "free_refusal", requestId: null };
      for (const [k, v] of Object.entries(maxima)) if (Number(req.maxima?.[k]) !== v) return { kind: "free_refusal", requestId: null };
      if (ownBytes > (maxima.web_search === 0 ? maxima.text_in : maxima.text_in / 2)) return { kind: "free_refusal", requestId: null };
      sent.push({ idemKey: req.idemKey });
      let res;
      try {
        res = await fetchImpl("https://api.openai.com/v1/responses", {
          method: "POST",
          headers: { Authorization: `Bearer ${apiKey}`, "Content-Type": "application/json", "Idempotency-Key": req.idemKey },
          body: JSON.stringify(body) });
      } catch {
        throw Object.assign(new Error("network failure"), { code: "UNKNOWN" });   // may have reached OpenAI: never "free"
      }
      const requestId = res.headers?.get?.("x-request-id") ?? null;
      let ans = null;
      try { ans = await res.json(); } catch { ans = null; }
      if (!res.ok) {
        if (freeRefusal(route, res.status, ans, requestId)) return { kind: "free_refusal", requestId };
        // Not on the owner's list: held at its worst case until reconciliation (D135). Status and code only, never the message.
        throw Object.assign(new Error(`provider status ${res.status}`), { code: "UNKNOWN", status: res.status,
          errorCode: typeof ans?.error?.code === "string" && /^[a-z0-9_]{1,60}$/.test(ans.error.code) ? ans.error.code : null });
      }
      if (!requestId) throw Object.assign(new Error("answer without a request id"), { code: "UNKNOWN" });
      const cost = costFromTextUsage(route, ans);
      const usage = cost === null ? null : { cost, currency: "USD" };
      // The answer's text: one completed message made only of output_text parts. A refusal part, an incomplete or failed
      // response or anything else was billed but is not a result.
      // Closeout F03: every output item must be of a known kind (else the cost is unknown: usage null, held) and the one
      // message must itself be completed (an incomplete message inside a completed response is not an answer).
      if (!outputKnown(ans)) return { kind: "charged_failure", requestId, usage: null, reason: "the answer had output we do not understand" };
      const messages = ans.output.filter((x) => x.type === "message");
      const parts = messages.length === 1 && messages[0].status === "completed" && Array.isArray(messages[0].content) ? messages[0].content : null;
      if (ans?.status !== "completed" || !parts || !parts.length || parts.some((p) => !plain(p) || p.type !== "output_text" || typeof p.text !== "string")) {
        return { kind: "charged_failure", requestId, usage, reason: "the provider gave no usable answer" };
      }
      const text = textFromAnswer(route.recipe, parts.map((p) => p.text).join(""), extra);
      if (text.problem) return { kind: "charged_failure", requestId, usage, reason: "the answer failed its check" };
      for (let k = 1; k <= storeTries; k++) {
        try { await store.set(text.sha256, text.bytes); return { kind: "answer", requestId, usage, outputSha256: text.sha256 }; }
        catch { /* bounded retry; the text exists only in this answer (store: false) */ }
      }
      return { kind: "charged_failure", requestId, usage, reason: "the text could not be stored" };
    },
  };
}
