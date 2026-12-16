// The web version's link to the online profile: reading rows, remembering what was read (the base for safe writes) and
// writing through hobbies_write. Moved out of app.js unchanged (P4-06 closeout) so CI can run the real code paths
// (createTitle, save, loadAll) against a real database: app.js passes the Supabase client in, tests pass their own.
import { mergeWrite, createClash, withFreshIds } from "./syncwrite.js";
import { wireRefusal, rowNumber } from "./ids.js";
import { withRowId } from "./rowid.js";

/**
 * P4-06 closeout (correction 4): the columns read with every row. `id_text` and `item_text` are the exact texts of the
 * row's own `id` field and a session's `itemId` (PostgREST `data->>id`): JavaScript may round the numbers in `data`
 * while reading JSON, so rows are judged by these texts (ids.js rowNumber), like the phone and the server do.
 */
export const PAGE_SELECT = "kind,id,data,deleted,rev,updated_at,id_text:data->>id,item_text:data->>itemId";

/** The exact id texts read with a row, or undefined for a row without them. */
const textsOf = (r) => (r && "id_text" in r ? { id: r.id_text ?? null, itemId: r.item_text ?? null } : undefined);

/**
 * - rpc(name, args) -> Promise<{ data, error }>: a database function (hobbies_head, hobbies_write).
 * - page(since) -> Promise<{ data, error }>: up to 1000 rows ([PAGE_SELECT]) with a change number above `since`, in order.
 * - one(kind, id) -> Promise<{ data, error }>: that row ([PAGE_SELECT]), as a list of 0 or 1.
 * - state: { items: Map, logs: Map, prefs, status, zones } shown by the page (filled here).
 * - toast(text), render(): the page's message line and redraw.
 */
const NOT_CHECKED = "Couldn't check your online profile just now, so nothing was saved. Check your connection and try again.";

