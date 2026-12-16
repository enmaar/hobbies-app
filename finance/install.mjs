// P4-09b: installs the financial journal (finance/journal.sql) into an EMPTY database and sets the role grants.
// Used by the tests (CI throwaway Postgres, test mode) and by the owner-approved lab run on Neon (real mode).
// Never prints connection strings or passwords.
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";

const here = dirname(fileURLToPath(import.meta.url));
export const JOURNAL_SQL = readFileSync(join(here, "journal.sql"), "utf8");
// P4-13a (D154): the generation queue's additions; the same file upgrades an existing journal (finance/upgrade.mjs).
export const JOURNAL_P413_SQL = readFileSync(join(here, "journal-p4-13.sql"), "utf8");
// P5-PICa (D300/D306): the in-app picture gateway's own role and the capped month raise (also applied by an upgrade).
export const JOURNAL_P5PIC_SQL = readFileSync(join(here, "journal-p5-pic.sql"), "utf8");
// P5-PICb1 (D525): the exchange-rate refresh of a waiting, never-sent intent (INTENT_FX) (also applied by an upgrade).
export const JOURNAL_P5PICB_SQL = readFileSync(join(here, "journal-p5-picb.sql"), "utf8");

export const ROLES = ["fin_owner", "fin_gateway", "fin_reconciler", "fin_owner_admin", "fin_reader", "fin_app_gateway"];

// Who may call what (D138 / design §8). Everything else: nobody (EXECUTE revoked from PUBLIC).
export const GRANTS = {
  fin_gateway: ["create_intent(text,text,text,text,text,text,date,jsonb,numeric,numeric,date,text,text)", "intent_by_key(text)",
    "reserve(text,text)", "mark_sending(text,text,text,text)", "record_answer(text,text,text,jsonb,text,text)", "settle_from_usage(text)",
    "hold(text,text)", "release(text,text,boolean,text)", "sweep()", "callback(text,boolean,text,text,jsonb,text)",
    "cancel(text,text,boolean)", "freeze(text,text)",
    // P4-13a (D154): product jobs (one intent per logical key) and the "ask again" read-out.
    "create_job_intent(jsonb,text,jsonb,numeric,date)", "job_status(text)",
    // External review closeout: the job-id binding check and the one-step cancel of a product job.
    "job_bound(text,text,text,text)", "cancel_job(text,text)",
    // Final closeout (ChatGPT 8.4): the locked job-id binding (F02) and the try-2 reserve with the runner's view of try 1 (F03).
    "bind_job(text,text,text,text)", "reserve_try(text,text,bigint)",
    // P5-PICb1 (D525): a waiting, never-sent intent gets a newer exchange rate (closes the P5-PICa known limit 1).
    "refresh_intent_fx(text,numeric,date)",
    // ChatGPT closeout F02: the lab rehearsal reads its one D527 envelope (an id only, never the owner's words).
    "rehearsal_approval()"],
  fin_reconciler: ["recon_open(text)", "recon_line(text,text,text,text,bigint,bigint,text,boolean)", "recon_close(text,text,jsonb,text)",
    "freeze(text,text)", "export_rows()"],
  fin_owner_admin: ["genesis()", "approve(text,bigint,text,text,text[],bigint,integer,integer,timestamptz,timestamptz,text,text,boolean)",
    "revoke(text,text)", "transfer(text,text,bigint,text)", "operational_start(text)", "raise_month(text,bigint,text)",
    "unfreeze(text,text)", "dispose(text,bigint,text)", "freeze(text,text)",
    "manual_intent(text,text,text,text,text,text,date,jsonb,numeric,numeric,date)",
    "begin_import()", "import_row(jsonb)", "finish_import(bigint,text,text)", "resolve_charge(text,text,text,text,boolean,text)", "export_rows()", "recon_abort(text,text)",
    // ChatGPT closeout F02 (D527): the rehearsal envelope, once, fixed identity and limits.
    "approve_rehearsal_d527(text)"],
  fin_reader: ["export_rows()"],
};
// P5-PICa (design §4): the app gateway's role has EXACTLY the lab gateway's product functions plus the capped in-app
// month raise; never approve, transfer, unfreeze or dispose. Separate from fin_gateway so either can be revoked alone.
export const P5PIC_FUNCTIONS = ["app_month_raise(bigint,text,timestamptz,text)", "app_budget()"];
GRANTS.fin_app_gateway = [...GRANTS.fin_gateway, ...P5PIC_FUNCTIONS];

export const P5PICB_FUNCTIONS = ["refresh_intent_fx(text,numeric,date)", "rehearsal_approval()", "approve_rehearsal_d527(text)"];

/**
 * The journal's install stages: "pre" = journal.sql (P4-09b/P4-10), "p413" = + journal-p4-13.sql, "p5pic" = +
 * journal-p5-pic.sql (P5-PICa), "post" = + journal-p5-picb.sql (P5-PICb1, every new install).
 */
export const STAGES = ["pre", "p413", "p5pic", "post"];
const atLeast = (stage, s) => STAGES.indexOf(stage) >= STAGES.indexOf(s);
/** Login roles that exist at [stage] (fin_app_gateway arrives with P5-PICa). */
export const loginRolesAt = (stage) => ROLES.filter((r) => r !== "fin_owner" && (atLeast(stage, "p5pic") || r !== "fin_app_gateway"));
/** Is [f] (a function signature) part of the journal at [stage]? */
export const fnAt = (stage, f) => (atLeast(stage, "p413") || !P413_FUNCTIONS.includes(f)) && (atLeast(stage, "p5pic") || !P5PIC_FUNCTIONS.includes(f))
  && (stage === "post" || !P5PICB_FUNCTIONS.includes(f));
