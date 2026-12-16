// P7-05a: runs the shared web cases (test-fixtures/p7-05a/web-cases.json) against the REAL modules the web version uses
// (web/look.js, web/library.js, web/tags.js). The phone runs the same file in P705aFixtureTest, so both agree.
// Also checks the web-only pieces with no phone twin (session lines, the shared-title reader).
// Run: node scripts/web-parity-check.mjs (CI runs it from scripts/progression-check.mjs).
import { readFileSync } from "node:fs";
import * as look from "../web/look.js";
import * as lib from "../web/library.js";
import * as tags from "../web/tags.js";
import * as hist from "../web/history.js";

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

console.log(fail === 0 ? `PASS: ${ran} web parity checks (look, Library, duplicates, tags, back to Up next, share, sessions)` : `${fail} FAILURES of ${ran}`);
if (fail) process.exitCode = 1;
