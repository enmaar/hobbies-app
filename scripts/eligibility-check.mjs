// P4-03 (D100-D104): runs the shared eligibility cases (test-fixtures/p4-03/eligibility-cases.json) against the REAL rule
// modules of the web version (web/places.js) and the Claude connector (supabase/functions/hobbies-mcp/eligibility.ts).
// The phone runs the same file in MomentSwitchFixtureTest. Run: node scripts/eligibility-check.mjs
import { readFileSync } from "node:fs";
import * as web from "../web/places.js";
import * as connector from "../supabase/functions/hobbies-mcp/eligibility.ts";

const fx = JSON.parse(readFileSync(new URL("../test-fixtures/p4-03/eligibility-cases.json", import.meta.url), "utf8"));
let fail = 0, ran = 0;
const prefsOf = (kobo) => (kobo == null ? {} : { "ui.momentOn.KOBO": kobo });
for (const [name, impl] of [["web", web], ["connector", connector]]) {
  for (const c of fx.place) {
    ran++;
    const i = { status: c.status, shelf: c.shelf };
    const got = [impl.placeOf(i), impl.setAside(i)];
    if (got[0] !== c.place || got[1] !== c.setAside) { fail++; console.log(`FAIL ${name}: place of ${JSON.stringify(i)} = ${got} (want ${c.place}, ${c.setAside})`); }
  }
  for (const c of fx.refuses) {
    ran++;
    const got = impl.refusesPlace(prefsOf(c.kobo), c.moment, c.to);
    if (got !== c.refused) { fail++; console.log(`FAIL ${name}: refuses ${c.moment} -> ${c.to} with Kobo ${c.kobo} = ${got} (want ${c.refused})`); }
  }
  // A missing settings row is the default too: Kobo off.
  ran++;
  if (impl.momentOff(null, "KOBO") !== true || impl.momentOff(undefined, "QUICK") !== false) { fail++; console.log(`FAIL ${name}: no settings row must mean Kobo off, other moments on`); }
}
console.log(fail === 0 ? `PASS: ${ran} shared eligibility cases (web + Claude connector)` : `${fail} FAILURES of ${ran}`);
process.exit(fail ? 1 : 0);
