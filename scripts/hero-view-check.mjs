// P7-06 C2 (plan §5 AC 11, 12): the web's hero readers (web/heroview.js) give the phone's verdict on every golden case the
// phone wrote (test-fixtures/p7-06/: reader-cases.json from HeroView.read / HeroToday.read, shown-cases.json from
// HeroView.shown / HeroToday.shown, P706GoldenTest), and the Hero tab (web/hero.js) shows what the rows hold, escaped,
// in every state. Also static: no web file writes an `rpg` row or reads a reward value off the raw hero row.
// Run: node scripts/hero-view-check.mjs (CI runs it from scripts/web-parity-check.mjs).
import { readFileSync, readdirSync } from "node:fs";
import * as H from "../web/heroview.js";
import { heroPage, heroWords, runsBlock, questText, POOL, PERKS, CLASS_EMOJI, CLASS_LABEL } from "../web/hero.js";

const fx = (f) => JSON.parse(readFileSync(new URL(`../test-fixtures/p7-06/${f}`, import.meta.url), "utf8"));
const src = (f) => readFileSync(new URL(`../${f}`, import.meta.url), "utf8");
let fail = 0, ran = 0;
const check = (name, got, want) => { ran++; if (JSON.stringify(got) !== JSON.stringify(want)) { fail++; console.log(`FAIL ${name}\n  got      ${JSON.stringify(got)}\n  expected ${JSON.stringify(want)}`); } };
const ok = (name, c) => check(name, !!c, true);

// ------------------------------------------------------------------ strict readers = the phone's verdicts
const verdict = (r) => (r == null ? { refused: true } : { refused: false, shown: Object.keys(r.sections).sort(), hidden: [...r.hidden].sort() });
const rc = fx("reader-cases.json");
for (const c of rc.view) check(`view reader: ${c.name}`, verdict(H.readView(c.row)), c.expect);
for (const c of rc.today) check(`today reader: ${c.name}`, verdict(H.readToday(c.row)), c.expect);

// ------------------------------------------------------------------ freshness = the phone's verdicts
const sc = fx("shown-cases.json");
const vOut = (s) => (s.kind === "fresh" ? { kind: "fresh", shown: Object.keys(s.sections).sort() } : s.kind === "none" ? { kind: "none" } : { kind: s.kind, fallback: s.fallback });
for (const c of sc.view) check(`view shown: ${c.name}`, vOut(H.shownView(c.heroRev, c.hasHero ? sc.hero : null, c.viewRev, c.row, c.headGen, c.headEpoch)), c.expect);
const tOut = (s) => (s.kind === "no" ? { kind: "no" } : { kind: s.kind, day: s.row.day });
for (const c of sc.today) check(`today shown: ${c.name}`, tOut(H.shownToday(c.heroRev, c.todayRev, c.row, c.headGen, c.headEpoch, c.gameDay)), c.expect);

// ------------------------------------------------------------------ the shapes the phone also refuses (web-only edges)
const view = rc.view[0].row, today = rc.today[0].row;
const setPath = (o, path, v) => { const c = structuredClone(o); let x = c; for (const k of path.slice(0, -1)) x = x[k]; x[path.at(-1)] = v; return c; };
check("view: heroGen as text refused", H.readView(setPath(view, ["heroGen"], "3")), null);
check("view: look id instead of own look refused", H.readView(setPath(view, ["look"], "wlk_abc")), null);
check("view: story not empty refused", H.readView(setPath(view, ["story"], [1])), null);
check("view: summary key outside the allow-list refused", H.readView(setPath(view, ["summary", "seed"], 1)), null);
check("view: summary big number as digits accepted", H.readView(setPath(view, ["summary", "gold"], "9007199254740993")) != null, true);
check("view: summary small number as digits refused", H.readView(setPath(view, ["summary", "gold"], "42")), null);
check("view: 2^53 itself refused", H.readView(setPath(view, ["bosses"], 2 ** 53)), null);
check("view: a fraction where a whole number belongs hides the section", H.readView(setPath(view, ["sec", "perks", "tokens"], 1.5)).hidden, ["perks"]);
check("today: an impossible date refused", H.readToday(setPath(today, ["day"], "2026-13-01")), null);
check("today: progress below zero hides progress", H.readToday(setPath(today, ["sec", "progress", "quests", 0, "progress"], -1)).hidden, ["progress"]);
check("today: combo 2 shown", Object.keys(H.readToday(setPath(today, ["sec", "streak", "combo"], 2)).sections).includes("streak"), true);
check("not an object", [H.readView(null), H.readView([]), H.readToday("x")], [null, null, null]);

