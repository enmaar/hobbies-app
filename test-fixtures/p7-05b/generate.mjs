// P7-05b (Wave B): writes cases.json from the web's rules (web/opsb.js). The phone checks every expected value with its
// own real code (P705bFixtureTest: ProgressRules.undo, OpReplay SET, LengthEstimate.manual / clearManual, CloudRows.itemOf),
// and scripts/web-parity-check.mjs checks the web against the same file. Synthetic titles only.
// Run: node test-fixtures/p7-05b/generate.mjs
import { writeFileSync } from "node:fs";
import { planUndo, applySet, manualLength, clearManual, lengthOk, planTop, progressOk } from "../../web/opsb.js";

const item = (p = {}) => ({
  id: 7001, title: "Synthetic manga", type: "MANGA", moment: "QUICK", status: "ACTIVE", queueOrder: 0, coverUrl: null, bannerUrl: null,
  description: null, creator: null, year: null, source: null, externalId: null, chapter: 10, totalChapters: 200, minutesLeft: null,
  totalMinutes: null, hoursPlayed: 0, percent: 0, season: 1, episode: 0, seasonEpisodes: null, episodeMinutes: null, addedAt: 1000,
  startedAt: 2000, finishedAt: null, lastActivityAt: 3000, rating: null, note: null, linkSource: null, linkId: null, achievementPct: null, ...p,
});
const T = 1_765_000_000_000;
const plus = (b) => ({ ...b, chapter: b.chapter + 1, lastActivityAt: T });

const undo = [];
const addU = (name, before, after, cur, logLive) => undo.push({ name, before, after, cur, logLive, expect: planUndo(cur, { before, after, logId: 1 }, logLive) });
{ const b = item(); const a = plus(b);
  addU("plain undo puts the +1 back", b, a, a, true);
  addU("the session is already gone: nothing to undo", b, a, a, false);
  addU("a newer +1 elsewhere changed the chapter: stays", b, a, { ...a, chapter: a.chapter + 1, lastActivityAt: T + 5 }, true);
  addU("finished meanwhile: stays", b, a, { ...a, status: "FINISHED", finishedAt: T + 9 }, true);
  addU("moved to another moment meanwhile: stays", b, a, { ...a, moment: "CAR", type: "AUDIOBOOK" }, true);
  addU("an unrelated edit (note) meanwhile is kept", b, a, { ...a, note: "kept" }, true);
  addU("title gone", b, a, null, true);
  const b2 = item({ startedAt: null }); const a2 = { ...plus(b2), startedAt: T };
  addU("the first +1 started the title: start time goes back too", b2, a2, a2, true);
  const s = item({ id: 7002, type: "SERIES", moment: "BEDTIME", season: 1, episode: 12, seasonEpisodes: "12,10", chapter: 0, totalChapters: null });
  addU("a season rollover goes back", s, { ...s, season: 2, episode: 1, lastActivityAt: T }, { ...s, season: 2, episode: 1, lastActivityAt: T }, true);
}

const set = [];
const addS = (name, cur, s) => set.push({ name, cur, set: s, expect: applySet(cur, s) });
addS("a correction sets every progress field (the latest wins)", item({ chapter: 15, lastActivityAt: T + 1 }), item({ chapter: 40, title: "ignored", note: "ignored" }));
addS("game hours and percent", item({ type: "GAME", moment: "DECK", hoursPlayed: 3.5, percent: 10 }), item({ type: "GAME", moment: "DECK", hoursPlayed: 12.25, percent: 40, achievementPct: 15 }));
{ const s = item({ chapter: 5 }); delete s.hoursPlayed; delete s.season; addS("a correction from an old title without some fields uses the phone's defaults", item({ hoursPlayed: 7, season: 3 }), s); }
{ const c = item(); delete c.achievementPct; addS("a field the title never had stays out when the correction leaves it empty", c, item({ chapter: 3 })); }

