// P7-05a: runs the shared web cases (test-fixtures/p7-05a/web-cases.json) against the REAL modules the web version uses
// (web/look.js, web/library.js, web/tags.js). The phone runs the same file in P705aFixtureTest, so both agree.
// Also checks the web-only pieces with no phone twin (session lines, the shared-title reader).
// Run: node scripts/web-parity-check.mjs (CI runs it from scripts/progression-check.mjs).
import * as idsW from "../web/ids.js";
import { withRowId } from "../web/rowid.js";
import { readFileSync } from "node:fs";
import * as look from "../web/look.js";
import * as lib from "../web/library.js";
import * as tags from "../web/tags.js";
import * as hist from "../web/history.js";
import * as len from "../web/lengths.js";
import * as wn from "../web/whatnow.js";
import * as stats from "../web/stats.js";
import { planEdit, formOf, SEASON_REFUSED } from "../web/edit.js";
import * as opsb from "../web/opsb.js";
import * as fame from "../web/fame.js";

const fx = JSON.parse(readFileSync(new URL("../test-fixtures/p7-05a/web-cases.json", import.meta.url), "utf8"));
const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);
let fail = 0, ran = 0;
const check = (name, got, want) => { ran++; if (!same(got, want)) { fail++; console.log(`FAIL ${name}\n  got      ${JSON.stringify(got)}\n  expected ${JSON.stringify(want)}`); } };

for (const c of fx.look) {
  const ui = look.uiFromPrefs(c.prefs);
  check(`look ${JSON.stringify(c.prefs)}`, ui, c.ui);
  check(`visible ${JSON.stringify(c.prefs)}`, look.visibleMoments(ui, c.recommended), c.visible);
}
for (const c of fx.library.cases) check(`library ${JSON.stringify(c.filter)}`, lib.apply(fx.library.items, c.filter).map((i) => i.id), c.ids);
check("platforms", lib.platforms(fx.library.items), fx.library.platforms);
for (const c of fx.sameTitle) check(`sameTitle ${c.a} / ${c.b}`, lib.sameTitle(c.a, c.b), c.same);
for (const c of fx.norm) check(`norm ${c.s}`, lib.norm(c.s), c.norm);
for (const c of fx.tags) check(`tags ${c.stored}`, tags.parse(c.stored), c.parsed);
for (const c of fx.backToUpNext) {
  const i = fx.library.items.find((x) => x.id === c.id);
  const u = lib.backToUpNext(fx.library.items, i, c.top);
  check(`backToUpNext ${c.id}`, { status: u.status, shelf: u.shelf ?? null, queueOrder: u.queueOrder, finishedAt: u.finishedAt }, c.expect);
}

// Web-only pieces.
const P = (o) => new URLSearchParams(o);
check("share: nothing shared", lib.sharedTitle(P({})), null);
check("share: title wins", lib.sharedTitle(P({ share_title: "  Frieren  ", share_text: "Watch this https://x.y/z" })), "Frieren");
check("share: text without links", lib.sharedTitle(P({ share_text: "https://a.b/c\nHades II  is out\nmore" })), "Hades II is out");
check("share: only a link", lib.sharedTitle(P({ share_url: "https://a.b/c" })), "");
check("share: 200 letters", lib.sharedTitle(P({ share_title: "x".repeat(300) })).length, 200);
check("session +1", hist.sessionText({ kind: "PLUS", type: "MANGA", units: 1, minutes: 6 }), "+1 chapter · 6 min");
check("session hours", hist.sessionText({ kind: "PLUS", type: "GAME", units: 1.5, minutes: 90 }), "+1.5 hours · 90 min");
check("session percent", hist.sessionText({ kind: "PLUS", type: "EBOOK", units: 5, minutes: 20 }), "+5% · 20 min");
check("session timer", hist.sessionText({ kind: "TIMER", type: "GAME", units: 0, minutes: 25 }), "Timer · 25 min");
check("session finish", hist.sessionText({ kind: "FINISH", type: "ANIME", units: 0, minutes: 0 }), "Finished");
const day = 86400000, base = Date.UTC(2026, 11, 14, 12); // a Monday, 13:00 in Brussels
const logs = [
  { itemId: 1, kind: "PLUS", at: base, minutes: 10 }, { itemId: 1, kind: "PLUS", at: base - 10 * 3600000, minutes: 5 }, // 04:00 rule: 03:00 local is the day before
  { itemId: 2, kind: "FINISH", at: base - day, minutes: 0 }, { itemId: 2, kind: "PLUS", at: base - 8 * day, minutes: 7 }, { itemId: 3, kind: "PLUS", at: base + day, minutes: 1 },
];
check("last 7 game days", hist.lastDays(logs, () => "Europe/Brussels", base, 7).map((d) => [d.day, d.sessions.length, d.minutes]),
  [["2026-12-14", 1, 10], ["2026-12-13", 2, 5]]);
