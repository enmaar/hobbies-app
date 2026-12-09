// The web version's link to the online profile: reading rows, remembering what was read (the base for safe writes) and
// writing through hobbies_write. Moved out of app.js unchanged (P4-06 closeout) so CI can run the real code paths
// (createTitle, save, loadAll) against a real database: app.js passes the Supabase client in, tests pass their own.
import { mergeWrite, createClash, withFreshIds } from "./syncwrite.js";
import { wireRefusal, rowNumber } from "./ids.js";

/**
 * - rpc(name, args) -> Promise<{ data, error }>: a database function (hobbies_head, hobbies_write).
 * - page(since) -> Promise<{ data, error }>: up to 1000 rows with a change number above `since`, in order.
 * - state: { items: Map, logs: Map, prefs, status, zones } shown by the page (filled here).
 * - toast(text), render(): the page's message line and redraw.
 */
export function makeProfile({ rpc, page, state, toast = () => {}, render = () => {}, source = "web" }) {
  // B04b: each row as last read from the online profile ({ data, rev }): the base for safe writes. And the profile's save history.
  const seen = new Map();
  const p = { seen, epoch: null, wireBlock: null, saveClash: false };

  // B04b: every write goes through the database function hobbies_write: edits send only the fields that changed (newer
  // changes to other fields stay), progress is an operation with an id (applied once, re-planned on the newest title if
  // someone else changed it), deleted titles stay deleted, and nothing is written into a profile that was replaced
  // meanwhile (save history "epoch").
  async function write(writes, { atomic = false, opId = null, opHash = null } = {}) {
    // P4-06 (D129): a profile that needs a newer contract version gets nothing from this page (reads keep working).
    if (p.wireBlock) { toast(p.wireBlock); throw new Error("wire"); }
    const { data, error } = await rpc("hobbies_write", { p_writes: writes, p_atomic: atomic, p_op_id: opId, p_op_hash: opHash, p_epoch: p.epoch, p_device: source, p_source: source });
    if (error) { toast("Couldn't save: " + error.message); throw error; }
    if (data.status === "epoch") { toast("Your online profile was replaced from your phone. Showing it now."); await loadAll(); throw new Error("epoch"); }
    remember(data.results ?? data.result?.results ?? []);
    return data;
  }
  function remember(results) {
    for (const r of results) {
      if (!r || r.rev == null) continue;
      const key = `${r.kind}:${r.id}`;
      seen.set(key, { data: structuredClone(r.data), rev: r.rev, deleted: r.deleted });
      if (r.status === "applied" || r.status === "demoted" || r.status === "conflict" || r.status === "deleted") applyRow({ kind: r.kind, id: String(r.id), data: r.data, deleted: r.deleted });
    }
  }
  // Returns true only when every change was saved (B17 closeout F04: a finish never follows a failed edit).
  async function save(kind, list, { atomic = false, clashRetry = false } = {}) {
    p.saveClash = false;
    if (!list.length) return true;
    let ok = true;
    const writes = list.map((x) => {
      const id = String(x.id); const prev = seen.get(`${kind}:${id}`);
      if (x.deleted) return { kind, id, mode: "delete" };
      if (!prev) return { kind, id, mode: "create", data: x.data ?? x };
      return { ...mergeWrite(kind, prev.data, x.data ?? x), id };
    });
    for (let n = 0; n < writes.length; n += 200) {
      let res;
      const chunk = writes.slice(n, n + 200);
      try { res = await write(chunk, { atomic }); } catch (e) { toast(p.wireBlock ?? "Couldn't save; check your connection."); render(); return false; }
      // P4-06 (D127): a new number that is taken online: the caller tries again with a fresh one (nothing overwritten).
      if (createClash(res, chunk)) {
        p.saveClash = true;
        // Only createTitle tries again with fresh numbers; anywhere else the change is honestly reported as not saved.
        if (!clashRetry) { toast("Couldn't save; nothing was changed. Showing what's online."); await loadAll().catch(() => {}); }
        render(); return false;
      }
      const refused = (res.results ?? []).filter((r) => r.status !== "applied" && r.status !== "demoted");
      if (refused.some((r) => r.status === "deleted")) toast("That title was deleted on another device.");
      else if (refused.length) toast("Some changes couldn't be saved; showing what's online.");
      if (refused.length || (res.status && !["applied", "partial"].includes(res.status))) ok = false;
    }
    render();
    return ok;
  }
  async function saveItems(list, opts) {
    list.forEach((i) => state.items.set(String(i.id), i));
    render();
    return save("item", list.map((i) => ({ id: i.id, data: i })), opts);
  }

  // P4-06 (D127): saves a new title (with the changes it brings) in one step; if its number is taken online, nothing is
  // written and it is made again with a fresh number (at most 3 tries). make() builds the list, the new title first.
  async function createTitle(make) {
    const res = await withFreshIds(async () => {
      const list = make();
      const ok = await saveItems(list, { atomic: true, clashRetry: true });
      return p.saveClash ? { status: "clash" } : { status: ok ? "applied" : "failed", item: list[0] };
    });
    // Not saved (a clash three times, or any other refusal): the page shows only what is online again, so no unsaved new
    // title stays on screen (review round 1).
    if (res.status !== "applied") { if (res.why) toast("Couldn't save; nothing was changed."); await loadAll().catch(() => {}); render(); return null; }
    return res.item;
  }

  function applyRow(r) {
    // P4-06 (D126): a title or session row whose number isn't a safe plain number (an old "007", or one too big for this
    // page to hold exactly) is left aside: never shown, edited or confused with another title.
    // Also a live row whose own `id` field names another number, or a session pointing at an unsafe title (rowNumber).
    if ((r.kind === "item" || r.kind === "log") && rowNumber(r.kind, r.id, r.data, r.deleted) == null) {
      (r.kind === "item" ? state.items : state.logs).delete(r.id); return;
    }
    const map = r.kind === "item" ? state.items : r.kind === "log" ? state.logs : null;
    if (map) { if (r.deleted) map.delete(r.id); else map.set(r.id, r.data); }
    else if (r.kind === "prefs" && r.id === "main") state.prefs = r.deleted ? null : r.data;
    else if (r.kind === "status" && r.id === "phone") state.status = r.deleted ? null : { ...r.data, reportedAt: r.updated_at };
    else if (r.kind === "rpg" && r.id === "hero") state.zones = r.deleted ? null : (r.data?.stable?.zones ?? null); // read only
  }

  async function loadAll() {
    state.items.clear(); state.logs.clear(); seen.clear();
    const head = await rpc("hobbies_head", {});
    if (!head.error) { p.epoch = head.data?.epoch ?? null; p.wireBlock = wireRefusal(head.data); }
    let since = 0;
    while (true) {
      const { data, error } = await page(since);
      if (error) { toast(error.message); break; }
      data.forEach((r) => { seen.set(`${r.kind}:${r.id}`, { data: structuredClone(r.data), rev: r.rev, deleted: r.deleted }); if (!r.deleted) applyRow(r); });
      if (data.length < 1000) break;
      since = data[data.length - 1].rev;
    }
    render();
  }

  /** A row from the live channel (postgres_changes). */
  async function live(row) {
    if (!row || !row.kind) return;
    const prev = seen.get(`${row.kind}:${row.id}`);
    if (!prev || row.rev == null || row.rev > prev.rev) { seen.set(`${row.kind}:${row.id}`, { data: structuredClone(row.data), rev: row.rev, deleted: row.deleted }); applyRow(row); render(); }
  }

  return Object.assign(p, { write, remember, save, saveItems, createTitle, applyRow, loadAll, live });
}
