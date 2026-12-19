// P7-06 C4 (plan §3.4 Claude connector, §3.5 Claude output, §5 AC 17; D768, D769): Claude's hero tools
// (supabase/functions/hobbies-mcp/herotools.ts) on the phone's golden display rows (test-fixtures/p7-06/), in every state:
// fresh, today's row of another day, no usable today row, a view of another hero row ("updating"), no readable view
// ("olderApp"), no hero, a section newer than the reader. Each output is walked against its written allow-list (OUT) and
// searched for what never goes to Claude: look ids, the time-zone history, custom goal names, the event lines, the seed,
// claims. Chained from scripts/web-parity-check.mjs (CI). Run: node scripts/hero-tools-check.mjs
import { readFileSync } from "node:fs";
import * as T from "../supabase/functions/hobbies-mcp/herotools.ts";

const fx = (f) => JSON.parse(readFileSync(new URL(`../test-fixtures/p7-06/${f}`, import.meta.url), "utf8"));
let fail = 0, ran = 0;
const check = (name, got, want) => { ran++; if (JSON.stringify(got) !== JSON.stringify(want)) { fail++; console.log(`FAIL ${name}\n  got      ${JSON.stringify(got)}\n  expected ${JSON.stringify(want)}`); } };
const ok = (name, c) => check(name, !!c, true);

const rich = fx("view-rich.json");
const heroData = rich.heroRow, view = rich.view, today0 = fx("today.json");
// Today's row for the view's newest quest day (the golden today row is of another day; values as the phone wrote them).
const today = { ...structuredClone(today0), day: "2026-12-19" };
today.sec.progress.quests = [{ id: "quest:2026-12-19:manga", key: "manga", progress: 1, target: 1, done: true }];
today.sec.progress.goals = [{ id: "goal_cccccccccccccccccccccccccccccccc", progress: 45, target: 120 }, { id: "goal_aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", progress: 0, target: 1 }];
const head = { heroGen: view.heroGen, epoch: view.epoch };
// 2026-12-19 12:00 in Brussels (the hero's zone history): game day 2026-12-19.
const NOW = Date.UTC(2026, 11, 19, 11);
const items = new Map([["1", { id: 1, title: "Golden Manga", type: "MANGA" }], ["2", { id: 2, title: "Golden <Game>", type: "GAME" }]]);
const momentLabel = (m) => ({ QUICK: "Quick moments", CAR: "In the car" })[m];
const rows = (o = {}) => ({
  hero: { data: heroData, rev: view.heroRev, updated_at: "2026-12-19T10:00:00Z" },
  view: { data: view, rev: view.heroRev + 1 },
  today: { data: today, rev: view.heroRev + 2 },
  head, ...o,
});
const st = (o, now = NOW, zone = "UTC") => T.heroState(rows(o), now, zone);
const all = (s, id = null) => ({
  get_hero: T.heroOut(s), get_quests: T.questsOut(s, items, momentLabel), get_collection: T.collectionOut(s, items), get_title_history: T.historyOut(s, items, id),
});