// ------------------------------------------------------------------ readHero (the one seam) and the page
const headOf = (r) => ({ heroGen: r.heroGen, epoch: r.epoch });
const hero = sc.hero;
const items = new Map([["1", { id: "1", title: "Golden Manga", type: "MANGA" }], ["2", { id: "2", title: "Golden <Game>", type: "GAME" }]]);
const moments = { QUICK: { label: "Quick moments" }, DECK: { label: "Steam Deck" }, CAR: { label: "In the car" }, KOBO: { label: "Kobo reading" }, BIG_SCREEN: { label: "Big screen" }, BEDTIME: { label: "Bedtime" } };
const vAlone = sc.view.find((c) => c.name === "sent alone for this hero row").row;
const tWith = sc.today.find((c) => c.name.startsWith("sent with its hero, today")).row;
// The view's quests are of 2026-12-19/18; today's row of 2026-11-30: a today row for the view's day 2026-12-19 is made here.
const tDay = { ...structuredClone(tWith), day: "2026-12-19" };
tDay.sec.progress.quests = [{ id: "quest:2026-12-19:manga", key: "manga", progress: 1, target: 1, done: true }];
const rows = (t, v = vAlone) => ({ hero: { data: hero, rev: 12 }, view: { data: v, rev: 13 }, today: t && { data: t, rev: 14 }, head: headOf(vAlone) });
const page = (r, ui) => heroPage(r, { items, moments, ui });

const fresh = H.readHero(rows(tDay), "2026-12-19");
check("readHero: fresh + fresh", [fresh.view.kind, fresh.today.kind], ["fresh", "fresh"]);
let html = page(fresh);
ok("page fresh: state line", html.includes("Today&#39;s numbers from your phone"));
ok("page fresh: name and class", html.includes("Invented Hero") && html.includes("Monk"));
ok("page fresh: hero words from the view", html.includes("A calm wanderer"));
ok("page fresh: today's quest from the view's slot with today's progress", html.includes("Read 1 chapter of manga") && html.includes("✓ done"));
ok("page fresh: raid", html.includes("Time together: 75 of 360 min"));
ok("page fresh: next reward and game master line", html.includes(today.sec.next.line) && html.includes(today.sec.gm.line));
ok("page fresh: perks named like the phone", html.includes("Iron Will") && html.includes("Frost Ward") && html.includes("2 freeze tokens"));
ok("page fresh: custom goal name shown on the web (owner's own login)", html.includes("Custom goal words 7f3a"));
ok("page fresh: goal of a title by its id", html.includes("Finish “Golden &lt;Game&gt;”"));
{
  const g = H.readHero(rows(tDay, { ...vAlone, look: "own look", summary: { ...vAlone.summary, weapon: "Iron Knuckles", armor: "Leather Vest", home: "Tent", wornHome: "Cottage", title: "The Patient" } }), "2026-12-19");
  const p = page(g);
  ok("page: gear, worn home, title and own look like the phone (B27-T05)", p.includes("Iron Knuckles · Leather Vest · Cottage") && p.includes("Title: The Patient") && p.includes("Wearing your own look"));
}
ok("page fresh: only 5 event lines, then a button", (html.match(/class="hv-ev"/g) ?? []).length === 5 && html.includes("Show all 50"));
check("page fresh: all event lines on request", (page(fresh, { allEvents: true }).match(/class="hv-ev"/g) ?? []).length, 50);
ok("page: event lines escaped", page(H.readHero(rows(tDay, setPath(vAlone, ["sec", "events", "lines", 0], "<img src=x onerror=alert(1)>")), "2026-12-19")).includes("&lt;img src=x"));
ok("page: no look id, seed or claim on the page", !/wlk_|seed|claimed|secretclaim|9007199254740993/.test(html));
ok("page: no hero action or generate button", !/data-(plus|finish|generate|buy|active)=/.test(html));

