// B03b one day rule, Claude connector version. Same rules as the phone (app/.../data/DayRules.kt) and the web version
// (web/dayrules.js), checked against the same cases in test-fixtures/b03b/day-rules.json (scripts/day-rules-check.mjs).
// - Calendar day: starts at local midnight (history, recaps).
// - Game day: starts at 04:00 local time; earlier than 04:00 belongs to the day before (streak, daily goal, RPG).
// Local clock time in the given IANA time zone, so daylight-saving days (23 or 25 hours) are handled.

export const RESET_HOUR = 4;

function parts(ms: number, tz: string): { y: number; m: number; d: number; h: number } {
  const f = new Intl.DateTimeFormat("en-CA", { timeZone: tz, year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", hourCycle: "h23" });
  const p: Record<string, string> = {};
  for (const x of f.formatToParts(new Date(ms))) p[x.type] = x.value;
  return { y: Number(p.year), m: Number(p.month), d: Number(p.day), h: Number(p.hour) % 24 };
}

function iso(y: number, m: number, d: number): string {
  return new Date(Date.UTC(y, m - 1, d)).toISOString().slice(0, 10);
}

/** "YYYY-MM-DD" of the calendar day of moment ms (epoch milliseconds) in time zone tz. */
export function calendarDay(ms: number, tz: string): string {
  const p = parts(ms, tz);
  return iso(p.y, p.m, p.d);
}

/** "YYYY-MM-DD" of the game day (04:00 to 04:00) of moment ms in time zone tz. */
export function gameDay(ms: number, tz: string): string {
  const p = parts(ms, tz);
  return p.h >= RESET_HOUR ? iso(p.y, p.m, p.d) : iso(p.y, p.m, p.d - 1);
}

/**
 * B04b: the time zone the phone was in at moment ms, from the hero's zone history (hero.stable.zones: [{ from, zone }],
 * oldest first), exactly as the phone does (DayClock.zoneAt): the last mark at or before ms; before the first mark, the
 * first mark's zone. Without a history (no hero yet, or a phone from before B03b): fallback (the phone's reported zone).
 */
export function zoneAt(zones, ms, fallback) {
  const valid = (zones ?? []).filter((z) => z && typeof z.zone === "string" && Number.isFinite(Number(z.from)));
  if (!valid.length) return fallback;
  let out = valid[0].zone;
  for (const z of valid) { if (Number(z.from) <= ms) out = z.zone; else break; }
  try { new Intl.DateTimeFormat("en", { timeZone: out }); return out; } catch { return fallback; }
}