// ------------------------------------------------------------------ what never goes to Claude, in every state
const NEVER_TEXT = [
  ...view.sec.events.lines,                                       // event lines (opaque phone text)
  ...view.sec.goals.list.filter((g) => g.kind === "custom").map((g) => g.name), // custom goal words
  ...heroData.stable.zones.map((z) => z.zone),                    // the time-zone history
  "wlk_", "look:", "secretclaim", "kill:1", "goal_", "hid_",      // look ids, claims, goal and identity ids
  String(heroData.seed), "9007199254740992",                      // the seed (also rounded)
];
const NEVER_KEYS = ["zones", "seed", "claimed", "events", "lines", "stable", "log", "lookId", "wornLook", "vault", "ledger", "heroDescription", "story", "assets"];
function scan(name, tool, out) {
  if (out?.state === "noHero") { check(`${name} ${tool}: the no-hero answer`, out, T.NO_HERO); return; }
  const allowed = new Set(T.OUT[tool]);
  const extra = [...new Set(T.pathsOf(out))].filter((p) => !allowed.has(p));
  check(`${name} ${tool}: only allow-listed keys`, extra, []);
  const text = JSON.stringify(out);
  for (const s of NEVER_TEXT) if (text.includes(s)) { fail++; console.log(`FAIL ${name} ${tool}: contains ${JSON.stringify(s)}`); }
  ran++;
  for (const k of NEVER_KEYS) if (T.pathsOf(out).some((p) => p.split(/[.[\]]+/).includes(k))) { fail++; console.log(`FAIL ${name} ${tool}: key ${k}`); }
  ran++;
}
const states = {
  "fresh + today": st(),
  "fresh, today of another day": st({ today: { data: { ...today, day: "2026-12-18" }, rev: 50 } }),
  "fresh, no today row": st({ today: null }),
  "fresh, today of an older hero row": st({ today: { data: { ...today, heroRev: 40 }, rev: 50 } }),
  "view of another hero row": st({ view: { data: { ...view, heroRev: 40 }, rev: 50 } }),
  "view of another generation": st({ head: { ...head, heroGen: 4 } }),
  "no readable view (older app)": st({ view: { data: { ...view, v: 1 }, rev: 50 } }),
  "no view row": st({ view: null }),
  "head not read": st({ head: null }),
  "no hero": st({ hero: null }),
  "sections newer than the reader": st({ view: { data: { ...view, sec: Object.fromEntries(Object.entries(view.sec).map(([k, s]) => [k, { ...s, v: 2 }])) }, rev: 50 },
    today: { data: { ...today, sec: Object.fromEntries(Object.entries(today.sec).map(([k, s]) => [k, { ...s, v: 9 }])) }, rev: 51 } }),
  "unknown sections": st({ view: { data: { ...view, sec: { ...view.sec, future: { v: 1, secret: "Custom goal words 7f3a" } } }, rev: 50 } }),
};
for (const [name, s] of Object.entries(states)) for (const [tool, out] of Object.entries(all(s))) scan(name, tool, out);
ok("one item's history is also clean", (scan("fresh", "get_title_history", T.historyOut(states["fresh + today"], items, 2)), true));

// ------------------------------------------------------------------ fresh: the values are the phone's
const f = all(states["fresh + today"]);
const n = today.sec.numbers;
check("get_hero fresh: summary, name, class, words, perks by the phone's names, tokens",
  [f.get_hero.state, f.get_hero.name, f.get_hero.class, f.get_hero.level, f.get_hero.gold, f.get_hero.heroClass, f.get_hero.words, f.get_hero.perks, f.get_hero.freezeTokens],
  ["fresh", view.name, view.summary.class, view.summary.level, view.summary.gold, "MONK", { description: "A calm wanderer", personality: "Patient", relationship: "Old friend" }, { "Frost Ward": 1, "Iron Will": 2 }, 2]);
check("get_hero fresh: today's numbers and streak = the today row", f.get_hero.today,
  { state: "fresh", gameDay: "2026-12-19", level: n.level, xp: n.xp, xpToNextLevel: n.xpToNextLevel, hp: n.hp, maxHp: n.maxHp, missedDays: n.missedDays, stats: n.stats,
    streak: { days: today.sec.streak.days, tier: "none", freezesLeft: today.sec.streak.freezesLeft } });
check("get_hero: lastUpdated is the hero row's time", f.get_hero.lastUpdated, "2026-12-19T10:00:00Z");
ok("get_hero: no look id; own look said plainly", !("look" in f.get_hero) && T.heroOut(st({ view: { data: { ...view, look: "own look" }, rev: 50 } })).look === "own look");
check("get_quests fresh: today's quest with progress (replaced slots left out), raid, next reward, game master",
  [f.get_quests.quests, f.get_quests.raid?.minutes, f.get_quests.nextReward, f.get_quests.gameMaster],
  [[{ text: "Read 1 chapter of manga", tier: "adventure", state: "open", moment: "QUICK", progress: 1, target: 1, done: true }], today.sec.progress.raid.minutes,
    { emoji: today.sec.next.emoji, line: today.sec.next.line, confidence: today.sec.next.confidence }, today.sec.gm.line]);