// Read-only helpers every login role may call (they run inside the views or are pure arithmetic).
export const READ_HELPERS = ["ceiling_of(text)", "committed_of(text)", "frozen_of(text)", "margin_of(bigint)", "brussels_month(timestamptz)",
  "receipt(text)", "is_test_mode()", "open_recon_runs()", "canon(fin.ledger)", "entry_hash(fin.ledger)", "worst_case(jsonb,numeric,numeric)", "gross_from_cost(numeric,numeric)", "verify_chain()",
  "notices(text)"];
export const VIEWS = ["v_attempt", "v_intent", "v_money", "v_balance", "v_approval_limits"];
// The full approvals view carries the owner's own words: never for the gateway (external review closeout).
export const OWNER_TEXT_VIEWS = { v_approval: ["fin_reconciler", "fin_owner_admin", "fin_reader"] };

/** Role grants (run as fin_owner): nothing for PUBLIC, each login role exactly its own functions. Also re-run by an upgrade. */
export async function applyGrants(client, { preP413 = false, stage = preP413 ? "pre" : "post" } = {}) {
  const p413 = (f) => fnAt(stage, f);
  await client.query("revoke all on all tables in schema fin from public");
  await client.query("revoke all on all functions in schema fin from public");
  await client.query("revoke all on all sequences in schema fin from public");
  const logins = loginRolesAt(stage);
  await client.query(`grant usage on schema fin to ${logins.join(", ")}`);
  for (const v of VIEWS) await client.query(`grant select on fin.${v} to ${logins.join(", ")}`);
  for (const [v, roles] of Object.entries(OWNER_TEXT_VIEWS)) await client.query(`grant select on fin.${v} to ${roles.join(", ")}`);
  for (const f of READ_HELPERS.filter(p413)) await client.query(`grant execute on function fin.${f} to ${logins.join(", ")}`);
  for (const [role, fns] of Object.entries(GRANTS)) {
    if (!logins.includes(role)) continue;
    for (const f of fns.filter(p413)) await client.query(`grant execute on function fin.${f} to ${role}`);
  }
}
export const P413_FUNCTIONS = ["create_job_intent(jsonb,text,jsonb,numeric,date)", "job_status(text)", "notices(text)",
  "job_bound(text,text,text,text)", "cancel_job(text,text)", "bind_job(text,text,text,text)", "reserve_try(text,text,bigint)"];

/** Installs into the database [client] is connected to. testMode is fixed forever at this point. */
export async function install(client, { testMode, preP413ForUpgradeTest = false, preP5ForUpgradeTest = false, preP5bForUpgradeTest = false }) {
  // preP5ForUpgradeTest: ONLY the P5-PICa upgrade test uses it, to build a journal exactly as P4-13a installed it.
  if (preP5ForUpgradeTest && !testMode) throw new Error("install: a pre-P5 journal is for the upgrade test only (test mode)");
  // preP5bForUpgradeTest: ONLY the P5-PICb1 upgrade test uses it (a journal exactly as P5-PICa installed it).
  if (preP5bForUpgradeTest && !testMode) throw new Error("install: a pre-P5-PICb journal is for the upgrade test only (test mode)");
  const stage = preP413ForUpgradeTest ? "pre" : preP5ForUpgradeTest ? "p413" : preP5bForUpgradeTest ? "p5pic" : "post";
  // preP413ForUpgradeTest: ONLY the P4-13 upgrade test uses it, to build a journal exactly as P4-09b/P4-10 installed it.
  if (preP413ForUpgradeTest && !testMode) throw new Error("install: a pre-P4-13 journal is for the upgrade test only (test mode)");
  if (typeof testMode !== "boolean") throw new Error("install: testMode must be true or false");
  const ver = Number((await client.query("show server_version_num")).rows[0].server_version_num);
  if (Math.floor(ver / 10000) !== 16) throw new Error(`install: Postgres 16 is required (D131; CI uses 16), found ${ver}`);
  const exists = await client.query("select 1 from pg_namespace where nspname = 'fin'");
  if (exists.rowCount) throw new Error("install: schema fin already exists (one install per database)");
  for (const r of ROLES.filter((x) => x === "fin_owner" || loginRolesAt(stage).includes(x))) {
    await client.query(`do $$ begin if not exists (select 1 from pg_roles where rolname = '${r}') then create role ${r} nologin; end if; end $$`);
  }
  // The installer must be able to act as fin_owner to create objects it owns (PG16 needs SET explicitly).
  await client.query("grant fin_owner to current_user with set true, inherit false");
  await client.query("begin");
  try {
    await client.query(JOURNAL_SQL);
    if (stage !== "pre") await client.query(JOURNAL_P413_SQL);
    if (atLeast(stage, "p5pic")) await client.query(JOURNAL_P5PIC_SQL);
    if (stage === "post") await client.query(JOURNAL_P5PICB_SQL);
    await client.query("set role fin_owner");
    await client.query("insert into fin.config (id, test_mode) values (1, $1)", [testMode]);
    await client.query("insert into fin.head (id, seq, hash) values (1, 0, $1)", ["0".repeat(64)]);
    await applyGrants(client, { stage });
    await client.query("reset role");
    await client.query("commit");
  } catch (e) {
    await client.query("rollback");
    throw e;
  }
}
