// P7-05d (D730): writes web-cases-4.json from web/fame.js. The phone (P705dFixtureTest) checks every value against its
// own rules (data/Stats.kt `Achievements`, ui/screens/Fame.kt `hallOfFame`); the web (scripts/web-parity-check.mjs)
// checks that the file still matches web/fame.js. Made-up titles only (rule 16).
// Run: node test-fixtures/p7-05d/generate-4.mjs
import { writeFileSync } from "node:fs";
const F = await import(new URL("../../web/fame.js", import.meta.url).href);
const tz = "Europe/Brussels";
const T0 = Date.UTC(2026, 11, 10, 18, 30); // Thu 19:30 Brussels
const H = 3600000, D = 86400000;
const it = (id, title, type, moment, status, x = {}) => ({ id, title, type, moment, status, queueOrder: 0, addedAt: 1700000000000 + id, chapter: 0, percent: 0, hoursPlayed: 0, season: 1, episode: 0, ...x });
let lid = 5000;
const lg = (itemId, moment, type, at, minutes, units, kind = "PLUS") => ({ id: lid++, itemId, moment, type, at, minutes, units, kind });

// Main world: a bit of everything, a few values exactly at their target.
const items = [
  it(1, "Game A", "GAME", "DECK", "FINISHED", { finishedAt: T0 - 3 * D, rating: 5 }),
  it(2, "Game B", "GAME", "BIG_SCREEN", "ACTIVE", { hoursPlayed: 12 }),
  it(3, "Manga A", "MANGA", "QUICK", "FINISHED", { finishedAt: T0 - 10 * D, rating: 4 }),
  it(4, "Book A", "AUDIOBOOK", "CAR", "FINISHED", { finishedAt: T0 - 3 * D }),
  it(5, "Book B", "AUDIOBOOK", "CAR", "FINISHED", { finishedAt: T0 - 40 * D, rating: 3 }),
  it(6, "Book C", "AUDIOBOOK", "CAR", "FINISHED", { finishedAt: null }),
  it(7, "Ebook A", "EBOOK", "KOBO", "FINISHED", { finishedAt: T0 - 1 * D, rating: 4 }),
  it(8, "Show A", "ANIME", "BEDTIME", "ACTIVE", { rating: 2 }),
  it(9, "Show B", "SERIES", "BEDTIME", "FINISHED", { finishedAt: T0 - 3 * D }),
  it(10, "Show C", "SERIES", "BEDTIME", "UP_NEXT"),
];
const logs = [];
for (let n = 0; n < 50; n++) logs.push(lg(3, "QUICK", "MANGA", T0 - (n + 1) * H, 6, 1));
logs.push(lg(3, "QUICK", "MANGA", T0 - 60 * H, 0, 0, "FINISH"));
for (let n = 0; n < 24; n++) logs.push(lg(4, "CAR", "AUDIOBOOK", T0 - n * D - 9 * H, 30, 1));
logs.push(lg(2, "BIG_SCREEN", "GAME", T0 - 2 * D, 90, 1.5));
logs.push(lg(1, "DECK", "GAME", T0 - 5 * D, 60, 0.1));
logs.push(lg(1, "DECK", "GAME", T0 - 5 * D + H, 60, 0.2));
logs.push(lg(8, "BEDTIME", "ANIME", T0 - D, 72, 3, "TIMER"));
logs.push(lg(9, "BEDTIME", "SERIES", T0 - 2 * D, 45, 1));
logs.push(lg(9, "BEDTIME", "SERIES", T0 - 3 * D, 0, 0, "FINISH"));
// One calendar day (2026-12-07 Brussels) with five moments, one more just after midnight (next calendar day).
const day = Date.UTC(2026, 11, 7, 9, 0);
logs.push(lg(7, "KOBO", "EBOOK", day, 15, 4));
logs.push(lg(3, "QUICK", "MANGA", day + H, 6, 1));
logs.push(lg(4, "CAR", "AUDIOBOOK", day + 2 * H, 30, 1));
logs.push(lg(2, "BIG_SCREEN", "GAME", day + 3 * H, 30, 0.5));
logs.push(lg(8, "BEDTIME", "ANIME", day + 12 * H, 24, 1));
logs.push(lg(1, "DECK", "GAME", Date.UTC(2026, 11, 7, 23, 10), 20, 0.3)); // 00:10 on the 8th in Brussels
const status = { timeZone: tz, streak: { current: 4, best: 7 }, scrollCatcher: { choseHobby: 9 }, achievements: ["✨ First step", "🔥 Warming up", "🛡️ Scroll slayer", "🏁 The end", "nonsense"] };