check("sessions of a title", hist.sessionsOf(logs, "1").map((l) => l.at), [base, base - 10 * 3600000]);

// P7-05a2: lengths, What now, stats (test-fixtures/p7-05a/web-cases-2.json; the phone runs P705a2FixtureTest).
const f2 = JSON.parse(readFileSync(new URL("../test-fixtures/p7-05a/web-cases-2.json", import.meta.url), "utf8"));
const near = (a, b) => Math.abs(a - b) < 1e-9;
// The main world (top level) and the boundary worlds (f2.worlds) run the same checks.
function world(w, tag) {
  const byId = new Map(w.items.map((i) => [i.id, i]));
  const T0 = w.now;
  for (const c of w.lengths) {
    const i = byId.get(c.id);
    const l = len.left(i, T0);
    check(`${tag} length ${i.title}`, { id: c.id, whole: len.whole(i, T0), left: { ...l, text: l.left ? len.text(l.left) : null },
      episodes: i.type === "ANIME" || i.type === "SERIES" ? len.episodes(i, len.whole(i, T0)) : null, group: len.lengthGroup(i), fraction: len.fraction(i),
      almostDone: wn.almostDone(i, T0), lines: len.lines(i, T0) }, c);
  }
  for (const c of w.library) check(`${tag} library length ${JSON.stringify(c.filter)}`, lib.apply(w.items, c.filter).map((i) => i.id), c.ids);
  for (const c of w.steps) { const i = byId.get(c.id); check(`${tag} story ${i.title}`, { id: c.id, story: wn.story(i), stepNeed: wn.stepNeed(i) }, c); }
  for (const c of w.whatnow) {
    const r = wn.rank(w.items, w.logs, c.ask, c.now, f2.tz, c.hidden, c.bedtime);
    check(`${tag} what now ${JSON.stringify(c.ask)} bed ${c.bedtime} @${c.now}`, r.map((x) => ({ id: x.item.id, reasons: x.reasons, ok: true })),
      c.ranked.map((x, n) => ({ id: x.id, reasons: x.reasons, ok: r[n] != null && near(r[n].score, x.score) })));
  }
  for (const c of w.quick) check(`${tag} quick pick ${c.smart} ${c.out} bed ${c.bedtime} @${c.now}`, wn.quickPick(w.items, w.logs, c.smart, c.out, c.bedtime, c.now, f2.tz), c.pick);
  for (const c of w.stats) {
    const sm = stats.summary(c.period, w.items, w.logs, c.today, f2.tz, T0);
    check(`${tag} stats ${c.period} ${c.today}`, { summary: sm, line: stats.timeLine(sm.time) }, { summary: c.summary, line: c.line });
  }
}
world({ ...f2, now: f2.whatnow[0].now }, "main");
for (const w of f2.worlds) world(w, w.name);
for (const c of f2.fmt) check(`fmt ${c.m}`, len.fmt(c.m), c.fmt);
const T0 = f2.whatnow[0].now;
// P7-05a (T7): the Claude connector's tag rules are an exact copy of web/tags.js (first line = its header).
{
  const ts = readFileSync(new URL("../supabase/functions/hobbies-mcp/tags.ts", import.meta.url), "utf8");
  const js = readFileSync(new URL("../web/tags.js", import.meta.url), "utf8");
  check("connector tags.ts is web/tags.js", ts.slice(ts.indexOf("\n") + 1) === js, true);
}
// P7-05a3: tag writing and the row-number fallback (test-fixtures/p7-05a/web-cases-3.json; the phone runs P705a3FixtureTest).
const f3 = JSON.parse(readFileSync(new URL("../test-fixtures/p7-05a/web-cases-3.json", import.meta.url), "utf8"));
for (const c of f3.encode) check(`tags encode ${JSON.stringify(c.tags)}`, tags.encode(c.tags), c.encoded);
for (const c of f3.withTags) check(`tags withTags ${c.stored} ${c.tags}`, tags.withTags(c.stored == null ? {} : { tags: c.stored }, c.tags).tags ?? null, c.result);
for (const c of f3.toggle) check(`tags toggle ${c.stored} ${c.tag}`, tags.toggle(c.stored == null ? {} : { tags: c.stored }, c.tag).tags ?? null, c.result);
for (const c of f3.rows) {
  const n = idsW.rowNumber(c.kind, c.key, c.data, false);
  check(`row id ${c.kind}:${c.key} ${JSON.stringify(c.data)}`, { number: n, id: n == null ? null : withRowId(c.kind, c.key, c.data, false).id }, { number: c.number, id: c.id });
}
// Web-only: a row is never changed in place, deleted rows and other kinds pass through, and the server's exact id texts
// win over what JavaScript read (7.0 is read as 7, but its text "7.0" is not the row's number: set aside, kept as it is).
{
  const d = { title: "x" }; const r = withRowId("item", "7", d, false);
  check("row id: a copy, the read row untouched", [r.id, d.id, r === d], [7, undefined, false]);
  check("row id: deleted / prefs / list pass through", [withRowId("item", "7", d, true), withRowId("prefs", "main", d, false), withRowId("item", "7", null, false)], [d, d, null]);
  const odd = { id: 7 }; check("row id: exact texts win", withRowId("item", "7", odd, false, { id: "7.0", itemId: null }), odd);
  const same = { id: 7 }; check("row id: already right, same object", withRowId("item", "7", same, false) === same, true);
}

