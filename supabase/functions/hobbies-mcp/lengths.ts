// @ts-nocheck: exact copy of web/lengths.js (imports end in .ts; checked by scripts/web-parity-check.mjs), for the Claude connector (P7-05d, D731).
// P7-05a2 (T6 show only): the phone's length and time-left rules (Length.kt Durations, Progress.fraction, B20/P4-04), for
// showing them on the web. Read only: the web never writes `length` (a nested LengthEstimate the phone reads strictly
// and that feeds rewards); editing it is Wave B. Checked against the phone in CI (test-fixtures/p7-05a/web-cases-2.json).
const DEFAULT_MINUTES = { AUDIOBOOK: 30, MANGA: 6, EBOOK: 20, GAME: 60, ANIME: 24, SERIES: 45 };
export const defaultMinutes = (type) => DEFAULT_MINUTES[type] ?? 30;
const STALE_DAYS = 180, DAY = 86400000, MANUAL = "manual";
const MANGA = [6, 4, 8], BOOK_CH = [30, 20, 40];
const f32 = Math.fround;
const int = (v) => (typeof v === "number" && Number.isFinite(v) ? Math.trunc(v) : null);
const num0 = (v, d = 0) => (typeof v === "number" && Number.isFinite(v) ? v : d);
const round = (x) => Math.round(x); // Kotlin roundToInt: halves go up, like Math.round
const isShow = (i) => i.type === "ANIME" || i.type === "SERIES";

/** Kotlin String.toIntOrNull of a trimmed piece (ASCII digits, optional sign, 32-bit range). */
function toIntOrNull(s) {
  const t = s.trim();
  if (!/^[+-]?\d+$/.test(t)) return null;
  const n = Number(t);
  return n >= -2147483648 && n <= 2147483647 ? n : null;
}

/** The length the phone reads from a title's `length` (missing or not an object: none). */
export function lengthOf(i) {
  const l = i?.length;
  if (l == null || typeof l !== "object" || Array.isArray(l)) return null;
  const list = Array.isArray(l.episodes) && l.episodes.every((x) => Number.isInteger(x)) ? l.episodes : null;
  return {
    minutes: int(l.minutes) ?? 0, low: int(l.low), high: int(l.high), source: typeof l.source === "string" ? l.source : "",
    confidence: typeof l.confidence === "string" ? l.confidence : "", at: num0(l.at), ongoing: l.ongoing === true ? true : l.ongoing === false ? false : null,
    note: typeof l.note === "string" ? l.note : null, episodes: list, planned: int(l.planned), episodeMinutes: int(l.episodeMinutes), chapters: int(l.chapters),
  };
}
const isSet = (e) => e != null && e.minutes > 0 && e.source.trim() !== "";
const isManual = (e) => isSet(e) && e.source === MANUAL;
const confidenceOf = (s) => (["HIGH", "MEDIUM", "LOW"].includes(s) ? s : "LOW");

/** Item.seasonCounts: the readable numbers of "12,12,24" (zero and negative kept, unreadable dropped). */
export const itemSeasonCounts = (i) => (typeof i.seasonEpisodes === "string" ? i.seasonEpisodes.split(",").map(toIntOrNull).filter((n) => n != null) : []);
/** ProgressView.bySeason: per season by position; empty, "?", zero or unreadable = unknown (null). */
export const bySeason = (s) => (typeof s === "string" && s.trim() !== "" ? s.split(",").map((p) => { const n = toIntOrNull(p); return n != null && n > 0 ? n : null; }) : []);
const episodesThisSeason = (i) => { const c = itemSeasonCounts(i)[num0(i.season, 1) - 1]; return c != null && c > 0 ? c : null; };

/** Progress.fraction (0..1, in the phone's 32-bit float arithmetic), or null when the total is unknown. */
export function fraction(i) {
  const ch = num0(i.chapter), pct = num0(i.percent);
  let f = null;
  switch (i.type) {
    case "AUDIOBOOK":
      if (i.minutesLeft != null && num0(i.totalMinutes) > 0) f = f32(1 - f32(f32(i.minutesLeft) / f32(i.totalMinutes)));
      else if (num0(i.totalChapters) > 0) f = f32(f32(ch) / f32(i.totalChapters));
      break;
    case "MANGA": if (num0(i.totalChapters) > 0) f = f32(f32(ch) / f32(i.totalChapters)); break;
    case "EBOOK": f = f32(f32(pct) / 100); break;
    case "GAME": f = pct > 0 ? f32(f32(pct) / 100) : null; break;
    default: {
      const c = itemSeasonCounts(i); const sum = c.reduce((a, b) => a + b, 0);
      if (c.length && sum > 0) { const w = c.slice(0, Math.max(0, num0(i.season, 1) - 1)).reduce((a, b) => a + b, 0) + num0(i.episode); f = f32(f32(w) / f32(sum)); }
      else { const t = episodesThisSeason(i); f = t != null ? f32(f32(num0(i.episode)) / f32(t)) : null; }
    }
  }
  return f == null ? null : Math.min(f32(1), Math.max(0, f));
}