const lengths = [];
const igdb = { minutes: 1800, low: 1500, high: 2400, source: "igdb", confidence: "MEDIUM", at: T - 9, ongoing: null, note: "main story" };
const tv = { minutes: 600, source: "tvmaze", confidence: "HIGH", at: T - 5, ongoing: true, episodes: [12, 10], planned: 24, episodeMinutes: 24 };
const mine = manualLength(900, T - 3, igdb);
const addL = (name, prev, minutes) => lengths.push({ name, prev, minutes, now: T, expect: manualLength(minutes, T, prev) });
addL("your own length, nothing known before", null, 600);
addL("over a look-up: the look-up is remembered", igdb, 1200);
addL("over a show look-up: the counts and still-airing stay", tv, 700);
addL("over your own: the first look-up stays remembered", mine, 1000);
addL("zero is not a length", igdb, 0);
addL("above 2000 hours is a typo", null, 2000 * 60 + 1);
addL("2000 hours exactly", null, 2000 * 60);
const clears = [
  { name: "clear mine: back to the look-up", cur: mine, expect: clearManual(mine) },
  { name: "clear mine without a look-up: unknown", cur: manualLength(300, T, null), expect: clearManual(manualLength(300, T, null)) },
  { name: "clear on a look-up: unknown", cur: igdb, expect: clearManual(igdb) },
];

const shapes = [
  ["your own length", mine], ["a look-up with nulls", { ...igdb, episodes: null, found: null }], ["unknown (cleared)", {}],
  ["a show look-up", tv], ["minutes as text", { minutes: "60", source: "manual" }], ["minutes not whole", { minutes: 60.5, source: "manual" }],
  ["minutes too big for the phone", { minutes: 3_000_000_000, source: "manual" }], ["episodes not a list", { minutes: 60, episodes: "12" }],
  ["ongoing as text", { minutes: 60, ongoing: "yes" }], ["a list", [1, 2]], ["found inside found", { minutes: 60, source: "manual", found: { minutes: 5, source: "igdb", found: {} } }],
  ["an unknown key", { minutes: 60, source: "manual", extraThing: 1 }], ["at as text", { minutes: 60, at: "now" }],
].map(([name, value]) => ({ name, value, ok: lengthOk(value) }));

const top = [
  { name: "front of a queue", queue: [{ id: 1, queueOrder: 2, addedAt: 5 }, { id: 2, queueOrder: 0, addedAt: 9 }], pick: null },
  { name: "already negative front", queue: [{ id: 3, queueOrder: -4, addedAt: 1 }], pick: { id: 8 } },
  { name: "empty queue: the pick is the witness", queue: [], pick: { id: 8 } },
  { name: "equal places: the oldest is the front", queue: [{ id: 4, queueOrder: 1, addedAt: 9 }, { id: 5, queueOrder: 1, addedAt: 2 }], pick: null },
].map((c) => ({ ...c, expect: planTop(c.queue, c.pick) }));

// ChatGPT closeout F05: correction numbers at the edges of what the phone's title holds (Int, Long, Double). `row` is the
// title the web would write with this correction; the phone must read every accepted one as exactly that, and the web
// must refuse every one the phone can't read.
const progress = [
 ["the largest chapter", { chapter: 2147483647 }], ["the smallest chapter", { chapter: -2147483648 }], ["one past the largest chapter", { chapter: 2147483648 }],
 ["a chapter that isn't whole", { chapter: 1.5 }], ["a percent typed as text", { percent: "40" }], ["game hours with a fraction", { hoursPlayed: 12.25 }],
 ["game hours as text", { hoursPlayed: "5" }], ["the latest exact time", { lastActivityAt: 9007199254740991 }],
 ["a time too big for the phone", { lastActivityAt: 2 ** 63 }], ["no minutes left", { minutesLeft: null }],
 ["achievements one past the largest", { achievementPct: 2147483648 }], ["episode below the smallest", { episode: -2147483649 }],
 ["season empty (the phone's default 1)", { season: null }],
].map(([name, p]) => { const s = item(p); return { name, set: s, row: applySet(item({ chapter: 15 }), s), ok: progressOk(s) }; });

writeFileSync(new URL("./cases.json", import.meta.url), JSON.stringify({ undo, set, lengths, clears, shapes, top, progress }, null, 1) + "\n");
console.log(`wrote ${undo.length + set.length + lengths.length + clears.length + shapes.length + top.length} shared cases + ${progress.length} correction-number cases`);