// D521: the web title editor refuses a season below 1 (it used to stop the phone's reward round, D520); 1+ and an
// emptied box (= 1) still save; a season left untouched is never checked or written.
{
  const base = { id: 9, title: "S", type: "SERIES", moment: "BEDTIME", status: "ACTIVE", season: 2, episode: 3 };
  const fields = ["season", "episode", "seasonEpisodes", "episodeMinutes"];
  const edit = (season, b = base) => { const before = formOf(b, fields); const after = { ...before, f: { ...before.f, season } };
    return planEdit({ base: b, before, after, moments: { BEDTIME: { types: ["SERIES", "ANIME"], label: "Bedtime" } }, prefs: {}, queueEnd: () => 1 }); };
  for (const v of ["0", "-1", "0.4", "-0.6", "abc", "1001", "1e9"]) check(`season ${v} refused`, edit(v), { refused: SEASON_REFUSED });
  check("season 1000 saved", edit("1000").item.season, 1000);
  check("season 3 saved", [edit("3").item.season, edit("3").changed], [3, true]);
  check("season 0.6 rounds to 1", edit("0.6").item.season, 1);
  check("season emptied = 1", edit("").item.season, 1);
  const old0 = { ...base, season: 0 }; const b = formOf(old0, fields);
  const r = planEdit({ base: old0, before: b, after: { ...b, f: { ...b.f, episode: "4" } }, moments: { BEDTIME: { types: ["SERIES"], label: "Bedtime" } }, prefs: {}, queueEnd: () => 1 });
  check("untouched season 0 not checked or rewritten", [r.refused, r.item?.season, r.item?.episode], [undefined, 0, 4]);
}

// Web-only: a `length` that isn't an object is read as none (the web never trusts a badly shaped row).
check("length not an object", len.whole({ id: 1, type: "GAME", hoursPlayed: 1, percent: 0, length: "x" }, T0), null);
check("bedtime defaults", [wn.bedtimeOf(null), wn.bedtimeOf({ bedtimeEnabled: false }), wn.bedtimeOf({ bedtimeHour: 23, bedtimeMinute: 5 })], [1350, null, 1385]);

