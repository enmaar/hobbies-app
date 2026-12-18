// @ts-nocheck: exact copy of web/whatnow.js (imports end in .ts; checked by scripts/web-parity-check.mjs), for the Claude connector (P7-05d, D731).
// P7-05a2 (T8, T9, Smart Home order): the phone's adaptive "What now?" (WhatNow.kt, B22/D75-D76, P4-03/P4-04) and the
// old suggestion (Suggest.kt), pure, for the web. Mood and time are only inputs of the page, never saved. Checked against
// the phone in CI (test-fixtures/p7-05a/web-cases-2.json).
import { parse as parseTags, normalize as normTag } from "./tags.ts";
import { placeOf } from "./places.ts";
import { fraction, defaultMinutes, episodeMinutes as durEpisodeMinutes, whole, episodes as durEpisodes } from "./lengths.ts";

export const TIMES = { M5: [5, "5 min"], M15: [15, "15 min"], M30: [30, "30 min"], H1: [60, "1 h+"] };
export const MOODS = { COZY: ["😌", "Cozy"], INTENSE: ["🔥", "Intense"], LIGHT: ["😂", "Light"], TIRED: ["🥱", "Tired"], NEW: ["✨", "Something new"] };
const MOMENT_ORDER = ["CAR", "QUICK", "KOBO", "DECK", "BIG_SCREEN", "BEDTIME"];
const DAY = 86400000, MATCH = 3.5;
const num0 = (v, d = 0) => (typeof v === "number" && Number.isFinite(v) ? v : d);
const setAside = (i) => ["SOMEDAY", "ABANDONED", "CAUGHT_UP", "ARCHIVED"].includes(placeOf(i));

