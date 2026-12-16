// P4-13a (D154, AM-01): a loss-free upgrade of an EXISTING journal (the Neon lab journal with the P4-10 charges) to the
// generation-queue functions. It applies finance/journal-p4-13.sql (the same file a new install applies) in ONE
// transaction and proves nothing moved: before and after, the hash chain verifies with the same last sequence and head,
// the exported rows are identical field by field (hashes included), every balance, intent and attempt is the same, and
// an independent rebuild of the chain still equals the live views. Any difference rolls the whole upgrade back.
// It never writes a ledger entry. Run as the installer (the same login that installed the journal).
import { JOURNAL_SQL, JOURNAL_P413_SQL, JOURNAL_P5PIC_SQL, JOURNAL_P5PICB_SQL, applyGrants, GRANTS, READ_HELPERS, ROLES, fnAt, loginRolesAt } from "./install.mjs";
import { exportRows, verifyExport, compareWithLive } from "./verify.mjs";

/** The money picture of a journal, for the before/after comparison (amounts as text: exact). */
async function snapshot(db) {
  const chain = (await db.query("select fin.verify_chain() as v")).rows[0].v;
  const rows = (await exportRows(db)).map((r) => ({ ...r, amount: String(r.amount) }));
  const balances = (await db.query(`select account, ceiling_cents::text, committed_cents::text, reserved_cents::text, held_cents::text, frozen
                                     from fin.v_balance order by account`)).rows;
  const intents = (await db.query("select id, logical_key, status, worst_cents::text from fin.v_intent order by id")).rows;
  const attempts = (await db.query(`select a.id, a.state, m.reserved_cents::text, m.held_cents::text, m.spent_cents::text
                                     from fin.v_attempt a join fin.v_money m on m.attempt = a.id order by a.id`)).rows;
  return { chain, rows, balances, intents, attempts };
}

const hasFn = async (db, name) =>
  (await db.query("select 1 from pg_proc p join pg_namespace n on n.oid = p.pronamespace where n.nspname = 'fin' and p.proname = $1", [name])).rowCount > 0;
/** P4-13a's functions are installed. */
export async function hasP413(db) { return hasFn(db, "create_job_intent"); }
/** P5-PICa's functions are installed. */
export async function hasP5pic(db) { return hasFn(db, "app_month_raise"); }
/** Fully upgraded: P4-13a's, P5-PICa's and P5-PICb1's functions are installed. */
export async function isUpgraded(db) { return (await hasP413(db)) && (await hasP5pic(db)) && (await hasFn(db, "refresh_intent_fx")); }

