// P4-02 (C08, B04b blocker, SYNTHETIC ONLY): strict hero read-back through the WHOLE isolated HTTP path.
// The one known "Replace my online profile" read-back mismatch came from the emulator's test server decoding request
// chunks one by one (B22, fixed in http-body.mjs; http-body.test.mjs proves the reader alone). This test runs the real
// test server (supabase/tests/test-server.mjs) on a throwaway PostgreSQL database and replaces the online profile with a
// large synthetic hero, sent in pieces that split multi-byte characters, then reads the hero row back and compares it
// strictly: same JSON, the 64-bit seed digit for digit, no replacement character. 20 different chunk patterns, run once
// each in one deterministic loop (no reruns). Failing-first: the same transmission to a naive chunk-by-chunk reader
// breaks the text. The real-save release blocker (isolated copy of the real save, Ultimate Bug Check) stays OPEN.
//   PGHOST/PGPORT/PGUSER/PGPASSWORD  a throwaway server (CI: postgres:16 service). Never the live project.
//   HOBBIES_DISPOSABLE_DB=1           required opt-in (closeout F04, see disposable-db.mjs)
import http from "node:http";
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { mkdtempSync, readFileSync, existsSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import pg from "pg";
import { assertDisposable } from "./disposable-db.mjs";

const here = dirname(fileURLToPath(import.meta.url));
// Closeout F04: positive proof of an approved disposable database (opt-in, local server, superuser, no Supabase schemas)
// before the test server starts; the hosted-name refusal stays as a second line.
if (/supabase\.(co|com)/.test(String(process.env.PGHOST ?? ""))) throw new Error("Refusing: throwaway database only");
await assertDisposable(pg);
const SEED = "9007199254740993"; // 2^53 + 1: not representable as a JavaScript number
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// ---------------------------------------------------------------- the synthetic hero (as TEXT, so the seed stays exact)
function heroText(n) {
  const claimed = Array.from({ length: 2000 }, (_, i) => JSON.stringify(`quest:${i}:${1_796_317_609_695 + i * (n + 1)}`)).join(",");
  const log = Array.from({ length: 1400 }, (_, i) => JSON.stringify({ at: 1_796_317_609_695 + i, text: `Defeated Synthetic Boss ${i} · +${230 + n} gold · Mönk 🐉 ü ${"·".repeat(i % 7)}` })).join(",");
  return `{"heroClass":"MONK","name":"Mönk 🧘 \\"Zen\\" ${n}","seed":${SEED},"gold":${4518 + n},"xp":0.30000000000000004,` +
    `"rate":1.0E-7,"big":1.7976931348623157E308,"half":12.50,"flag":true,"none":null,"claimed":[${claimed}],` +
    `"stable":{"zones":[{"from":0,"zone":"Europe/Brussels"}],"empty":{},"list":[]},"log":[${log}]}`;
}

// P7-04a (AC7, D533): the hero's display row `rpg/hero_view` (shape of cloud/HeroView.kt), with a whole number beyond
// 2^53 written as text and multi-byte names; read back string-exact over the same 20 chunk patterns.
// P7-06 C1 (D606): version 2 with its `sec` sections (multi-byte event lines and names), and today's row `rpg/hero_today`.
function viewText(n) {
  const lines = Array.from({ length: 50 }, (_, i) => JSON.stringify(`Defeated Synthetic Boss ${i} · +${230 + n} gold · Mönk 🐉 ü ${"·".repeat(i % 7)}`)).join(",");
  return `{"v":2,"heroGen":${n},"epoch":"p402-epoch-${n}","heroRev":null,"heroFormat":1,"heroClass":"MONK","name":"Mönk 🧘 \\"Zen\\" ${n}",` +
    `"summary":{"class":"Monk","level":${12 + n},"gold":"9007199254740993","title":"Ü 🐉 ${"·".repeat(n % 7)}"},"look":"own look","bosses":${n},` +
    `"zones":[{"from":0,"zone":"Europe/Brussels"}],"story":[],"assets":[],` +
    `"sec":{"events":{"v":1,"lines":[${lines}],"more":${n}},"companions":{"v":1,"list":[{"item":${n},"name":"Fïnn 🐾 ${n}","plan":"QUAD","form":2,"forms":4,"born":1796317609695,"legacy":false,"life":[]}],"more":0},` +
    `"perks":{"v":1,"perks":{"IRON":${n % 4}},"tokens":${n % 3}}}}`;
}
function todayText(n) {
  return `{"v":1,"heroGen":${n},"epoch":"p402-epoch-${n}","heroRev":null,"day":"2026-12-19",` +
    `"sec":{"numbers":{"v":1,"level":${12 + n},"xp":${4518 + n},"xpToNextLevel":40,"hp":90,"maxHp":100,"missedDays":0,"stats":{"wis":${n}}},` +
    `"gm":{"v":1,"line":"No rush today. Fïnn 🐉 ${"·".repeat(n % 7)} waits for you, if it fits."},` +
    `"progress":{"v":1,"quests":[{"id":"quest:2026-12-19:manga","key":"manga","progress":0.30000000000000004,"target":2.0,"done":false}],` +
    `"raid":{"id":"raid:2026-12-14","minutes":12,"targetMinutes":360,"moments":1,"targetMoments":3,"endsOn":"2026-12-20","closed":false,"done":false},"goals":[]}}}`;
}

// ---------------------------------------------------------------- sending a body in pieces that split characters
/** Byte offsets that fall INSIDE a multi-byte UTF-8 character. */
const innerCuts = (bytes) => { const c = []; for (let i = 1; i < bytes.length; i++) if ((bytes[i] & 0xc0) === 0x80) c.push(i); return c; };

/** Writes [bytes]: the first [splits] pieces end inside a character, each written on its own with a pause, then the rest in [chunk]-byte pieces. */
async function writeSplit(req, bytes, splits, chunk) {
  const cuts = innerCuts(bytes);
  const step = Math.max(1, Math.floor(cuts.length / (splits + 1)));
  let from = 0; let made = 0;
  for (let k = 1; k <= splits; k++) {
    const at = cuts[k * step]; if (at === undefined || at <= from) continue;
    req.write(bytes.subarray(from, at)); from = at; made++;
    await sleep(8);
  }
  for (; from < bytes.length; from += chunk) req.write(bytes.subarray(from, Math.min(bytes.length, from + chunk)));
  req.end();
  return made;
}

function post(port, path, text, headers, splits, chunk) {
  return new Promise((resolve, reject) => {
    const bytes = Buffer.from(text, "utf8");
    const req = http.request({ port, host: "127.0.0.1", method: "POST", path, headers: { "content-type": "application/json", ...headers } }, (r) => {
      const p = []; r.on("data", (d) => p.push(d)); r.on("end", () => resolve({ status: r.statusCode, text: Buffer.concat(p).toString("utf8"), made }));
    });
    req.on("error", reject);
    let made = 0;
    writeSplit(req, bytes, splits, chunk).then((m) => { made = m; }, reject);
  });
}
function get(port, path, headers) {
  return new Promise((resolve, reject) => {
    http.get({ port, host: "127.0.0.1", path, headers }, (r) => { const p = []; r.on("data", (d) => p.push(d)); r.on("end", () => resolve(Buffer.concat(p).toString("utf8"))); }).on("error", reject);
  });
}

/** Same values: formatting differences (12.50 vs 12.5, 1.0E-7, key order) are not differences; text must be identical. */
function same(a, b, path = "$") {
  if (typeof a === "number" && typeof b === "number") { assert.ok(a === b, `${path}: ${a} vs ${b}`); return; }
  if (a === null || b === null || typeof a !== "object" || typeof b !== "object") { assert.equal(b, a, path); return; }
  assert.equal(Array.isArray(b), Array.isArray(a), path);
  if (Array.isArray(a)) { assert.equal(b.length, a.length, `${path} length`); a.forEach((x, i) => same(x, b[i], `${path}[${i}]`)); return; }
  assert.deepEqual(Object.keys(b).sort(), Object.keys(a).sort(), `${path} keys`);
  for (const k of Object.keys(a)) same(a[k], b[k], `${path}.${k}`);
}

// ---------------------------------------------------------------- failing-first: the reader the test server used before B22
{
  const naive = http.createServer((req, res) => { let s = ""; req.on("data", (d) => { s += d; }); req.on("end", () => res.end(s)); }).listen(0); // the pre-B22 reader
  await new Promise((r) => naive.on("listening", r));
  const text = heroText(0);
  const r = await post(naive.address().port, "/", text, {}, 25, 65536);
  naive.close();
  assert.ok(r.made >= 20, `pieces split inside characters: ${r.made}`);
  assert.notEqual(r.text, text, "failing-first: a chunk-by-chunk reader must break split characters");
  assert.ok(r.text.includes("�"), "failing-first: the broken text holds replacement characters");
  console.log(`PASS (failing-first): a chunk-by-chunk reader breaks the hero (${r.made} split characters)`);
}

// ---------------------------------------------------------------- the real test server on a throwaway database
const dir = mkdtempSync(join(tmpdir(), "p402-readback-"));
const tokenFile = join(dir, "token.txt");
const port = 54500 + Math.floor(Math.random() * 400);
const srv = spawn(process.execPath, [join(here, "test-server.mjs"), String(port), tokenFile], { stdio: ["ignore", "pipe", "pipe"], env: process.env });
let log = ""; srv.stdout.on("data", (d) => { log += d; }); srv.stderr.on("data", (d) => { log += d; });
try {
  for (let i = 0; i < 60 && !(existsSync(tokenFile) && readFileSync(tokenFile, "utf8").length > 0); i++) await sleep(500);
  assert.ok(existsSync(tokenFile), "the test server started: " + log);
  for (let i = 0; i < 20 && !log.includes("test server on port"); i++) await sleep(250);
  const auth = { authorization: `Bearer ${readFileSync(tokenFile, "utf8").trim()}` };
  const state = async () => JSON.parse(await get(port, "/__control/state", {}));

  const patterns = Array.from({ length: 20 }, (_, n) => ({ splits: 10 + (n % 5) * 5, chunk: [1, 7, 61, 509, 4093, 16381, 65521][n % 7] * (n < 7 ? 1 : 3) }));
  let n = 0; let totalSplits = 0;
  for (const p of patterns) {
    n++;
    const hero = heroText(n);
    const rid = `p402-readback-${n}`;
    const view = viewText(n);
    const today = todayText(n);
    const rows = `[{"kind":"rpg","id":"hero","data":${hero}},{"kind":"rpg","id":"hero_view","data":${view}},{"kind":"rpg","id":"hero_today","data":${today}},{"kind":"item","id":"1","data":{"id":1,"title":"Synthetic · Title ${n} 🐉","moment":"QUICK","status":"ACTIVE"}}]`;
    const st = await post(port, "/rest/v1/rpc/hobbies_restore_stage", `{"p_restore_id":"${rid}","p_rows":${rows}}`, auth, p.splits, p.chunk);
    assert.equal(st.status, 200, `stage ${n}: ${st.text}`);
    totalSplits += st.made;
    const head = await state();
    const cm = await post(port, "/rest/v1/rpc/hobbies_restore_commit",
      JSON.stringify({ p_restore_id: rid, p_expected_rev: head.rev, p_expected_count: 4, p_new_epoch: `p402-epoch-${n}`, p_device: "p402-phone" }), auth, 0, 1 << 20);
    assert.equal(cm.status, 200, `commit ${n}: ${cm.text}`);
    assert.match(cm.text, /"status"\s*:\s*"replaced"/, `commit ${n}: ${cm.text}`);
    // Read back the way the phone does (records by kind and id), as text.
    const back = await get(port, "/rest/v1/records?select=*&kind=eq.rpg&id=eq.hero", auth);
    assert.ok(!back.includes("�"), `pattern ${n}: a replacement character came back`);
    const seed = /"seed"\s*:\s*(-?\d+)/.exec(back)?.[1];
    assert.equal(seed, SEED, `pattern ${n}: the 64-bit seed digit for digit`);
    const row = JSON.parse(back);
    assert.equal(row.length, 1, `pattern ${n}: one hero row`);
    same(JSON.parse(hero), row[0].data, `pattern ${n} hero`);
    assert.equal((await state()).heroSeed, SEED, `pattern ${n}: the stored row's seed`);
    // P7-04a: the display row comes back string-exact; its big number stays text.
    const vback = await get(port, "/rest/v1/records?select=*&kind=eq.rpg&id=eq.hero_view", auth);
    assert.ok(!vback.includes("�"), `pattern ${n}: a replacement character came back in the view`);
    const vrow = JSON.parse(vback);
    assert.equal(vrow.length, 1, `pattern ${n}: one view row`);
    same(JSON.parse(view), vrow[0].data, `pattern ${n} view`);
    assert.equal(vrow[0].data.summary.gold, "9007199254740993", `pattern ${n}: a number beyond 2^53 stays text`);
    // P7-06 C1: today's display row comes back string-exact too (the 0.30000000000000004 progress digit for digit).
    const tback = await get(port, "/rest/v1/records?select=*&kind=eq.rpg&id=eq.hero_today", auth);
    assert.ok(!tback.includes("\uFFFD"), `pattern ${n}: a replacement character came back in today's row`);
    assert.ok(tback.includes("0.30000000000000004"), `pattern ${n}: today's progress digit for digit`);
    const trow = JSON.parse(tback);
    assert.equal(trow.length, 1, `pattern ${n}: one today row`);
    same(JSON.parse(today), trow[0].data, `pattern ${n} today`);
  }
  assert.ok(totalSplits >= 200, `characters split across pieces: ${totalSplits}`);
  console.log(`PASS: ${patterns.length} chunk patterns, ${totalSplits} characters split across pieces, a ~${Math.round(Buffer.byteLength(heroText(1)) / 1024)} KB hero read back identical every time (seed ${SEED} exact, no replacement characters), and the hero_view and hero_today rows string-exact`);
} finally {
  srv.kill();
  rmSync(dir, { recursive: true, force: true });
}
