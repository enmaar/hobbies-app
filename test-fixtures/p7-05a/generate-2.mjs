import { writeFileSync } from "node:fs";
const W = new URL("../../web/", import.meta.url).href;
const L = await import(W + "lengths.js"), N = await import(W + "whatnow.js"), S = await import(W + "stats.js"), B = await import(W + "library.js");
const T0 = Date.UTC(2026, 11, 10, 18, 30); // Thu 19:30 Brussels
const H = 3600000, D = 86400000;
const it = (id, title, type, moment, status, x = {}) => ({ id, title, type, moment, status, queueOrder: 0, addedAt: 1700000000000 + id, chapter: 0, percent: 0, hoursPlayed: 0, season: 1, episode: 0, ...x });
const items = [
  it(1, "Game A", "GAME", "DECK", "ACTIVE", { hoursPlayed: 10, percent: 40 }),
  it(2, "Game B", "GAME", "BIG_SCREEN", "ACTIVE", { hoursPlayed: 3, length: { minutes: 1200, low: 900, high: 1800, source: "igdb", confidence: "HIGH", at: T0 - 10 * D } }),
  it(3, "Game C", "GAME", "DECK", "UP_NEXT", { hoursPlayed: 30, length: { minutes: 1500, source: "rawg", confidence: "LOW", at: T0 - 400 * D } }),
  it(4, "Game D", "GAME", "BIG_SCREEN", "UP_NEXT", { hoursPlayed: 19.5, length: { minutes: 1200, source: "manual", confidence: "HIGH", at: T0 } }),
  it(5, "Manga A", "MANGA", "QUICK", "ACTIVE", { chapter: 18, totalChapters: 20, tags: "funny,short" }),
  it(6, "Manga B", "MANGA", "QUICK", "UP_NEXT", { chapter: 95, length: { minutes: 0, source: "anilist", confidence: "MEDIUM", chapters: 100, ongoing: false, at: T0 } }),
  it(7, "Manga C", "MANGA", "QUICK", "ON_HOLD", { shelf: "CAUGHT_UP", chapter: 40, length: { source: "anilist", chapters: 41, ongoing: true, at: T0 } }),
  it(8, "Book A", "AUDIOBOOK", "CAR", "ACTIVE", { chapter: 3, totalChapters: 30, minutesLeft: 600, totalMinutes: 720 }),
  it(9, "Book B", "AUDIOBOOK", "CAR", "UP_NEXT", { chapter: 0, totalChapters: 12 }),
  it(10, "Ebook A", "EBOOK", "KOBO", "ACTIVE", { percent: 87, tags: "cozy" }),
  it(11, "Ebook B", "EBOOK", "KOBO", "UP_NEXT", { percent: 0, length: { minutes: 600, low: 500, high: 700, source: "pages", note: "320 pages", confidence: "MEDIUM", at: T0 } }),
  it(12, "Show A", "ANIME", "BEDTIME", "ACTIVE", { season: 1, episode: 10, seasonEpisodes: "12", episodeMinutes: 24, tags: "intense", lastActivityAt: T0 - 20 * D }),
  it(13, "Show B", "SERIES", "BEDTIME", "UP_NEXT", { season: 2, episode: 3, length: { source: "tvmaze", episodes: [8, 8], planned: 24, ongoing: true, episodeMinutes: 50, at: T0 } }),
  it(14, "Show C", "SERIES", "BEDTIME", "UP_NEXT", { season: 2, episode: 1, length: { source: "tvmaze", episodes: [10, 6], ongoing: true, at: T0 } }),
  it(15, "Show D", "ANIME", "BEDTIME", "UP_NEXT", { season: 1, episode: 2, length: { minutes: 600, source: "manual", confidence: "HIGH", at: T0, episodes: [12], ongoing: true, episodeMinutes: 24 } }),
  it(16, "Show E", "SERIES", "BEDTIME", "UP_NEXT", { season: 2, episode: 4, seasonEpisodes: "8,?,10", source: "tvmaze" }),
  it(17, "Show F", "ANIME", "BEDTIME", "FINISHED", { season: 1, episode: 12, seasonEpisodes: "12", finishedAt: T0 - 2 * D }),
  it(18, "Game E", "GAME", "DECK", "UP_NEXT", { hoursPlayed: 0, percent: 100, length: { minutes: 300, source: "igdb", confidence: "MEDIUM", at: T0 } }),
  it(19, "Show G", "ANIME", "BEDTIME", "UP_NEXT", { season: 1, episode: 0, length: { minutes: 300, source: "manual", confidence: "HIGH", at: T0 } }),
];
const left = (i) => { const l = L.left(i, T0); return { ...l, text: l.left ? L.text(l.left) : null }; };
const lengths = items.map((i) => ({ id: i.id, whole: L.whole(i, T0), left: left(i), episodes: (i.type === "ANIME" || i.type === "SERIES") ? L.episodes(i, L.whole(i, T0)) : null,
  group: L.lengthGroup(i), fraction: L.fraction(i), almostDone: N.almostDone(i, T0), lines: L.lines(i, T0) }));
