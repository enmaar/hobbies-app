// P4-09b: independent checks of an exported journal (no trust in the database's own functions):
//  - verifyExport: recompute every hash and the chain from the exported text fields;
//  - rebuild: replay the export into attempt / intent / approval / balance state (a second implementation of the
//    views), so the live state can be compared with what the chain alone says (precondition 2, D136).
import { createHash } from "node:crypto";

const ZERO = "0".repeat(64);

// Same canonical form as fin.canon: a JSON array, NULL kept as null, the payload as Postgres printed it. Postgres prints
// a jsonb array as "[a, b, ...]" and escapes strings like JSON.stringify for the characters these fields can hold.
const str = (v) => (v === null || v === undefined ? "null" : JSON.stringify(String(v)));
export function canon(r) {
  return "[" + [str(r.seq), str(r.type), str(r.account), str(r.approval), str(r.intent), str(r.attempt), str(r.recon),
    str(r.amount), str(r.win), str(r.actor), str(r.at), r.payload_text, str(r.prev_hash)].join(", ") + "]";
}

export function verifyExport(rows) {
  let prev = ZERO;
  for (let i = 0; i < rows.length; i++) {
    const r = rows[i];
    if (Number(r.seq) !== i + 1) return { ok: false, at: r.seq, why: "gap" };
    if (r.prev_hash !== prev) return { ok: false, at: r.seq, why: "prev hash" };
    const h = createHash("sha256").update(canon(r), "utf8").digest("hex");
    if (h !== r.hash) return { ok: false, at: r.seq, why: "hash" };
    prev = r.hash;
  }
  return { ok: true, seq: rows.length, head: prev };
}

const STATE = { RESERVE: "RESERVED", MARK_SENDING: "SENDING", RECEIVED: "RECEIVED", HOLD: "HELD", RELEASE: "RELEASED", SETTLE: "SETTLED", DISPOSE: "DISPOSED" };

export function rebuild(rows) {
  const attempts = new Map(), intents = new Map(), approvals = new Map(), ceilings = new Map(), freezes = new Map();
  const loose = new Map(); // ADJUST / UNMATCHED_CHARGE without attempt, per account
  const keys = new Set();
  for (const r of rows) {
    const p = JSON.parse(r.payload_text);
    const amt = Number(r.amount);
    switch (r.type) {
      case "GENESIS": ceilings.set(r.account, amt); break;
      case "MONTH_OPEN": case "RAISE": ceilings.set(r.account, amt); break;
      case "TRANSFER": ceilings.set(r.account, ceilings.get(r.account) + amt); ceilings.set(p.from, ceilings.get(p.from) - amt); break;
      case "APPROVE": approvals.set(r.approval, { id: r.approval, account: r.account, amount: amt, revoked: false }); break;
      case "REVOKE": approvals.get(r.approval).revoked = true; break;
      case "FREEZE": case "UNFREEZE": freezes.set(r.account ?? "", r.type === "FREEZE"); break;
      case "INTENT":
        if (keys.has(p.logical_key)) throw new Error("rebuild: duplicate logical key in the chain " + p.logical_key);
        keys.add(p.logical_key);
        intents.set(r.intent, { id: r.intent, logical_key: p.logical_key, status: "ACTIVE", worst: amt }); break;
      case "INTENT_STATUS": intents.get(r.intent).status = p.status; break;
      case "RESERVE":
        attempts.set(r.attempt, { id: r.attempt, intent: r.intent, account: r.account, win: r.win, approval: r.approval,
          worst: amt, state: "RESERVED", held: 0, spent: 0 }); break;
      case "MARK_SENDING": case "RECEIVED": case "RELEASE": attempts.get(r.attempt).state = STATE[r.type]; break;
      case "HOLD": { const a = attempts.get(r.attempt); a.state = "HELD"; a.held = amt; break; }
      case "SETTLE": case "DISPOSE": { const a = attempts.get(r.attempt); a.state = STATE[r.type]; a.spent += amt; break; }
      case "ADJUST": case "UNMATCHED_CHARGE":
        if (r.attempt) attempts.get(r.attempt).spent += amt;
        else loose.set(r.account, (loose.get(r.account) ?? 0) + amt);
        break;
      default: break; // LATE_ANSWER, OPERATIONAL_START, RECON: no money state
    }
  }
  const money = (a) => (["RESERVED", "SENDING", "RECEIVED"].includes(a.state) ? a.worst : 0) + (a.state === "HELD" ? a.held : 0) + a.spent;
  const under = (acc, root) => acc === root || acc.startsWith(root + "/");
  const balances = {};
  for (const acc of ceilings.keys()) {
    let committed = 0;
    for (const a of attempts.values()) if (under(a.account, acc)) committed += money(a);
    for (const [k, v] of loose) if (under(k, acc)) committed += v;
    const frozen = [...freezes].some(([scope, f]) => f && (scope === "" || under(acc, scope)));
    balances[acc] = { ceiling: ceilings.get(acc), committed, frozen };
  }
  return { attempts, intents, approvals, balances };
}

/** Compares a rebuild with the live views. Returns a list of differences (empty = equal). */
export async function compareWithLive(db, rows) {
  const rb = rebuild(rows);
  const diffs = [];
  for (const r of (await db.query("select id, state from fin.v_attempt")).rows) {
    const a = rb.attempts.get(r.id);
    if (!a || a.state !== r.state) diffs.push(`attempt ${r.id}: live ${r.state}, chain ${a?.state}`);
  }
  if ((await db.query("select count(*)::int n from fin.v_attempt")).rows[0].n !== rb.attempts.size) diffs.push("attempt count");
  for (const r of (await db.query("select id, status, logical_key from fin.v_intent")).rows) {
    const i = rb.intents.get(r.id);
    if (!i || i.status !== r.status || i.logical_key !== r.logical_key) diffs.push(`intent ${r.id}`);
  }
  for (const r of (await db.query("select id, revoked from fin.v_approval")).rows) {
    const a = rb.approvals.get(r.id);
    if (!a || a.revoked !== r.revoked) diffs.push(`approval ${r.id}`);
  }
  for (const r of (await db.query("select account, ceiling_cents, committed_cents, frozen from fin.v_balance")).rows) {
    const b = rb.balances[r.account];
    if (!b || b.ceiling !== Number(r.ceiling_cents) || b.committed !== Number(r.committed_cents) || b.frozen !== r.frozen) {
      diffs.push(`balance ${r.account}: live ${r.ceiling_cents}/${r.committed_cents}/${r.frozen}, chain ${b?.ceiling}/${b?.committed}/${b?.frozen}`);
    }
  }
  return diffs;
}

export async function exportRows(db) {
  return (await db.query("select r from fin.export_rows() r")).rows.map((x) => x.r);
}
