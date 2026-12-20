// @ts-nocheck: exact copy of web/fame.js (imports end in .ts; checked by scripts/web-parity-check.mjs), for the Claude connector (P7-05d, D731).
// P7-05d (T27 achievements, F14 Hall of fame; D730): the phone's achievements (app/.../data/Stats.kt `Achievements`)
// and Hall of fame (ui/screens/Fame.kt), read only, from the title and session rows the page already holds.
// Two numbers are not in those rows: the best streak (it counts the hero's streak freezes, which stay on the phone) and
// "picked a hobby over scrolling" (measured on the phone). For those the page uses what the phone itself reports in
// its status row (`streak.best`, `scrollCatcher.choseHobby`), or says "on your phone" when it has not reported yet.
// An achievement the phone already unlocked stays unlocked here too (the phone keeps them once earned).
// Checked against the phone in CI (test-fixtures/p7-05d/web-cases-4.json; the phone runs P705dFixtureTest).
import { calendarDay as dayOf } from "./dayrules.ts";
import { awake, isImported } from "./imports.ts";

// One day lookup per (zone, time) while the tab is open (as in stats.js): a long history re-renders on every live update.
const days = new Map();
function calendarDay(ms, tz) {
  const k = tz + "|" + ms; let d = days.get(k);
  if (d === undefined) { if (days.size > 100000) days.clear(); d = dayOf(ms, tz); days.set(k, d); }
  return d;
}
const num0 = (v) => (typeof v === "number" && Number.isFinite(v) ? v : 0);

/** The phone's list, in its order (id, emoji, title, description, target). `from` names where the value comes from. */
export const ALL = [
  ["first", "✨", "First step", "Log your first hobby moment", 1, "logs"],
  ["streak3", "🔥", "Warming up", "3-day streak", 3, "streak"],
  ["streak7", "🔥", "On fire", "7-day streak", 7, "streak"],
  ["streak30", "☄️", "Unstoppable", "30-day streak", 30, "streak"],
  ["streak100", "👑", "Legend", "100-day streak", 100, "streak"],
  ["finish1", "🏁", "The end", "Finish your first title", 1, "finished"],
  ["finish10", "🏆", "Completionist", "Finish 10 titles", 10, "finished"],
  ["allsix", "🌈", "Full day", "Enjoy all six moments in one day", 6, "allsix"],
  ["manga50", "📖", "Page turner", "Read 50 manga chapters", 50, "manga"],
  ["manga500", "🥊", "Never give up", "Read 500 manga chapters", 500, "manga"],
  ["car25", "🚗", "Road warrior", "Listen to 25 chapters in the car", 25, "audiobook"],
  ["book3", "🎧", "Story collector", "Finish 3 audiobooks", 3, "finishedAudiobook"],
  ["ebook3", "📚", "Bookworm", "Finish 3 books on your Kobo", 3, "finishedEbook"],
  ["games25", "🎮", "Adventurer", "Play 25 hours of games", 25, "games"],
  ["games100", "⚔️", "Hero of legend", "Play 100 hours of games", 100, "games"],
  ["bed20", "🌙", "Night owl", "Watch 20 bedtime episodes", 20, "bedtime"],
  ["timer60", "⏱️", "Deep focus", "One timed session of an hour or more", 60, "timer"],
  ["scroll10", "🛡️", "Scroll slayer", "Pick a hobby over scrolling 10 times", 10, "scroll"],
  ["critic5", "⭐", "Critic", "Rate 5 finished titles", 5, "rated"],
  ["hours10", "🌱", "Taking it back", "10 hours of hobbies logged", 600, "minutes"],
  ["hours50", "💜", "Scroll-free", "50 hours of hobbies logged", 3000, "minutes"],
  ["hours200", "🌌", "Life well spent", "200 hours of hobbies logged", 12000, "minutes"],
].map(([id, emoji, title, description, target, from]) => ({ id, emoji, title, description, target, from }));

