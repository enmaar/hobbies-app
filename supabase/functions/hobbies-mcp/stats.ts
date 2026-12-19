// @ts-nocheck: exact copy of web/stats.js (imports end in .ts; checked by scripts/web-parity-check.mjs), for the Claude connector (P7-05d, D731).
// P7-05a2 (T16, hobby time only): the phone's Stats summary (Wellbeing.summary, timeLine, bestMoment, highlights; B24
// D81/D83), from items and sessions. Calendar days (midnight to midnight) in the phone's time zone. Scrolling time and
// pop-up counts are measured on the phone and never online, so the web never shows or guesses them.
// Checked against the phone in CI (test-fixtures/p7-05a/web-cases-2.json).
import { calendarDay as dayOf } from "./dayrules.ts";
import { importedFinish } from "./imports.ts";

// One day lookup per (zone, time) while the tab is open: a long history re-renders on every live update.
const days = new Map();
function calendarDay(ms, tz) {
  const k = tz + "|" + ms; let d = days.get(k);
  if (d === undefined) { if (days.size > 100000) days.clear(); d = dayOf(ms, tz); days.set(k, d); }
  return d;
}

const MOMENT_ORDER = ["CAR", "QUICK", "KOBO", "DECK", "BIG_SCREEN", "BEDTIME"];
const EMOJI = { CAR: "🚗", QUICK: "📖", KOBO: "📚", DECK: "🎮", BIG_SCREEN: "📺", BEDTIME: "🌙" };
const num0 = (v) => (typeof v === "number" && Number.isFinite(v) ? v : 0);
const sum = (l, f) => l.reduce((a, x) => a + f(x), 0);
const addDays = (d, n) => new Date(Date.parse(d + "T00:00:00Z") + n * 86400000).toISOString().slice(0, 10);
const dowOf = (d) => ((new Date(d + "T00:00:00Z").getUTCDay() + 6) % 7); // 0 = Monday
const daysBetween = (a, b) => Math.round((Date.parse(b + "T00:00:00Z") - Date.parse(a + "T00:00:00Z")) / 86400000);

/** Hobby time: timer sessions are timed; +1s and linked apps are estimated from progress. */
export function hobbyTime(logs) {
  const timed = sum(logs.filter((l) => l.kind === "TIMER"), (l) => num0(l.minutes));
  const estimated = sum(logs.filter((l) => l.kind !== "TIMER"), (l) => num0(l.minutes));
  return { timed, estimated, total: timed + estimated };
}
/** Progress.duration: "1h 10m". */
export function duration(m) { const h = Math.trunc(m / 60), r = m % 60; return h === 0 ? `${r}m` : r === 0 ? `${h}h` : `${h}h ${r}m`; }
export function timeLine(t) {
  if (t.total === 0) return "No hobby time logged";
  if (t.estimated === 0) return `${duration(t.total)} of hobbies · all timed`;
  if (t.timed === 0) return `${duration(t.total)} of hobbies · estimated from progress`;
  return `${duration(t.total)} of hobbies · ${duration(t.timed)} timed, ${duration(t.estimated)} estimated from progress`;
}

/** Wellbeing.range: the calendar range of a period holding [today] (week = Monday to Sunday); ALL starts at the first log. */
export function range(period, today, first) {
  switch (period) {
    case "WEEK": { const s = addDays(today, -dowOf(today)); return [s, addDays(s, 6)]; }
    case "MONTH": { const s = today.slice(0, 8) + "01"; const [y, m] = s.split("-").map(Number); const next = new Date(Date.UTC(y, m, 1)).toISOString().slice(0, 10); return [s, addDays(next, -1)]; }
    case "YEAR": return [today.slice(0, 4) + "-01-01", today.slice(0, 4) + "-12-31"];
    default: return [first && first <= today ? first : today, today];
  }
}
const inR = (d, r) => d >= r[0] && d <= r[1];

/** Most time; ties: more active days, then the moment order. null in an empty period. */
export function bestMoment(logs, tz) {
  const per = new Map();
  for (const l of logs) { if (!per.has(l.moment)) per.set(l.moment, []); per.get(l.moment).push(l); }
  const ok = [...per.entries()].filter(([, l]) => sum(l, (x) => num0(x.minutes)) > 0 || l.some((x) => x.kind !== "FINISH"));
  ok.sort((a, b) => sum(b[1], (x) => num0(x.minutes)) - sum(a[1], (x) => num0(x.minutes))
    || new Set(b[1].map((x) => calendarDay(num0(x.at), tz))).size - new Set(a[1].map((x) => calendarDay(num0(x.at), tz))).size
    || MOMENT_ORDER.indexOf(a[0]) - MOMENT_ORDER.indexOf(b[0]));
  return ok.length ? ok[0][0] : null;
}