check("get_quests fresh: goals worded like the phone; a custom goal never with its own words", f.get_quests.goals.map((g) => [g.kind, g.label, g.progress ?? null]),
  [["time", "2 h on Quick moments every week", 45], ["finish", "Finish Golden <Game>", null], ["custom", "Your own goal", null]]);
check("get_quests: the golden goals are the three above", view.sec.goals.list.length, 3);
const won = view.sec.fights.won;
check("get_collection fresh: fights (boss named only when the phone names it), companions, cards as counts, sets",
  [f.get_collection.fights.open[0].title, f.get_collection.fights.won.map((w) => [w.title, w.boss ?? null, w.how]), f.get_collection.companions.list[0].name,
    f.get_collection.companions.list[0].life.map((e) => e.kind), f.get_collection.cards, f.get_collection.sets],
  ["Golden Manga", won.map((w) => [w.item === 2 ? "Golden <Game>" : "a title", w.boss || null, w.cause === "CATCH_UP" ? "caught up" : "finished"]), "Fïnn",
    ["fell", "revived"], { different: 3, copies: 4, favourites: 1, hiddenUntilLater: 1, stillToFind: 26 }, [{ set: "invented-set", finishedOn: new Date(view.sec.sets.done[0].at).toISOString().slice(0, 10) }]]);
check("get_title_history fresh: the finished run", f.get_title_history.runs.map((r) => [r.title, r.label, r.progress, r.minutes, r.rating]), [["Golden <Game>", "First time", "Chapter 120", 600, 4]]);
check("get_title_history of a title without runs", T.historyOut(states["fresh + today"], items, 1).runs, []);
check("open fight: the stage plan, never read as percent done", [f.get_collection.fights.open[0].stageEveryPct, "stagePct" in f.get_collection.fights.open[0]], [null, false]);
ok("fresh get_hero says which level is current", /today/.test(f.get_hero.note));

// ------------------------------------------------------------------ review fixes: local dates, out-of-range moments, bad zones
{
  // A finish at 00:30 Brussels on 20 Dec (23:30 UTC on 19 Dec) is the 20th on the phone's screens.
  const late = Date.UTC(2026, 11, 19, 23, 30);
  const v2 = structuredClone(view); v2.sec.runs.list[0].finishedAt = late; v2.sec.runs.list[0].startedAt = late; v2.sec.fights.won[0].wonAt = late; v2.sec.sets.done[0].at = late;
  const s2 = st({ view: { data: v2, rev: view.heroRev + 1 } });
  check("local calendar days in the hero's zone (finish just after midnight)", [T.historyOut(s2, items, null).runs[0].finishedOn, T.historyOut(s2, items, null).runs[0].startedOn,
    T.collectionOut(s2, items).fights.won[0].wonOn, T.collectionOut(s2, items).sets[0].finishedOn], ["2026-12-20", "2026-12-20", "2026-12-20", "2026-12-20"]);
  // The readers allow whole numbers up to 2^53 - 1; a moment beyond a date's range is null, never an error.
  const v3 = structuredClone(view); v3.sec.runs.list[0].finishedAt = 9e15; v3.sec.companions.list[0].born = 9e15; v3.sec.companions.list[0].life[0].at = 9e15; v3.sec.fights.won[0].wonAt = 9e15;
  const s3 = st({ view: { data: v3, rev: view.heroRev + 1 } });
  check("moments out of a date's range: null, no error", [T.historyOut(s3, items, null).runs[0].finishedOn, T.collectionOut(s3, items).companions.list[0].born,
    T.collectionOut(s3, items).companions.list[0].life[0].at, T.collectionOut(s3, items).fights.won[0].wonOn], [null, null, null, null]);
  // A bad reported zone (no hero zone history) never makes a tool fail: Europe/Brussels, as phoneZone.
  const noZones = { data: { ...heroData, stable: { ...heroData.stable, zones: [] } }, rev: view.heroRev };
  for (const z of ["", "GMT+01:00", "Not/AZone", null]) {
    let got; try { got = T.heroOut(T.heroState(rows({ hero: noZones }), NOW, z)).state; } catch (e) { got = String(e); }
    check(`bad reported zone ${JSON.stringify(z)}: answers`, got, "fresh");
  }
  check("no hero and a bad zone: the no-hero answer", T.heroOut(T.heroState(rows({ hero: null }), NOW, "")), T.NO_HERO);
  // One title's history: no global count of older runs; a title unknown to Claude says "Run #n", not a guessed word.
  const v4 = structuredClone(view); v4.sec.runs.more = 7; v4.sec.runs.list.push({ ...v4.sec.runs.list[0], item: 99, run: 2 });
  const s4 = st({ view: { data: v4, rev: view.heroRev + 1 } });
  check("one title: older runs only maybe", [T.historyOut(s4, items, 2).olderRunsOnPhone, T.historyOut(s4, items, 2).olderRunsMayBeOnPhone, T.historyOut(s4, items, null).olderRunsOnPhone], [undefined, true, 7]);
  check("unknown title's replay", T.historyOut(s4, items, 99).runs[0].label, "Run #2");
  // Goals with today's progress section newer than the reader: said, not silently left out.
  const t5 = structuredClone(today); t5.sec.progress.v = 9;
  check("goal progress newer than the reader: said", typeof T.questsOut(st({ today: { data: t5, rev: 60 } }), items, momentLabel).goalProgress, "string");
  for (const sx of [s2, s3, s4]) for (const [tool, out] of Object.entries(all(sx))) scan("review states", tool, out);
}