/** Local clock of a moment in a time zone: hour, minute, weekday (1 = Monday … 7 = Sunday). */
export function local(ms, tz) {
  const f = new Intl.DateTimeFormat("en-US", { timeZone: tz, hour: "2-digit", minute: "2-digit", weekday: "short", hourCycle: "h23" });
  const p = {}; for (const x of f.formatToParts(new Date(ms))) p[x.type] = x.value;
  return { hour: Number(p.hour) % 24, minute: Number(p.minute), dow: ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"].indexOf(p.weekday) + 1 };
}
const weekend = (t) => t.dow === 6 || t.dow === 7;
const floorMod = (a, n) => ((a % n) + n) % n;
// Ids compared exactly (BigInt), like the phone's Long.
const big = (v) => { try { return BigInt(String(v)); } catch { return null; } };
const idLess = (a, b) => { const x = big(a.id), y = big(b.id); return x == null || y == null ? String(a.id) < String(b.id) : x < y; };

/** WhatNow.suggestable (P4-03 D102): moments with a current pick that is not set aside, never the car or an [out] moment. */
export function suggestable(items, out) {
  return [...new Set(items.filter((i) => i.status === "ACTIVE" && !setAside(i) && i.moment !== "CAR" && !out.includes(i.moment)).map((i) => i.moment))];
}

/** WhatNow.isNight: from bedtime (an evening time; otherwise 21:00) until the 04:00 reset. */
export function isNight(t, bedtimeMinutes) {
  const mins = t.hour * 60 + t.minute;
  const bed = bedtimeMinutes != null && bedtimeMinutes >= 18 * 60 ? bedtimeMinutes : 21 * 60;
  return mins < 240 || mins >= bed;
}

export function candidates(items, hidden, t, bedtimeMinutes) {
  const by = new Map();
  for (const i of items) {
    if (i.status !== "ACTIVE" || setAside(i) || i.moment === "CAR" || hidden.includes(i.moment)) continue;
    const cur = by.get(i.moment); if (!cur || idLess(i, cur)) by.set(i.moment, i);
  }
  // groupBy keeps first-seen order of the moments (LinkedHashMap)
  const order = []; for (const i of items) if (by.get(i.moment) && !order.includes(i.moment)) order.push(i.moment);
  const picks = order.map((m) => by.get(m));
  if (!isNight(t, bedtimeMinutes)) return picks;
  const calm = picks.filter((i) => i.moment === "BEDTIME" || i.moment === "KOBO");
  return calm.length ? calm : picks;
}

const PART = (h) => (h >= 5 && h <= 11 ? "in the morning" : h >= 12 && h <= 17 ? "in the afternoon" : h >= 18 && h <= 21 ? "in the evening" : "around this time");
const WHAT = { QUICK: "read some manga", KOBO: "read on your Kobo", DECK: "play on the Steam Deck", BIG_SCREEN: "play on the big screen", BEDTIME: "watch an episode", CAR: "listen in the car" };
export const REASON = {
  BEDTIME: "It's getting late. Get cozy for an episode or two.", BIG_SCREEN: "You've got time. Fire up a game from the shelf.",
  DECK: "Evening at home: perfect for some RPG on the Deck.", QUICK: "A few minutes free? A chapter beats a scroll.",
  KOBO: "Some quiet time? Curl up with your Kobo.", CAR: "On the road? Pick up your audiobook.",
};

/** WhatNow.habitScores: when you usually log each moment (last 60 days, same hour ±1, weekday vs weekend). */
export function habitScores(moments, logs, t, nowMs, tz) {
  const since = nowMs - 60 * DAY; const wk = weekend(t); const score = new Map();
  for (const l of logs) {
    const at = num0(l.at);
    if (at < since || at > nowMs || l.kind === "FINISH" || !moments.includes(l.moment)) continue;
    const lt = local(at, tz);
    const diff = floorMod(lt.hour - t.hour + 12, 24) - 12;
    if (Math.abs(diff) > 1) continue;
    const w = (diff === 0 ? 1 : 0.5) * (weekend(lt) === wk ? 1 : 0.4);
    score.set(l.moment, (score.get(l.moment) ?? 0) + w);
  }
  return score;
}

function clockOrder(t) {
  const h = t.hour;
  if (h >= 21 || h < 4) return ["BEDTIME", "KOBO", "QUICK"];
  if (weekend(t) && h >= 12 && h <= 20) return ["BIG_SCREEN", "DECK", "QUICK"];
  if (h >= 17 && h <= 20) return ["DECK", "BIG_SCREEN", "QUICK"];
  return ["QUICK", "KOBO", "DECK"];
}
const habitReason = (m, t) => `You usually ${WHAT[m]} ${PART(t.hour)}${weekend(t) ? " on weekends" : ""}`;

/** Suggest.stepMinutes / WhatNow.stepNeed: minutes one sitting needs. */
const stepMinutes = (i) => (isShowT(i.type) ? (i.episodeMinutes ?? defaultMinutes(i.type)) : defaultMinutes(i.type));
const isShowT = (t) => t === "ANIME" || t === "SERIES";
export function stepNeed(i) {
  if (i.moment === "BIG_SCREEN") return 60;
  if (i.type === "GAME") return 30;
  if (i.type === "EBOOK") return 15;
  if (isShowT(i.type)) return durEpisodeMinutes(i) ?? defaultMinutes(i.type);
  return stepMinutes(i);
}

function moodPoints(i, m, step, idleDays) {
  const tags = parseTags(i.tags);
  const has = (...t) => t.some((x) => tags.includes(x));
  const own = tags.includes(normTag(MOODS[m][1]));
  switch (m) {
    case "COZY": return has("cozy", "comfort rewatch") || own ? [MATCH, "Nice and cozy"] : has("intense") ? [-1.5, null] : [0, null];
    case "INTENSE": return has("intense") || own ? [MATCH, "Something intense"] : [0, null];
    case "LIGHT": return has("funny", "short", "light") || own ? [MATCH, "Light and easy"] : has("intense", "emotional") ? [-1.5, null] : [0, null];
    case "TIRED": {
      let p = 0;
      if (has("cozy", "comfort rewatch", "short", "funny") || own) p += 2.5;
      if (has("intense")) p -= 3;
      if (step <= 25) p += 1;
      if (step >= 30) p -= 0.5;
      return [p, p > 0 ? "Easy on a tired mind" : null];
    }
    default: { // NEW
      if (own) return [MATCH, "Something fresh"];
      const f = fraction(i);
      const fresh = f != null ? f <= 0 : num0(i.chapter) === 0 && num0(i.episode) === 0 && num0(i.hoursPlayed) <= 0 && num0(i.percent) === 0;
      if (fresh) return [MATCH, "Something fresh"];
      if (idleDays == null || idleDays >= 7) return [MATCH, "Something fresh"];
      if (idleDays <= 1) return [-1.5, null];
      return [0, null];
    }
  }
}

/** WhatNow.almostDone: "Only 2 chapters left" / "Almost done", from your own numbers first, then honest look-ups. */
export function almostDone(i, now) {
  if (i.status === "FINISHED") return null;
  const unit = isShowT(i.type) ? "episode" : "chapter";
  const leftText = (n) => (n != null && n >= 1 && n <= 3 ? `Only ${n} ${unit}${n === 1 ? "" : "s"} left` : null);
  const fracText = (f) => (f != null && f >= Math.fround(0.85) && f < 1 ? "Almost done" : null);
  let ownLeft = null;
  if (i.type === "MANGA" || i.type === "AUDIOBOOK") ownLeft = num0(i.totalChapters) > 0 ? i.totalChapters - num0(i.chapter) : null;
  else if (isShowT(i.type)) {
    const c = typeof i.seasonEpisodes === "string" ? i.seasonEpisodes.split(",").map((s) => { const t = s.trim(); return /^[+-]?\d+$/.test(t) ? Number(t) : null; }).filter((n) => n != null) : [];
    const sum = c.reduce((a, b) => a + b, 0);
    if (c.length && sum > 0) ownLeft = sum - (c.slice(0, Math.max(0, num0(i.season, 1) - 1)).reduce((a, b) => a + b, 0) + num0(i.episode));
  }
  const a = leftText(ownLeft); if (a) return a;
  const ownF = fraction(i);
  const b = fracText(ownF); if (b) return b;
  if (ownLeft != null || ownF != null) return null;
  const L = i.length && typeof i.length === "object" ? i.length : null;
  const ongoing = L?.ongoing === true;
  switch (i.type) {
    case "MANGA": case "AUDIOBOOK": {
      const total = typeof L?.chapters === "number" && L.chapters > 0 && !ongoing ? Math.trunc(L.chapters) : null;
      if (total == null) return null;
      return leftText(total - num0(i.chapter)) ?? fracText(Math.fround(Math.fround(num0(i.chapter)) / Math.fround(total)));
    }
    case "ANIME": case "SERIES": { const s = durEpisodes(i, whole(i, now)).series; return s == null ? null : leftText(s); }
    case "GAME": {
      const inf = whole(i, now); if (!inf) return null;
      if (!inf.manual && inf.confidence === "LOW") return null;
      const w = inf.whole.minutes > 0 ? inf.whole.minutes : null; if (w == null) return null;
      return fracText(Math.fround(num0(i.hoursPlayed) * 60 / w));
    }
    default: return null;
  }
}

/**
 * WhatNow.rank: your current picks ranked for now, each with one or two plain reasons. ask = { time, mood } (keys of
 * TIMES / MOODS, or null). hidden = moments left out (hidden or switched off). tz = the phone's time zone.
 */
export function rank(items, logs, ask, nowMs, tz, hidden = [], bedtimeMinutes = null) {
  const t = local(nowMs, tz);
  const cands = candidates(items, hidden, t, bedtimeMinutes);
  if (!cands.length) return [];
  const habit = habitScores([...new Set(cands.map((i) => i.moment))], logs, t, nowMs, tz);
  const prior = new Map(clockOrder(t).map((m, n) => [m, 1.2 - 0.4 * n]));
  const lastBy = new Map(), recent = new Map();
  for (const l of logs) {
    if (l.kind === "FINISH") continue;
    const k = String(l.itemId), at = num0(l.at);
    if (!lastBy.has(k) || at > lastBy.get(k)) lastBy.set(k, at);
    if (at >= nowMs - 3 * DAY && at <= nowMs) recent.set(k, (recent.get(k) ?? 0) + 1);
  }
  const out = cands.map((i) => {
    const parts = [];
    const h = habit.get(i.moment) ?? 0;
    parts.push([Math.min(h, 8) * 0.4, h >= 3 ? habitReason(i.moment, t) : null]);
    parts.push([prior.get(i.moment) ?? 0, null]);
    const lasts = [lastBy.get(String(i.id)), i.lastActivityAt].filter((x) => typeof x === "number");
    const last = lasts.length ? Math.max(...lasts) : null;
    const idleDays = last != null ? Math.trunc((nowMs - last) / DAY) : null;
    const step = stepNeed(i);
    if (ask?.time) {
      const tm = TIMES[ask.time][0], label = TIMES[ask.time][1].replace(/\+$/, "");
      parts.push(step * 4 <= tm * 5 ? [2, `Fits ${label}`] : step * 4 <= tm * 7 ? [-1, null] : [-4, null]);
    }
    if (ask?.mood) parts.push(moodPoints(i, ask.mood, step, idleDays));
    if (ask?.mood !== "NEW" && (recent.get(String(i.id)) ?? 0) > 0) parts.push([1, "You're on a roll"]);
    const ad = almostDone(i, nowMs); if (ad) parts.push([1.5, ad]);
    if (idleDays != null && idleDays >= 14 && ask?.mood !== "NEW") parts.push([0.3, "Been a while. Pick it back up?"]);
    const score = parts.reduce((a, p) => a + p[0], 0);
    // sortedByDescending is stable: equal points keep their order.
    const reasons = [...new Set(parts.filter((p) => p[0] > 0 && p[1] != null).map((p, n) => [p, n]).sort((a, b) => b[0][0] - a[0][0] || a[1] - b[1]).map(([p]) => p[1]))].slice(0, 2);
    return { item: i, moment: i.moment, score, reasons: reasons.length ? reasons : [REASON[i.moment]] };
  });
  return out.sort((a, b) => b.score - a.score || MOMENT_ORDER.indexOf(a.moment) - MOMENT_ORDER.indexOf(b.moment));
}

/** Suggest.pickOrNull: the pre-B22 suggestion over exactly [moments] (never the car); null when nothing fits. */
export function pickOrNull(moments, logs, nowMs, tz) {
  const cands = moments.filter((m) => m !== "CAR");
  if (!cands.length) return null;
  const t = local(nowMs, tz);
  const score = habitScoresLearned(cands, logs, t, nowMs, tz);
  let best = null; for (const [m, v] of score) if (best == null || v > best[1]) best = [m, v];
  if (best && best[1] >= 3) return { moment: best[0], reason: `You usually ${WHAT[best[0]]} ${PART(t.hour)}${weekend(t) ? " on weekends" : ""}.`, learned: true };
  const order = clockOrder(t);
  const m = order.find((x) => cands.includes(x)) ?? cands[0] ?? order[0];
  return { moment: m, reason: REASON[m], learned: false };
}
// Suggest.learned counts logs up to any time (no "not after now" check), unlike WhatNow.habitScores.
function habitScoresLearned(moments, logs, t, nowMs, tz) {
  const since = nowMs - 60 * DAY; const wk = weekend(t); const score = new Map();
  for (const l of logs) {
    const at = num0(l.at);
    if (at < since || l.kind === "FINISH" || !moments.includes(l.moment)) continue;
    const lt = local(at, tz);
    const diff = floorMod(lt.hour - t.hour + 12, 24) - 12;
    if (Math.abs(diff) > 1) continue;
    score.set(l.moment, (score.get(l.moment) ?? 0) + (diff === 0 ? 1 : 0.5) * (weekend(lt) === wk ? 1 : 0.4));
  }
  return score;
}

/** WhatNow.quickPick: the one-tap pick (Continue bar, Smart Home order). null when nothing can be suggested. */
export function quickPick(items, logs, smart, out, bedtimeMinutes, nowMs, tz) {
  if (!smart) return pickOrNull(suggestable(items, out), logs, nowMs, tz);
  const top = rank(items, logs, {}, nowMs, tz, out, bedtimeMinutes)[0];
  if (!top) return null;
  return { moment: top.moment, reason: top.reasons.join(" · ").replace(/\.+$/, "") + ".", learned: true };
}

/** WhatNow.bedtimeOf: bedtime in minutes when the bedtime routine is on, else null. */
// The phone's defaults when the row doesn't say: bedtime on, 22:30 (Prefs.kt Settings).
export const bedtimeOf = (prefs) => ((typeof prefs?.bedtimeEnabled === "boolean" ? prefs.bedtimeEnabled : true)
  ? Math.trunc(num0(prefs?.bedtimeHour, 22)) * 60 + Math.trunc(num0(prefs?.bedtimeMinute, 30)) : null);

/** Suggest.nextStep / story: "Chapter 732 · about 6 min". */
export function nextStep(i) {
  switch (i.type) {
    case "MANGA": case "AUDIOBOOK": return `Chapter ${num0(i.chapter) + 1}`;
    case "ANIME": case "SERIES": {
      const c = typeof i.seasonEpisodes === "string" ? i.seasonEpisodes.split(",").map((s) => { const t = s.trim(); return /^[+-]?\d+$/.test(t) ? Number(t) : null; }).filter((n) => n != null) : [];
      const s = num0(i.season, 1), e = num0(i.episode);
      const inSeason = c[s - 1] != null && c[s - 1] > 0 ? c[s - 1] : null;
      return inSeason != null && e >= inSeason && s < c.length ? `S${s + 1} E1` : `S${s} E${e + 1}`;
    }
    case "EBOOK": return num0(i.percent) === 0 ? "Start reading" : `${i.percent}% read`;
    default: return num0(i.hoursPlayed) <= 0 ? "First session" : hours(num0(i.hoursPlayed));
  }
}
function hours(h) {
  if (h <= 0) return "Not started";
  const whole = Math.trunc(h), mins = Math.round((h - whole) * 60);
  return whole === 0 ? `${mins}m played` : mins === 0 ? `${whole}h played` : `${whole}h ${mins}m played`;
}
export function story(i) {
  const step = isShowT(i.type) ? (i.episodeMinutes ?? defaultMinutes(i.type)) : defaultMinutes(i.type);
  if (i.type === "GAME") return `${nextStep(i)} · pick up where you left off`;
  if (i.type === "EBOOK") return `${nextStep(i)} · about ${step} min a session`;
  return `${nextStep(i)} · about ${step} min`;
}
