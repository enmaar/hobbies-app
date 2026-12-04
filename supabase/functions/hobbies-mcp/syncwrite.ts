// @ts-nocheck: exact copy of web/syncwrite.js (checked in CI)
// B04b: safe writes to the online profile, shared by the web version and the Claude connector
// (supabase/functions/hobbies-mcp/syncwrite.ts is an exact copy, checked in CI). Pure: the database call is passed in.
//
// A change to a title's progress is an OPERATION with an id. It is planned on the title as the server has it and sent
// with that title's change number (compare-and-set). If someone else changed the title meanwhile, the server says
// "conflict" and returns the newer title: the operation is planned again on that one and sent again with the SAME id.
// So two real +1s from two places both count, and a retried +1 (lost answer, double click) counts once.

/** A fixed spelling of an operation's request, so the same id with a different request is noticed. */
export function opHash(intent) {
  const keys = Object.keys(intent).sort();
  return JSON.stringify(keys.map((k) => [k, intent[k] ?? null]));
}

/** A fresh, unique operation id. */
export function newOpId(prefix) {
  const r = (globalThis.crypto?.randomUUID?.() ?? `${Date.now()}-${Math.random().toString(36).slice(2)}`);
  return `${prefix}:${r}`;
}

/**
 * Runs one operation until it is settled.
 * - call(args) does the RPC hobbies_write and returns its JSON answer.
 * - current: { data, rev } of the title as last read.
 * - plan(item) returns { writes } (the title write needs no base_rev: it is added here) or { refused }.
 * Returns { status: 'applied' | 'duplicate' | 'refused' | 'deleted' | 'mismatch' | 'epoch' | 'failed', ... }.
 */
export async function runOperation({ call, opId, intent, current, plan, epoch = null, source, maxTries = 5 }) {
  let cur = current;
  const hash = opHash(intent);
  for (let attempt = 0; attempt < maxTries; attempt++) {
    if (!cur || cur.deleted) return { status: "deleted" };
    const p = plan(cur.data);
    if (p.refused) return { status: "refused", reason: p.refused, item: cur.data };
    const writes = p.writes.map((w) => (w.kind === "item" && String(w.id) === String(cur.data.id) && !w.mode ? { ...w, mode: "replace", base_rev: cur.rev } : w));
    const res = await call({ p_writes: writes, p_atomic: true, p_op_id: opId, p_op_hash: hash, p_epoch: epoch, p_source: source });
    if (res.status === "applied") return { status: "applied", results: res.results, plan: p };
    if (res.status === "duplicate") return { status: "duplicate", results: res.result?.results ?? [] };
    if (res.status === "conflict") {
      const mine = (res.results ?? []).find((r) => r.kind === "item" && String(r.id) === String(cur.data.id));
      if (!mine || !mine.data) return { status: "failed", why: "conflict without the newer title" };
      cur = { data: mine.data, rev: mine.rev, deleted: mine.deleted };
      continue;
    }
    if (res.status === "deleted") return { status: "deleted" };
    return { status: res.status, message: res.message };
  }
  return { status: "failed", why: "too many changes at the same time; try again" };
}

/** A plain edit of some fields: only what changed compared with [base] is sent; newer changes to other fields stay. */
export function mergeWrite(kind, base, data) {
  return { kind, id: String(data.id ?? base?.id ?? "main"), mode: "merge", base: base ?? null, data };
}
