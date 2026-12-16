// P7-05a (T15): the sessions of a title and of the last week, read only (the "log" rows the phone, web and Claude write).
// Nothing here writes; the same rows feed the phone's own history.
import { gameDay } from "./dayrules.js";

const UNIT = { AUDIOBOOK: ["chapter", "chapters"], MANGA: ["chapter", "chapters"], EBOOK: ["%", "%"], GAME: ["hour", "hours"], ANIME: ["episode", "episodes"], SERIES: ["episode", "episodes"] };
const round1 = (n) => Math.round(Number(n) * 10) / 10;
const at = (l) => (typeof l?.at === "number" ? l.at : Number(l?.at) || 0);

/** One plain line for a session: "+2 chapters · 14 min", "Timer · 25 min", "Finished". */
export function sessionText(l) {
  if (l.kind === "FINISH") return "Finished";
  const mins = Number(l.minutes) > 0 ? `${Math.round(l.minutes)} min` : "";
  if (l.kind === "TIMER") return ["Timer", mins].filter(Boolean).join(" · ");
  const u = UNIT[l.type] ?? ["step", "steps"];
  const n = round1(l.units ?? 0);
  const amount = u[0] === "%" ? `${n > 0 ? "+" : ""}${n}%` : `${n > 0 ? "+" : ""}${n} ${Math.abs(n) === 1 ? u[0] : u[1]}`;
  return [n !== 0 ? amount : null, mins || null].filter(Boolean).join(" · ") || "Session";
}

/** The sessions of one title, newest first. */
export const sessionsOf = (logs, itemId) => logs.filter((l) => String(l.itemId) === String(itemId)).sort((a, b) => at(b) - at(a));

/**
 * The last [days] game days (04:00 to 04:00 in [zoneOf(t)], as on the phone), newest first: { day, sessions, minutes }.
 * A day without sessions is left out.
 */
export function lastDays(logs, zoneOf, now, days = 7) {
  const today = gameDay(now, zoneOf(now));
  const byDay = new Map();
  for (const l of logs) {
    const t = at(l); if (t > now) continue;
    const d = gameDay(t, zoneOf(t));
    if (dayDiff(today, d) >= days || dayDiff(today, d) < 0) continue;
    if (!byDay.has(d)) byDay.set(d, []);
    byDay.get(d).push(l);
  }
  return [...byDay.entries()].sort((a, b) => (a[0] < b[0] ? 1 : a[0] > b[0] ? -1 : 0)).map(([day, s]) => ({
    day, sessions: s.sort((a, b) => at(b) - at(a)), minutes: s.filter((l) => l.kind !== "FINISH").reduce((n, l) => n + (Number(l.minutes) || 0), 0),
  }));
}
// Days between two "YYYY-MM-DD" texts.
const dayDiff = (a, b) => Math.round((Date.parse(a + "T00:00:00Z") - Date.parse(b + "T00:00:00Z")) / 86400000);
