// P4-09b: the lab runner, used ONLY by .github/workflows/lab.yml from the owner-only `lab` branch, each run started
// and approved by the owner (D138). It never prints connection details, passwords, prompts, outputs or owner words.
//
//   node finance/run.mjs install   [lab-admin]      installs the journal (real mode) + throwaway first logins + genesis
//   node finance/run.mjs selfcheck [lab-send]       chain verifies, real mode, enforcement probes, sweep; moves no money
//   node finance/run.mjs export    [lab-reconcile]  writes the export (JSON lines) to $FIN_EXPORT_FILE after verifying it
//   node finance/run.mjs approve   [lab-admin]      P4-10: writes the owner's stage-1 envelope (two approvals) with the
//                                                   owner's exact card words ($FIN_OWNER_WORDS, $FIN_OWNER_SOURCE)
//   node finance/run.mjs generate  [lab-send]       P4-10: the 18-image run through the journal ($OPENAI_API_KEY only here)
//   node finance/run.mjs reconcile_total [lab-reconcile] P4-10 (D148): OpenAI usage total ($FIN_OWNER_USAGE_USD) vs journal
//   node finance/run.mjs upgrade   [lab-admin]      P4-13a/P5-PICa/P5-PICb1: brings the existing journal to the current
//                                                   functions in one transaction; proves the chain, rows and balances are
//                                                   unchanged (else rolls back). Moves no money; safe to run twice.
//   variant p5-picb-rehearsal (D527): approve writes the one fixed EUR 0.50 envelope (owner words only); generate runs
//                                                   the rehearsal (4 transparent pictures of a generic item, <= 6 requests)
//   variant media-c3b-rehearsal(-2) (D680; part 2 after the cache-write fix): approve writes the one fixed EUR 3 envelope (owner words + source); generate runs
//                                                   the text wire's measuring rehearsal (6 questions + 1 fake-key call, 1 try each)
//   variant p6-01b-pilot (D699, D702): approve writes the one fixed EUR 2 envelope (owner words + source); generate runs
//                                                   the story pilot (15 phone-built beats, at most 2 tries each, runs once)
//
// install/selfcheck/export never use a provider (--provider other than "mock" is refused). Only `generate` reaches the
// OpenAI adapter, and the gateway accepts it only inside an owner-started lab-send run on the lab branch.
import { createRequire } from "node:module";
import { writeFileSync, mkdirSync } from "node:fs";
import { randomBytes } from "node:crypto";
import { install } from "./install.mjs";
import { upgrade } from "./upgrade.mjs";
import * as rehearsal from "./lab-p5-picb.mjs";
import * as c3b from "./lab-c3b.mjs";
import * as story from "./lab-p6-01b.mjs";
import { exportRows, verifyExport, compareWithLive } from "./verify.mjs";
import { loadJobs, approveEnvelope, generate, ecbUsdRate, reconcileTotal } from "./lab-p4-10.mjs";
import * as companions from "./lab-p5-08p.mjs";
import * as heroes from "./lab-p5-04b.mjs";
import * as paid from "./lab-p5-paid.mjs";
import { paidLabAllowed } from "./openai-provider.mjs";

const require = createRequire(import.meta.url);

const SENSITIVE = () => [process.env.FIN_NEON_OWNER_URL, process.env.FIN_DB_HOST, process.env.FIN_GATEWAY_PASSWORD,
  process.env.FIN_RECONCILER_PASSWORD, process.env.OPENAI_API_KEY].filter((v) => v && v.length >= 4);

/** Prints only if the line holds nothing sensitive (connection strings, hosts, passwords). */
export function say(line) {
  const s = String(line);
  // Names of the GitHub secrets (FIN_..._PASSWORD) are not secret; everything else that says "password" is withheld.
  if (/postgres(ql)?:\/\/|neon\.tech|password|sk-[A-Za-z0-9_-]{8,}/i.test(s.replace(/\bFIN_[A-Z_]+\b/g, "")) || SENSITIVE().some((v) => s.includes(v))) {
    console.log("[a line was withheld because it looked sensitive]");
    return;
  }
  console.log(s);
}

function need(name) {
  const v = process.env[name];
  if (!v) throw new Error(`missing ${name} (set it in the GitHub environment, never in the repository)`);
  return v;
}