const span = (minutes, low = null, high = null) => ({ minutes, low: Math.min(low ?? minutes, minutes), high: Math.max(high ?? minutes, minutes) });
const scaled = (s, f) => ({ minutes: round(s.minutes * f), low: round(s.low * f), high: round(s.high * f) });
const isRange = (s) => s.high - s.low >= Math.max(30, Math.trunc(s.minutes / 10));

export function serviceName(s) {
  return { igdb: "IGDB", rawg: "RAWG", anilist: "AniList", tvmaze: "TVmaze", listen: "Listen", openlibrary: "Open Library", googlebooks: "Google Books", pages: "page count", steam: "Steam" }[s] ?? null;
}
function sourceLabel(e) {
  if (e.source === MANUAL) return "your own estimate";
  if (e.source === "igdb") return "IGDB time to beat";
  if (e.source === "rawg") return "RAWG average playtime";
  if (e.source === "pages") return "from the page count" + (e.note != null ? ` (${e.note})` : "");
  return serviceName(e.source) ?? e.source;
}

const seasonCounts = (i) => { const own = bySeason(i.seasonEpisodes); if (own.length) return own; const l = lengthOf(i)?.episodes; return l && l.length && l.every((x) => x > 0) ? l : []; };
const yourCounts = (i) => bySeason(i.seasonEpisodes).length > 0;
export const episodeMinutes = (i) => { const own = int(i.episodeMinutes); if (own != null && own > 0) return own; const l = lengthOf(i)?.episodeMinutes; return l != null && l >= 1 && l <= 600 ? l : null; };
export const chapters = (i) => { const own = int(i.totalChapters); if (own != null && own > 0) return own; const l = lengthOf(i)?.chapters; return l != null && l > 0 ? l : null; };
const info = (whole, source, confidence, manual, stale, ongoing, soFar = false) => ({ whole, source, confidence, manual, stale, ongoing, soFar });

/** Durations.whole: what is known about the whole length, or null. */
export function whole(i, now) {
  const L = lengthOf(i);
  const est = isSet(L) ? L : null;
  const meta = L && L.source.trim() !== "" && L.source !== MANUAL ? L : null;
  const stale = meta != null && meta.at > 0 && now - meta.at > STALE_DAYS * DAY;
  const ongoing = L?.ongoing === true;
  const soFar = isShow(i) && ongoing && !yourCounts(i) && L?.planned == null;
  const stored = (e) => info(span(e.minutes, e.low, e.high), sourceLabel(e), confidenceOf(e.confidence), isManual(e), stale && !isManual(e), ongoing, soFar && !isManual(e));
  if (est && isManual(est)) return stored(est);
  const pct = num0(i.percent), hp = num0(i.hoursPlayed);
  switch (i.type) {
    case "GAME":
      if (est) return stored(est);
      if (pct >= 5 && pct <= 99 && hp > 0) return info(span(round(hp * 60 / (pct / 100))), "from your playtime and %", "MEDIUM", false, false, false);
      return null;
    case "AUDIOBOOK":
      if (num0(i.totalMinutes) > 0) return info(span(i.totalMinutes), i.linkSource === "listen" ? "from Listen" : "the length you entered", "HIGH", false, false, false);
      if (est) return stored(est);
      if (num0(i.totalChapters) > 0) { const c = i.totalChapters; return info(span(c * BOOK_CH[0], c * BOOK_CH[1], c * BOOK_CH[2]), `${c} chapters × about ${BOOK_CH[0]} min`, "LOW", false, false, false); }
      return null;
    case "EBOOK":
      if (num0(i.totalMinutes) > 0) return info(span(i.totalMinutes), "from your reading time", "MEDIUM", false, false, false);
      return est ? stored(est) : null;
    case "MANGA": {
      const total = chapters(i);
      if (total == null) return est ? stored(est) : null;
      return info(span(total * MANGA[0], total * MANGA[1], total * MANGA[2]), `${total} chapters × about ${MANGA[0]} min`, "LOW", false, stale, ongoing);
    }
    default: {
      const counts = seasonCounts(i);
      if (!counts.length || counts.some((c) => c == null)) return est ? stored(est) : null;
      const aired = counts.reduce((a, b) => a + b, 0);
      const planned = !yourCounts(i) && L?.planned != null && L.planned >= aired ? L.planned : null;
      const eps = planned ?? aired;
      const per = episodeMinutes(i);
      const m = eps * (per ?? defaultMinutes(i.type));
      const svc = (est?.source != null ? serviceName(est.source) : null) ?? (typeof i.source === "string" ? serviceName(i.source) : null);
      const src = svc ? ` (${svc})` : "";
      return per != null ? info(span(m), `${eps} episodes × ${per} min${src}`, "HIGH", false, stale, ongoing, soFar)
        : info(span(m, round(m * 0.8), round(m * 1.2)), `${eps} episodes × about ${defaultMinutes(i.type)} min`, "MEDIUM", false, stale, ongoing, soFar);
    }
  }
}

