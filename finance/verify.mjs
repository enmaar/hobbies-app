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

// P4-13a (DEFERRED P4-09b V4-7): amounts arrive as text (older exports: numbers) and are read exactly with BigInt; an
// amount outside JavaScript's safe integer range is refused, never rounded (the journal's caps keep real amounts tiny).
export function cents(v) {
  if (typeof v === "number" && !Number.isSafeInteger(v)) throw new Error("export: amount is not an exact integer");
  const s = String(v);
  if (!/^-?[0-9]{1,30}$/.test(s)) throw new Error("export: amount is not an integer: " + s);
  const b = BigInt(s);
  if (b > BigInt(Number.MAX_SAFE_INTEGER) || b < -BigInt(Number.MAX_SAFE_INTEGER)) throw new Error("export: amount beyond 2^53 cents refused");
  return Number(b);
}

// ---- exact decimal arithmetic for the INTENT_FX replay (ChatGPT closeout F04): no floating point anywhere.
export const FX_MAX_AGE_DAYS = 4;   // fin.config.fx_max_age_days (fixed on a real install by fin._config_guard)
const DEC = /^[0-9]{1,12}(\.[0-9]{1,12})?$/;
const decimal = (v) => (typeof v === "number" ? Number.isFinite(v) && v >= 0 && DEC.test(String(v)) : typeof v === "string" && DEC.test(v));
/** A plain non-negative decimal as an exact fraction [numerator, denominator] (BigInt); throws on anything else. */
function frac(v) {
  if (!decimal(v)) throw new Error("rebuild: not a plain decimal: " + v);
  const [w, f = ""] = String(v).split(".");
  return [BigInt(w + f), 10n ** BigInt(f.length)];
}
const decimalKey = (v) => { if (v === null || v === undefined || !decimal(v)) return null; const [n, d] = frac(v); const g = gcd(n, d); return `${n / g}/${d / g}`; };
function gcd(a, b) { while (b) [a, b] = [b, a % b]; return a < 0n ? -a : a || 1n; }
/** fin.worst_case: ceil((sum(price x max) + fee) x 1.05 x 1.21 x 100 / fx), exactly. */
export function worstCase(dims, fee, fx) {
  if (!Array.isArray(dims) || !dims.length) throw new Error("rebuild: no billable dimensions");
  let [tn, td] = [0n, 1n];
  const add = ([n, d]) => { [tn, td] = [tn * d + n * td, td * d]; };
  for (const x of dims) { const [pn, pd] = frac(x?.price), [mn, md] = frac(x?.max); add([pn * mn, pd * md]); }
  add(frac(fee ?? 0));
  const [fn, fd] = frac(fx);
  if (fn === 0n) throw new Error("rebuild: no usable exchange rate");
  const num = tn * 105n * 121n * 100n * fd, den = td * 100n * 100n * fn;
  return Number((num + den - 1n) / den);
}
export function realDate(d) {
  if (typeof d !== "string" || !/^[0-9]{4}-[0-9]{2}-[0-9]{2}$/.test(d)) return false;
  const [y, m, day] = d.split("-").map(Number);
  const t = new Date(Date.UTC(y, m - 1, day));
  return t.getUTCFullYear() === y && t.getUTCMonth() === m - 1 && t.getUTCDate() === day;
}
const brusselsDate = (at) => new Date(at).toLocaleDateString("en-CA", { timeZone: "Europe/Brussels" });
const daysBetween = (a, b) => (Date.parse(b + "T00:00:00Z") - Date.parse(a + "T00:00:00Z")) / 86_400_000;

const STATE = { RESERVE: "RESERVED", MARK_SENDING: "SENDING", RECEIVED: "RECEIVED", HOLD: "HELD", RELEASE: "RELEASED", SETTLE: "SETTLED", DISPOSE: "DISPOSED" };