// ------------------------------------------------------------------ the other states (plan §3.4)
const od = all(states["fresh, today of another day"]);
check("today of another day: marked asOf", [od.get_hero.today.state, od.get_hero.today.asOf, od.get_quests.today, od.get_quests.asOf], ["otherDay", "2026-12-18", "otherDay", "2026-12-18"]);
for (const name of ["fresh, no today row", "fresh, today of an older hero row"]) {
  const o = all(states[name]);
  check(`${name}: today "updating", the view's values still there`, [o.get_hero.state, o.get_hero.today.state, o.get_hero.words?.description, o.get_quests.today, typeof o.get_quests.quests],
    ["fresh", "updating", "A calm wanderer", "updating", "undefined"]);
}
for (const [name, want] of [["view of another hero row", "updating"], ["view of another generation", "updating"], ["head not read", "updating"],
  ["no readable view (older app)", "olderApp"], ["no view row", "olderApp"]]) {
  const o = all(states[name]);
  check(`${name}: summary and name only`, [o.get_hero.state, o.get_hero.name, o.get_hero.level, "words" in o.get_hero, "perks" in o.get_hero, "today" in o.get_hero],
    [want, heroData.name, heroData.summary.level, false, false, false]);
  check(`${name}: the other tools say so`, [o.get_quests.state, o.get_collection.state, o.get_title_history.state, Object.keys(o.get_quests).sort()], [want, want, want, ["note", "state"]]);
}
check("no hero: the no-hero answer (an object, as MCP structured content wants)", Object.values(all(states["no hero"])), Array(4).fill(T.NO_HERO));
check("a hero row without a class: no hero yet", T.heroOut(T.heroState(rows({ hero: { data: { seed: 1 }, rev: 3 }, view: null }), NOW, "UTC")), T.NO_HERO);
{
  const o = all(states["sections newer than the reader"]);
  ok("newer sections: said, not guessed", [o.get_hero.words, o.get_hero.perks, o.get_hero.today.numbers, o.get_quests.quests, o.get_quests.goals, o.get_collection.fights, o.get_title_history.runs].every((x) => typeof x === "string" && /newer/.test(x)));
}

// ------------------------------------------------------------------ the day rule: the hero's zone, not the reported one
{
  // 02:30 in Brussels on 2026-12-20 is still game day 2026-12-19; in UTC (01:30) too. 05:00 Brussels = 04:00 UTC = 2026-12-20.
  check("game day in the hero's zone (before 04:00 Brussels = the day before)", T.heroState(rows(), Date.UTC(2026, 11, 20, 1, 30), "Pacific/Auckland").gameDay, "2026-12-19");
  check("game day after 04:00 Brussels", T.heroState(rows(), Date.UTC(2026, 11, 20, 3, 30), "UTC").gameDay, "2026-12-20");
}

