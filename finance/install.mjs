// P4-09b: installs the financial journal (finance/journal.sql) into an EMPTY database and sets the role grants.
// Used by the tests (CI throwaway Postgres, test mode) and by the owner-approved lab run on Neon (real mode).
// Never prints connection strings or passwords.
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";

const here = dirname(fileURLToPath(import.meta.url));
export const JOURNAL_SQL = readFileSync(join(here, "journal.sql"), "utf8");

export const ROLES = ["fin_owner", "fin_gateway", "fin_reconciler", "fin_owner_admin", "fin_reader"];

// Who may call what (D138 / design §8). Everything else: nobody (EXECUTE revoked from PUBLIC).
export const GRANTS = {
  fin_gateway: ["create_intent(text,text,text,text,text,text,date,jsonb,numeric,numeric,date,text,text)", "intent_by_key(text)",
    "reserve(text,text)", "mark_sending(text,text)", "record_answer(text,text,text,jsonb,text)", "settle_from_usage(text)",
    "hold(text,text)", "release(text,boolean,text)", "sweep()", "callback(text,boolean,text,text,jsonb,text)",
    "cancel(text,boolean)", "freeze(text,text)"],
  fin_reconciler: ["recon_open(text)", "recon_line(text,text,text,text,bigint,bigint,text)", "recon_close(text,text,jsonb,text)",
    "freeze(text,text)", "export_rows()"],
  fin_owner_admin: ["genesis()", "approve(text,bigint,text,text,text[],bigint,integer,integer,timestamptz,timestamptz,text,text,boolean)",
    "revoke(text,text)", "transfer(text,text,bigint,text)", "operational_start(text)", "raise_month(text,bigint,text)",
    "unfreeze(text,text)", "dispose(text,bigint,text)", "freeze(text,text)",
    "manual_intent(text,text,text,text,text,text,date,jsonb,numeric,numeric,date)",
    "begin_import()", "import_row(jsonb)", "finish_import(text)", "export_rows()"],
  fin_reader: ["export_rows()"],
};
// Read-only helpers every login role may call (they run inside the views or are pure arithmetic).
export const READ_HELPERS = ["ceiling_of(text)", "committed_of(text)", "frozen_of(text)", "margin_of(bigint)", "brussels_month(timestamptz)",
  "receipt(text)", "is_test_mode()", "canon(fin.ledger)", "entry_hash(fin.ledger)", "worst_case(jsonb,numeric,numeric)", "gross_from_cost(numeric,numeric)", "verify_chain()"];
export const VIEWS = ["v_attempt", "v_intent", "v_approval", "v_money", "v_balance"];

/** Installs into the database [client] is connected to. testMode is fixed forever at this point. */
export async function install(client, { testMode }) {
  if (typeof testMode !== "boolean") throw new Error("install: testMode must be true or false");
  const ver = Number((await client.query("show server_version_num")).rows[0].server_version_num);
  if (Math.floor(ver / 10000) !== 16) throw new Error(`install: Postgres 16 is required (D131; CI uses 16), found ${ver}`);
  const exists = await client.query("select 1 from pg_namespace where nspname = 'fin'");
  if (exists.rowCount) throw new Error("install: schema fin already exists (one install per database)");
  for (const r of ROLES) {
    await client.query(`do $$ begin if not exists (select 1 from pg_roles where rolname = '${r}') then create role ${r} nologin; end if; end $$`);
  }
  // The installer must be able to act as fin_owner to create objects it owns (PG16 needs SET explicitly).
  await client.query("grant fin_owner to current_user with set true, inherit false");
  await client.query("begin");
  try {
    await client.query(JOURNAL_SQL);
    await client.query("set role fin_owner");
    await client.query("insert into fin.config (id, test_mode) values (1, $1)", [testMode]);
    await client.query("insert into fin.head (id, seq, hash) values (1, 0, $1)", ["0".repeat(64)]);
    await client.query("revoke all on all tables in schema fin from public");
    await client.query("revoke all on all functions in schema fin from public");
    await client.query("revoke all on all sequences in schema fin from public");
    const logins = ROLES.filter((r) => r !== "fin_owner");
    await client.query(`grant usage on schema fin to ${logins.join(", ")}`);
    for (const v of VIEWS) await client.query(`grant select on fin.${v} to ${logins.join(", ")}`);
    for (const f of READ_HELPERS) await client.query(`grant execute on function fin.${f} to ${logins.join(", ")}`);
    for (const [role, fns] of Object.entries(GRANTS)) {
      for (const f of fns) await client.query(`grant execute on function fin.${f} to ${role}`);
    }
    await client.query("reset role");
    await client.query("commit");
  } catch (e) {
    await client.query("rollback");
    throw e;
  }
}
