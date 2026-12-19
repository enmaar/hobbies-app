// P4-06 (D125-D129): runs the shared ID cases (test-fixtures/p4-06/ids-golden.json) against the REAL id modules of the
// web version (web/ids.js) and the Claude connector (supabase/functions/hobbies-mcp/ids.ts). The phone runs the same
// file in IdsTest, the server check runs it in supabase/tests/p406-ids-db.test.mjs. Run: node scripts/ids-check.mjs
import { readFileSync } from "node:fs";
import * as web from "../web/ids.js";
import * as connector from "../supabase/functions/hobbies-mcp/ids.ts";

const fx = JSON.parse(readFileSync(new URL("../test-fixtures/p4-06/ids-golden.json", import.meta.url), "utf8"));
let fail = 0, ran = 0;
const bad = (m) => { fail++; console.log("FAIL " + m); };
for (const [name, impl] of [["web", web], ["connector", connector]]) {
  for (const c of fx.number) {
    ran++;
    const got = impl.idNumber(c.s);
    const want = c.n == null ? null : Number(c.n);
    if (got !== want) bad(`${name}: idNumber(${JSON.stringify(c.s)}) = ${got} (want ${want})`);
    // A number that is a valid id is also accepted as a JavaScript number, and spelled back exactly.
    if (want != null && (impl.idNumber(want) !== want || impl.idText(want) !== c.s)) bad(`${name}: ${c.s} as a number`);
  }
  for (const n of [0, -1, 1.5, 2 ** 53, 2 ** 53 + 2, Number.NaN, Infinity, "7", null, undefined, {}]) {
    ran++;
    if (typeof n !== "string" && impl.idNumber(n) !== null) bad(`${name}: idNumber(${String(n)}) must be null`);
  }
  for (const c of fx.band) { ran++; if (impl.idBand(Number(c.n)) !== c.band) bad(`${name}: band ${c.n} = ${impl.idBand(Number(c.n))}`); }
  for (const c of fx.derived) {
    ran++;
    let got = null;
    try { got = impl.derivedId(c.kind, ...c.parts); } catch { got = null; }
    if (got !== c.id) bad(`${name}: derivedId(${c.kind}, ${JSON.stringify(c.parts)}) = ${got} (want ${c.id})`);
  }
  for (const c of fx.newKind) { ran++; if (impl.isNewKindId(c.id) !== c.ok) bad(`${name}: isNewKindId(${c.id})`); }
  for (const id of fx.legacyKept) { ran++; if (impl.isNewKindId(id)) bad(`${name}: legacy ${id} must not look like a new-kind id`); }
  // New web/Claude numbers: safe, in the new band, distinct.
  const seen = new Set();
  for (let k = 0; k < 50000; k++) {
    const n = impl.newWebId();
    if (!Number.isSafeInteger(n) || impl.idBand(n) !== "WEB" || seen.has(n)) { bad(`${name}: newWebId ${n}`); break; }
    seen.add(n);
  }
  ran++;
  for (let k = 0; k < 2000; k++) { const id = impl.mintedId("job"); if (!impl.isNewKindId(id)) { bad(`${name}: mintedId ${id}`); break; } }
  ran++;
  if (impl.WIRE !== 2) bad(`${name}: WIRE`); // P7-04a (D531): WIRE 2 in all three clients together
  // D129: a head without wire fields is version 1; a newer minimum stops writes.
  ran++;
  if (impl.wireRefusal({}) !== null || impl.wireRefusal(null) !== null || impl.wireRefusal({ wireMin: 1 }) !== null || impl.wireRefusal({ wireMin: 2 }) !== null || !impl.wireRefusal({ wireMin: 3 })) bad(`${name}: wireRefusal`);
  for (const c of fx.wireMin) { ran++; if ((impl.wireRefusal(c.head) !== null) !== c.blocked) bad(`${name}: wireRefusal(${JSON.stringify(c.head)})`); }
  // Review round 1: a row is read only when its own id field (and a session's title number) agree (phone: CloudRows.rowNumber).
  for (const c of fx.rowNumber) {
    ran++;
    const got = impl.rowNumber(c.kind, c.id, c.data, c.deleted);
    if (got !== (c.n == null ? null : Number(c.n))) bad(`${name}: rowNumber(${JSON.stringify(c)}) = ${got}`);
  }
  // P4-06 closeout (correction 4): rows as the server prints them. JavaScript rounds a number such as 7.0000000000000001
  // to 7 while reading JSON, so the web and the connector judge the id fields by their exact text (data->>'id' and
  // data->>'itemId', read with the row); the phone reads the same raw text; the server agrees (p406-closeout-db).
  for (const c of fx.rawRow) {
    ran++;
    const got = impl.rowNumber(c.kind, c.id, JSON.parse(c.raw), c.deleted, { id: c.idText, itemId: c.itemIdText });
    if (got !== (c.n == null ? null : Number(c.n))) bad(`${name}: raw row ${c.kind}:${c.id} ${c.raw} = ${got}`);
  }
}
// P7-06 C4 (T24, D768): the phone's id kinds. Both lists together are exactly Kotlin's Ids.KINDS (read from Ids.kt, so a
// new phone kind fails here until it is listed); the phone-only kinds are recognised but never made off the phone.
{
  const kt = readFileSync(new URL("../app/src/main/java/com/hobbies/tracker/data/Ids.kt", import.meta.url), "utf8");
  const set = /val KINDS: Set<String> = setOf\(([^)]*)\)/.exec(kt);
  const phone = set ? [...set[1].matchAll(/"([a-z]+)"/g)].map((m) => m[1]).sort() : [];
  for (const [name, impl] of [["web", web], ["connector", connector]]) {
    ran++;
    const both = [...impl.KINDS, ...impl.PHONE_KINDS].sort();
    if (!phone.length || JSON.stringify(both) !== JSON.stringify(phone)) bad(`${name}: KINDS + PHONE_KINDS = ${both} (phone ${phone})`);
    ran++;
    if (impl.KINDS.some((k) => impl.PHONE_KINDS.includes(k))) bad(`${name}: a kind in both lists`);
    // Shapes the display rows and the hero name (Ids.kt comments): recognised; malformed ones are not.
    for (const id of ["hid_0123456789abcdef0123456789abcdef", "wlk_0123456789abcdef0123456789abcdef", "crd_0123456789abcdef0123456789abcdef",
      "mem_0123456789abcdef0123456789abcdef", "stage:7:r2:s1:3", "cmp:7", "cfm:7:2", "cml:7:1", "exp:12", "col:invented-set:done", "asc:3"]) {
      ran++; if (!impl.isNewKindId(id)) bad(`${name}: ${id} must be recognised`);
    }
    for (const id of ["cmp:07", "cmp:", "hid_0123", "cmp:7:X", "zzz:1", "stagex:1"]) { ran++; if (impl.isNewKindId(id)) bad(`${name}: ${id} must not be recognised`); }
    for (const k of impl.PHONE_KINDS) {
      ran++;
      let made = 0;
      try { impl.derivedId(k, 1); made++; } catch {}
      try { impl.mintedId(k); made++; } catch {}
      if (made) bad(`${name}: ${k} was made off the phone`);
    }
  }
}
console.log(fail === 0 ? `PASS: ${ran} shared ID cases (web + Claude connector)` : `${fail} FAILURES of ${ran}`);
process.exit(fail ? 1 : 0);
