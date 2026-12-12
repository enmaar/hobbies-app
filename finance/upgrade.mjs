// P4-13a (D154, AM-01): a loss-free upgrade of an EXISTING journal (the Neon lab journal with the P4-10 charges) to the
// generation-queue functions. It applies finance/journal-p4-13.sql (the same file a new install applies) in ONE
// transaction and proves nothing moved: before and after, the hash chain verifies with the same last sequence and head,
// the exported rows are identical field by field (hashes included), every balance, intent and attempt is the same, and
// an independent rebuild of the chain still equals the live views. Any difference rolls the whole upgrade back.
// It never writes a ledger entry. Run as the installer (the same login that installed the journal).
import { JOURNAL_P413_SQL, applyGrants } from "./install.mjs";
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

/**
 * External review F07: the installed contract. Every function journal-p4-13.sql defines must be installed with exactly
 * that body, and the gateway must not be able to call the pre-P4-13 reserve directly. Returns the problems (empty = ok).
 */
export async function contractProblems(db) {
  const want = [...JOURNAL_P413_SQL.matchAll(/create (?:or replace )?function fin\.(\w+)\([^]*?\$\$([^]*?)\$\$/g)].map((m) => [m[1], m[2]]);
  const out = [];
  if (want.length < 8) out.push("the contract file lists too few functions");
  for (const [name, body] of want) {
    const r = await db.query("select p.prosrc from pg_proc p join pg_namespace n on n.oid = p.pronamespace where n.nspname = 'fin' and p.proname = $1", [name]);
    if (r.rowCount !== 1) out.push(`fin.${name} is missing or overloaded`);
    else if (r.rows[0].prosrc !== body) out.push(`fin.${name} differs from journal-p4-13.sql`);
  }
  const core = await db.query("select has_function_privilege('fin_gateway', 'fin._reserve_any(text, text)', 'execute') as x");
  if (core.rows[0].x) out.push("the gateway can call fin._reserve_any directly");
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