// P7-05b (Wave B, D465-D468): undo, correction (SET), your own length, its shape check and the top-of-Up-next plan,
// against the shared cases the phone also runs (test-fixtures/p7-05b/cases.json, P705bFixtureTest).
{
  const b = JSON.parse(readFileSync(new URL("../test-fixtures/p7-05b/cases.json", import.meta.url), "utf8"));
  for (const c of b.undo) check(`undo: ${c.name}`, opsb.planUndo(c.cur, { before: c.before, after: c.after, logId: 1 }, c.logLive), c.expect);
  for (const c of b.set) check(`set: ${c.name}`, opsb.canon(opsb.applySet(c.cur, c.set)), opsb.canon(c.expect));
  for (const c of b.lengths) check(`length: ${c.name}`, opsb.manualLength(c.minutes, c.now, c.prev), c.expect);
  for (const c of b.clears) check(`clear: ${c.name}`, opsb.clearManual(c.cur), c.expect);
  for (const c of b.shapes) check(`length shape: ${c.name}`, opsb.lengthOk(c.value), c.ok);
  for (const c of b.top) check(`top: ${c.name}`, opsb.planTop(c.queue, c.pick), c.expect);
  // ChatGPT closeout F05: correction numbers at the edges (the phone reads every accepted one: P705bFixtureTest).
  for (const c of b.progress) { check(`correction number: ${c.name}`, opsb.progressOk(c.set), c.ok); check(`correction row: ${c.name}`, opsb.canon(opsb.applySet({ ...c.row, chapter: 15 }, c.set)), opsb.canon(c.row)); }
  // Web-only pieces.
  check("undo window", [opsb.undoOpen(0, 0), opsb.undoOpen(0, opsb.UNDO_MS), opsb.undoOpen(0, opsb.UNDO_MS + 1), opsb.undoOpen(10, 5), opsb.undoOpen(undefined, 5)], [true, true, false, false, false]);
  check("typed length", [opsb.typedMinutes("", ""), opsb.typedMinutes("2", "30"), opsb.typedMinutes("", "45"), opsb.typedMinutes("1.5", ""), Number.isNaN(opsb.typedMinutes("-1", ""))], [null, 150, 45, 90, true]);
  const base = { id: 1, title: "A", chapter: 3, lastActivityAt: 5, note: null };
  check("edit spec: plain edit is no operation", opsb.needsOp(opsb.editSpec(base, { ...base, title: "B" })), false);
  check("edit spec: correction", opsb.editSpec(base, { ...base, chapter: 9, note: "n" }), { changes: { note: "n" }, set: { chapter: 9, minutesLeft: null, hoursPlayed: 0, percent: 0, season: 1, episode: 0, lastActivityAt: 5, achievementPct: null }, length: null });
  check("edit op: changes + set on the online title, newer other fields kept", opsb.planEditOp({ ...base, chapter: 4, rating: 5 }, { changes: { note: "n" }, set: { chapter: 9 }, now: 1 }).after,
    { id: 1, title: "A", chapter: 9, lastActivityAt: null, note: "n", rating: 5, hoursPlayed: 0, percent: 0, season: 1, episode: 0 });
  // Review A L2: a missing progress field becomes the phone's default, never a null the phone can't read.
  check("progress defaults", opsb.progressOf({ chapter: 3 }), { chapter: 3, minutesLeft: null, hoursPlayed: 0, percent: 0, season: 1, episode: 0, lastActivityAt: null, achievementPct: null });
  check("edit op: an unreadable length is never edited here", !!opsb.planEditOp({ ...base, length: { minutes: "x" } }, { length: { minutes: 60 }, now: 1 }).refused, true);
  check("edit op: length on the online title keeps its look-up", opsb.planEditOp({ ...base, length: { minutes: 50, source: "igdb" } }, { length: { minutes: 60 }, now: 7 }).after.length,
    { minutes: 60, source: "manual", confidence: "HIGH", at: 7, found: { minutes: 50, source: "igdb" } });
  // ChatGPT closeout F01: "Clear mine" on what is online now: nothing of yours left = nothing changed (a look-up stays).
  check("edit op: clear when your own length is already gone keeps the online look-up", opsb.planEditOp({ ...base, length: { minutes: 50, source: "igdb" } }, { length: { clear: true }, now: 7 }).refused, opsb.CLEARED_ELSEWHERE);
  check("edit op: clear on 'unknown' writes nothing", opsb.planEditOp({ ...base, length: {} }, { length: { clear: true }, now: 7 }).refused, opsb.CLEARED_ELSEWHERE);
  check("edit op: clear with another edit keeps the online length", opsb.planEditOp({ ...base, length: { minutes: 50, source: "igdb" } }, { changes: { note: "n" }, length: { clear: true }, now: 7 }).after.length, { minutes: 50, source: "igdb" });
  check("edit op: clear of your own length goes back to its look-up", opsb.planEditOp({ ...base, length: { minutes: 9, source: "manual", found: { minutes: 50, source: "igdb" } } }, { length: { clear: true }, now: 7 }).after.length, { minutes: 50, source: "igdb" });
  check("edit op: a correction the phone can't hold is refused", opsb.planEditOp(base, { set: { chapter: 2 ** 31 }, now: 1 }).refused, opsb.NOT_STORABLE);
  check("three-way: another title", opsb.threeWay({ id: 1 }, { id: 1 }, { id: 2 }), null);
}

