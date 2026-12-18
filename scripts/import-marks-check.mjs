// P7-08 (AC4): a golden online row of an imported title goes through the web's real edit, +1 and finish code (the Claude
// connector edits a copy of the stored row the same way, `{...before}`); the import marker must come back unchanged in
// every written row, so a web or Claude edit never turns imported history into a normal title or drops its marker.
// Run: node scripts/import-marks-check.mjs (CI runs it from scripts/progression-check.mjs).
import { plus, finish } from "../web/progress.js";
import { planEdit, formOf } from "../web/edit.js";

const row = {
  id: 9001, title: "Made-up Imported Manga", type: "MANGA", moment: "QUICK", status: "ON_HOLD", chapter: 12, totalChapters: 40,
  addedAt: 1700000000000, rating: 4,
  importId: "imp_0123456789abcdef0123456789abcdef",
  importBase: "v2;t=1796040000000;src=MAL;ext=manga:12;ch=12;pct=0;hm=0;s=1;ep=0;ml=;tm=;fin=0;fp=0123456789abcdef",
};
let fail = 0;
const keeps = (what, r) => {
  const ok = r && r.importId === row.importId && r.importBase === row.importBase;
  console.log(`${ok ? "ok" : "FAILED"}: ${what} keeps the import marker`);
  if (!ok) fail++;
};
keeps("+1", plus(row, null, 1796050000000).after);
keeps("finish", finish(row, 1796050000000).after);
const fields = ["chapter", "totalChapters"];
const before = formOf(row, fields);
const r = planEdit({ base: row, before, after: { ...before, f: { ...before.f, note: "made-up note", chapter: "13" } },
  moments: { QUICK: { types: ["MANGA"], label: "Quick" } }, prefs: {}, queueEnd: () => 1 });
keeps("an edit", r.item);
if (fail) { console.log(`import-marks-check: ${fail} FAILED`); process.exit(1); }
console.log("import-marks-check: all ok");
