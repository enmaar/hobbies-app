// P7-05a2 boundary worlds for web-cases-2.json (run generate-2.mjs, not this file). Each world has its own titles and
// sessions, built so the edges of a rule sit on both sides: night from bedtime or 21:00 until 04:00, the clock order's
// hour edges, weekday/weekend habit weights, the 60-day window, the "usually" threshold of 3, set-aside and lowest-id
// current picks, time-fit and tired step edges, idle 7/14 days, "3 left" / 85 %, stale lengths, ranges, past the
// estimate, calendar days around midnight, 04:00 and summer time, and ties in Stats. Titles are made up.
const MIN = 60000, H = 60 * MIN, D = 24 * H;

/** Epoch ms of a wall-clock time in [tz] (tries the zone's possible offsets; the first that reads back right wins). */
export function wall(tz, y, mo, d, h, mi = 0) {
  const f = new Intl.DateTimeFormat("en-CA", { timeZone: tz, year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", hourCycle: "h23" });
  const want = `${y}-${String(mo).padStart(2, "0")}-${String(d).padStart(2, "0")} ${String(h).padStart(2, "0")}:${String(mi).padStart(2, "0")}`;
  for (const off of [0, 1, 2, -1, 3, -2]) {
    const ms = Date.UTC(y, mo - 1, d, h - off, mi);
    const p = {}; for (const x of f.formatToParts(new Date(ms))) p[x.type] = x.value;
    if (`${p.year}-${p.month}-${p.day} ${p.hour}:${p.minute}` === want) return ms;
  }
  throw new Error("no such wall time " + want);
}

const it = (id, title, type, moment, status, x = {}) => ({ id, title, type, moment, status, queueOrder: 0, addedAt: 1700000000000 + id, chapter: 0, percent: 0, hoursPlayed: 0, season: 1, episode: 0, ...x });

export function worlds({ L, N, S, B, tz }) {
  const at = (...a) => wall(tz, ...a);
  const lengthCase = (i, now) => {
    const l = L.left(i, now);
    return { id: i.id, whole: L.whole(i, now), left: { ...l, text: l.left ? L.text(l.left) : null },
      episodes: (i.type === "ANIME" || i.type === "SERIES") ? L.episodes(i, L.whole(i, now)) : null,
      group: L.lengthGroup(i), fraction: L.fraction(i), almostDone: N.almostDone(i, now), lines: L.lines(i, now) };
  };
  const out = [];

  // ---- What now edges: Thu 2026-12-10 / Sat 2026-12-12 / Sun 2026-12-13, Brussels winter time.
  const variants = [
    { name: "what now A", ep: 19, idle: 7, mangaCh: 17, ebook: 85 },
    { name: "what now B", ep: 18, idle: 14, mangaCh: 16, ebook: 84 },
    { name: "what now C", ep: 25, idle: 6, mangaCh: 17, ebook: 85 },
    { name: "what now D", ep: 26, idle: 13, mangaCh: 16, ebook: 84 },
    { name: "what now E", ep: 27, idle: 15, mangaCh: 17, ebook: 85 },
  ];
  const base = at(2026, 12, 10, 12, 0);
  for (const [n, v] of variants.entries()) {
    const items = [
      it(302, "Deck Two", "GAME", "DECK", "ACTIVE", { hoursPlayed: 5, percent: 30 }),
      it(301, "Deck One", "GAME", "DECK", "ACTIVE", { hoursPlayed: 0 }), // lower id, listed second: the current pick
      it(305, "Quick Aside", "MANGA", "QUICK", "ACTIVE", { shelf: "CAUGHT_UP", chapter: 50, totalChapters: 51 }), // set aside
      it(306, "Quick Manga", "MANGA", "QUICK", "ACTIVE", { chapter: v.mangaCh, totalChapters: 20, tags: "funny" }),
      it(310, "Kobo Book", "EBOOK", "KOBO", "ACTIVE", { percent: v.ebook, tags: "cozy" }),
      it(320, "Shelf Game", "GAME", "BIG_SCREEN", "ACTIVE", { hoursPlayed: 26, length: { minutes: 1800, source: "rawg", confidence: "LOW", at: base } }),
      it(330, "Night Show", "SERIES", "BEDTIME", "ACTIVE", { season: 1, episode: 3, seasonEpisodes: "10", episodeMinutes: v.ep, tags: n % 2 ? "intense" : "cozy", lastActivityAt: base - v.idle * D }),
      it(340, "Car Book", "AUDIOBOOK", "CAR", "ACTIVE", { chapter: 2, totalChapters: 10 }),
    ];
    let id = 5000 + n * 100;
    const log = (itemId, moment, type, ms, minutes = 30, kind = "PLUS", units = 1) => ({ id: id++, itemId, moment, type, at: ms, minutes, units, kind });
    const logs = [
      // DECK at 19:10: two weekday evenings this week + one 59 days back = exactly 3; one 62 days back is outside.
      log(301, "DECK", "GAME", at(2026, 12, 8, 19, 10), 60), log(301, "DECK", "GAME", at(2026, 12, 9, 19, 10), 60),
      log(301, "DECK", "GAME", at(2026, 10, 12, 19, 10), 60), log(301, "DECK", "GAME", at(2026, 10, 9, 19, 10), 60), // 59 and 62 days back
      // QUICK around noon: weekend and weekday, same hour and one hour off (weights 1, 0.5 × 1 or 0.4).
      log(306, "QUICK", "MANGA", at(2026, 12, 5, 12, 10), 6), log(306, "QUICK", "MANGA", at(2026, 12, 6, 12, 20), 6),
      log(306, "QUICK", "MANGA", at(2026, 12, 9, 12, 30), 6), log(306, "QUICK", "MANGA", at(2026, 12, 8, 11, 40), 6),
      log(306, "QUICK", "MANGA", at(2026, 12, 7, 13, 5), 6),
      // KOBO late evenings; BEDTIME at the idle edge; a finish that never counts; a session in the future.
      log(310, "KOBO", "EBOOK", at(2026, 12, 7, 21, 30), 20, "PLUS", 3), log(310, "KOBO", "EBOOK", at(2026, 12, 9, 22, 15), 20, "PLUS", 3),
      log(330, "BEDTIME", "SERIES", base - v.idle * D, v.ep), log(302, "DECK", "GAME", at(2026, 12, 9, 19, 40), 0, "FINISH", 0),
      log(320, "BIG_SCREEN", "GAME", at(2026, 12, 20, 19, 0), 60),
    ];
    const nows = n === 0
      ? [[10, 3, 59], [10, 4, 0], [10, 11, 0], [10, 12, 0], [10, 16, 59], [10, 17, 0], [10, 19, 0], [10, 20, 30], [10, 20, 59], [10, 21, 0], [10, 21, 15],
        [12, 11, 0], [12, 12, 0], [12, 20, 0], [12, 21, 0], [13, 21, 0]]
      : [[10, 12, 0], [10, 19, 0], [10, 21, 15], [12, 12, 0]];
    const asks = [{}, { time: "M5" }, { time: "M15" }, { time: "M30" }, { time: "H1" }, { mood: "COZY" }, { mood: "INTENSE" }, { mood: "LIGHT" }, { mood: "TIRED" }, { mood: "NEW" }, { time: "M15", mood: "TIRED" }];
    const beds = n === 0 ? [null, 60, 1020, 1080, 1200, 1350] : [1350];
    const whatnow = [], quick = [];
    for (const [d, h, mi] of nows) {
      const now = at(2026, 12, d, h, mi);
      for (const bed of beds) for (const ask of (bed === 1350 || bed == null ? asks : [{}])) for (const hidden of (n === 0 && bed === 1350 && !ask.time && !ask.mood ? [[], ["DECK"], ["BEDTIME", "KOBO"]] : [[]])) {
        const r = N.rank(items, logs, ask, now, tz, hidden, bed);
        whatnow.push({ now, ask, hidden, bedtime: bed, ranked: r.map((x) => ({ id: x.item.id, score: x.score, reasons: x.reasons })) });
      }
      for (const smart of [true, false]) for (const o of [[], ["KOBO"], ["DECK", "QUICK"]]) for (const bed of (n === 0 ? [null, 1350] : [1350])) {
        quick.push({ now, smart, out: o, bedtime: bed, pick: N.quickPick(items, logs, smart, o, bed, now, tz) });
      }
    }
    out.push({ name: v.name, now: base, items, logs, lengths: items.map((i) => lengthCase(i, base)), library: [],
      steps: items.map((i) => ({ id: i.id, story: N.story(i), stepNeed: N.stepNeed(i) })), whatnow, quick, stats: [] });
  }

  // ---- Length edges (now = Thu 2026-12-10 12:00).
  {
    const now = base;
    const items = [
      it(401, "Fresh 179", "GAME", "DECK", "UP_NEXT", { length: { minutes: 600, source: "igdb", confidence: "HIGH", at: now - 179 * D } }),
      it(402, "Edge 180", "GAME", "DECK", "UP_NEXT", { length: { minutes: 600, source: "igdb", confidence: "HIGH", at: now - 180 * D } }),
      it(403, "Stale 180+", "GAME", "DECK", "UP_NEXT", { length: { minutes: 600, source: "igdb", confidence: "HIGH", at: now - 180 * D - 1 } }),
      it(404, "Manual old", "GAME", "DECK", "UP_NEXT", { length: { minutes: 600, source: "manual", confidence: "HIGH", at: now - 400 * D } }),
      it(405, "Manga stale", "MANGA", "QUICK", "UP_NEXT", { chapter: 10, length: { source: "anilist", chapters: 60, ongoing: false, at: now - 200 * D } }),
      it(406, "Pct four", "GAME", "BIG_SCREEN", "UP_NEXT", { percent: 4, hoursPlayed: 2 }),
      it(407, "Pct five", "GAME", "BIG_SCREEN", "UP_NEXT", { percent: 5, hoursPlayed: 2 }),
      it(408, "Pct ninety-nine", "GAME", "BIG_SCREEN", "UP_NEXT", { percent: 99, hoursPlayed: 40 }),
      it(409, "Played equal", "GAME", "DECK", "UP_NEXT", { hoursPlayed: 10, length: { minutes: 600, source: "igdb", confidence: "MEDIUM", at: now } }),
      it(410, "Played less", "GAME", "DECK", "UP_NEXT", { hoursPlayed: 9.99, length: { minutes: 600, source: "igdb", confidence: "MEDIUM", at: now } }),
      it(411, "Planned equal", "SERIES", "BEDTIME", "UP_NEXT", { season: 1, episode: 4, length: { source: "tvmaze", episodes: [8, 8], planned: 16, ongoing: true, at: now } }),
      it(412, "Planned below", "SERIES", "BEDTIME", "UP_NEXT", { season: 1, episode: 4, length: { source: "tvmaze", episodes: [8, 8], planned: 15, ongoing: true, at: now } }),
      it(413, "Range thirty", "GAME", "DECK", "UP_NEXT", { length: { minutes: 300, low: 285, high: 315, source: "igdb", confidence: "HIGH", at: now } }),
      it(414, "Range twenty-nine", "GAME", "DECK", "UP_NEXT", { length: { minutes: 300, low: 286, high: 315, source: "igdb", confidence: "HIGH", at: now } }),
      it(415, "Range tenth", "GAME", "DECK", "UP_NEXT", { length: { minutes: 400, low: 380, high: 415, source: "igdb", confidence: "HIGH", at: now } }),
      it(416, "Range tenth on", "GAME", "DECK", "UP_NEXT", { length: { minutes: 400, low: 375, high: 415, source: "igdb", confidence: "HIGH", at: now } }),
      it(417, "Audio not started", "AUDIOBOOK", "CAR", "UP_NEXT", { chapter: 0, length: { minutes: 540, source: "openlibrary", confidence: "MEDIUM", at: now } }),
      it(418, "Audio started", "AUDIOBOOK", "CAR", "UP_NEXT", { chapter: 2, length: { minutes: 540, source: "openlibrary", confidence: "MEDIUM", at: now } }),
      it(419, "Done game", "GAME", "DECK", "FINISHED", { percent: 100, length: { minutes: 600, source: "igdb", confidence: "HIGH", at: now } }),
      it(420, "Own counts", "SERIES", "BEDTIME", "UP_NEXT", { season: 2, episode: 0, seasonEpisodes: "12,12", length: { source: "tvmaze", episodes: [12, 12], planned: 30, ongoing: true, at: now } }),
      it(421, "Open manual", "ANIME", "BEDTIME", "UP_NEXT", { season: 1, episode: 5, length: { minutes: 900, source: "manual", confidence: "HIGH", episodes: [12], ongoing: true, at: now } }),
      it(422, "Long ep", "ANIME", "BEDTIME", "UP_NEXT", { season: 1, episode: 1, seasonEpisodes: "3", length: { source: "anilist", episodeMinutes: 601, at: now } }),
      it(423, "Ep 600", "ANIME", "BEDTIME", "UP_NEXT", { season: 1, episode: 1, seasonEpisodes: "3", length: { source: "anilist", episodeMinutes: 600, at: now } }),
      it(424, "Kobo pages", "EBOOK", "KOBO", "UP_NEXT", { percent: 50, length: { minutes: 570, low: 540, high: 600, source: "pages", note: "300 pages", confidence: "MEDIUM", at: now } }),
      it(425, "Kobo done", "EBOOK", "KOBO", "UP_NEXT", { percent: 100, length: { minutes: 300, source: "googlebooks", confidence: "LOW", at: now } }),
      it(426, "Game low 85", "GAME", "DECK", "ACTIVE", { hoursPlayed: 8.5, length: { minutes: 600, source: "rawg", confidence: "LOW", at: now } }),
      it(427, "Game medium 85", "GAME", "BIG_SCREEN", "ACTIVE", { hoursPlayed: 8.5, length: { minutes: 600, source: "igdb", confidence: "MEDIUM", at: now } }),
      it(428, "Game manual low 85", "GAME", "DECK", "UP_NEXT", { hoursPlayed: 8.5, length: { minutes: 600, source: "manual", confidence: "LOW", at: now } }),
    ];
    const lib = [{ lengths: ["SHORT"] }, { lengths: ["MEDIUM"] }, { lengths: ["LONG"] }, { lengths: ["UNKNOWN"] }, { sort: "LENGTH" }]
      .map((f) => ({ filter: f, ids: B.apply(items, f).map((i) => i.id) }));
    out.push({ name: "length edges", now, items, logs: [], lengths: items.map((i) => lengthCase(i, now)), library: lib,
      steps: items.map((i) => ({ id: i.id, story: N.story(i), stepNeed: N.stepNeed(i) })), whatnow: [], quick: [], stats: [] });
  }

  // ---- Stats edges: calendar days at 23:30 / 00:30 / 03:30, both summer-time switches, Sundays, ties, units.
  {
    const now = at(2026, 12, 14, 12, 0); // Monday
    const items = [
      it(501, "Tie Low", "MANGA", "QUICK", "ACTIVE", { chapter: 9 }),
      it(502, "Tie High", "MANGA", "QUICK", "UP_NEXT", { chapter: 3 }),
      it(503, "Deck Game", "GAME", "DECK", "ACTIVE", { hoursPlayed: 3 }),
      it(504, "Kobo Read", "EBOOK", "KOBO", "ACTIVE", { percent: 40 }),
      it(505, "Night Show", "SERIES", "BEDTIME", "ACTIVE", { season: 1, episode: 5 }),
      it(506, "Car Book", "AUDIOBOOK", "CAR", "ACTIVE", { chapter: 4 }),
      it(507, "Shelf Game", "GAME", "BIG_SCREEN", "FINISHED", { hoursPlayed: 12, finishedAt: at(2026, 12, 9, 21, 0) }),
      it(508, "Summer Anime", "ANIME", "BEDTIME", "FINISHED", { episode: 12, finishedAt: at(2026, 7, 5, 22, 30) }),
      it(509, "Late Finish", "GAME", "DECK", "FINISHED", { finishedAt: at(2026, 12, 20, 10, 0) }), // finished in the future: waits
    ];
    let id = 7000;
    const log = (itemId, moment, type, ms, minutes, kind = "PLUS", units = 1) => ({ id: id++, itemId, moment, type, at: ms, minutes, units, kind });
    const logs = [
      // Week of 7-13 Dec: ties and fractional units.
      log(502, "QUICK", "MANGA", at(2026, 12, 8, 23, 30), 12), log(501, "QUICK", "MANGA", at(2026, 12, 9, 0, 30), 12),
      log(503, "DECK", "GAME", at(2026, 12, 9, 3, 30), 6, "PLUS", 0.1), log(503, "DECK", "GAME", at(2026, 12, 10, 20, 0), 12, "PLUS", 0.2),
      log(504, "KOBO", "EBOOK", at(2026, 12, 11, 21, 0), 15, "PLUS", 1.45), log(505, "BEDTIME", "SERIES", at(2026, 12, 11, 22, 0), 15, "TIMER", 1),
      log(506, "CAR", "AUDIOBOOK", at(2026, 12, 13, 8, 0), 24, "TIMER", 1),
      log(507, "BIG_SCREEN", "GAME", at(2026, 12, 9, 20, 0), 90, "PLUS", 1.5), log(507, "BIG_SCREEN", "GAME", at(2026, 12, 9, 21, 0), 0, "FINISH", 1),
      log(999, "DECK", "GAME", at(2026, 12, 12, 15, 0), 30), // a deleted title
      // Week of 30 Nov - 6 Dec: one hour, one episode, one chapter.
      // Ties for the best moment: same minutes, DECK on two days beats BEDTIME on one.
      log(503, "DECK", "GAME", at(2026, 12, 2, 19, 0), 30), log(503, "DECK", "GAME", at(2026, 12, 4, 19, 0), 30, "PLUS", 0), log(503, "DECK", "GAME", at(2026, 12, 5, 9, 0), 0, "FINISH", 1),
      log(505, "BEDTIME", "SERIES", at(2026, 12, 3, 22, 0), 60),
      log(501, "QUICK", "MANGA", at(2026, 12, 6, 23, 59), 6),
      // Summer time: spring forward (29 March) and fall back (25 October), and July.
      log(505, "BEDTIME", "SERIES", at(2026, 3, 28, 23, 30), 45), log(505, "BEDTIME", "SERIES", at(2026, 3, 29, 1, 30), 45),
      log(505, "BEDTIME", "SERIES", at(2026, 3, 29, 3, 30), 45), // October: BEDTIME listed first, same minutes and days as KOBO: the moment order (KOBO) decides.
      log(505, "BEDTIME", "SERIES", at(2026, 10, 20, 22, 0), 30), log(505, "BEDTIME", "SERIES", at(2026, 10, 21, 22, 0), 30),
      log(504, "KOBO", "EBOOK", at(2026, 10, 24, 23, 30), 20, "PLUS", 1.45), // "%.1f" rounds this half up: 1.5
      log(504, "KOBO", "EBOOK", at(2026, 10, 25, 1, 30), 20, "PLUS", 0), log(504, "KOBO", "EBOOK", at(2026, 10, 25, 23, 30), 20, "PLUS", 0),
      log(508, "BEDTIME", "ANIME", at(2026, 7, 4, 23, 30), 48, "PLUS", 2), log(508, "BEDTIME", "ANIME", at(2026, 7, 5, 0, 30), 24),
      log(508, "BEDTIME", "ANIME", at(2026, 7, 5, 22, 30), 0, "FINISH", 0),
      // Six titles in one month (top five), then a session in the future that waits.
      log(506, "CAR", "AUDIOBOOK", at(2026, 11, 3, 8, 0), 30), log(501, "QUICK", "MANGA", at(2026, 11, 4, 12, 0), 18, "PLUS", 3),
      log(503, "DECK", "GAME", at(2026, 11, 5, 19, 0), 120, "PLUS", 2), log(505, "BEDTIME", "SERIES", at(2026, 11, 6, 22, 0), 90, "PLUS", 2),
      log(504, "KOBO", "EBOOK", at(2026, 11, 7, 21, 0), 40, "PLUS", 10), log(502, "QUICK", "MANGA", at(2026, 11, 8, 12, 0), 18, "PLUS", 3),
      log(503, "DECK", "GAME", at(2026, 12, 15, 19, 0), 60),
    ];
    const todays = ["2026-12-13", "2026-12-14", "2026-12-06", "2026-12-01", "2026-11-30", "2026-03-29", "2026-03-28", "2026-10-25", "2026-10-26", "2026-07-05", "2026-11-15", "2026-01-01", "2026-12-31"];
    const stats = ["WEEK", "MONTH", "YEAR", "ALL"].flatMap((p) => todays.map((today) => {
      const summary = S.summary(p, items, logs, today, tz, now);
      return { period: p, today, summary, line: S.timeLine(summary.time) };
    }));
    out.push({ name: "stats edges", now, items, logs, lengths: [], library: [], steps: [], whatnow: [], quick: [], stats });
  }
  return out;
}