/** Durations.episodes: episodes left this season, in the series, and to catch up (shows). */
export function episodes(i, inf = whole(i, 0)) {
  const counts = seasonCounts(i);
  const s = Math.max(1, num0(i.season, 1)), e = Math.max(0, num0(i.episode));
  const before = counts.slice(0, s - 1);
  const watched = counts.length >= s - 1 && before.every((c) => c != null) ? before.reduce((a, b) => a + b, 0) + e : null;
  const total = counts.length && counts.every((c) => c != null) ? counts.reduce((a, b) => a + b, 0) : null;
  const ongoing = inf?.ongoing === true;
  const lookedUp = !yourCounts(i);
  const L = lengthOf(i);
  const planned = lookedUp && L?.planned != null && (total == null || L.planned >= total) ? L.planned : null;
  const c = counts[s - 1];
  const season = c != null ? Math.max(0, c - e) : null;
  let series;
  if (watched == null) series = null;
  else if (ongoing && lookedUp) series = planned != null ? Math.max(0, planned - watched) : null;
  else { const t = planned ?? total; series = t != null ? Math.max(0, t - watched) : null; }
  const airedList = L?.episodes && L.episodes.length && L.episodes.every((x) => x > 0) ? L.episodes : null;
  const aired = airedList ? airedList.reduce((a, b) => a + b, 0) : null;
  const catchUp = ongoing && aired != null && watched != null ? Math.max(0, aired - watched) : null;
  return { season, series, catchUp, ongoing };
}

const none = () => ({ left: null, season: null, series: null, catchUp: null, pastEstimate: false });
const only = (left) => ({ ...none(), left });

/** Durations.left: time left by meaning (whole title; shows: season, series, catch-up). */
export function left(i, now) {
  if (i.status === "FINISHED") return none();
  const inf = whole(i, now); const w = inf?.whole ?? null;
  const pct = num0(i.percent), ch = num0(i.chapter);
  switch (i.type) {
    case "GAME": {
      if (!w) return none();
      if (pct >= 1 && pct <= 99) return only(scaled(w, 1 - pct / 100));
      if (pct >= 100) return only(span(0));
      const played = round(num0(i.hoursPlayed) * 60);
      if (played >= w.minutes) return { ...none(), pastEstimate: true };
      return only({ minutes: w.minutes - played, low: Math.max(0, w.low - played), high: Math.max(0, w.high - played) });
    }
    case "AUDIOBOOK":
      if (i.minutesLeft != null && num0(i.totalMinutes) > 0) return only(span(Math.max(0, i.minutesLeft)));
      if (!w) return none();
      if (num0(i.totalChapters) > 0) return only(scaled(w, Math.min(1, Math.max(0, 1 - ch / i.totalChapters))));
      return ch === 0 ? only(w) : none();
    case "EBOOK":
      if (i.minutesLeft != null) return only(span(Math.max(0, i.minutesLeft)));
      return w ? only(scaled(w, Math.min(1, Math.max(0, 1 - pct / 100)))) : none();
    case "MANGA": {
      const total = chapters(i);
      if (!w) return none();
      if (total != null) return only(scaled(w, Math.max(0, total - ch) / total));
      return ch === 0 ? only(w) : none();
    }
    default: return episodesLeft(i, inf);
  }
}