/** name -> the rest of its CREATE statement (argument list, attributes and body) of every function a SQL file creates. */
function statementsOf(sql) {
  const out = new Map();
  for (const m of sql.matchAll(/create (?:or replace )?function fin\.(\w+)(\([^]*?\$\$[^]*?\$\$)/g)) out.set(m[1], m[2]);
  return out;
}
// journal-p4-13.sql keeps two journal.sql functions under new names and puts a checking wrapper in their place.
const RENAMED = [["reserve", "_reserve_any"], ["mark_sending", "_mark_sending_any"]];

/**
 * The functions a journal must have: "pre" = as journal.sql installs it, "p413" = after the P4-13a upgrade, "p5pic" =
 * after the P5-PICa upgrade, "post" = after the P5-PICb1 upgrade (and every new install).
 */
export function expectedFunctions(stage) {
  const want = statementsOf(JOURNAL_SQL);
  if (stage !== "pre") {
    for (const [from, to] of RENAMED) want.set(to, want.get(from));
    for (const [k, v] of statementsOf(JOURNAL_P413_SQL)) want.set(k, v);
  }
  if (stage === "p5pic" || stage === "post") for (const [k, v] of statementsOf(JOURNAL_P5PIC_SQL)) want.set(k, v);
  if (stage === "post") for (const [k, v] of statementsOf(JOURNAL_P5PICB_SQL)) want.set(k, v);
  return want;
}

// Every attribute of a function that changes what it does or as whom it runs (not its name, schema or oid).
const ATTRS = `pg_get_function_arguments(p.oid) as args, pg_get_function_result(p.oid) as result, p.prosrc, l.lanname,
  p.provolatile, p.prosecdef, p.proconfig, p.proisstrict, p.proleakproof, p.procost::text as cost, p.prorows::text as rows,
  p.proparallel, p.prokind, p.prosupport::text as support, p.probin`;

/**
 * External review F07 (+ M-02, final closeout F07): the installed contract at [stage] ("pre": before the upgrade replaces
 * anything; "post": after it, and for an already-upgraded journal). Each expected function is installed exactly once and
 * equal to the one the journal files declare in EVERY attribute (arguments and defaults, result, body, language,
 * volatility, security mode, settings such as search_path, strictness, leakproofness, cost, rows, parallel safety, kind),
 * owned by fin_owner; no other function exists in the schema; and each login role can execute exactly the functions
 * install.mjs grants it at that stage. The reference is built from the files themselves: they are created in a
 * scratch schema inside a transaction (bodies not executed) that is always rolled back. Returns the problems (empty = ok).
 */
export async function contractProblems(db, { stage = "post", inTransaction = false } = {}) {
  const want = expectedFunctions(stage);
  const out = [];
  if (want.size < 60) out.push("the contract files list too few functions");
  const ref = "fin_contract_ref";
  await db.query(inTransaction ? "savepoint fin_contract" : "begin");
  try {
    // Internal verification (final closeout): everything here runs as fin_owner (undone with the savepoint), so the
    // check needs no superuser: a database-owner installer, as on Neon, holds SET on fin_owner.
    await db.query("set local check_function_bodies = off");
    await db.query(`create schema ${ref} authorization fin_owner`);
    await db.query("set local role fin_owner");
    for (const [name, rest] of want) await db.query(`create function ${ref}.${name}${rest}`);
    const rows = (await db.query(`select n.nspname as ns, p.proname as name, pg_get_userbyid(p.proowner) as owner,
        count(*) over (partition by n.nspname, p.proname) as n, ${ATTRS}
      from pg_proc p join pg_namespace n on n.oid = p.pronamespace join pg_language l on l.oid = p.prolang
      where n.nspname in ('fin', $1)`, [ref])).rows;
    const attrs = (r) => { const { ns, name, owner, n, ...a } = r; return JSON.stringify(a); };
    const refOf = new Map(rows.filter((r) => r.ns === ref).map((r) => [r.name, r]));
    const have = rows.filter((r) => r.ns === "fin");
    for (const r of have) {
      const w = refOf.get(r.name);
      if (!w) out.push(`fin.${r.name} is not part of the contract`);
      else if (Number(r.n) !== 1) out.push(`fin.${r.name} is overloaded`);
      else if (r.prosrc !== w.prosrc) out.push(`fin.${r.name} differs from the journal files`);
      else if (attrs(r) !== attrs(w)) out.push(`fin.${r.name} has other attributes than the journal files`);
      else if (r.owner !== "fin_owner") out.push(`fin.${r.name} is owned by ${r.owner}, not fin_owner`);
    }
    for (const k of want.keys()) if (!have.some((r) => r.name === k)) out.push(`fin.${k} is missing`);
    // Nobody but the journal's own roles holds any right on a journal function (no PUBLIC, no other role).
    const strangers = (await db.query(`select distinct p.proname, case a.grantee when 0 then 'PUBLIC' else pg_get_userbyid(a.grantee) end as who
        from pg_proc p join pg_namespace n on n.oid = p.pronamespace, aclexplode(p.proacl) a
        where n.nspname = 'fin' and (a.grantee = 0 or pg_get_userbyid(a.grantee) <> all ($1::text[]))`, [ROLES])).rows;
    for (const x of strangers) out.push(`${x.who} holds a right on fin.${x.proname}`);
    const atStage = (f) => fnAt(stage, f);
    for (const role of loginRolesAt(stage)) {
      const allowed = [...READ_HELPERS, ...(GRANTS[role] ?? [])].filter(atStage).map((f) => "fin." + f);
      const extra = (await db.query(`select p.oid::regprocedure::text as f from pg_proc p join pg_namespace n on n.oid = p.pronamespace
          where n.nspname = 'fin' and has_function_privilege($1, p.oid, 'execute')
            and not (p.oid = any (select to_regprocedure(x)::oid from unnest($2::text[]) x where to_regprocedure(x) is not null))`, [role, allowed])).rows;
      for (const e of extra) out.push(`${role} may execute ${e.f}, which it is not granted`);
      const missing = (await db.query(`select x from unnest($2::text[]) x where to_regprocedure(x) is null or not has_function_privilege($1, to_regprocedure(x), 'execute')`, [role, allowed])).rows;
      for (const m of missing) out.push(`${role} lacks ${m.x}`);
    }
  } finally {
    await db.query(inTransaction ? "rollback to savepoint fin_contract" : "rollback");
  }
  return out;
}

/** Upgrades the journal [db] is connected to (as the installer). Returns { upgraded, seq, head, rows } or throws. */
export async function upgrade(db) {
  if ((await db.query("select 1 from pg_namespace where nspname = 'fin'")).rowCount === 0) throw new Error("upgrade: no journal here");
  // The installer acts as fin_owner (SET, no INHERIT), also for the checks of an already-upgraded journal.
  await db.query("grant fin_owner to current_user with set true, inherit false");
  if (await isUpgraded(db)) {
    // External review F07: "already upgraded" is reported only for a sound journal: the chain verifies (also by the
    // independent checker) and the installed functions are exactly this contract. Anything else fails closed.
    await db.query("set role fin_owner");
    let v, rows;
    try { v = (await db.query("select fin.verify_chain() as v")).rows[0].v; rows = await exportRows(db); }
    finally { await db.query("reset role"); }
    if (!v.ok) throw new Error(`upgrade: the chain does not verify (${v.why} at ${v.at}); nothing changed`);
    const indep = verifyExport(rows);
    if (!indep.ok || indep.head !== v.head) throw new Error("upgrade: the independent check disagrees (chain does not verify); nothing changed");
    const bad = await contractProblems(db);
    if (bad.length) throw new Error("upgrade: the installed functions are not this contract (" + bad.join("; ") + "); nothing changed");
    return { upgraded: false, already: true, seq: v.seq, head: v.head };
  }
  await db.query("begin");
  try {
    await db.query("set role fin_owner");
    const before = await snapshot(db);
    if (!before.chain.ok) throw new Error(`upgrade: the chain does not verify before the upgrade (${before.chain.why} at ${before.chain.at}); nothing changed`);
    const indep = verifyExport(before.rows);
    if (!indep.ok || indep.head !== before.chain.head) throw new Error("upgrade: the independent check disagrees before the upgrade; nothing changed");
    await db.query("reset role");
    // Final closeout F07: the journal must be exactly the expected pre-upgrade contract BEFORE anything is replaced
    // (the upgrade overwrites some functions: a changed one would otherwise be silently "repaired" and pass).
    // P5-PICa: a journal is upgraded from where it stands: P4-09b/P4-10 ("pre") or P4-13a ("p413").
    // P5-PICb1: or P5-PICa ("p5pic").
    const from = (await hasP5pic(db)) ? "p5pic" : (await hasP413(db)) ? "p413" : "pre";
    const pre = await contractProblems(db, { stage: from, inTransaction: true });
    if (pre.length) throw new Error("upgrade: the journal's functions are not the expected contract before the upgrade (" + pre.join("; ") + "); nothing changed");
    if (from === "pre") await db.query(JOURNAL_P413_SQL);
    // The app gateway's own login role (nologin until the owner sets its password, D147 Console-reset step).
    if (from !== "p5pic") {
      await db.query("do $$ begin if not exists (select 1 from pg_roles where rolname = 'fin_app_gateway') then create role fin_app_gateway nologin; end if; end $$");
      await db.query(JOURNAL_P5PIC_SQL);
    }
    await db.query(JOURNAL_P5PICB_SQL);
    await db.query("set role fin_owner");
    await applyGrants(db);
    const after = await snapshot(db);
    const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);
    const diffs = [];
    if (!after.chain.ok || after.chain.seq !== before.chain.seq || after.chain.head !== before.chain.head) diffs.push("chain");
    if (!same(after.rows, before.rows)) diffs.push("exported rows");
    if (!same(after.balances, before.balances)) diffs.push("balances");
    if (!same(after.intents, before.intents)) diffs.push("intents");
    if (!same(after.attempts, before.attempts)) diffs.push("attempts");
    diffs.push(...(await compareWithLive(db, after.rows)));
    await db.query("reset role");
    diffs.push(...(await contractProblems(db, { stage: "post", inTransaction: true })).map((x) => "contract: " + x));
    if (diffs.length) throw new Error("upgrade: something would change (" + diffs.join(", ") + "); rolled back");
    await db.query("reset role");
    await db.query("commit");
    return { upgraded: true, from, seq: after.chain.seq, head: after.chain.head, rows: after.rows.length,
             balances: after.balances.length, intents: after.intents.length, attempts: after.attempts.length };
  } catch (e) {
    await db.query("rollback").catch(() => {});
    throw e;
  }
}
