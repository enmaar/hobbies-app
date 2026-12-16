// The ECB reference rate the journal uses (D134): USD per 1 EUR ("provider currency per 1 EUR", fin.worst_case), with
// its publication date. Shared by the lab runner (P4-10) and the in-app picture gateway (P5-PICb1). Strict: a file
// without exactly one well-formed date and one plausible USD rate is refused (never a guessed or default rate).
export const ECB_DAILY = "https://www.ecb.europa.eu/stats/eurofxref/eurofxref-daily.xml";

/** Reads ECB's daily file: { rate: "1.1600", date: "2026-12-16" } (USD per 1 EUR). Throws when it can't be read. */
export async function ecbUsdRate(fetchImpl = globalThis.fetch, timeoutMs = 5000) {
  // Review B-6: a hanging ECB server never stalls a request: 5 s, then "no rate" (the jobs wait).
  const res = await fetchImpl(ECB_DAILY, { signal: AbortSignal.timeout(timeoutMs) });
  if (!res.ok) throw new Error("ECB rate not available (status " + res.status + ")");
  const xml = await res.text();
  const dates = [...xml.matchAll(/time=['"](\d{4}-\d{2}-\d{2})['"]/g)].map((m) => m[1]);
  const rates = [...xml.matchAll(/currency=['"]USD['"]\s+rate=['"]([0-9]+(?:\.[0-9]+)?)['"]/g)].map((m) => m[1]);
  if (dates.length !== 1 || rates.length !== 1) throw new Error("ECB file without a USD rate");
  const rate = rates[0], date = dates[0];
  // The journal refuses rates outside 0.2-5 anyway; a USD rate outside 0.5-2 is a broken file, not a market move.
  if (!(Number(rate) >= 0.5 && Number(rate) <= 2) || Number.isNaN(Date.parse(date + "T00:00:00Z"))) throw new Error("ECB file without a USD rate");
  return { rate, date };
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