function episodesLeft(i, inf) {
  const ep = episodes(i, inf);
  const counts = seasonCounts(i);
  const L = lengthOf(i);
  const all = counts.length && counts.every((c) => c != null) ? counts.reduce((a, b) => a + b, 0) : null;
  const wholeEps = (!yourCounts(i) && L?.planned != null && (all == null || L.planned >= all) ? L.planned : null) ?? all;
  const per = episodeMinutes(i);
  const dm = defaultMinutes(i.type);
  const openEnded = inf?.manual === true && ep.ongoing && !yourCounts(i) && L?.planned == null;
  if (openEnded) {
    const epSpan = (n) => (per != null ? span(n * per) : (() => { const m = n * dm; return span(m, round(m * 0.8), round(m * 1.2)); })());
    const before = counts.slice(0, Math.max(1, num0(i.season, 1)) - 1);
    const watched = before.every((c) => c != null) ? before.reduce((a, b) => a + b, 0) + Math.max(0, num0(i.episode)) : null;
    const seriesLeft = watched != null ? span(Math.max(0, inf.whole.minutes - watched * (per ?? dm))) : null;
    const season = ep.season != null ? epSpan(ep.season) : null, catchUp = ep.catchUp != null ? epSpan(ep.catchUp) : null;
    return { left: seriesLeft ?? catchUp ?? season, season, series: seriesLeft, catchUp, pastEstimate: false };
  }
  const perManual = inf?.manual === true && wholeEps != null && wholeEps > 0 ? inf.whole.minutes / wholeEps : null;
  const sp = (n) => (perManual != null ? span(round(n * perManual)) : per != null ? span(n * per) : (() => { const m = n * dm; return span(m, round(m * 0.8), round(m * 1.2)); })());
  const season = ep.season != null ? sp(ep.season) : null, series = ep.series != null ? sp(ep.series) : null, catchUp = ep.catchUp != null ? sp(ep.catchUp) : null;
  if (inf != null && inf.manual && perManual == null) {
    const f = fraction(i); const s = Math.max(1, num0(i.season, 1));
    return { left: f != null ? scaled(inf.whole, 1 - f) : s === 1 && num0(i.episode) <= 0 ? inf.whole : null, season, series: null, catchUp, pastEstimate: false };
  }
  return { left: series ?? catchUp ?? season, season, series, catchUp, pastEstimate: false };
}

/** Durations.fmt: 5-minute steps under an hour, half hours under 10 hours, whole hours above. */
export function fmt(m) {
  if (m < 60) return `${Math.min(55, Math.max(5, round(m / 5) * 5))} min`;
  if (m < 600) { const h = round(m / 30) / 2; return `${h % 1 === 0 ? h.toFixed(0) : h.toFixed(1)} h`; }
  return `${round(m / 60)} h`;
}
/** Durations.text: "about 25 h", "20–30 h", "45 min". */
export function text(s) {
  if (!isRange(s)) return `about ${fmt(s.minutes)}`;
  const lo = fmt(s.low), hi = fmt(s.high);
  if (lo.endsWith(" h") && hi.endsWith(" h")) return `${lo.slice(0, -2)}–${hi}`;
  if (lo.endsWith(" min") && hi.endsWith(" min")) return `${lo.slice(0, -4)}–${hi}`;
  return `${lo}–${hi}`;
}

/** LibraryQuery.totalMinutes / length: the whole length for the Library (a show airing without a plan: unknown). */
export const totalMinutes = (i) => { const w = whole(i, 0); return w && !w.soFar && w.whole.minutes > 0 ? w.whole.minutes : null; };
export function lengthGroup(i) {
  const m = totalMinutes(i);
  if (m == null) return "UNKNOWN";
  return m < 300 ? "SHORT" : m <= 1200 ? "MEDIUM" : "LONG";
}
export const LENGTH_LABEL = { SHORT: "Short · under 5 h", MEDIUM: "Medium · 5–20 h", LONG: "Long · 20 h +", UNKNOWN: "Unknown length" };

// Phone LengthText.of (Length.kt), without the pace lines (finish date, why): the length line, the source line and time
// left by meaning, so catch-up time on a show still airing is never shown as time to finish it (C03).
export const CONFIDENCE_LABEL = { HIGH: "reliable", MEDIUM: "fair estimate", LOW: "rough guess" };
const cap = (s) => (s ? s[0].toUpperCase() + s.slice(1) : s);
export const leftText = (sp) => (sp.high <= 0 ? "nothing left" : text(sp));
const sameSpan = (a, b) => a && b && a.minutes === b.minutes && a.low === b.low && a.high === b.high;
export function lines(i, now) {
  const info = whole(i, now), tl = left(i, now);
  const show = i.type === "SERIES" || i.type === "ANIME";
  const length = info ? cap(text(info.whole)) + (info.soFar ? " aired so far" : show ? " in all" : "") : "Length unknown";
  const source = info ? [info.source, CONFIDENCE_LABEL[info.confidence] ?? "rough guess", info.stale ? "may be out of date" : null, info.ongoing ? "still running" : null].filter((x) => x != null).join(" · ") : null;
  const out = [];
  if (i.status !== "FINISHED") {
    if (show) {
      if (tl.season) out.push("This season: " + leftText(tl.season));
      if (tl.series && !sameSpan(tl.series, tl.season)) out.push("Whole series: " + leftText(tl.series));
      if (tl.catchUp) out.push("Catch up to the latest episode: " + leftText(tl.catchUp));
      if (!out.length && tl.left) out.push("Time left: " + leftText(tl.left));
    } else if (tl.left) out.push("Time left: " + leftText(tl.left));
    if (tl.pastEstimate) out.push("Played longer than the estimate");
  }
  return { length, source, left: out };
}
