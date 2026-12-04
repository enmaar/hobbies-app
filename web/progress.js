// B04a: the one progression contract, web side. Same rules as the phone (app/.../data/ProgressRules.kt) and the
// Claude connector (supabase/functions/hobbies-mcp/progress.ts), checked against the same shared cases
// (test-fixtures/b04a/progression-rules.json, scripts/progression-check.mjs in CI). Pure: no saving, no clock.
import { gameDay } from "./dayrules.js";

export const MAX_STEP = 10000;
export const MAX_REPORTED_MINUTES = 24 * 60;
export const DOUBLE_TAP_MS = 600;
export const DEFAULT_MINUTES = { AUDIOBOOK: 30, MANGA: 6, EBOOK: 20, GAME: 60, ANIME: 24, SERIES: 45 };

export const defaultStep = (type) => (type === "EBOOK" ? 5 : 1);

/** Estimated minutes per unit: 4 per e-book percent (20 per +5%), the episode length per episode. */
export function minutesPerUnit(i) {
  if (i.type === "SERIES" || i.type === "ANIME") return i.episodeMinutes ?? DEFAULT_MINUTES[i.type];
  if (i.type === "EBOOK") return Math.trunc(DEFAULT_MINUTES.EBOOK / 5);
  return DEFAULT_MINUTES[i.type];
}

const seasonCounts = (i) => (i.seasonEpisodes || "").split(",").map((s) => parseInt(s.trim(), 10)).filter((n) => !Number.isNaN(n));

export function stepForward(i, step) {
  const whole = Math.max(1, Math.trunc(step));
  const u = { ...i };
  switch (i.type) {
    case "AUDIOBOOK": case "MANGA": u.chapter = i.chapter + whole; break;
    case "EBOOK": u.percent = Math.min(100, i.percent + whole); if (i.totalMinutes != null) u.minutesLeft = Math.trunc(i.totalMinutes * (100 - u.percent) / 100); break;
    case "GAME": u.hoursPlayed = i.hoursPlayed + step; break;
    default:
      for (let n = 0; n < whole; n++) {
        const c = seasonCounts(u), inS = c[u.season - 1] > 0 ? c[u.season - 1] : null;
        if (inS != null && u.episode >= inS && u.season < c.length) { u.season += 1; u.episode = 1; } else u.episode += 1;
      }
  }
  return u;
}

const valid = (x) => typeof x === "number" && Number.isFinite(x) && x > 0 && x <= MAX_STEP;

/** +1 / log_progress. Returns { after, log } or { refused: reason }. The log has no id yet. */
export function plus(i, amount, now, reportedMinutes = null) {
  const step = amount ?? defaultStep(i.type);
  if (!valid(step)) return { refused: "INVALID" };
  if (reportedMinutes != null && !(typeof reportedMinutes === "number" && Number.isFinite(reportedMinutes) && reportedMinutes >= 1 && reportedMinutes <= MAX_REPORTED_MINUTES)) return { refused: "INVALID" };
  const whole = Math.max(1, Math.trunc(step));
  const moved = stepForward(i, step);
  const units = i.type === "GAME" ? step : i.type === "EBOOK" ? Math.max(0, moved.percent - i.percent) : whole;
  if (units <= 0) return { refused: "AT_END" };
  const minutes = reportedMinutes != null ? Math.trunc(reportedMinutes) : Math.max(1, Math.trunc(minutesPerUnit(i) * units));
  const after = { ...moved, lastActivityAt: now, startedAt: i.startedAt ?? now };
  return { after, log: { itemId: i.id, moment: i.moment, type: i.type, at: now, minutes, units, kind: "PLUS" } };
}

/** Finishing: once only; never starts anything by itself. */
export function finish(i, now) {
  if (i.status === "FINISHED") return { refused: "ALREADY_FINISHED" };
  const after = { ...i, status: "FINISHED", finishedAt: now, percent: i.type === "GAME" ? Math.max(i.percent, 100) : i.percent };
  return { after, log: { itemId: i.id, moment: i.moment, type: i.type, at: now, minutes: 0, units: 0, kind: "FINISH" } };
}

/** First of Up next, only when the finished title was the pick and no other pick exists; promoted when asked. */
export function nextAfterFinish(before, all, promote, now) {
  if (before.status !== "ACTIVE") return null;
  if (all.some((x) => x.moment === before.moment && x.status === "ACTIVE" && x.id !== before.id)) return null;
  const next = all.filter((x) => x.moment === before.moment && x.status === "UP_NEXT" && x.id !== before.id)
    .sort((a, b) => a.queueOrder - b.queueOrder || a.addedAt - b.addedAt)[0];
  if (!next) return null;
  return promote ? { ...next, status: "ACTIVE", startedAt: next.startedAt ?? now } : next;
}

/** The web and Claude start the next title after finishing, except at Bedtime (it waits first in Up next). */
export const promotesOnFinish = (moment) => moment !== "BEDTIME";

/** Daily goal: different moments with any log on the current game day (04:00 to 04:00) in [tz]. */
export function momentsToday(logs, tz, now) {
  // B04b: tz may be a zone name or a function giving the zone at a moment (the hero's zone history, see dayrules zoneAt).
  const at = typeof tz === "function" ? tz : () => tz;
  const today = gameDay(now, at(now));
  return new Set(logs.filter((l) => gameDay(l.at, at(l.at)) === today).map((l) => l.moment)).size;
}

export const isDoubleTap = (previous, now) => previous != null && now - previous >= 0 && now - previous < DOUBLE_TAP_MS;
