// The ECB reference rate the journal uses (D134): USD per 1 EUR ("provider currency per 1 EUR", fin.worst_case), with
// its publication date. Shared by the lab runner (P4-10) and the in-app picture gateway (P5-PICb1). Strict: a file
// without exactly one well-formed date and one plausible USD rate is refused (never a guessed or default rate).
export const ECB_DAILY = "https://www.ecb.europa.eu/stats/eurofxref/eurofxref-daily.xml";

/** Reads ECB's daily file: { rate: "1.1600", date: "2026-12-16" } (USD per 1 EUR). Throws when it can't be read. */
export async function ecbUsdRate(fetchImpl = globalThis.fetch, timeoutMs = 5000) {
  // Review B-6: a hanging ECB server never stalls a request: 5 s, then "no rate" (the jobs wait).
  const res = await fetchImpl(ECB_DAILY, { signal: AbortSignal.timeout(timeoutMs) });
  if (!res.ok) throw new Error("ECB rate not available (status " + res.status + ")");
  return parseEcbDaily(await res.text());
}

const NAME = "[A-Za-z_][A-Za-z0-9_.:-]*";
const TAG = new RegExp(`^<(/?)(${NAME})((?:\\s+${NAME}\\s*=\\s*(?:'[^'<>&]*'|"[^"<>&]*"))*)\\s*(/?)>`);
const ATTR = new RegExp(`(${NAME})\\s*=\\s*(?:'([^']*)'|"([^"]*)")`, "g");

/** A real calendar date in YYYY-MM-DD (2026-02-30 is refused). */
export function realDate(d) {
  if (typeof d !== "string" || !/^\d{4}-\d{2}-\d{2}$/.test(d)) return false;
  const [y, m, day] = d.split("-").map(Number);
  const t = new Date(Date.UTC(y, m - 1, day));
  return t.getUTCFullYear() === y && t.getUTCMonth() === m - 1 && t.getUTCDate() === day;
}

/**
 * ChatGPT closeout F05: ECB's daily file read as XML, strictly. Only an optional XML declaration at the very start;
 * no comment, DOCTYPE, CDATA, processing instruction or entity anywhere; every element well nested and closed; no
 * duplicated attribute; text only inside the envelope's own header elements. The rate must sit in the ONE dated cube
 * (Envelope > Cube > Cube[time]), as its one USD child (Cube with exactly currency and rate), with a real calendar date
 * and a plain decimal rate in 0.5-2. Anything else: no rate (the jobs wait; never a default).
 */
export function parseEcbDaily(xml) {
  const fail = (why) => { throw new Error("ECB file refused: " + why); };
  if (typeof xml !== "string" || xml.length > 64 * 1024) fail("not a small text file");
  let s = xml.replace(/^\uFEFF/, "");
  const decl = /^<\?xml\s[^<>?]*\?>/.exec(s);
  if (decl) s = s.slice(decl[0].length);
  if (/<[!?]/.test(s) || /&/.test(s)) fail("comment, declaration, CDATA or entity");
  const root = { name: "#root", attrs: {}, kids: [], text: "" };
  const stack = [root];
  let i = 0;
  while (i < s.length) {
    const lt = s.indexOf("<", i);
    const text = s.slice(i, lt < 0 ? s.length : lt);
    if (/>/.test(text)) fail("stray '>'");
    if (text.trim()) stack[stack.length - 1].text += text.trim();
    if (lt < 0) break;
    const m = TAG.exec(s.slice(lt));
    if (!m) fail("malformed tag");
    const [all, close, name, attrText, self] = m;
    if (close) {
      if (attrText.trim() || self) fail("malformed closing tag");
      const open = stack.pop();
      if (!open || open === root || open.name !== name) fail("mismatched closing tag");
    } else {
      const attrs = {};
      for (const a of attrText.matchAll(ATTR)) {
        if (Object.hasOwn(attrs, a[1])) fail("duplicated attribute");
        attrs[a[1]] = a[2] ?? a[3];
      }
      const el = { name, attrs, kids: [], text: "" };
      stack[stack.length - 1].kids.push(el);
      if (!self) stack.push(el);
    }
    i = lt + all.length;
  }
  if (stack.length !== 1) fail("unclosed element");
  if (root.text || root.kids.length !== 1) fail("not one root element");
  const env = root.kids[0];
  if (!/(^|:)Envelope$/.test(env.name)) fail("not an envelope");
  const all = [];
  const walk = (e, depth) => { all.push({ e, depth }); e.kids.forEach((k) => walk(k, depth + 1)); };
  walk(env, 0);
  const cubes = all.filter(({ e }) => e.name === "Cube");
  // text is allowed only inside the envelope's header (subject, sender name), never in or around a cube
  if (env.text || cubes.some(({ e }) => e.text)) fail("text where a cube belongs");
  const outer = env.kids.filter((k) => k.name === "Cube");
  if (outer.length !== 1 || Object.keys(outer[0].attrs).length) fail("not one outer cube");
  const dated = cubes.filter(({ e }) => Object.hasOwn(e.attrs, "time"));
  if (dated.length !== 1 || dated[0].e !== outer[0].kids[0] || outer[0].kids.length !== 1) fail("not exactly one dated cube in its place");
  const day = dated[0].e;
  if (Object.keys(day.attrs).length !== 1 || !realDate(day.attrs.time)) fail("the date is not a real calendar date");
  const rates = day.kids;
  if (!rates.length || rates.some((k) => k.name !== "Cube" || k.kids.length || Object.keys(k.attrs).sort().join() !== "currency,rate")) fail("a malformed rate");
  if (new Set(rates.map((k) => k.attrs.currency)).size !== rates.length) fail("a currency twice");
  // every Cube is the outer one, the dated one or one of its rates: nothing hides elsewhere
  if (cubes.length !== 2 + rates.length) fail("a cube outside its place");
  const usd = rates.filter((k) => k.attrs.currency === "USD");
  if (usd.length !== 1) fail("no USD rate");
  const rate = usd[0].attrs.rate;
  if (!/^[0-9]{1,2}\.[0-9]{1,6}$/.test(rate) || !(Number(rate) >= 0.5 && Number(rate) <= 2)) fail("an implausible USD rate");
  return { rate, date: day.attrs.time };
}

/**
 * P5-PICb1: one rate per function instance and calendar day (Europe/Brussels), so a busy day asks ECB once. A rate
 * older than [maxAgeDays] is never handed out (the journal would refuse it too): the caller then gets null and the
 * jobs wait (DEFERRED, nothing reserved). A failed read is retried at the next request, never cached.
 */
export function cachedEcbRate({ fetchImpl = globalThis.fetch, now = () => Date.now(), maxAgeDays = 4 } = {}) {
  let held = null;   // { day, fx }
  const today = () => new Date(now()).toLocaleDateString("en-CA", { timeZone: "Europe/Brussels" });
  const fresh = (fx) => fx && (Date.parse(today() + "T00:00:00Z") - Date.parse(fx.date + "T00:00:00Z")) / 86_400_000 <= maxAgeDays
    && fx.date <= today();
  return async () => {
    if (held && held.day === today() && fresh(held.fx)) return held.fx;
    try {
      const fx = await ecbUsdRate(fetchImpl);
      if (!fresh(fx)) return null;
      held = { day: today(), fx };
      return fx;
    } catch { return null; }
  };
}
