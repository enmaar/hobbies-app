// P4-10: the first real provider adapter (OpenAI images). It is reached ONLY through finance/gateway.mjs, which
// accepts it only inside an owner-started lab run (see paidLabAllowed()); CI and tests never hold a key and use an
// injected fake fetch. The adapter never logs prompts, keys, outputs or amounts.
//
// Billing basis (OpenAI pricing page, read 2026-12-10, quote version "openai-2026-12-10"): per million tokens
// text input $5, image input $8, image output $30, the same for gpt-image-2.6-sunburst and gpt-image-2.5-sunburst.
// Each answer carries its own token counts; cost = tokens x these prices. No per-request invoice lines exist, so the
// total is reconciled against OpenAI's usage page after the run (D148, proposed).
import { createHash } from "node:crypto";
import { readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { basename, join } from "node:path";

export const OPENAI_PROVIDER_ACCOUNT = "openai:hobbies-lab";
export const QUOTE_VERSION = "openai-2026-12-10";
export const QUOTE_DATE = "2026-12-10";
export const PRICES_USD = Object.freeze({ text_in: "0.000005", image_in: "0.000008", image_out: "0.00003" });
export const MODELS = Object.freeze(["gpt-image-2.6-sunburst", "gpt-image-2.5-sunburst", "gpt-image-2.5-flare"]);
// Prices: OpenAI's page lists $5 / $8 / $30 per million (Standard) for the 2.6 line and shows the 2.5 line only in a
// second table ($2.50 / $4 / $15). We settle every model at the higher Standard figures: a safe upper bound; the
// total reconciliation (D148) shows the real figure and an overstatement freezes until the owner looks.
/** Per-request maxima (design §4): the journal reserves exactly these, the request asks for no more. */
// image_out has no request parameter that caps it: 8,000 is above every documented size/quality count we use
// (pre-spend review F1); a bigger bill settles, freezes the account and stops the run (D134, D136).
export const MAXIMA = Object.freeze({ text_in: 3000, image_in: 25000, image_out: 8000 });

/** The billable dimensions declared on every P4-10 intent (worst case = sum of price x max). */
export function dims() {
  return [
    { name: "text_in", price: PRICES_USD.text_in, max: String(MAXIMA.text_in) },
    { name: "image_in", price: PRICES_USD.image_in, max: String(MAXIMA.image_in) },
    { name: "image_out", price: PRICES_USD.image_out, max: String(MAXIMA.image_out) },
  ];
}

/** Exact decimal cost (USD, 9 places) from an answer's usage block; null when the numbers are missing. */
export function costFromUsage(u) {
  if (!u || typeof u !== "object") return null;
  const d = u.input_tokens_details ?? {};
  const t = Number(d.text_tokens), i = Number(d.image_tokens), o = Number(u.output_tokens);
  if (![t, i, o].every((n) => Number.isInteger(n) && n >= 0)) return null;
  // Billed input we can't attribute (input_tokens larger than text + image) or output split into kinds we don't price:
  // no cost -> the attempt is HELD at its worst case for reconciliation (pre-spend review F3).
  if (u.input_tokens !== undefined && Number(u.input_tokens) !== t + i) return null;
  const od = u.output_tokens_details;
  if (od && typeof od === "object" && Object.entries(od).some(([k, v]) => k !== "image_tokens" && Number(v) !== 0)) return null;
  // integer nano-dollars per token: text 5,000, image in 8,000, image out 30,000 (exact, no floating point)
  const nano = BigInt(t) * 5000n + BigInt(i) * 8000n + BigInt(o) * 30000n;
  const s = nano.toString().padStart(10, "0");
  return `${s.slice(0, -9)}.${s.slice(-9)}`;
}

/** Text tokens are counted by OpenAI, not here; this conservative bound refuses prompts that could exceed the max. */
export function promptFits(prompt) {
  // At most one character per declared token, plain ASCII only (review F4): a real upper bound, not a heuristic.
  return typeof prompt === "string" && prompt.length > 0 && prompt.length <= MAXIMA.text_in && /^[\x20-\x7e]+$/.test(prompt);
}

/**
 * job: { key, model, prompt, size, quality, background, refs: [repo-relative image paths] } (from lab/p4-10/jobs.json)
 * opts: { apiKey, fetchImpl, outDir, repoRoot, timeoutMs }
 */
export function openaiProvider(job, { apiKey, fetchImpl = globalThis.fetch, outDir, repoRoot = ".", model } = {}) {
  if (!apiKey) throw new Error("openai: no key (it exists only in the lab-send environment)");
  if (!MODELS.includes(job.model) || (model && model !== job.model)) throw new Error("openai: model outside the plan");
  if (!promptFits(job.prompt)) throw new Error("openai: prompt empty or too long for the declared maximum");
  // References are read NOW, before the journal reserves anything: a missing file stops the job unsent and unpaid.
  // "@output:<key>" = an image made earlier in this run (boss stages, matching plates); else a committed hero file.
  const refImages = (job.refs ?? []).map((p) => {
    const path = p.startsWith("@output:") ? join(outDir ?? "", safeName(p.slice(8)) + ".png") : join(repoRoot, p);
    return { buf: readFileSync(path), type: path.endsWith(".webp") ? "image/webp" : "image/png", name: basename(path) };
  });
  const sent = [];
  return {
    name: "openai",
    providerAccount: OPENAI_PROVIDER_ACCOUNT,
    model: job.model,
    sent,
    get calls() { return sent.length; },
    async send(req) {
      if (req.model !== job.model) throw Object.assign(new Error("model mismatch"), { code: "UNKNOWN" });
      for (const [k, v] of Object.entries(MAXIMA)) {
        if (Number(req.maxima?.[k]) !== v) throw Object.assign(new Error("maxima mismatch"), { code: "UNKNOWN" });
      }
      sent.push({ idemKey: req.idemKey });
      let res;
      try {
        if (refImages.length) {
          const form = new FormData();
          form.set("model", job.model);
          form.set("prompt", job.prompt);
          form.set("size", job.size);
          form.set("quality", job.quality);
          form.set("background", job.background ?? "auto");
          form.set("output_format", "png");
          form.set("n", "1");
          for (const r of refImages) form.append("image[]", new Blob([r.buf], { type: r.type }), r.name);
          res = await fetchImpl("https://api.openai.com/v1/images/edits", {
            method: "POST", headers: { Authorization: `Bearer ${apiKey}`, "Idempotency-Key": req.idemKey }, body: form });
        } else {
          res = await fetchImpl("https://api.openai.com/v1/images/generations", {
            method: "POST",
            headers: { Authorization: `Bearer ${apiKey}`, "Content-Type": "application/json", "Idempotency-Key": req.idemKey },
            body: JSON.stringify({ model: job.model, prompt: job.prompt, size: job.size, quality: job.quality,
              background: job.background ?? "auto", output_format: "png", n: 1 }) });
        }
      } catch {
        // Network failure: the request may or may not have reached OpenAI. Never "it cost nothing".
        throw Object.assign(new Error("network failure"), { code: "UNKNOWN" });
      }
      const requestId = res.headers?.get?.("x-request-id") ?? null;
      let body = null;
      try { body = await res.json(); } catch { body = null; }
      if (!res.ok) {
        // Any refusal is held at its worst case until the total is reconciled (no documented free refusal is assumed).
        throw Object.assign(new Error(`provider status ${res.status}`), { code: "UNKNOWN", status: res.status,
          errorCode: typeof body?.error?.code === "string" ? body.error.code.slice(0, 60) : null });
      }
      const b64 = body?.data?.[0]?.b64_json;
      const cost = costFromUsage(body?.usage);
      let outputSha256 = null;
      if (typeof b64 === "string" && b64.length) {
        const png = Buffer.from(b64, "base64");
        outputSha256 = createHash("sha256").update(png).digest("hex");
        if (outDir) { mkdirSync(outDir, { recursive: true }); writeFileSync(join(outDir, safeName(job.key) + ".png"), png); }
      }
      if (!requestId) throw Object.assign(new Error("answer without a request id"), { code: "UNKNOWN" });
      return { kind: "answer", requestId, usage: cost === null ? null : { cost, currency: "USD", tokens: tokenSummary(body.usage) }, outputSha256 };
    },
  };
}

export function tokenSummary(u) {
  const d = u?.input_tokens_details ?? {};
  return { text_in: d.text_tokens ?? null, image_in: d.image_tokens ?? null, image_out: u?.output_tokens ?? null };
}

export const safeName = (key) => String(key).replace(/[^a-z0-9_.-]+/gi, "_").slice(0, 80);

/**
 * The gateway may use a paid provider only inside an owner-started lab run: the lab-send job sets
 * HOBBIES_PAID_LAB=1, GitHub sets GITHUB_REF=refs/heads/lab, and the key is present. Anywhere else: refused.
 */
export function paidLabAllowed(env = process.env) {
  return env.HOBBIES_PAID_LAB === "1" && env.GITHUB_REF === "refs/heads/lab" && env.GITHUB_ACTIONS === "true"
    && typeof env.OPENAI_API_KEY === "string" && env.OPENAI_API_KEY.length >= 20;
}
