// P4-09b: the lab runner, used ONLY by .github/workflows/lab.yml from the owner-only `lab` branch, each run started
// and approved by the owner (D138). It never prints connection details, passwords, prompts, outputs or owner words.
//
//   node finance/run.mjs install   [lab-admin]      installs the journal (real mode) + login passwords + genesis
//   node finance/run.mjs selfcheck [lab-send]       chain verifies, real mode, enforcement probes, sweep; moves no money
//   node finance/run.mjs export    [lab-reconcile]  writes the export (JSON lines) to $FIN_EXPORT_FILE after verifying it
//
// There is no real provider adapter in P4-09b: --provider must be "mock" (default) and the runner refuses anything
// else, so zero paid calls is structural. No provider key exists anywhere in P4-09b.
import { createRequire } from "node:module";
import { writeFileSync } from "node:fs";
import { randomBytes, pbkdf2Sync, createHmac, createHash } from "node:crypto";
import { install } from "./install.mjs";
import { exportRows, verifyExport, compareWithLive } from "./verify.mjs";

const require = createRequire(import.meta.url);

const SENSITIVE = () => [process.env.FIN_NEON_OWNER_URL, process.env.FIN_DB_HOST, process.env.FIN_GATEWAY_PASSWORD,
  process.env.FIN_RECONCILER_PASSWORD].filter((v) => v && v.length >= 4);

/** Prints only if the line holds nothing sensitive (connection strings, hosts, passwords). */
export function say(line) {
  const s = String(line);
  // Names of the GitHub secrets (FIN_..._PASSWORD) are not secret; everything else that says "password" is withheld.
  if (/postgres(ql)?:\/\/|neon\.tech|password/i.test(s.replace(/\bFIN_[A-Z_]+\b/g, "")) || SENSITIVE().some((v) => s.includes(v))) {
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

/** SCRAM-SHA-256 verifier made on this machine (RFC 5802/7677, Postgres format), so the plain password never reaches
 *  the server or its statement logs. Postgres stores a string in this format as-is. */
export function scramVerifier(password, salt = randomBytes(16), iterations = 4096) {
  const salted = pbkdf2Sync(Buffer.from(password, "utf8"), salt, iterations, 32, "sha256");
  const clientKey = createHmac("sha256", salted).update("Client Key").digest();
  const storedKey = createHash("sha256").update(clientKey).digest();
  const serverKey = createHmac("sha256", salted).update("Server Key").digest();
  return `SCRAM-SHA-256$${iterations}:${salt.toString("base64")}$${storedKey.toString("base64")}:${serverKey.toString("base64")}`;
}
const VERIFIER = /^SCRAM-SHA-256\$[0-9]+:[A-Za-z0-9+/=]+\$[A-Za-z0-9+/=]+:[A-Za-z0-9+/=]+$/;

const isStrong = (p) => typeof p === "string" && p.length >= 24 && /^[A-Za-z0-9_-]+$/.test(p);

async function cmdInstall() {
  const gwPw = need("FIN_GATEWAY_PASSWORD"), rcPw = need("FIN_RECONCILER_PASSWORD");
  if (!isStrong(gwPw) || !isStrong(rcPw) || gwPw === rcPw) throw new Error("FIN_GATEWAY_PASSWORD and FIN_RECONCILER_PASSWORD must be two different strings of 24+ letters/digits");
  const verifiers = [["fin_gateway", scramVerifier(gwPw)], ["fin_reconciler", scramVerifier(rcPw)]];
  if (!verifiers.every(([, v]) => VERIFIER.test(v))) throw new Error("bad SCRAM verifier");
  const c = await client(ownerConfig());
  try {
    // Before anything is installed: does this server accept a pre-computed SCRAM verifier? (Neon checks login secrets.)
    // If not, stop here with nothing installed, so the run can simply be repeated after a fix.
    try {
      await c.query(`create role fin_scram_probe nologin password '${verifiers[0][1]}'`);
      await c.query("drop role fin_scram_probe");
    } catch {
      await c.query("drop role if exists fin_scram_probe").catch(() => {});
      throw new Error("the server refused a pre-computed SCRAM verifier; nothing was installed. Stop and tell Claude (never send a plain secret instead).");
    }
    await install(c, { testMode: false });
    // Only the verifier is sent, never the secret itself. Its characters are [A-Za-z0-9+/=$:-], so no quoting issue.
    for (const [role, ver] of verifiers) {
      try { await c.query(`alter role ${role} login password '${ver}'`); }
      catch { throw new Error(`the server refused the SCRAM verifier for ${role}. Stop and tell Claude.`); }
    }
    await c.query("grant fin_owner_admin to current_user with set true, inherit false");
    await c.query("set role fin_owner_admin");
    await c.query("select fin.genesis()");
    await c.query("reset role");
    const v = (await c.query("select fin.verify_chain() v")).rows[0].v;
    say(`installed: real journal, genesis written, chain ok=${v.ok} seq=${v.seq} head=${v.head}`);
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
    say("provider: mock only in P4-09b; no provider key exists; paid calls made: 0");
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

export async function main(argv) {
  const [cmd, ...rest] = argv;
  const provider = (rest.find((a) => a.startsWith("--provider=")) ?? "--provider=mock").split("=")[1];
  if (provider !== "mock") throw new Error("no real provider adapter exists in P4-09b (zero paid calls); only --provider=mock");
  if (cmd === "install") return cmdInstall();
  if (cmd === "selfcheck") return cmdSelfcheck();
  if (cmd === "export") return cmdExport();
  throw new Error("usage: node finance/run.mjs install|selfcheck|export");
}

if (import.meta.url === `file://${process.argv[1]}`) {
  main(process.argv.slice(2)).catch((e) => { say("FAILED: " + e.message); process.exit(1); });
}