async function client(cfg) {
  const pg = require(process.env.FIN_PG_MODULE ?? "pg");
  // TLS with certificate checks always, except a local throwaway server in the CI tests.
  const local = ["localhost", "127.0.0.1", "::1"].includes(cfg.host);
  const c = new pg.Client({ ...cfg, ssl: local ? false : { rejectUnauthorized: true }, connectionTimeoutMillis: 30000 });
  await c.connect();
  return c;
}

function ownerConfig() {
  const u = new URL(need("FIN_NEON_OWNER_URL"));
  return { host: u.hostname, port: +(u.port || 5432), user: decodeURIComponent(u.username), password: decodeURIComponent(u.password),
    database: u.pathname.replace(/^\//, "") };
}
const roleConfig = (user, pwVar) => ({ host: need("FIN_DB_HOST"), port: 5432, user, password: need(pwVar), database: process.env.FIN_DB_NAME ?? "neondb" });

/** A throwaway first login secret, made on this machine and never stored, printed or shown to anyone.
 *  Neon accepts only plain login secrets and keeps the statement text in its query history (pg_stat_statements),
 *  so the REAL logins are never sent by SQL: after install the owner presses Reset on Neon's Roles page for
 *  fin_gateway and fin_reconciler (Neon then stores only a SCRAM verifier) and puts the new values into GitHub.
 *  This is Neon's documented way ("Set a first password on a role created with SQL"); owner decision 2026-12-10. */
export function throwawaySecret() {
  const s = "Tq7" + randomBytes(30).toString("base64url"); // 240 random bits, well above Neon's 60-bit minimum
  if (!/^[A-Za-z0-9_-]{43}$/.test(s)) throw new Error("bad throwaway secret");
  return s;
}

async function cmdInstall() {
  const c = await client(ownerConfig());
  try {
    // Before anything is installed: does this server accept a first login secret set by SQL?
    // If not, stop here with nothing installed, so the run can simply be repeated after a fix.
    try {
      await c.query(`create role fin_login_probe nologin password '${throwawaySecret()}'`);
      await c.query("drop role fin_login_probe");
    } catch (e) {
      await c.query("drop role if exists fin_login_probe").catch(() => {});
      const code = /^[0-9A-Z]{5}$/.test(e?.code ?? "") ? e.code : "unknown";
      throw new Error(`the server refused a first login secret (error code ${code}); nothing was installed. Stop and tell Claude.`);
    }
    await install(c, { testMode: false });
    // Throwaway first logins (Neon can only reset a role that already has one). Nobody ever learns them.
    for (const role of ["fin_gateway", "fin_reconciler"]) {
      try { await c.query(`alter role ${role} login password '${throwawaySecret()}'`); }
      catch (e) { throw new Error(`the server refused the first login of ${role} (error code ${/^[0-9A-Z]{5}$/.test(e?.code ?? "") ? e.code : "unknown"}). Stop and tell Claude.`); }
    }
    await c.query("grant fin_owner_admin to current_user with set true, inherit false");
    await c.query("set role fin_owner_admin");
    await c.query("select fin.genesis()");
    // Check the chain as fin_owner_admin: the installing role itself has no rights inside fin (lab run 2, Neon).
    const v = (await c.query("select fin.verify_chain() v")).rows[0].v;
    await c.query("reset role");
    say(`installed: real journal, genesis written, chain ok=${v.ok} seq=${v.seq} head=${v.head}`);
    say("next: on Neon's Roles page press Reset for fin_gateway and for fin_reconciler, and put the two new values into GitHub (owner steps, part 5)");
  } finally { await c.end(); }
}

async function cmdSelfcheck() {
  const c = await client(roleConfig("fin_gateway", "FIN_GATEWAY_PASSWORD"));
  try {
    const v = (await c.query("select fin.verify_chain() v")).rows[0].v;
    if (!v.ok) throw new Error(`chain does not verify (${v.why} at ${v.at})`);
    const probes = [
      ["direct read of the ledger", "select 1 from fin.ledger limit 1"],
      ["direct insert into the ledger", "insert into fin.ledger (seq, type, actor, at, prev_hash, hash) values (0, 'SETTLE', 'x', now(), 'x', 'x')"],
      ["owner-only unfreeze", "select fin.unfreeze(null, 'selfcheck')"],
      ["owner-only approval", "select fin.approve('INITIAL/LAB', 1, 'p', 'm', '{x}', 1, 1, 1, now(), now() + interval '1 day', 'x', 'x', false)"],
    ];
    for (const [name, sql] of probes) {
      let refused = false;
      try { await c.query(sql); } catch (e) { refused = /permission denied/.test(e.message); }
      if (!refused) throw new Error("enforcement probe was NOT refused: " + name);
      say(`refused as expected: ${name}`);
    }
    const testMode = (await c.query("select fin.is_test_mode() t")).rows[0].t;
    if (testMode !== false) throw new Error("this journal is in TEST mode; the lab must run on a real-mode journal");
    await c.query("select fin.sweep()");
    // Public log: flags only, never amounts or balances (the repository and its run logs are public).
    const f = (await c.query(`select count(*)::int n, coalesce(bool_or(frozen), false) any_frozen,
      coalesce(bool_and(committed_cents >= 0 and (frozen or committed_cents <= ceiling_cents)), true) in_limits from fin.v_balance`)).rows[0];
    if (!f.in_limits) throw new Error("an account is outside its limits; the journal must freeze it");
    say(`chain ok: seq=${v.seq} head=${v.head}`);
    say(`mode: real; accounts: ${f.n}; all within limits: yes; any account frozen: ${f.any_frozen ? "YES (owner must look)" : "no"}`);
    say("self-check never calls a provider; paid calls made: 0");
  } finally { await c.end(); }
}

async function cmdExport() {
  const c = await client(roleConfig("fin_reconciler", "FIN_RECONCILER_PASSWORD"));
  try {
    const rows = await exportRows(c);
    const v = verifyExport(rows);
    if (!v.ok) throw new Error(`export does not verify (${v.why} at ${v.at})`);
    const diffs = await compareWithLive(c, rows);
    if (diffs.length) throw new Error("live state differs from the chain: " + diffs.length + " differences");
    writeFileSync(need("FIN_EXPORT_FILE"), rows.map((r) => JSON.stringify(r)).join("\n") + "\n");
    say(`export verified independently: seq=${v.seq} head=${v.head}; live state equals the chain`);
  } finally { await c.end(); }
}

/** Run variant: P4-10 "main" (D148) or "compare" (D149, the cheaper comparison), "p5-08p" (D313, the companion pieces)
 * or "p5-08p-epic" (D315, the epic repaint per D314). */
const companionVariant = () => ({ "p5-08p": "first", "p5-08p-epic": "epic" })[variant()] ?? null;
const variant = () => { const v = process.env.FIN_RUN_VARIANT || "main"; if (!["main", "compare", "p5-08p", "p5-08p-epic", ...HERO_VARIANTS, ...paid.VARIANT_NAMES, REHEARSAL, c3b.VARIANT, c3b.VARIANT_2, story.VARIANT].includes(v)) throw new Error("unknown run variant"); return v; };
/** P5-04b (D196): the hero rounds; approve with any of them writes the one shared hero envelope. */
const HERO_VARIANTS = ["p5-04b-c1", "p5-04b-c2", "p5-04b-c3", "p5-04b-s1", "p5-04b-s2"];
const heroVariant = () => (HERO_VARIANTS.includes(variant()) ? variant().slice(7) : null);
/** P5-05b / P5-07b / P5-08b (D204, D330, D331): the first real paid pictures, one envelope per run. */
const paidVariant = () => (paid.VARIANT_NAMES.includes(variant()) ? variant() : null);

/** P5-PICb1 (D527): the in-app route's rehearsal on its lab twin. */
const REHEARSAL = "p5-picb-rehearsal";

async function cmdUpgrade() {
  const c = await client(ownerConfig());
  try {
    const r = await upgrade(c);
    if (r.already) say(`already upgraded: nothing changed; chain seq=${r.seq} head=${r.head}`);
    else say(`upgraded from ${r.from}: current journal functions added; nothing moved (chain seq=${r.seq} head=${r.head}, ${r.rows} rows, ${r.intents} intents, ${r.attempts} attempts, ${r.balances} balances identical)`);
  } finally { await c.end(); }
}

async function approveRehearsal() {
  const words = need("FIN_OWNER_WORDS");
  const c = await client(ownerConfig());
  try {
    await c.query("grant fin_owner_admin to current_user with set true, inherit false");
    await c.query("set role fin_owner_admin");
    await rehearsal.approveRehearsal(c, { ownerWords: words });
    const v = (await c.query("select fin.verify_chain() v")).rows[0].v;
    await c.query("reset role");
    say(`envelope written: 1 approval (P5-PICb1 rehearsal, D527: EUR 0.50, 6 requests, 2 tries, 7 days); chain ok=${v.ok} seq=${v.seq} head=${v.head}`);
  } finally { await c.end(); }
}

/**
 * Logs only the SHAPE and token counts of each answer's usage (no text, no picture): checks DEFERRED P5-PICb1 (1).
 * It also keeps every request in flight (`pending`), so a late answer after the Gateway's timeout is still waited for
 * (lab PR review B F1): its picture reaches the output folder and the journal records it before the run ends.
 */
export function usageLoggingFetch(log, fetchImpl = globalThis.fetch) {
  const pending = new Set();
  let sent = 0;
  const f = async (url, init) => {
    sent++;
    let done;
    const tracked = new Promise((r) => { done = r; });
    pending.add(tracked);
    try {
      const res = await fetchImpl(url, init);
      try {
        const u = (await res.clone().json())?.usage;
        const counts = (o) => (o && typeof o === "object" ? Object.fromEntries(Object.entries(o).map(([k, v]) => [k, typeof v === "object" ? counts(v) : (typeof v === "number" ? v : typeof v)])) : typeof o);
        log(`answer status ${res.status}; usage shape ${JSON.stringify(counts(u))}`);
      } catch { log(`answer status ${res.status}; usage not readable`); }
      return res;
    } finally {
      // The adapter stores the picture and the Gateway records the (late) answer right after this resolves.
      setTimeout(() => { pending.delete(tracked); done(); }, 15_000);
    }
  };
  f.pending = pending;
  f.sent = () => sent;
  return f;
}

async function generateRehearsal() {
  const fx = await ecbUsdRate();
  const outDir = need("LAB_OUT_DIR");
  mkdirSync(outDir, { recursive: true });
  const c = await client(roleConfig("fin_gateway", "FIN_GATEWAY_PASSWORD"));
  const fetchImpl = usageLoggingFetch(say);
  let out;
  try {
    out = await rehearsal.rehearse({ db: c, apiKey: process.env.OPENAI_API_KEY, fetchImpl, fx, env: process.env, log: say,
      keep: async (sha, b) => writeFileSync(`${outDir}/r-${sha.slice(0, 12)}.png`, b) });
  } finally {
    // A request still in flight (an answer after the timeout) is waited for, bounded, before the connection closes.
    if (fetchImpl.pending.size) {
      say(`waiting for ${fetchImpl.pending.size} late answer(s)`);
      let t;
      await Promise.race([Promise.allSettled([...fetchImpl.pending]), new Promise((r) => { t = setTimeout(r, 400_000); })]);
      clearTimeout(t);
    }
    await c.end();
  }
  for (const r of out.results) say(`picture ${r.n} try ${r.attempt}: ${r.answer}${r.charged === null ? " (an earlier run)" : r.charged ? " (billed)" : ""}`);
  // A rerun skips pictures an earlier run finished (their bytes are in that run's log): this run owes only the rest.
  const owed = rehearsal.PICTURES - (out.skipped?.length ?? 0);
  say(`clean pictures this run: ${out.pictures.length} of ${owed}${out.skipped?.length ? ` (skipped, finished earlier: ${out.skipped.join(", ")})` : ""}; requests sent this run: ${fetchImpl.sent()}`);
  if (fetchImpl.sent() === 0) throw new Error("nothing was sent this run: the rehearsal already ran (each picture is bought once). Tell Claude.");
  if (out.pictures.length !== owed) throw new Error("the rehearsal stopped early (see the lines above); nothing after that point was sent. Tell Claude.");
}

async function approveC3b() {
  const words = need("FIN_OWNER_WORDS"), source = need("FIN_OWNER_SOURCE");
  const c = await client(ownerConfig());
  try {
    await c.query("grant fin_owner_admin to current_user with set true, inherit false");
    await c.query("set role fin_owner_admin");
    await c3b.approveEnvelope(c, { ownerWords: words, source });
    const v = (await c.query("select fin.verify_chain() v")).rows[0].v;
    await c.query("reset role");
    say(`envelope written: 1 approval (media cards C3b rehearsal, D680: EUR 3, 7 requests, 1 try, 7 days); chain ok=${v.ok} seq=${v.seq} head=${v.head}`);
  } finally { await c.end(); }
}

/** Media cards C3b (D680): the text wire's measuring rehearsal. Logs numbers and states only; texts go to the output folder. */
async function generateC3b() {
  const fx = await ecbUsdRate();
  const outDir = need("LAB_OUT_DIR");
  mkdirSync(outDir, { recursive: true });
  const c = await client(roleConfig("fin_gateway", "FIN_GATEWAY_PASSWORD"));
  const fetchImpl = c3b.measuringFetch();
  let out;
  try {
    out = await c3b.rehearse({ db: c, apiKey: process.env.OPENAI_API_KEY, fetchImpl, fx, env: process.env, log: say, variant: variant(),
      keep: async (sha, b) => writeFileSync(`${outDir}/t-${sha.slice(0, 12)}.json`, b) });
    try { say(`lab account after the run: ${JSON.stringify(await c3b.moneyState(c))}`); } catch { say("lab account state: not readable by this role"); }
  } finally {
    if (fetchImpl.pending.size) {
      say(`waiting for ${fetchImpl.pending.size} late answer(s)`);
      let t;
      await Promise.race([Promise.allSettled([...fetchImpl.pending]), new Promise((r) => { t = setTimeout(r, 400_000); })]);
      clearTimeout(t);
    }
    await c.end();
  }
  say(`ECB rate used: ${fx.rate} USD per EUR (${fx.date})`);
  for (const line of c3b.summary(out.results)) say("measured " + line);
  say(`requests sent this run: ${fetchImpl.sent()}`);
  if (out.earlier || fetchImpl.sent() === 0) throw new Error("nothing was sent this run: the rehearsal already ran (it runs once). Tell Claude.");
  if (out.stopped) throw new Error("the rehearsal stopped at an unclear answer (see the lines above); nothing after it was sent. Tell Claude.");
}

async function approveStory() {
  const words = need("FIN_OWNER_WORDS"), source = need("FIN_OWNER_SOURCE");
  const c = await client(ownerConfig());
  try {
    await c.query("grant fin_owner_admin to current_user with set true, inherit false");
    await c.query("set role fin_owner_admin");
    await story.approveEnvelope(c, { ownerWords: words, source });
    const v = (await c.query("select fin.verify_chain() v")).rows[0].v;
    await c.query("reset role");
    say(`envelope written: 1 approval (P6-01b story pilot, D699: EUR 2, 30 requests = 15 beats x 2 tries, 1 attempt a key, 7 days); chain ok=${v.ok} seq=${v.seq} head=${v.head}`);
  } finally { await c.end(); }
}

/** P6-01b story pilot (D699): 15 phone-built beats. Logs numbers and states only; drafts go to the output folder. */
async function generateStory() {
  const fx = await ecbUsdRate();
  const outDir = need("LAB_OUT_DIR");
  mkdirSync(outDir, { recursive: true });
  const c = await client(roleConfig("fin_gateway", "FIN_GATEWAY_PASSWORD"));
  const fetchImpl = story.measuringFetch();
  let out;
  try {
    out = await story.pilot({ db: c, apiKey: process.env.OPENAI_API_KEY, fetchImpl, fx, env: process.env, log: say,
      keep: async (sha, b) => writeFileSync(`${outDir}/t-${sha.slice(0, 12)}.json`, b) });
    try { say(`lab account after the run: ${JSON.stringify(await story.moneyState(c))}`); } catch { say("lab account state: not readable by this role"); }
  } finally {
    if (fetchImpl.pending.size) {
      say(`waiting for ${fetchImpl.pending.size} late answer(s)`);
      let t;
      await Promise.race([Promise.allSettled([...fetchImpl.pending]), new Promise((r) => { t = setTimeout(r, 400_000); })]);
      clearTimeout(t);
    }
    await c.end();
  }
  say(`ECB rate used: ${fx.rate} USD per EUR (${fx.date})`);
  for (const line of story.summary(out.results)) say("measured " + line);
  say(`totals: ${JSON.stringify(story.totals(out.results))}`);
  say(`requests sent this run: ${fetchImpl.sent()}`);
  if (out.earlier || fetchImpl.sent() === 0) throw new Error("nothing was sent this run: the pilot already ran (it runs once). Tell Claude.");
  if (out.stopped) throw new Error("the pilot stopped at an unclear answer (see the lines above); nothing after it was sent. Tell Claude.");
}

async function cmdApprove() {
  if (variant() === REHEARSAL) return approveRehearsal();
  if (variant() === c3b.VARIANT || variant() === c3b.VARIANT_2) return approveC3b();
  if (variant() === story.VARIANT) return approveStory();
  const words = need("FIN_OWNER_WORDS"), source = need("FIN_OWNER_SOURCE");
  const c = await client(ownerConfig());
  try {
    await c.query("grant fin_owner_admin to current_user with set true, inherit false");
    await c.query("set role fin_owner_admin");
    const ids = paidVariant()
      ? await paid.approveEnvelope(c, { ownerWords: words, source, variant: paidVariant() })
      : heroVariant()
      ? await heroes.approveEnvelope(c, { ownerWords: words, source })
      : companionVariant()
      ? await companions.approveEnvelope(c, { ownerWords: words, source, variant: companionVariant() })
      : await approveEnvelope(c, { ownerWords: words, source, variant: variant() });
    const v = (await c.query("select fin.verify_chain() v")).rows[0].v;
    await c.query("reset role");
    say(`envelope written: ${ids.length} approvals (${paidVariant() ? `${paid.runOf(paidVariant()).run.decision.id} ${paidVariant()}` : heroVariant() ? "P5-04b hero pictures" : companionVariant() ? `P5-08p companions, ${variant()}` : "P4-10 stage 1"}); chain ok=${v.ok} seq=${v.seq} head=${v.head}`);
  } finally { await c.end(); }
}

async function cmdGenerate() {
  if (!paidLabAllowed()) throw new Error("paid run refused: only inside the owner-started lab-send run on the lab branch");
  if (variant() === REHEARSAL) return generateRehearsal();
  if (variant() === c3b.VARIANT || variant() === c3b.VARIANT_2) return generateC3b();
  if (variant() === story.VARIANT) return generateStory();
  const pv = paidVariant();
  if (pv) return generatePaid(pv);
  const hv = heroVariant();
  const cv = companionVariant();
  const lab = hv ? heroes : cv ? companions : null;
  const jobs = hv ? heroes.loadJobs(".", undefined, { variant: hv, heroPick: process.env.FIN_HERO_PICK })
    : lab ? lab.loadJobs(".", undefined, { variant: cv }) : loadJobs(".", undefined, { variant: variant() });
  const fx = await ecbUsdRate();
  const outDir = need("LAB_OUT_DIR");
  // P5-04b: the picked look onto this runner BEFORE anything is reserved (missing or changed: nothing sent).
  if (hv && heroes.isSheet(hv)) heroes.pickIn(need("LAB_CACHE_DIR"), outDir, process.env.FIN_HERO_PICK, process.env.OPENAI_API_KEY);
  const c = await client(roleConfig("fin_gateway", "FIN_GATEWAY_PASSWORD"));
  const gateways = [];
  let results = [];
  try {
    results = await (lab ? lab.generate : generate)(c, { jobs, apiKey: process.env.OPENAI_API_KEY, fx, outDir, log: say, gateways, ...(cv ? { variant: cv } : {}) });
  } finally {
    // Late answers after a timeout are still recorded (as LATE_ANSWER) before the connection closes; bounded wait.
    const late = gateways.flatMap((g) => g.lateAnswers);
    let t;
    if (late.length) await Promise.race([Promise.allSettled(late), new Promise((r) => { t = setTimeout(r, 120000); })]);
    clearTimeout(t);
    // Every paid look reaches the cache, also when the run stopped early (review A-F5); a cache failure never skips c.end().
    if (hv && !heroes.isSheet(hv)) {
      try { say(`looks kept in the encrypted cache: ${heroes.looksOut(outDir, need("LAB_CACHE_DIR"), process.env.OPENAI_API_KEY)}`); }
      catch (e) { say(`looks NOT kept in the cache (${e.message}); tell Claude`); }
    }
    const lateErrors = gateways.reduce((n, g) => n + g.lateErrors.length, 0);
    if (late.length) say(`late answers waited for: ${late.length}; could not be recorded: ${lateErrors}`);
    await c.end();
  }
  const settled = results.filter((r) => r.status === "settled").length;
  const early = results.length < jobs.length || results.some((r) => !["settled", "already_done"].includes(r.status));
  say(`images settled this run: ${settled}; already done before: ${results.filter((r) => r.status === "already_done").length}; ` +
    `jobs planned: ${jobs.length}; stopped early: ${early ? "YES" : "no"}`);
  if (early) throw new Error("the run stopped early (see the line above); nothing after that point was sent. Tell Claude.");
}

/** P5-05b / P5-07b / P5-08b: one pass through the journal; the wardrobe first takes the chosen look (D197) from the cache. */
async function generatePaid(pv) {
  const jobs = paid.loadJobs(".", undefined, { variant: pv });
  const fx = await ecbUsdRate();
  const outDir = need("LAB_OUT_DIR");
  if (paid.usesPick(pv)) heroes.pickIn(need("LAB_CACHE_DIR"), outDir, paid.HERO_PICK, process.env.OPENAI_API_KEY);
  const cached = paid.runOf(pv).v.cache;
  const restored = cached ? paid.cacheIn(need("LAB_PAID_CACHE_DIR"), outDir, process.env.OPENAI_API_KEY) : 0;
  if (cached) say(`earlier pictures back from the encrypted cache: ${restored}`);
  const inputs = paid.writeEmbeddedRefs(outDir, { variant: pv });
  if (inputs) say(`input pictures ready on this runner: ${inputs}`);
  const c = await client(roleConfig("fin_gateway", "FIN_GATEWAY_PASSWORD"));
  const gateways = [];
  let results = [];
  try {
    results = await paid.generate(c, { jobs, variant: pv, apiKey: process.env.OPENAI_API_KEY, fx, outDir, log: say, gateways });
  } finally {
    const late = gateways.flatMap((g) => g.lateAnswers);
    let t;
    if (late.length) await Promise.race([Promise.allSettled(late), new Promise((r) => { t = setTimeout(r, 120000); })]);
    clearTimeout(t);
    const lateErrors = gateways.reduce((n, g) => n + g.lateErrors.length, 0);
    if (late.length) say(`late answers waited for: ${late.length}; could not be recorded: ${lateErrors}`);
    // Every settled picture reaches the cache, also when the run stopped early; a cache failure never skips c.end().
    // Review A2: a repaint whose restore found nothing never saves an empty cache over the first run's pictures.
    if (cached && !(pv === "p5-07b-r2" && restored === 0)) {
      try { say(`pictures kept in the encrypted cache: ${paid.cacheOut(outDir, need("LAB_PAID_CACHE_DIR"), process.env.OPENAI_API_KEY)}`); }
      catch (e) { say(`pictures NOT kept in the cache (${e.message}); tell Claude`); }
    }
    await c.end();
  }
  const settled = results.filter((r) => r.status === "settled").length;
  const early = results.length < jobs.length || results.some((r) => !["settled", "already_done"].includes(r.status));
  say(`images settled this run: ${settled}; already done before: ${results.filter((r) => r.status === "already_done").length}; ` +
    `jobs planned: ${jobs.length}; stopped or skipped: ${early ? "YES" : "no"}`);
  if (early) throw new Error("not every picture was made (see the lines above); a skipped or stopped picture was not sent. Tell Claude.");
}

async function cmdReconcileTotal() {
  const c = await client(roleConfig("fin_reconciler", "FIN_RECONCILER_PASSWORD"));
  try {
    const r = await reconcileTotal(c, { ownerUsd: need("FIN_OWNER_USAGE_USD") });
    // Public log: match or not, never amounts.
    say(`total reconciliation: ${r.match ? "MATCH (within 0.10 EUR)" : "MISMATCH: the lab account is now FROZEN; tell Claude"}; attempts: ${r.attempts}; still held: ${r.held}`);
    if (!r.match) process.exitCode = 1;
  } finally { await c.end(); }
}

export async function main(argv) {
  const [cmd, ...rest] = argv;
  const provider = (rest.find((a) => a.startsWith("--provider=")) ?? "--provider=mock").split("=")[1];
  if (provider !== "mock") throw new Error("no real provider adapter is reachable from install/selfcheck/export; only --provider=mock");
  if (cmd === "install") return cmdInstall();
  if (cmd === "selfcheck") return cmdSelfcheck();
  if (cmd === "export") return cmdExport();
  if (cmd === "approve") return cmdApprove();
  if (cmd === "generate") return cmdGenerate();
  if (cmd === "reconcile_total") return cmdReconcileTotal();
  if (cmd === "upgrade") return cmdUpgrade();
  throw new Error("usage: node finance/run.mjs install|selfcheck|export|approve|generate|reconcile_total|upgrade");
}

if (import.meta.url === `file://${process.argv[1]}`) {
  main(process.argv.slice(2)).catch((e) => { say("FAILED: " + e.message); process.exit(1); });
}
