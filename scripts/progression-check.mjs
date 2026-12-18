// B04a: runs the shared progression cases (test-fixtures/b04a/progression-rules.json) against the REAL rule modules the
// web version (web/progress.js, used by web/app.js) and the Claude connector (supabase/functions/hobbies-mcp/progress.ts,
// used by index.ts) run. The phone runs the same file in ProgressRulesFixtureTest. Run: node scripts/progression-check.mjs
import { readFileSync } from "node:fs";
import * as web from "../web/progress.js";
import * as connector from "../supabase/functions/hobbies-mcp/progress.ts";

const fx = JSON.parse(readFileSync(new URL("../test-fixtures/b04a/progression-rules.json", import.meta.url), "utf8"));
const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);
const sortKeys = (o) => o == null ? o : Object.fromEntries(Object.keys(o).sort().map((k) => [k, o[k]]));
let fail = 0, ran = 0;
for (const [name, impl] of [["web", web], ["connector", connector]]) {
  for (const c of fx.cases) {
    if (!c.clients.includes(name)) continue;
    ran++;
    const p = c.params;
    let got;
    switch (c.action) {
      case "plus": got = impl.plus(c.item, p.amount, c.now, p.reportedMinutes); break;
      case "finish": got = impl.finish(c.item, c.now); break;
      case "nextAfterFinish": got = { next: impl.nextAfterFinish(c.item, p.items, p.promote, c.now) }; break;
      case "promotesOnFinish": got = { promotes: Object.fromEntries(Object.keys(c.expect.promotes).map((m) => [m, impl.promotesOnFinish(m)])) }; break;
      case "momentsToday": got = { moments: impl.momentsToday(p.logs, p.zone, c.now) }; break;
      default: console.log(`FAIL ${name}: ${c.name}: unknown action ${c.action}`); fail++; continue;
    }
    const e = c.expect;
    let ok;
    if (e.refused) ok = got.refused === e.refused;
    else if (c.action === "plus" || c.action === "finish") ok = !got.refused && same(sortKeys(got.after), sortKeys(e.item)) && same(sortKeys(got.log), sortKeys(e.log));
    else if (c.action === "nextAfterFinish") ok = same(sortKeys(got.next), sortKeys(e.next));
    else ok = same(got, e);
    if (!ok) { console.log(`FAIL ${name}: ${c.name}\n  got      ${JSON.stringify(got)}\n  expected ${JSON.stringify(e)}`); fail++; }
  }
}
console.log(fail === 0 ? `PASS: ${ran} case runs (web + connector), ${fx.cases.length} cases in the file` : `${fail} FAILURES`);
if (fail !== 0) process.exit(1);
// P7-05a: the web's shared parity cases run here too, so CI's existing step covers them (build.yml is owner-merged).
await import("./web-parity-check.mjs");
// P7-08 (AC4): web edits, +1 and finish keep an imported title's marker.
await import("./import-marks-check.mjs");
