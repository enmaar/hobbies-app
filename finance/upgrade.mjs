// P4-13a (D154, AM-01): a loss-free upgrade of an EXISTING journal (the Neon lab journal with the P4-10 charges) to the
// generation-queue functions. It applies finance/journal-p4-13.sql (the same file a new install applies) in ONE
// transaction and proves nothing moved: before and after, the hash chain verifies with the same last sequence and head,
// the exported rows are identical field by field (hashes included), every balance, intent and attempt is the same, and
// an independent rebuild of the chain still equals the live views. Any difference rolls the whole upgrade back.
// It never writes a ledger entry. Run as the installer (the same login that installed the journal).
import { JOURNAL_SQL, JOURNAL_P413_SQL, applyGrants, GRANTS, READ_HELPERS, ROLES } from "./install.mjs";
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

export async function isUpgraded(db) {
  return (await db.query("select 1 from pg_proc p join pg_namespace n on n.oid = p.pronamespace where n.nspname = 'fin' and p.proname = 'create_job_intent'")).rowCount > 0;
}

/** name -> { body, definer } of every function a SQL file creates. */
function functionsOf(sql) {
  const out = new Map();
  for (const m of sql.matchAll(/create (?:or replace )?function fin\.(\w+)\(([^]*?)\$\$([^]*?)\$\$/g)) {
    out.set(m[1], { body: m[3], definer: /security definer/.test(m[2]) });
  }
  return out;
}

/**
 * External review F07 (+ internal verification M-02): the installed contract. Every function of the journal (journal.sql
 * with journal-p4-13.sql applied on top; the old reserve lives on as fin._reserve_any) is installed exactly once with
 * exactly its file body and its security mode, no other function exists in the schema, and each login role can execute
 * exactly the functions install.mjs grants it, nothing more. Returns the problems (empty = ok).
 */
export async function contractProblems(db) {
  const want = functionsOf(JOURNAL_SQL);
  want.set("_reserve_any", want.get("reserve"));
  for (const [k, v] of functionsOf(JOURNAL_P413_SQL)) want.set(k, v);
  const out = [];
  if (want.size < 60) out.push("the contract files list too few functions");
  const have = (await db.query(`select p.proname, p.prosrc, p.prosecdef, count(*) over (partition by p.proname) as n
                                 from pg_proc p join pg_namespace n on n.oid = p.pronamespace where n.nspname = 'fin'`)).rows;
  for (const r of have) {
    const w = want.get(r.proname);
    if (!w) out.push(`fin.${r.proname} is not part of the contract`);
    else if (Number(r.n) !== 1) out.push(`fin.${r.proname} is overloaded`);
    else if (r.prosrc !== w.body) out.push(`fin.${r.proname} differs from the journal files`);
    else if (r.prosecdef !== w.definer) out.push(`fin.${r.proname} has another security mode`);
  }
  for (const k of want.keys()) if (!have.some((r) => r.proname === k)) out.push(`fin.${k} is missing`);
  for (const role of ROLES.filter((x) => x !== "fin_owner")) {
    const allowed = [...READ_HELPERS, ...(GRANTS[role] ?? [])].map((f) => "fin." + f);
    const extra = (await db.query(`select p.oid::regprocedure::text as f from pg_proc p join pg_namespace n on n.oid = p.pronamespace
        where n.nspname = 'fin' and has_function_privilege($1, p.oid, 'execute')
          and not (p.oid = any (select to_regprocedure(x)::oid from unnest($2::text[]) x where to_regprocedure(x) is not null))`, [role, allowed])).rows;
    for (const e of extra) out.push(`${role} may execute ${e.f}, which it is not granted`);
    const missing = (await db.query(`select x from unnest($2::text[]) x where to_regprocedure(x) is null or not has_function_privilege($1, to_regprocedure(x), 'execute')`, [role, allowed])).rows;
    for (const m of missing) out.push(`${role} lacks ${m.x}`);
  }
  return out;
}

/** Upgrades the journal [db] is connected to (as the installer). Returns { upgraded, seq, head, rows } or throws. */
export async function upgrade(db) {
  if ((await db.query("select 1 from pg_namespace where nspname = 'fin'")).rowCount === 0) throw new Error("upgrade: no journal here");
  if (await isUpgraded(db)) {
    // External review F07: "already upgraded" is reported only for a sound journal: the chain verifies (also by the
    // independent checker) and the installed functions are exactly this contract. Anything else fails closed.
    const v = (await db.query("select fin.verify_chain() as v")).rows[0].v;
    if (!v.ok) throw new Error(`upgrade: the chain does not verify (${v.why} at ${v.at}); nothing changed`);
    const indep = verifyExport(await exportRows(db));
    if (!indep.ok || indep.head !== v.head) throw new Error("upgrade: the independent check disagrees (chain does not verify); nothing changed");
    const bad = await contractProblems(db);
    if (bad.length) throw new Error("upgrade: the installed functions are not this contract (" + bad.join("; ") + "); nothing changed");
    return { upgraded: false, already: true, seq: v.seq, head: v.head };
  }
  await db.query("grant fin_owner to current_user with set true, inherit false");
  await db.query("begin");
  try {
    await db.query("set role fin_owner");
    const before = await snapshot(db);
    if (!before.chain.ok) throw new Error(`upgrade: the chain does not verify before the upgrade (${before.chain.why} at ${before.chain.at}); nothing changed`);
    const indep = verifyExport(before.rows);
    if (!indep.ok || indep.head !== before.chain.head) throw new Error("upgrade: the independent check disagrees before the upgrade; nothing changed");
    await db.query("reset role");
    await db.query(JOURNAL_P413_SQL);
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
    diffs.push(...(await contractProblems(db)).map((x) => "contract: " + x));
    if (diffs.length) throw new Error("upgrade: something would change (" + diffs.join(", ") + "); rolled back");
    await db.query("reset role");
    await db.query("commit");
    return { upgraded: true, seq: after.chain.seq, head: after.chain.head, rows: after.rows.length,
             balances: after.balances.length, intents: after.intents.length, attempts: after.attempts.length };
  } catch (e) {
    await db.query("rollback").catch(() => {});
    throw e;
  }
}