/** Snapshot.units: units of sessions of a type, finishes left out (in list order, like the phone's sumOf). */
function units(logs, type) { let s = 0; for (const l of logs) if (l.type === type && l.kind !== "FINISH") s += num0(l.units); return s; }
function finished(items, type) { return items.filter((i) => i.status === "FINISHED" && (type == null || i.type === type)).length; }
/** Snapshot.maxMomentsInADay: most different moments on one calendar day (phone's time zone). */
function allSix(logs, tz) {
  const per = new Map();
  for (const l of logs) { const d = calendarDay(num0(l.at), tz); if (!per.has(d)) per.set(d, new Set()); per.get(d).add(l.moment); }
  let best = 0; for (const s of per.values()) best = Math.max(best, s.size); return best;
}
/** A whole number the phone reported, or null (not reported, or not a sane count). */
function reported(v) { return typeof v === "number" && Number.isSafeInteger(v) && v >= 0 ? v : null; }

/**
 * The value of every source: from the rows, or from the phone's status for the two phone-only numbers (null = unknown).
 * `status` is the phone's `status/phone` row (or null).
 */
export function values(items, logs, tz, status) {
  // Phase 7 audit F02 (D782): like the phone's Snapshot (P7-08, D720), dormant imported titles never count as finished,
  // and a rating counts only on a title that was not imported. Sessions count as they are (an import writes none).
  const counted = awake(items, logs);
  let minutes = 0; for (const l of logs) minutes += num0(l.minutes);
  let timer = 0; for (const l of logs) if (l.kind === "TIMER") timer = Math.max(timer, num0(l.minutes));
  return {
    logs: logs.length,
    streak: reported(status?.streak?.best),
    finished: finished(counted),
    allsix: allSix(logs, tz),
    manga: units(logs, "MANGA"),
    audiobook: units(logs, "AUDIOBOOK"),
    finishedAudiobook: finished(counted, "AUDIOBOOK"),
    finishedEbook: finished(counted, "EBOOK"),
    games: units(logs, "GAME"),
    bedtime: units(logs, "ANIME") + units(logs, "SERIES"),
    timer,
    scroll: reported(status?.scrollCatcher?.choseHobby),
    rated: counted.filter((i) => i.rating != null && !isImported(i)).length,
    minutes,
  };
}

/** The phone's unlocked list as it reports it ("emoji title" lines), as a set of ids. */
export function phoneUnlocked(status) {
  const lines = Array.isArray(status?.achievements) ? status.achievements.filter((x) => typeof x === "string") : [];
  return new Set(ALL.filter((a) => lines.includes(`${a.emoji} ${a.title}`)).map((a) => a.id));
}

/**
 * Every achievement with its progress (0..1, null when the value is unknown here) and whether it is unlocked
 * (reached here, or unlocked on the phone). Same order as the phone.
 */
export function achievements(items, logs, tz, status) {
  const v = values(items, logs, tz, status);
  const phone = phoneUnlocked(status);
  return ALL.map((a) => {
    const value = v[a.from];
    const reached = value != null && value >= a.target;
    return { ...a, value, progress: value == null ? null : Math.min(1, Math.max(0, value / a.target)), unlocked: reached || phone.has(a.id), phoneOnly: a.from === "streak" || a.from === "scroll" };
  });
}

// Kotlin "%.1f": half-up on the decimal value (an average of whole stars has few decimals, so this is exact enough).
const one = (n) => (Math.round(n * 10 + 1e-9) / 10).toFixed(1);

/**
 * Fame.kt HallOfFameScreen: finished titles (of one moment, or all when [moment] is null), newest finish first
 * (a title without a finish date last; equal dates in the phone's list order), and the line "N finished · average X.X★".
 */
export function hallOfFame(items, moment = null) {
  // Equal finish dates (or none) keep the phone's list order: its database reads titles ORDER BY moment, status,
  // queueOrder, addedAt (Db.kt ItemDao.all; names compared as text), and its sort keeps that order for ties.
  const txt = (a, b) => (a < b ? -1 : a > b ? 1 : 0);
  const done = items.filter((i) => i.status === "FINISHED" && (moment == null || i.moment === moment))
    .sort((a, b) => num0(b.finishedAt ?? 0) - num0(a.finishedAt ?? 0) || txt(String(a.moment), String(b.moment))
      || num0(a.queueOrder) - num0(b.queueOrder) || num0(a.addedAt) - num0(b.addedAt));
  const r = done.map((i) => i.rating).filter((x) => typeof x === "number" && Number.isFinite(x));
  const average = r.length ? r.reduce((a, x) => a + x, 0) / r.length : null;
  return { titles: done, average, line: `${done.length} finished` + (average != null ? ` · average ${one(average)}★` : "") };
}