export function rebuild(rows) {
  const attempts = new Map(), intents = new Map(), approvals = new Map(), ceilings = new Map(), freezes = new Map();
  const loose = new Map(); // ADJUST / UNMATCHED_CHARGE without attempt, per account
  const keys = new Set();
  const openRuns = new Set();   // RECON_OPEN without RECON: the journal is frozen while a run is open
  const under0 = (acc, root) => acc === root || acc.startsWith(root + "/");
  const frozenNow = (acc) => openRuns.size > 0 || [...freezes].some(([scope, f]) => f && (scope === "" || under0(acc ?? "", scope)));
  for (const r of rows) {
    const p = JSON.parse(r.payload_text);
    const amt = cents(r.amount);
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
        intents.set(r.intent, { id: r.intent, logical_key: p.logical_key, status: "ACTIVE", worst: amt,
          fx_rate: p.fx_rate == null ? null : String(p.fx_rate), fx_date: p.fx_date ?? null, dims: p.dims, fee: p.fee }); break;
      case "INTENT_FX": {   // P5-PICb1: a waiting, never-sent intent's newer rate and recomputed worst case
        const i = intents.get(r.intent);
        if (!i) throw new Error("rebuild: an exchange-rate refresh for an unknown intent " + r.intent);
        // The checker re-checks every rule of fin.refresh_intent_fx itself (review A-4, ChatGPT closeout F04), from the
        // chain alone: status, attempts never sent, the frozen state, the previous fields, a later and then-fresh real
        // date, the 15 % band, and the worst case recomputed exactly from the INTENT's own stored prices and fee.
        const bad = (why) => { throw new Error(`rebuild: an illegal exchange-rate refresh (${why}) ` + r.intent); };
        if (!["ACTIVE", "DEFERRED_BUDGET"].includes(i.status)) bad("intent is " + i.status);
        for (const a of attempts.values()) if (a.intent === r.intent && (a.state !== "RELEASED" || a.sent)) bad("after an attempt");
        if (frozenNow(r.account)) bad("while frozen");
        if (!decimal(p.fx_rate) || !realDate(p.fx_date)) bad("rate or date malformed");
        if (decimalKey(p.old_fx_rate) !== decimalKey(i.fx_rate) || p.old_fx_date !== i.fx_date || cents(p.old_worst_cents) !== i.worst) bad("previous fields");
        if (!(p.fx_date > i.fx_date)) bad("not later");
        const written = brusselsDate(r.at);
        if (p.fx_date > written || daysBetween(p.fx_date, written) > FX_MAX_AGE_DAYS) bad("not fresh when written");
        const [nr, dr] = frac(p.fx_rate), [no, dold] = frac(i.fx_rate);
        // |new - old| <= old * 0.15  <=>  |nr*dold - no*dr| * 100 <= 15 * no * dr
        const diff = nr * dold - no * dr;
        if (nr <= 0n || (diff < 0n ? -diff : diff) * 100n > 15n * no * dr) bad("rate jump above 15 %");
        const worst = worstCase(i.dims, i.fee, p.fx_rate);
        if (amt !== worst || cents(p.worst_cents) !== worst) bad(`worst case ${amt}, recomputed ${worst}`);
        i.worst = amt; i.fx_rate = String(p.fx_rate); i.fx_date = p.fx_date; break;
      }
      case "INTENT_STATUS": intents.get(r.intent).status = p.status; break;
      case "RESERVE":
        attempts.set(r.attempt, { id: r.attempt, intent: r.intent, account: r.account, win: r.win, approval: r.approval,
          worst: amt, state: "RESERVED", held: 0, spent: 0, pending: 0 }); break;
      case "MARK_SENDING": case "RECEIVED": case "RELEASE": { const a = attempts.get(r.attempt); a.state = STATE[r.type]; if (r.type === "MARK_SENDING") a.sent = true; break; }
      case "HOLD": { const a = attempts.get(r.attempt); a.state = "HELD"; a.held = amt; break; }
      case "SETTLE": case "DISPOSE": { const a = attempts.get(r.attempt); a.state = STATE[r.type]; a.spent += amt; break; }
      case "ADJUST": case "UNMATCHED_CHARGE":
        if (r.attempt) {
          const a = attempts.get(r.attempt);
          a.spent += amt;
          // A pending (not yet final) line counts at once while the attempt is in flight or held.
          if (p.pending === true) a.pending += Math.max(cents(p.line_gross_cents), 0);
        }
        else loose.set(r.account, (loose.get(r.account) ?? 0) + amt);
        break;
      case "RESOLVE":   // a resolved unidentified charge moves from its booked account to its approval's account
        if (amt) {
          loose.set(r.account, (loose.get(r.account) ?? 0) + amt);
          loose.set(p.from_account, (loose.get(p.from_account) ?? 0) - amt);
        }
        break;
      case "RECON_OPEN": openRuns.add(r.recon); break;
      case "RECON": openRuns.delete(r.recon); break;
      default: break; // LATE_ANSWER, OPERATIONAL_START: no money state
    }
  }
  const reservedOf = (a) => (["RESERVED", "SENDING", "RECEIVED"].includes(a.state) ? Math.max(a.worst, a.pending) : 0);
  const heldOf = (a) => (a.state === "HELD" ? Math.max(a.held, a.pending) : 0);
  const money = (a) => reservedOf(a) + heldOf(a) + a.spent;
  for (const a of attempts.values()) { a.reservedNow = reservedOf(a); a.heldNow = heldOf(a); }
  const under = (acc, root) => acc === root || acc.startsWith(root + "/");
  const balances = {};
  for (const acc of ceilings.keys()) {
    let committed = 0, reserved = 0, held = 0, spent = 0;
    for (const a of attempts.values()) if (under(a.account, acc)) {
      committed += money(a); reserved += a.reservedNow; held += a.heldNow; spent += a.spent;
    }
    for (const [k, v] of loose) if (under(k, acc)) { committed += v; spent += v; }
    const frozen = openRuns.size > 0 || [...freezes].some(([scope, f]) => f && (scope === "" || under(acc, scope)));
    balances[acc] = { ceiling: ceilings.get(acc), committed, reserved, held, spent, frozen };
  }
  return { attempts, intents, approvals, balances };
}