// P7-05d (D731): the Claude connector's What now, stats, achievements and Hall of fame are exact copies of the web's
// modules (first line = its header; local imports end in .ts instead of .js). P7-05e (D756): opsb (Undo, correction, own length) too.
// P7-06 C4 (D768): the hero display rows' readers and wording (heroview, herotext).
for (const m of ["places", "lengths", "look", "whatnow", "stats", "fame", "opsb", "heroview", "herotext", "imports"]) {
  const ts = readFileSync(new URL(`../supabase/functions/hobbies-mcp/${m}.ts`, import.meta.url), "utf8");
  const js = readFileSync(new URL(`../web/${m}.js`, import.meta.url), "utf8");
  check(`connector ${m}.ts is web/${m}.js`, ts.slice(ts.indexOf("\n") + 1), js.replace(/(from "\.\/[a-z]+)\.js"/g, '$1.ts"'));
}
// P7-05d (D730): achievements and Hall of fame (test-fixtures/p7-05d/web-cases-4.json; the phone runs P705dFixtureTest).
{
  const f4 = JSON.parse(readFileSync(new URL("../test-fixtures/p7-05d/web-cases-4.json", import.meta.url), "utf8"));
  check("achievement list", fame.ALL.map((a) => ({ id: a.id, emoji: a.emoji, title: a.title, description: a.description, target: a.target, from: a.from })), f4.list);
  for (const w of [f4, ...f4.worlds]) {
    check(`${w.name} achievement values`, fame.values(w.items, w.logs, f4.tz, w.status), w.values);
    check(`${w.name} achievements`, fame.achievements(w.items, w.logs, f4.tz, w.status).map((a) => ({ id: a.id, value: a.value, unlocked: a.unlocked })), w.achievements);
    for (const c of w.fame) { const h = fame.hallOfFame(w.items, c.moment); check(`${w.name} hall of fame ${c.moment}`, { ids: h.titles.map((i) => i.id), average: h.average, line: h.line }, { ids: c.ids, average: c.average, line: c.line }); }
  }
  // Values the page shows are never raw text from the status row (a bad report reads as "unknown").
  check("phone status: only whole counts", [fame.values([], [], f4.tz, { streak: { best: "7" }, scrollCatcher: { choseHobby: 1e20 } }).streak, fame.values([], [], f4.tz, { scrollCatcher: { choseHobby: 1e20 } }).scroll], [null, null]);
}

// Phase 7 audit F02 (D782): imported history (P7-08, D720) counts like on the phone: dormant titles and imported finishes
// stay out of achievements and Stats finishes, the Hall of fame keeps every finished title (test-fixtures/p7-audit/
// import-parity.json; the phone runs P7AuditImportParityTest). The connector's copies run the same cases.
{
  const fi = JSON.parse(readFileSync(new URL("../test-fixtures/p7-audit/import-parity.json", import.meta.url), "utf8"));
  for (const w of fi.worlds) {
    const v = fame.values(w.items, w.logs, fi.tz, null);
    check(`${w.name} import values`, { finished: v.finished, finishedAudiobook: v.finishedAudiobook, finishedEbook: v.finishedEbook, rated: v.rated }, w.values);
    const all = fame.achievements(w.items, w.logs, fi.tz, null);
    const un = Object.fromEntries(Object.keys(w.unlocked).map((id) => [id, all.find((a) => a.id === id).unlocked]));
    check(`${w.name} import unlocks`, un, w.unlocked);
    const h = fame.hallOfFame(w.items, null);
    check(`${w.name} import hall of fame`, { ids: h.titles.map((i) => i.id), line: h.line }, w.fame);
    for (const c of w.stats) {
      const sm = stats.summary(c.period, w.items, w.logs, c.today, fi.tz, fi.now);
      check(`${w.name} import stats ${c.period}`, { finished: sm.finished, highlights: sm.highlights }, { finished: c.finished, highlights: c.highlights });
    }
  }
}

console.log(fail === 0 ? `PASS: ${ran} web parity checks (look, Library, duplicates, tags, back to Up next, share, sessions, lengths, What now, stats, tag writing, row ids, Wave B ops, achievements, Hall of fame)` : `${fail} FAILURES of ${ran}`);
if (fail) process.exitCode = 1;
await import("./connector-check.mjs");
// P7-09f (D715/D716): the web sign-in link rule and the page's content security policy.
await import("./web-signin-check.mjs");
await import("./web-skin-check.mjs");
// P7-06 C2: the hero display rows' readers and the Hero tab (web/heroview.js, web/hero.js) against the phone's golden cases.
await import("./hero-view-check.mjs");
// P7-06 C4 (D768): Claude's hero tools on the same golden rows, with their output allow-lists in every state.
await import("./hero-tools-check.mjs");