// Kotlin "%.1f" with Locale.ROOT: half-up on the decimal value.
const fmtN = (n) => (n === Math.floor(n) ? String(Math.trunc(n)) : (Math.round(n * 10) / 10).toFixed(1));
function unitText(type, n) {
  switch (type) {
    case "GAME": return `${fmtN(n)} hour${n === 1 ? "" : "s"} of`;
    case "EBOOK": return `${fmtN(n)} % of`;
    case "AUDIOBOOK": case "MANGA": return `${fmtN(n)} chapter${n === 1 ? "" : "s"} of`;
    default: return `${fmtN(n)} episode${n === 1 ? "" : "s"} of`;
  }
}
// Phase 7 audit F02 (D782): Wellbeing.finishedBy: an imported finish is history from before Hobbies (P7-08, D720).
const finishedBy = (i, now) => i.finishedAt != null && num0(i.finishedAt) <= now && !importedFinish(i);
const big = (v) => { try { return BigInt(String(v)); } catch { return null; } };
// Ids are Longs (compared exactly, like the phone); a malformed id sorts as text instead of breaking the page.
const idCmp = (a, b) => { const x = big(a), y = big(b); if (x == null || y == null) return String(a) < String(b) ? -1 : String(a) > String(b) ? 1 : 0; return x < y ? -1 : x > y ? 1 : 0; };

/** Up to [max] highlights: titles finished in the range first, then the biggest progress per title (by time). */
export function highlights(items, logs, r, tz, max = 3, now = Number.MAX_SAFE_INTEGER) {
  const byId = new Map(items.map((i) => [String(i.id), i]));
  const finishedHere = (i) => finishedBy(i, now) && inR(calendarDay(num0(i.finishedAt), tz), r);
  const out = items.filter(finishedHere).sort((a, b) => num0(a.finishedAt) - num0(b.finishedAt)).map((i) => `🏁 Finished ${i.title}`);
  const per = new Map();
  for (const l of logs) { if (l.kind === "FINISH" || !(num0(l.units) > 0)) continue; const k = String(l.itemId); if (!per.has(k)) per.set(k, []); per.get(k).push(l); }
  [...per.entries()].sort((a, b) => sum(b[1], (x) => num0(x.minutes)) - sum(a[1], (x) => num0(x.minutes)) || idCmp(a[0], b[0])).forEach(([id, l]) => {
    const i = byId.get(id); if (!i || finishedHere(i)) return;
    out.push(`${EMOJI[i.moment] ?? ""} ${unitText(i.type, sum(l, (x) => num0(x.units)))} ${i.title}`);
  });
  return out.slice(0, max);
}

/**
 * Wellbeing.summary: hobby time, active days, finished titles, time per moment and top titles of a period
 * (WEEK, MONTH, YEAR, ALL) holding [today] ("YYYY-MM-DD", calendar day in [tz]). Sessions dated after [now] wait.
 */
export function summary(period, items, allLogs, today, tz, now) {
  const logs = allLogs.filter((l) => num0(l.at) <= now);
  const first = logs.length ? calendarDay(logs.reduce((m, l) => Math.min(m, num0(l.at)), Infinity), tz) : null;
  const r = range(period, today, first);
  const inRange = logs.filter((l) => inR(calendarDay(num0(l.at), tz), r));
  const titles = new Map(items.map((i) => [String(i.id), i]));
  const per = new Map();
  for (const l of inRange) per.set(String(l.itemId), (per.get(String(l.itemId)) ?? 0) + num0(l.minutes));
  const top = [...per.entries()].filter(([, m]) => m > 0).sort((a, b) => b[1] - a[1] || idCmp(a[0], b[0])).slice(0, 5).map(([id, m]) => {
    const i = titles.get(id);
    return { itemId: id, title: i?.title ?? "Deleted title", moment: i?.moment ?? inRange.find((l) => String(l.itemId) === id).moment, minutes: m };
  });
  const end = r[1] > today ? today : r[1];
  const perMoment = {};
  for (const m of MOMENT_ORDER) { const v = sum(inRange.filter((l) => l.moment === m), (l) => num0(l.minutes)); if (v > 0) perMoment[m] = v; }
  return {
    period, range: r, time: hobbyTime(inRange), activeDays: new Set(inRange.map((l) => calendarDay(num0(l.at), tz))).size,
    daysSoFar: Math.max(1, daysBetween(r[0], end) + 1),
    finished: items.filter((i) => finishedBy(i, now) && inR(calendarDay(num0(i.finishedAt), tz), r)).length,
    perMoment, topTitles: top, bestMoment: bestMoment(inRange, tz), highlights: highlights(items, inRange, r, tz, 3, now),
  };
}