// Boundary worlds: nothing yet; no phone status; all six moments on one day; a timer of exactly 60.
const six = ["CAR", "QUICK", "KOBO", "DECK", "BIG_SCREEN", "BEDTIME"];
const sixDay = Date.UTC(2026, 11, 8, 6, 0);
const worlds = [
  { name: "empty", items: [], logs: [], status: null },
  { name: "no status", items: items.slice(0, 4), logs: logs.slice(0, 10), status: null },
  { name: "bad status", items: [], logs: [], status: { streak: { best: -3 }, scrollCatcher: { choseHobby: 2.5 }, achievements: "✨ First step" } },
  // Equal finish dates and missing ones, given in an order unlike the phone's database order (moment, queueOrder, addedAt).
  { name: "ties", status: null, logs: [], items: [
    it(31, "Tie Car late", "AUDIOBOOK", "CAR", "FINISHED", { finishedAt: T0, queueOrder: 2, addedAt: 300 }),
    it(32, "Tie Quick", "MANGA", "QUICK", "FINISHED", { finishedAt: T0, rating: 3 }),
    it(33, "Tie Car early", "AUDIOBOOK", "CAR", "FINISHED", { finishedAt: T0, queueOrder: 2, addedAt: 100 }),
    it(34, "Tie Bed", "ANIME", "BEDTIME", "FINISHED", { finishedAt: T0, rating: 5 }),
    it(35, "Undated Deck", "GAME", "DECK", "FINISHED", { queueOrder: 1 }),
    it(36, "Undated Car", "AUDIOBOOK", "CAR", "FINISHED", { queueOrder: 0 }),
    it(37, "Car first in queue", "AUDIOBOOK", "CAR", "FINISHED", { finishedAt: T0, queueOrder: 1, addedAt: 900 }),
  ] },
  { name: "all six", items: [it(20, "Game Z", "GAME", "DECK", "ACTIVE")], status: { streak: { best: 100 }, scrollCatcher: { choseHobby: 10 }, achievements: [] },
    logs: six.map((m, n) => lg(20, m, "GAME", sixDay + n * H, 60, 1)).concat([lg(20, "DECK", "GAME", T0, 60, 1, "TIMER")]) },
];

const ids = F.ALL.map((a) => ({ id: a.id, emoji: a.emoji, title: a.title, description: a.description, target: a.target, from: a.from }));
const run = (w) => ({
  ...w,
  values: F.values(w.items, w.logs, tz, w.status),
  achievements: F.achievements(w.items, w.logs, tz, w.status).map((a) => ({ id: a.id, value: a.value, unlocked: a.unlocked })),
  fame: [null, ...six].map((m) => { const h = F.hallOfFame(w.items, m); return { moment: m, ids: h.titles.map((i) => i.id), average: h.average, line: h.line }; }),
});
const out = { about: "P7-05d shared cases (achievements, Hall of fame): the phone (P705dFixtureTest) and the web (scripts/web-parity-check.mjs) must agree.", tz, now: T0, list: ids, ...run({ name: "main", items, logs, status }), worlds: worlds.map(run) };
writeFileSync(new URL("./web-cases-4.json", import.meta.url), JSON.stringify(out, null, 1) + "\n");
console.log("wrote web-cases-4.json");