const fmt = [0, 2, 3, 7, 30, 32, 33, 44, 57, 58, 60, 75, 89, 90, 540, 541, 569, 570, 599, 600, 629, 630, 631, 5000].map((m) => ({ m, fmt: L.fmt(m) }));
const lib = [{ lengths: ["SHORT"] }, { lengths: ["MEDIUM", "LONG"] }, { lengths: ["UNKNOWN"] }, { sort: "LENGTH" }].map((f) => ({ filter: f, ids: B.apply(items, f).map((i) => i.id) }));

// Boundary worlds (generate-2-worlds.mjs): own items and logs, each pinning the edges of a rule.
// What now: logs around 19:00 on weekdays for DECK (strong habit), a few QUICK at 08:00.
const logs = [];
let lid = 1000;
for (let d = 1; d <= 20; d++) { const t = T0 - d * D - 15 * 60000; const dow = new Date(t).getUTCDay(); if (dow !== 0 && dow !== 6) logs.push({ id: lid++, itemId: 1, moment: "DECK", type: "GAME", at: t, minutes: 60, units: 1, kind: "PLUS" }); }
for (let d = 1; d <= 3; d++) logs.push({ id: lid++, itemId: 5, moment: "QUICK", type: "MANGA", at: T0 - d * D - 11 * H, minutes: 6, units: 1, kind: "PLUS" });
logs.push({ id: lid++, itemId: 10, moment: "KOBO", type: "EBOOK", at: T0 - 2 * H, minutes: 20, units: 5, kind: "PLUS" });
logs.push({ id: lid++, itemId: 17, moment: "BEDTIME", type: "ANIME", at: T0 - 2 * D, minutes: 0, units: 0, kind: "FINISH" });
logs.push({ id: lid++, itemId: 12, moment: "BEDTIME", type: "ANIME", at: T0 - 3 * D - 2 * H, minutes: 48, units: 2, kind: "TIMER" });
logs.push({ id: lid++, itemId: 2, moment: "BIG_SCREEN", type: "GAME", at: T0 + 5 * D, minutes: 60, units: 1, kind: "PLUS" }); // future
const tz = "Europe/Brussels";
const asks = [{}, { time: "M5" }, { time: "H1" }, { mood: "COZY" }, { mood: "INTENSE" }, { mood: "LIGHT" }, { mood: "TIRED" }, { mood: "NEW" }, { time: "M30", mood: "TIRED" }];
const nows = [T0, T0 - 12 * H, T0 + 3 * H, T0 + 2 * D - 4 * H, T0 + 7 * H + 30 * 60000];
const whatnow = [];
for (const now of nows) for (const ask of asks) for (const [hidden, bed] of [[["KOBO"], 1350], [[], null], [["BEDTIME", "KOBO"], 1200]]) {
  if (whatnow.length > 140 && ask.mood) continue;
  const r = N.rank(items, logs, ask, now, tz, hidden, bed);
  whatnow.push({ now, ask, hidden, bedtime: bed, ranked: r.map((x) => ({ id: x.item.id, score: x.score, reasons: x.reasons })) });
}
const quick = [];
for (const now of nows) for (const smart of [true, false]) for (const out of [["KOBO"], ["KOBO", "DECK", "QUICK", "BIG_SCREEN", "BEDTIME"], []]) quick.push({ now, smart, out, bedtime: 1350, pick: N.quickPick(items, logs, smart, out, 1350, now, tz) });
const steps = items.map((i) => ({ id: i.id, story: N.story(i), stepNeed: N.stepNeed(i) }));
const stats = ["WEEK", "MONTH", "YEAR", "ALL"].flatMap((p) => ["2026-12-10", "2026-11-30"].map((today) => ({ period: p, today, summary: S.summary(p, items, logs, today, tz, T0) }))).map((c) => ({ ...c, line: S.timeLine(c.summary.time) }));
const worlds = (await import("./generate-2-worlds.mjs")).worlds({ L, N, S, B, tz });
// One case per line (small file, readable diffs).
const pretty = (v, d = 0) => {
  const pad = " ".repeat(d + 1);
  if (Array.isArray(v) && d < 3 && v.some((x) => x && typeof x === "object")) return "[\n" + v.map((x) => pad + (d < 2 && x && typeof x === "object" && !Array.isArray(x) && "items" in x ? pretty(x, d + 1) : JSON.stringify(x))).join(",\n") + "\n" + " ".repeat(d) + "]";
  if (v && typeof v === "object" && !Array.isArray(v) && d < 3) return "{\n" + Object.entries(v).map(([k, x]) => pad + JSON.stringify(k) + ": " + pretty(x, d + 1)).join(",\n") + "\n" + " ".repeat(d) + "}";
  return JSON.stringify(v);
};
const fx = { about: "P7-05a2 shared cases (lengths, What now, stats): the phone (P705a2FixtureTest) and the web (scripts/web-parity-check.mjs) must agree.", tz, items, logs, lengths, fmt, library: lib, whatnow, quick, steps, stats, worlds };
writeFileSync(new URL("./web-cases-2.json", import.meta.url), pretty(fx) + "\n");
console.log(worlds.map((w) => `${w.name}: ${w.lengths.length} lengths, ${w.whatnow.length} what now, ${w.quick.length} quick, ${w.stats.length} stats`).join("\n"));
console.log(whatnow.length, quick.filter((q) => q.pick).map((q) => q.pick.moment).join(","), lengths.length);