export function makeProfile({ rpc, page, one, state, toast = () => {}, render = () => {}, source = "web" }) {
  // B04b: each row as last read from the online profile ({ data, rev }): the base for safe writes. And the profile's save history.
  const seen = new Map();
  // P4-06 closeout (correction 5): wireBlock starts closed. Nothing is written until the head answered and this
  // version may write; every write asks again first (so a minimum that rises while the page is open is seen).
  const p = { seen, epoch: null, wireBlock: NOT_CHECKED, saveClash: false, loading: false };

  /** D129: true when the profile's head answers now and allows this version to write; otherwise p.wireBlock says why. */
  async function wireOk() {
    const head = await rpc("hobbies_head", {}).catch((e) => ({ error: e }));
    p.wireBlock = head.error || !head.data ? NOT_CHECKED : wireRefusal(head.data);
    return p.wireBlock == null;
  }

  // B04b: every write goes through the database function hobbies_write: edits send only the fields that changed (newer
  // changes to other fields stay), progress is an operation with an id (applied once, re-planned on the newest title if
  // someone else changed it), deleted titles stay deleted, and nothing is written into a profile that was replaced
  // meanwhile (save history "epoch").
  // P7-05a3/c closeout (F04): `epoch` is the save history the change was PLANNED on (a dialog's at opening, a +1's at the
  // tap; by default the one held when write is called). It is sent as is, so the database refuses it after a replacement,
  // and if the page itself took a newer history over meanwhile (a reconnect reload), nothing is even sent.
  async function write(writes, { atomic = false, opId = null, opHash = null, epoch = p.epoch } = {}) {
    // P4-06 (D129): a profile that needs a newer contract version gets nothing from this page (reads keep working).
    // Closeout (correction 5): asked right before every write; no answer = nothing is written.
    if (!(await wireOk())) { toast(p.wireBlock); throw new Error("wire"); }
    if (epoch !== p.epoch) { toast("Your online profile was replaced from your phone, so this wasn't saved. Showing it now."); throw new Error("epoch"); }
    const { data, error } = await rpc("hobbies_write", { p_writes: writes, p_atomic: atomic, p_op_id: opId, p_op_hash: opHash, p_epoch: epoch, p_device: source, p_source: source });
    if (error) { toast("Couldn't save: " + error.message); throw error; }
    if (data.status === "epoch") { toast("Your online profile was replaced from your phone. Showing it now."); await loadAll(); throw new Error("epoch"); }
    await remember(data.results ?? data.result?.results ?? []);
    return data;
  }
  // P7-05a3 (T23): what this page last read of a row, with a title's or session's `id` taken from its row number (so an
  // edit of an old row without `id` is planned and compared on that number; a merge then has no `id` change to send).
  // P7-05b (review L1/L2): `exact` = the row needed no id fix-up here, so its copy can be written back as it is stored (a witness).
  const seenOf = (r) => { const d = withRowId(r.kind, String(r.id), r.data, r.deleted, textsOf(r)); return { data: structuredClone(d), rev: r.rev, deleted: r.deleted, exact: d === r.data }; };
  async function remember(results) {
    for (const r of results) {
      if (!r || r.rev == null) continue;
      // Closeout (correction 4): a title or session the server answered with but this page didn't write as it is (a
      // conflict or a deletion: someone else's row, maybe set aside) is read again with its exact id texts.
      if ((r.kind === "item" || r.kind === "log") && (r.status === "conflict" || r.status === "deleted" || r.status === "aside")) { await reread(r.kind, String(r.id)); continue; }
      const key = `${r.kind}:${r.id}`;
      seen.set(key, seenOf(r));
      if (r.status === "applied" || r.status === "demoted" || r.status === "conflict" || r.status === "deleted") applyRow({ kind: r.kind, id: String(r.id), data: r.data, deleted: r.deleted });
    }
  }
  /** Reads one row again (with its exact id texts) and takes it over. */
  async function reread(kind, id) {
    const { data, error } = one ? await one(kind, id) : { data: null, error: { message: "no reader" } };
    if (error || !data) return;
    if (!data.length) { seen.delete(`${kind}:${id}`); applyRow({ kind, id, data: null, deleted: true }); return; }
    const r = data[0];
    seen.set(`${r.kind}:${r.id}`, seenOf(r));
    applyRow(r);
  }
  // Returns true only when every change was saved (B17 closeout F04: a finish never follows a failed edit).
  // creates: ids that are NEW records made here (P4-06 closeout, correction 1): always sent as a create, even when a row
  // with that number was read before (a live title or a tombstone), so a fresh number that happens to be taken is a clash
  // (nothing written) and never an edit of that other row.
  async function save(kind, list, { atomic = false, clashRetry = false, creates = null, epoch = p.epoch } = {}) {
    p.saveClash = false;
    if (!list.length) return true;
    let ok = true;
    // P7-05b (T12): a witness is a title written back exactly as last read, with its change number (compare-and-set):
    // if anyone changed it meanwhile, the whole atomic request writes nothing (web/opsb.js planTop).
    const witnesses = new Set();
    const writes = list.map((x) => {
      const id = String(x.id); const prev = seen.get(`${kind}:${id}`);
      // An old row the page had to fix up (no or another `id` field) is never a witness: it would not go back unchanged.
      if (x.witness) { if (!prev || prev.deleted || !prev.exact) return null; witnesses.add(id); return { kind, id, mode: "replace", base_rev: prev.rev, data: prev.data }; }
      if (x.deleted) return { kind, id, mode: "delete" };
      if (!prev || creates?.has(id)) return { kind, id, mode: "create", data: x.data ?? x };
      return { ...mergeWrite(kind, prev.data, x.data ?? x), id };
    }).filter(Boolean);
    for (let n = 0; n < writes.length; n += 200) {
      let res;
      const chunk = writes.slice(n, n + 200);
      try { res = await write(chunk, { atomic, epoch }); } catch (e) { toast(p.wireBlock ?? "Couldn't save; check your connection."); render(); return false; }
      // P4-06 (D127): a new number that is taken online: the caller tries again with a fresh one (nothing overwritten).
      if (createClash(res, chunk)) {
        p.saveClash = true;
        // Only createTitle tries again with fresh numbers; anywhere else the change is honestly reported as not saved.
        if (!clashRetry) { toast("Couldn't save; nothing was changed. Showing what's online."); await loadAll().catch(() => {}); }
        render(); return false;
      }
      // P7-05b (T12): the witness changed meanwhile: nothing was written; the caller reads the profile again and plans anew.
      if (witnesses.size && (res.results ?? []).some((r) => r.kind === kind && witnesses.has(String(r.id)) && ["conflict", "deleted", "aside"].includes(r.status))) {
        p.saveClash = "witness"; render(); return false;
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
    let reread = false;
    const res = await withFreshIds(async () => {
      // P7-05b (T12): after a witness clash the queue is read again first, so the new front is planned on what is online.
      if (reread) { await loadAll(); reread = false; }
      const list = make();
      // Closeout (correction 1): the new title is a create whatever was read before, and it is shown only once saved
      // (the page never puts it over a title it read with the same number). The other titles are edits as usual.
      const fresh = String(list[0].id);
      list.slice(1).forEach((i) => { if (!i.witness) state.items.set(String(i.id), i); });
      // P7-05b (T12): a witness ({ id, witness: true }) is passed on as one, never as a title's data.
      const ok = await save("item", list.map((i) => (i.witness ? { id: i.id, witness: true } : { id: i.id, data: i })), { atomic: true, clashRetry: true, creates: new Set([fresh]) });
      if (p.saveClash === "witness") reread = true;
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
    if ((r.kind === "item" || r.kind === "log") && rowNumber(r.kind, r.id, r.data, r.deleted, textsOf(r)) == null) {
      (r.kind === "item" ? state.items : state.logs).delete(r.id); return;
    }
    const map = r.kind === "item" ? state.items : r.kind === "log" ? state.logs : null;
    // P7-05a3 (T23): a row without its own `id` is shown and changed by its row number, never by data.id.
    if (map) { if (r.deleted) map.delete(r.id); else map.set(r.id, withRowId(r.kind, r.id, r.data, r.deleted, textsOf(r))); }
    else if (r.kind === "prefs" && r.id === "main") state.prefs = r.deleted ? null : r.data;
    else if (r.kind === "status" && r.id === "phone") state.status = r.deleted ? null : { ...r.data, reportedAt: r.updated_at };
    else if (r.kind === "rpg" && r.id === "hero") {
      state.zones = r.deleted ? null : (r.data?.stable?.zones ?? null); // read only
      // P5-04a (D194): the hero's own words, read only (plain strings from the phone's summary; never written back).
      const s = r.deleted ? null : r.data?.summary;
      state.heroText = s && typeof s.heroDescription === "string" && s.heroDescription
        ? { name: typeof r.data?.name === "string" ? r.data.name : "", description: s.heroDescription,
            personality: typeof s.heroPersonality === "string" ? s.heroPersonality : "",
            relationship: typeof s.heroRelationship === "string" ? s.heroRelationship : "" }
        : null;
    }
  }

  async function loadAll() {
    p.loading = true; // closeout review: while reading again, the confirmed copies are incomplete (the editor waits)
    try { await readAll(); } finally { p.loading = false; }
  }
  async function readAll() {
    state.items.clear(); state.logs.clear(); seen.clear();
    const head = await rpc("hobbies_head", {}).catch((e) => ({ error: e }));
    // Closeout (correction 5): no answer = no writes (until a later head answers); the rows are still read.
    if (!head.error && head.data) { p.epoch = head.data.epoch ?? null; p.wireBlock = wireRefusal(head.data); } else p.wireBlock = NOT_CHECKED;
    let since = 0;
    while (true) {
      const { data, error } = await page(since);
      if (error) { toast(error.message); break; }
      data.forEach((r) => { seen.set(`${r.kind}:${r.id}`, seenOf(r)); if (!r.deleted) applyRow(r); });
      if (data.length < 1000) break;
      since = data[data.length - 1].rev;
    }
    render();
  }

  /** A row from the live channel (postgres_changes). */
  async function live(row) {
    if (!row || !row.kind) return;
    // Closeout (correction 4): the live channel's JSON was read by JavaScript (numbers maybe rounded): a title or
    // session is read again with its exact id texts before it is shown.
    if ((row.kind === "item" || row.kind === "log") && !textsOf(row)) {
      const prev = seen.get(`${row.kind}:${row.id}`);
      if (!prev || row.rev == null || row.rev > prev.rev) { await reread(row.kind, String(row.id)); render(); }
      return;
    }
    const prev = seen.get(`${row.kind}:${row.id}`);
    if (!prev || row.rev == null || row.rev > prev.rev) { seen.set(`${row.kind}:${row.id}`, seenOf(row)); applyRow(row); render(); }
  }

  return Object.assign(p, { write, remember, save, saveItems, createTitle, applyRow, loadAll, live, wireOk, reread });
}