// ------------------------------------------------------------------ ChatGPT closeout F01-F03 (failing first)
{
  const HIDDEN = T.HIDDEN_TEXT;
  const vw = (f) => { const v = structuredClone(view); f(v); return { data: v, rev: view.heroRev + 1 }; };
  const td = (f) => { const t = structuredClone(today); f(t); return { data: t, rev: view.heroRev + 2 }; };
  const hr = (f) => { const h = structuredClone(heroData); f(h); return { data: h, rev: view.heroRev, updated_at: "2026-12-19T10:00:00Z" }; };
  // F01: perk and stat names are only the phone's registered names; unknown keys never reach Claude.
  {
    const s = st({ view: vw((v) => { v.sec.perks.perks = { SCHOLAR: 1, goal_cccccccccccccccccccccccccccccccc: 2, "Custom goal words 7f3a": 3 }; }),
      today: td((t) => { t.sec.numbers.stats = { strength: 2, luck: 1, "Europe/Brussels": 7, wlk_0123456789abcdef0123456789abcdef: 1 }; }) });
    const o = T.heroOut(s);
    check("F01 perks: only registered perks, by the phone's names", o.perks, { Scholar: 1 });
    check("F01 stats: only the phone's five stat names", o.today.stats, { strength: 2, luck: 1 });
    scan("F01 unknown perk/stat keys", "get_hero", o);
    ok("F01 the allow-list names each perk and stat (no wildcard)", !T.OUT.get_hero.some((p) => p.includes("*")) && T.OUT.get_hero.includes("perks.Frost Ward") && T.OUT.get_hero.includes("today.stats.luck"));
    check("F01 a made-up perk key is outside the allow-list", T.pathsOf({ perks: { Secret: 1 } }).filter((p) => !T.OUT.get_hero.includes(p)), ["perks.Secret"]);
    // The fallback summary (view not fresh): numbers must be whole numbers, the class one of the phone's classes.
    const fb = T.heroOut(st({ view: null, hero: hr((h) => { h.summary = { ...h.summary, level: "Custom goal words 7f3a", xp: 1.5, gold: "12", class: "Secret class", stickersOwned: -3, houseTier: "x9" }; }) }));
    check("F01 fallback: invalid numbers and an unknown class are left out", [fb.state, fb.level, fb.xp, fb.gold, fb.class, fb.stickersOwned, fb.houseTier, fb.stickersTotal], ["olderApp", undefined, undefined, "12", undefined, undefined, undefined, 30]);
  }
  // F02: identifiers and the hero's private values never leave through allowed text; real titles and companion names stay.
  {
    const s = st({
      view: vw((v) => { v.sec.words = { v: 1, description: "Loves Custom goal words 7f3a", personality: "Lives in europe/brussels", relationship: "Patient" };
        v.sec.fights.won[0].boss = "Boss of goal_aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"; }),
      today: td((t) => { t.sec.gm.line = "You claimed kill:1 today"; t.sec.next.line = `Next: ${view.sec.events.lines[3]}`; }),
    });
    const o = all(s);
    check("F02 words with a custom goal's words or a zone: hidden; plain words kept", o.get_hero.words, { description: HIDDEN, personality: HIDDEN, relationship: "Patient" });
    check("F02 game master line with a claim id: hidden", o.get_quests.gameMaster, HIDDEN);
    check("F02 next-reward line with an event line: hidden", o.get_quests.nextReward.line, HIDDEN);
    check("F02 boss name with a goal id: hidden", o.get_collection.fights.won[0].boss, HIDDEN);
    for (const [tool, out] of Object.entries(o)) scan("F02 leaky text", tool, out);
    // Real hobby titles and companion names are kept, also when they look like a private value.
    const its = new Map([...items, ["1", { id: 1, title: "Europe/Brussels Diaries", type: "MANGA" }]]);
    const s2 = st({ today: td((t) => { t.sec.gm.line = "Read Europe/Brussels Diaries with Fïnn tonight."; }) });
    check("F02 a real title and companion name in the game master line stay", T.questsOut(s2, its, momentLabel).gameMaster, "Read Europe/Brussels Diaries with Fïnn tonight.");
    // Verifier notes: whole words only (a custom goal "Read" doesn't hide "ready"), and a private value next to a title still counts.
    const s3 = st({ view: vw((v) => { v.sec.goals.list.find((g) => g.kind === "custom").name = "Read"; }), today: td((t) => { t.sec.gm.line = "You're ready for more!"; t.sec.next.line = "Read Golden Manga daily"; }) });
    const q3 = T.questsOut(s3, items, momentLabel);
    check("F02 whole words: 'ready' is not the custom goal 'Read'; 'Read Golden Manga daily' is", [q3.gameMaster, q3.nextReward.line], ["You're ready for more!", HIDDEN]);
    const s4 = st({ view: vw((v) => { v.sec.goals.list.find((g) => g.kind === "custom").name = "Read Golden Manga daily"; }), today: td((t) => { t.sec.gm.line = "Plan: Read Golden Manga daily!"; }) });
    check("F02 a custom goal holding a title is still matched", T.questsOut(s4, items, momentLabel).gameMaster, HIDDEN);
    check("F02 the plain golden lines stay", [f.get_quests.gameMaster, f.get_quests.nextReward.line], [today0.sec.gm.line, today0.sec.next.line]);
    // Fallback text: a look id, the seed or a claim in a summary text field is left out.
    const fb = T.heroOut(st({ view: null, hero: hr((h) => { h.summary = { ...h.summary, title: "goal:secretclaim", home: `Home ${h.seed}`, weapon: "wlk_0123456789abcdef0123456789abcdef", armor: "Leather" }; }) }));
    check("F02 fallback text with an id, the seed or a claim: left out; plain text kept", [fb.title, fb.home, fb.weapon, fb.armor], [undefined, undefined, undefined, "Leather"]);
  }
  // F04: the answer when the profile is replaced during a read is inside every tool's allow-list.
  for (const tool of Object.keys(T.OUT)) scan("F04 replaced during the read", tool, T.REPLACED);
  // F03: a goal's title is used only when it is text.
  {
    const its = new Map([["2", { id: 2, title: { secret: "Custom goal words 7f3a" }, type: "GAME" }]]);
    const g = T.questsOut(states["fresh + today"], its, momentLabel).goals.find((x) => x.itemId === 2);
    ok("F03 a title that isn't text is never written into a goal label", typeof g.label === "string" && !/object|secret|Custom/.test(g.label) && /a title/.test(g.label));
  }
}