/** Compares a rebuild with the live views. Returns a list of differences (empty = equal). */
export async function compareWithLive(db, rows) {
  const rb = rebuild(rows);
  const diffs = [];
  // Per attempt: state, and reserved / held / spent compared SEPARATELY (external review closeout).
  for (const r of (await db.query("select a.id, a.state, m.reserved_cents, m.held_cents, m.spent_cents from fin.v_attempt a join fin.v_money m on m.attempt = a.id")).rows) {
    const a = rb.attempts.get(r.id);
    if (!a || a.state !== r.state) diffs.push(`attempt ${r.id}: live ${r.state}, chain ${a?.state}`);
    else if (a.reservedNow !== Number(r.reserved_cents) || a.heldNow !== Number(r.held_cents) || a.spent !== Number(r.spent_cents)) {
      diffs.push(`attempt ${r.id} money: live ${r.reserved_cents}/${r.held_cents}/${r.spent_cents}, chain ${a.reservedNow}/${a.heldNow}/${a.spent}`);
    }
  }
  if ((await db.query("select count(*)::int n from fin.v_attempt")).rows[0].n !== rb.attempts.size) diffs.push("attempt count");
  // P5-PICb1 (design check F3): the worst case, rate and rate date too (an INTENT_FX refresh changes them).
  for (const r of (await db.query("select id, status, logical_key, worst_cents::text as worst, fx_rate::text as fx_rate, to_char(fx_date, 'YYYY-MM-DD') as fx_date from fin.v_intent")).rows) {
    const i = rb.intents.get(r.id);
    if (!i || i.status !== r.status || i.logical_key !== r.logical_key) diffs.push(`intent ${r.id}`);
    else if (i.worst !== Number(r.worst) || (i.fx_rate !== null && Number(i.fx_rate) !== Number(r.fx_rate)) || (i.fx_date ?? null) !== r.fx_date) {
      diffs.push(`intent ${r.id} worst/rate/date: live ${r.worst}/${r.fx_rate}/${r.fx_date}, chain ${i.worst}/${i.fx_rate}/${i.fx_date}`);
    }
  }
  // Both directions: a chain-only intent or approval (missing from the live views) is a difference too.
  if ((await db.query("select count(*)::int n from fin.v_intent")).rows[0].n !== rb.intents.size) diffs.push("intent count");
  if ((await db.query("select count(*)::int n from fin.v_approval")).rows[0].n !== rb.approvals.size) diffs.push("approval count");
  for (const r of (await db.query("select id, revoked from fin.v_approval")).rows) {
    const a = rb.approvals.get(r.id);
    if (!a || a.revoked !== r.revoked) diffs.push(`approval ${r.id}`);
  }
  for (const r of (await db.query(`select b.account, b.ceiling_cents, b.committed_cents, b.reserved_cents, b.held_cents, b.frozen,
      b.committed_cents - b.reserved_cents - b.held_cents as spent_cents from fin.v_balance b`)).rows) {
    const b = rb.balances[r.account];
    const live = [r.ceiling_cents, r.committed_cents, r.reserved_cents, r.held_cents, r.spent_cents].map(Number);
    const chain = b ? [b.ceiling, b.committed, b.reserved, b.held, b.spent] : [];
    if (!b || live.join() !== chain.join() || b.frozen !== r.frozen) {
      diffs.push(`balance ${r.account} (ceiling/committed/reserved/held/spent/frozen): live ${live.join("/")}/${r.frozen}, chain ${chain.join("/")}/${b?.frozen}`);
    }
  }
  return diffs;
}

export async function exportRows(db) {
  return (await db.query("select r from fin.export_rows() r")).rows.map((x) => x.r);
}
