// B03b: checks the web and Claude-connector day rules against the shared cases (test-fixtures/b03b/day-rules.json).
// The phone runs the same cases in DayRulesTest. Run: node scripts/day-rules-check.mjs  (Node 22.18+: loads .ts directly)
import { readFileSync } from "node:fs";
import * as web from "../web/dayrules.js";
import * as connector from "../supabase/functions/hobbies-mcp/dayrules.ts";

const fx = JSON.parse(readFileSync(new URL("../test-fixtures/b03b/day-rules.json", import.meta.url), "utf8"));
let fail = 0;
for (const [name, impl] of [["web", web], ["connector", connector]]) {
  if (impl.RESET_HOUR !== fx.resetHour) { console.log(`FAIL ${name}: reset hour ${impl.RESET_HOUR}`); fail++; }
  for (const c of fx.cases) {
    const cal = impl.calendarDay(c.at, c.zone), game = impl.gameDay(c.at, c.zone);
    if (cal !== c.calendarDay || game !== c.gameDay) {
      console.log(`FAIL ${name}: ${c.name}: got ${cal}/${game}, expected ${c.calendarDay}/${c.gameDay}`); fail++;
    }
  }
}
// B04b: the hero's zone history (zoneAt) and the cross-client daily goal (test-fixtures/b04b/zone-history.json; the
// phone runs the same cases in ZoneHistoryTest).
import * as webProgress from "../web/progress.js";
import * as connProgress from "../supabase/functions/hobbies-mcp/progress.ts";
const zh = JSON.parse(readFileSync(new URL("../test-fixtures/b04b/zone-history.json", import.meta.url), "utf8"));
for (const [name, impl, prog] of [["web", web, webProgress], ["connector", connector, connProgress]]) {
  for (const c of zh.cases) {
    const z = impl.zoneAt(c.zones, c.at, c.fallback), g = impl.gameDay(c.at, z);
    if (z !== c.zone || g !== c.gameDay) { console.log(`FAIL ${name}: zone history: ${c.name}: got ${z}/${g}, expected ${c.zone}/${c.gameDay}`); fail++; }
  }
  const goal = prog.momentsToday(zh.goal.logs, (ms) => impl.zoneAt(zh.goal.zones, ms, zh.goal.fallback), zh.goal.now);
  if (goal !== zh.goal.momentsToday) { console.log(`FAIL ${name}: daily goal with zone history: got ${goal}, expected ${zh.goal.momentsToday}`); fail++; }
}
console.log(fail === 0 ? `PASS: ${fx.cases.length} cases x 2 (web, connector); ${zh.cases.length} zone-history cases + 1 daily goal x 2` : `${fail} FAILURES`);
process.exit(fail === 0 ? 0 : 1);