// ------------------------------------------------------------------ read only: the connector has no hero write
{
  const src = readFileSync(new URL("../supabase/functions/hobbies-mcp/index.ts", import.meta.url), "utf8")
    + readFileSync(new URL("../supabase/functions/hobbies-mcp/herotools.ts", import.meta.url), "utf8");
  const shown = readFileSync(new URL("../supabase/functions/hobbies-mcp/herotools.ts", import.meta.url), "utf8") + readFileSync(new URL("../web/herotext.js", import.meta.url), "utf8");
  ok("no reward maths in the hero tools or the shared wording", !/xpFor|levelFor|Math\.pow|\*\*\s*1\.5|hobbies_write|\.insert\(|\.update\(|\.upsert\(/.test(shown));
  ok("no write of kind rpg anywhere in the connector", !/kind:\s*["']rpg["']/.test(src) && !/put\(\s*["']rpg["']/.test(src));
  for (const t of ["get_hero", "get_quests", "get_collection", "get_title_history"])
    ok(`${t} is marked read-only`, new RegExp(`${t}: \\{[\\s\\S]*?annotations: \\{ readOnlyHint: true \\}`).test(src));
}

console.log(fail === 0 ? `PASS: ${ran} hero tool checks (Claude's hero, quests, collection, title history; allow-lists in every state)` : `${fail} FAILURES of ${ran}`);
if (fail) process.exitCode = 1;