const newDay = H.readHero(rows(tWith), "2026-11-30");
ok("page: a new day whose quests are not picked yet says so", page(newDay).includes("Today's quests are picked when your phone next syncs"));
const otherDay = H.readHero(rows(tDay), "2026-12-20");
check("readHero: another day", otherDay.today.kind, "otherDay");
ok("page: another day is greyed with its day", page(otherDay).includes("From ") && page(otherDay).includes("hv-old"));
const noToday = H.readHero(rows(null), "2026-12-19");
ok("page: no today row = as of the last hero save, no hp", page(noToday).includes("As of the last hero save") && !page(noToday).includes("HP"));
const updating = H.readHero({ ...rows(tDay), hero: { data: hero, rev: 15 } }, "2026-12-19");
check("readHero: hero written after the view", [updating.view.kind, updating.today.kind], ["updating", "no"]);
html = page(updating);
ok("page updating: label and the fallback summary only", html.includes("Updating from your phone") && html.includes("Level 12") && !html.includes("A calm wanderer") && !html.includes("Custom goal") && !html.includes("Iron Will"));
const older = H.readHero(rows(tDay, { ...vAlone, v: 1 }), "2026-12-19");
ok("page older app", older.view.kind === "older" && page(older).includes("older Hobbies app"));
const none = H.readHero({ hero: null, view: null, today: null, head: headOf(vAlone) }, "2026-12-19");
ok("page no hero", none.view.kind === "none" && page(none).includes("No hero yet"));
check("readHero: head not read = nothing fresh", H.readHero({ ...rows(tDay), head: null }, "2026-12-19").view.kind, "updating");
check("readHero: a deleted view row counts as absent", H.readHero({ ...rows(tDay), view: { data: vAlone, rev: 13, deleted: true } }, "2026-12-19").view.kind, "older");
const hiddenGoals = H.readHero(rows(tDay, setPath(vAlone, ["sec", "goals", "v"], 9)), "2026-12-19");
ok("page: a section of a newer version says so, the others show", page(hiddenGoals).includes("Newer on your phone") && page(hiddenGoals).includes("Iron Will"));
ok("page: loading", heroPage(fresh, { items, moments, loaded: false }).includes("Reading your online profile"));

check("heroWords fresh", heroWords(fresh), { name: "Invented Hero", description: "A calm wanderer", personality: "Patient", relationship: "Old friend" });
check("heroWords updating", heroWords(updating), null);
ok("runs on the title sheet", runsBlock(fresh, 2).includes("First run") && runsBlock(fresh, 2).includes("Chapter 120") && runsBlock(fresh, 2).includes("★★★★"));
check("no runs for another title", runsBlock(fresh, 1), "");
check("no runs while updating", runsBlock(updating, 2), "");
check("unknown title id = a title", page(H.readHero(rows(tDay, setPath(vAlone, ["sec", "goals", "list", 1, "item"], 777)), "2026-12-19")).includes("Finish “a title”"), true);

// The wording tables match the phone's source (rpg/RpgEngine.kt questPool, RpgModel.kt Perk / HeroClass).
const kt = src("app/src/main/java/com/hobbies/tracker/rpg/RpgEngine.kt");
const pool = [...kt.matchAll(/QuestDef\("([a-z0-9]+)", "([^"]+)", "([^"]+)"/g)].map((m) => [m[1], m[2], m[3]]);
check("quest pool = the phone's", pool, Object.entries(POOL).map(([k, [e, t]]) => [k, e, t]));
const model = src("app/src/main/java/com/hobbies/tracker/rpg/RpgModel.kt");
const perks = [...model.matchAll(/^\s+([A-Z]+)\("([^"]+)", "([^"]+)", [0-9]+, "/gm)].map((m) => [m[1], m[3], m[2]]);
check("perks = the phone's", perks, Object.entries(PERKS).map(([k, [e, l]]) => [k, e, l]));
const classes = [...model.matchAll(/^\s+([A-Z]+)\("([A-Za-z]+)", "([^"]+)", setOf/gm)].map((m) => [m[1], m[2], m[3]]);
check("class names and emoji = the phone's", classes, Object.keys(CLASS_EMOJI).map((k) => [k, CLASS_LABEL[k], CLASS_EMOJI[k]]));
ok("page updating: the class picture from the summary's class name", html.includes("🥋"));
check("sized quest wording", [questText({ key: "listen", moment: "CAR", target: 90 }), questText({ key: "deck", moment: "DECK", target: 60 }), questText({ key: "two", moment: "", target: 2 })],
  ["Listen to 1 h 30 min of your audiobook", "Play 1 hour on the Steam Deck", "Enjoy two different hobbies"]);

// ------------------------------------------------------------------ static (AC 12)
const webJs = readdirSync(new URL("../web/", import.meta.url)).filter((f) => f.endsWith(".js"));
for (const f of webJs) ok(`${f} writes no rpg row`, !/kind\s*:\s*["']rpg["']/.test(src(`web/${f}`)));
ok("hero.js / heroview.js never write", !/hobbies_write|\.insert\(|\.update\(|\.upsert\(/.test(src("web/hero.js") + src("web/heroview.js")));
ok("the hero row's summary words are not read any more (view words only)", !/heroDescription|heroPersonality|heroRelationship/.test(webJs.map((f) => src(`web/${f}`)).join("\n")));
ok("no reward maths on the page: no xp/level formula", !/xpFor|levelFor|Math\.pow|\*\*\s*1\.5/.test(src("web/hero.js") + src("web/heroview.js")));
ok("no picture fetched by the Hero tab", !/<img|fetch\(|url\(/.test(src("web/hero.js")));

console.log(fail === 0 ? `PASS: ${ran} hero view checks (phone reader and freshness verdicts, page states, wording tables, no hero writes)` : `${fail} FAILURES of ${ran}`);
if (fail) process.exitCode = 1;
