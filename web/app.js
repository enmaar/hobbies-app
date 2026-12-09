// Hobbies web version: the same online profile as the phone, updated live both ways.
import { createClient } from "https://cdn.jsdelivr.net/npm/@supabase/supabase-js@2.45.4/+esm";
import { gameDay, zoneAt } from "./dayrules.js";
// B04a: the same progression rules as the phone and Claude (checked against shared cases in CI).
import { plus as planPlus, finish as planFinish, nextAfterFinish, promotesOnFinish, momentsToday, isDoubleTap } from "./progress.js";
import { runOperation, newOpId, mergeWrite, createClash, withFreshIds } from "./syncwrite.js";
// P4-06 (D126, D127, D129): safe numbers, fresh numbers on a clash, and the wire version (checked in CI against shared cases).
import { newWebId, wireRefusal, idNumber, rowNumber } from "./ids.js";
import { PLACE_LABEL, placeOf, withPlace, setAside, momentOff, refusesPlace, offText } from "./places.js";

const cfg = window.HOBBIES_CONFIG || {};
const $app = document.getElementById("app");

if (!cfg.supabaseUrl || !cfg.supabaseKey) {
  $app.innerHTML = `<div class="center"><div><h2>Almost ready</h2><p class="muted">The online profile isn't filled in yet (web/config.js).</p></div></div>`;
  throw new Error("Missing config");
}

const sb = createClient(cfg.supabaseUrl, cfg.supabaseKey, { auth: { persistSession: true, detectSessionInUrl: true, flowType: "implicit" } });
const SOURCE = "web";

// ------------------------------------------------------------------ app model (same as the phone)

const MOMENTS = {
  CAR: { label: "In the car", tag: "Audiobook on the road", emoji: "🚗", color: "#FFB454", types: ["AUDIOBOOK"] },
  QUICK: { label: "Quick moments", tag: "Manga in short bursts", emoji: "📖", color: "#FF7AB6", types: ["MANGA"] },
  KOBO: { label: "Kobo reading", tag: "A good book on your Kobo", emoji: "📚", color: "#9BE38B", types: ["EBOOK"] },
  DECK: { label: "Steam Deck", tag: "An RPG at home", emoji: "🎮", color: "#A78BFA", types: ["GAME"] },
  BIG_SCREEN: { label: "Big screen", tag: "From your shelf of unplayed games", emoji: "📺", color: "#5EEAD4", types: ["GAME"] },
  BEDTIME: { label: "Bedtime", tag: "1–2 episodes before sleep", emoji: "🌙", color: "#8EA2FF", types: ["ANIME", "SERIES"] },
};
const TYPE_LABEL = { AUDIOBOOK: "Audiobook", MANGA: "Manga", EBOOK: "E-book", GAME: "Game", ANIME: "Anime", SERIES: "Series" };
const PLUS_LABEL = { AUDIOBOOK: "+1 chapter", MANGA: "+1 chapter", EBOOK: "+5%", GAME: "+1 hour", ANIME: "+1 episode", SERIES: "+1 episode" };
const STATUS_LABEL = { ACTIVE: "Current pick", UP_NEXT: "Up next", ON_HOLD: "On hold", FINISHED: "Finished" };

const state = { session: null, items: new Map(), logs: new Map(), prefs: null, status: null, keys: [], tab: "now", live: false, filter: "" };
// B04b: each row as last read from the online profile ({ data, rev }): the base for safe writes. And the profile's save history.
const seen = new Map();
let epoch = null;
let wireBlock = null; // P4-06 (D129): why this page may not write (a newer wire version), or null
let saveClash = false; // P4-06 (D127): the last save() met a number that is already taken online

// P4-06 (D126): new titles and sessions get random numbers from 2^52 up (never the same as any number made before).
function newId() { return newWebId(); }
function blankItem(p) {
  return {
    id: newId(), title: "", type: "GAME", moment: "DECK", status: "UP_NEXT", queueOrder: 0,
    coverUrl: null, bannerUrl: null, description: null, creator: null, year: null, source: null, externalId: null,
    chapter: 0, totalChapters: null, minutesLeft: null, totalMinutes: null, hoursPlayed: 0, percent: 0,
    season: 1, episode: 0, seasonEpisodes: null, episodeMinutes: null,
    addedAt: Date.now(), startedAt: null, finishedAt: null, lastActivityAt: null,
    rating: null, note: null, linkSource: null, linkId: null, achievementPct: null, ...p,
  };
}
const seasonCounts = (i) => (i.seasonEpisodes || "").split(",").map((s) => parseInt(s)).filter((n) => n > 0);
const byQueue = (a, b) => a.queueOrder - b.queueOrder || a.addedAt - b.addedAt;
const items = () => [...state.items.values()];
const inMoment = (m, s) => items().filter((i) => i.moment === m && i.status === s).sort(byQueue);

function progressText(i) {
  const h = (m) => `${Math.round(m / 6) / 10} h left`;
  switch (i.type) {
    case "AUDIOBOOK": return `Chapter ${i.chapter}${i.totalChapters ? ` of ${i.totalChapters}` : ""}${i.minutesLeft != null ? ` · ${h(i.minutesLeft)}` : ""}`;
    case "MANGA": return `Chapter ${i.chapter}${i.totalChapters ? ` of ${i.totalChapters}` : ""}`;
    case "EBOOK": return `${i.percent}% read${i.minutesLeft != null ? ` · ${h(i.minutesLeft)}` : ""}`;
    case "GAME": return `${Math.round(i.hoursPlayed * 10) / 10} h played${i.percent ? ` · ${i.percent}%` : ""}`;
    default: { const c = seasonCounts(i)[i.season - 1]; return `Season ${i.season} · Episode ${i.episode}${c ? ` of ${c}` : ""}`; }
  }
}
function progressFraction(i) {
  switch (i.type) {
    case "AUDIOBOOK": case "MANGA":
      if (i.totalMinutes && i.minutesLeft != null) return 1 - i.minutesLeft / i.totalMinutes;
      return i.totalChapters ? i.chapter / i.totalChapters : null;
    case "EBOOK": return i.percent / 100;
    case "GAME": return i.percent ? i.percent / 100 : null;
    default: { const c = seasonCounts(i); if (!c.length) return null; const total = c.reduce((a, b) => a + b, 0); const done = c.slice(0, i.season - 1).reduce((a, b) => a + b, 0) + i.episode; return done / total; }
  }
}

// ------------------------------------------------------------------ data

// B04b: every write goes through the database function hobbies_write: edits send only the fields that changed (newer
// changes to other fields stay), progress is an operation with an id (applied once, re-planned on the newest title if
// someone else changed it), deleted titles stay deleted, and nothing is written into a profile that was replaced
// meanwhile (save history "epoch").
async function write(writes, { atomic = false, opId = null, opHash = null } = {}) {
  // P4-06 (D129): a profile that needs a newer contract version gets nothing from this page (reads keep working).
  if (wireBlock) { toast(wireBlock); throw new Error("wire"); }
  const { data, error } = await sb.rpc("hobbies_write", { p_writes: writes, p_atomic: atomic, p_op_id: opId, p_op_hash: opHash, p_epoch: epoch, p_device: SOURCE, p_source: SOURCE });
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
  saveClash = false;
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
    try { res = await write(chunk, { atomic }); } catch (e) { toast(wireBlock ?? "Couldn't save; check your connection."); render(); return false; }
    // P4-06 (D127): a new number that is taken online: the caller tries again with a fresh one (nothing overwritten).
    if (createClash(res, chunk)) {
      saveClash = true;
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
    return saveClash ? { status: "clash" } : { status: ok ? "applied" : "failed", item: list[0] };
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
  const head = await sb.rpc("hobbies_head");
  if (!head.error) { epoch = head.data?.epoch ?? null; wireBlock = wireRefusal(head.data); }
  let since = 0;
  while (true) {
    const { data, error } = await sb.from("records").select("kind,id,data,deleted,rev,updated_at").gt("rev", since).order("rev").limit(1000);
    if (error) { toast(error.message); break; }
    data.forEach((r) => { seen.set(`${r.kind}:${r.id}`, { data: structuredClone(r.data), rev: r.rev, deleted: r.deleted }); if (!r.deleted) applyRow(r); });
    if (data.length < 1000) break;
    since = data[data.length - 1].rev;
  }
  render();
}

let channel = null;
function goLive() {
  if (channel) sb.removeChannel(channel);
  channel = sb.channel("hobbies-web")
    .on("postgres_changes", { event: "*", schema: "public", table: "records", filter: `user_id=eq.${state.session.user.id}` }, (p) => {
      if (p.new && p.new.kind) {
        const prev = seen.get(`${p.new.kind}:${p.new.id}`);
        if (!prev || p.new.rev == null || p.new.rev > prev.rev) { seen.set(`${p.new.kind}:${p.new.id}`, { data: structuredClone(p.new.data), rev: p.new.rev, deleted: p.new.deleted }); applyRow(p.new); render(); }
      }
    })
    .subscribe((status) => {
      const was = state.live;
      state.live = status === "SUBSCRIBED";
      if (state.live && !was) loadAll(); // catch up on anything missed while offline
      renderHeader();
    });
}

// ------------------------------------------------------------------ actions (same rules as the phone)

function demoteOthers(keep) {
  const front = Math.min(0, ...inMoment(keep.moment, "UP_NEXT").map((x) => x.queueOrder)) - 1;
  return items().filter((x) => x.moment === keep.moment && x.status === "ACTIVE" && x.id !== keep.id).map((x) => ({ ...x, status: "UP_NEXT", queueOrder: front }));
}

// B04a: a second +1 on the same title within 600 ms is a double tap, and a +1 still being saved blocks another one.
// The log gets its id before it is sent, so a retried request writes the same row again instead of a new one.
const plusBusy = new Set();
const lastPlusAt = new Map();
async function plusOne(id) {
  const key = String(id);
  const i = state.items.get(key); if (!i || setAside(i)) return; // B18 closeout F04: Someday/Abandoned are set aside
  const now = Date.now();
  if (plusBusy.has(key) || isDoubleTap(lastPlusAt.get(key), now)) return;
  const plan = planPlus(i, null, now);
  if (plan.refused === "AT_END") { toast(`${MOMENTS[i.moment].emoji} ${i.title} is already at the end. Mark it finished?`); return; }
  if (plan.refused) return;
  plusBusy.add(key); lastPlusAt.set(key, now);
  let res;
  try {
    state.items.set(key, plan.after); render();
    // One operation: planned again on the newest title if the phone or Claude changed it meanwhile (both +1s count).
    // P4-06 (D127): if its new session number is taken online nothing was applied; a fresh number and id are tried.
    res = await withFreshIds(() => {
      const logId = newId();
      const opId = newOpId("web:plus");
      return runOperation({
        call: (args) => write(args.p_writes, { atomic: true, opId: args.p_op_id, opHash: args.p_op_hash }).catch((e) => ({ status: "failed", message: e.message })),
        opId, intent: { kind: "PLUS", itemId: i.id, logId }, current: seen.get(`item:${key}`) ?? { data: i, rev: null },
        plan: (cur) => { const p = planPlus(cur, null, now); return p.refused ? { refused: p.refused } : { writes: [{ kind: "item", id: key, data: p.after }, { kind: "log", id: String(logId), mode: "create", data: { id: logId, ...p.log, opId } }], after: p.after }; },
        source: SOURCE,
      });
    });
  } finally { plusBusy.delete(key); }
  if (res.status !== "applied" && res.status !== "duplicate") {
    state.items.set(key, seen.get(`item:${key}`)?.data ?? i); render();
    toast(res.status === "deleted" ? `${i.title} was deleted on another device.` : res.status === "refused" ? `${i.title} is already at the end.` : (wireBlock ?? "Couldn't save; nothing was changed."));
    return;
  }
  render();
  toast(`${MOMENTS[i.moment].emoji} ${i.title}: ${progressText(state.items.get(key) ?? plan.after)}`);
}

async function makeActive(id) {
  const i = state.items.get(String(id));
  // P4-03 (D104): no current pick in a switched-off moment.
  if (refusesPlace(state.prefs, i.moment, "ACTIVE")) { toast(offText(MOMENTS[i.moment].label)); return; }
  // B18 closeout F03: leaving Someday, Paused or Abandoned clears the shelf ("" so it syncs).
  const u = withPlace({ ...i, startedAt: i.startedAt ?? Date.now(), finishedAt: null }, i, "ACTIVE");
  await saveItems([u, ...demoteOthers(u)]);
  toast(`${MOMENTS[i.moment].emoji} Now: ${i.title}`);
}

// B04a: finishing twice does nothing the second time; title, next pick and FINISH log are saved in one request.
// At Bedtime the next show is not started: it waits first in Up next (as on the phone, nothing starts by itself at night).
// B17: the same rule on the phone now (D34 revised): the first Up next title becomes the current pick, nothing is opened.
// Optional rating, note and favourite quote (B17) are saved with it and can be changed later in the title's editor.
async function finish(id, rating, note, quote) {
  const i = state.items.get(String(id)); if (!i) return;
  const now = Date.now();
  const plan = planFinish(i, now);
  if (plan.refused) { toast(`${i.title} is already finished`); return; }
  const done = { ...plan.after, rating: rating ?? i.rating, note: note ?? i.note, ...memQuote(quote, i) };
  const promote = promotesOnFinish(i.moment);
  // P4-03 closeout F06: a switched-off moment gets no new current pick (nor an Up next suggestion) when a title finishes.
  const next = momentOff(state.prefs, i.moment) ? null : nextAfterFinish(i, items(), promote, now);
  // One operation (finished title, next pick, FINISH log); finishing what is already finished online does nothing.
  // P4-06 (D127): a FINISH log number taken online applies nothing; a fresh number and id are tried.
  const res = await withFreshIds(() => {
    const logId = newId();
    const opId = newOpId("web:finish");
    return runOperation({
      call: (args) => write(args.p_writes, { atomic: true, opId: args.p_op_id, opHash: args.p_op_hash }).catch((e) => ({ status: "failed", message: e.message })),
      opId, intent: { kind: "FINISH", itemId: i.id }, current: seen.get(`item:${i.id}`) ?? { data: i, rev: null },
      plan: (cur) => {
        const p = planFinish(cur, now); if (p.refused) return { refused: p.refused };
        const nx = next && promote ? seen.get(`item:${next.id}`) : null;
        return { writes: [
          { kind: "item", id: String(i.id), data: { ...p.after, rating: rating ?? cur.rating, note: note ?? cur.note, ...memQuote(quote, cur) } },
          ...(nx ? [mergeWrite("item", nx.data, next)] : []),
          { kind: "log", id: String(logId), mode: "create", data: { id: logId, ...p.log, opId } },
        ] };
      },
      source: SOURCE,
    });
  });
  if (res.status === "refused") { toast(`${i.title} is already finished`); return; }
  if (res.status !== "applied" && res.status !== "duplicate") { toast(res.status === "deleted" ? `${i.title} was deleted on another device.` : (wireBlock ?? "Couldn't save; nothing was changed.")); return; }
  render();
  toast(next && promote ? `🎉 Finished ${i.title}. Up now: ${next.title}` : next ? `🎉 Finished ${i.title}. Up next: ${next.title}, start it when you're ready.` : `🎉 Finished ${i.title}`);
}

async function moveInQueue(id, dir) {
  const i = state.items.get(String(id));
  const q = inMoment(i.moment, "UP_NEXT");
  const idx = q.findIndex((x) => x.id === i.id);
  const to = dir === "top" ? 0 : idx + dir;
  if (to < 0 || to >= q.length || to === idx) return;
  q.splice(to, 0, q.splice(idx, 1)[0]);
  await saveItems(q.map((x, n) => ({ ...x, queueOrder: n })).filter((x) => state.items.get(String(x.id)).queueOrder !== x.queueOrder));
}

async function addTitle(title, moment, type, where) {
  // P4-03 (D102): a title for a switched-off moment waits in Someday (never the current pick or Up next).
  if (momentOff(state.prefs, moment)) {
    const s = await createTitle(() => [blankItem({ title: title.trim(), moment, type, status: "ON_HOLD", shelf: "SOMEDAY", queueOrder: 0, startedAt: null })]);
    if (!s) return;
    toast(`Added ${s.title} to Someday: ${offText(MOMENTS[moment].label)}`);
    return;
  }
  const hasActive = inMoment(moment, "ACTIVE").length > 0;
  const q = inMoment(moment, "UP_NEXT").map((x) => x.queueOrder);
  const status = where === "now" || !hasActive ? "ACTIVE" : "UP_NEXT";
  const i = await createTitle(() => {
    const n = blankItem({ title: title.trim(), moment, type, status, queueOrder: where === "top" ? Math.min(0, ...q) - 1 : Math.max(0, ...q) + 1, startedAt: status === "ACTIVE" ? Date.now() : null });
    return [n, ...(status === "ACTIVE" ? demoteOthers(n) : [])];
  });
  if (!i) return;
  toast(`Added ${i.title}. Your phone will fill in the cover.`);
}

async function removeItem(id) {
  const i = state.items.get(String(id));
  const logs = [...state.logs.values()].filter((l) => l.itemId === i.id);
  state.items.delete(String(id)); logs.forEach((l) => state.logs.delete(String(l.id)));
  render();
  await save("item", [{ id: i.id, data: i, deleted: true }]); // its sessions are deleted with it, in the same step
  logs.forEach((l) => state.logs.delete(String(l.id)));
  toast(`Removed ${i.title}`);
}

// ------------------------------------------------------------------ rendering

const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
function toast(msg) { const t = document.getElementById("toast"); t.textContent = msg; t.classList.add("show"); clearTimeout(toast.t); toast.t = setTimeout(() => t.classList.remove("show"), 2800); }
const cover = (i, m) => i.coverUrl ? `<div class="cover" style="background-image:url('${esc(i.coverUrl)}')"></div>` : `<div class="cover">${m.emoji}</div>`;

function renderHeader() {
  const el = document.querySelector(".live");
  if (el) { el.classList.toggle("on", state.live); el.textContent = state.live ? "Live" : "Connecting…"; }
}

function render() {
  if (!state.session) return renderLogin();
  const tabs = [["now", "Now"], ["library", "Library"], ["settings", "Settings"]];
  $app.innerHTML = `
    <header>
      <h1>Hobbies</h1>
      <nav>${tabs.map(([k, l]) => `<button data-tab="${k}" class="${state.tab === k ? "on" : ""}">${l}</button>`).join("")}</nav>
      <div class="grow"></div>
      <span class="live"></span>
    </header>
    <main>${state.tab === "now" ? viewNow() : state.tab === "library" ? viewLibrary() : viewSettings()}</main>`;
  renderHeader();
}

function viewNow() {
  // B03b: "today" is the game day (04:00 to 04:00) in the phone's time zone, as on the phone.
  const tz = state.status?.timeZone || Intl.DateTimeFormat().resolvedOptions().timeZone;
  // B04a: the daily goal counts DIFFERENT moments (as the phone does), not the number of logs.
  // B04b: the same days as the phone: each session in the zone the phone was in then (hero zone history), else tz.
  const done = momentsToday([...state.logs.values()], (t) => zoneAt(state.zones, t, tz), Date.now());
  const goal = state.prefs?.dailyGoal ?? 2;
  const streak = state.status?.streak?.current;
  return `
    <p class="muted" style="margin-top:0">Today: ${done} of ${goal} moments${streak != null ? ` · 🔥 ${streak}-day streak` : ""}</p>
    <div class="grid">${Object.entries(MOMENTS).filter(([key]) => !momentOff(state.prefs, key)).map(([key, m]) => momentCard(key, m)).join("")}</div>`;
}

function momentCard(key, m) {
  const active = inMoment(key, "ACTIVE")[0];
  const queue = inMoment(key, "UP_NEXT");
  const f = active ? progressFraction(active) : null;
  return `<section class="card">
    <div class="glow" style="background:${m.color}"></div>
    <div class="moment-head"><h2>${m.emoji} ${m.label}</h2><span class="tag">${m.tag}</span><span style="flex:1"></span>
      <button class="icon" title="Add a title" data-add="${key}">＋</button></div>
    ${active ? `<div class="pick">${cover(active, m)}<div class="info">
        <div class="title" data-edit="${active.id}">${esc(active.title)}</div>
        <div class="muted small">${esc(active.creator ?? TYPE_LABEL[active.type])}</div>
        ${f != null ? `<div class="bar"><i style="width:${Math.round(Math.min(1, Math.max(0, f)) * 100)}%;background:${m.color}"></i></div>` : `<div style="height:10px"></div>`}
        <div class="small">${esc(progressText(active))}</div>
        <div class="row" style="margin-top:10px">
          <button class="btn primary small" data-plus="${active.id}">${PLUS_LABEL[active.type]}</button>
          <button class="btn small" data-edit="${active.id}">Edit</button>
          <button class="btn small" data-finish="${active.id}">Finished</button>
        </div></div></div>`
      : `<div class="empty">Nothing picked yet.${queue.length ? " Choose one from Up next." : ""}</div>`}
    ${queue.length ? `<div class="queue"><h3>Up next · ${queue.length}</h3>${queue.slice(0, 8).map((q, n) => `
      <div class="q"><span class="n">${n + 1}</span><span class="t" data-edit="${q.id}">${esc(q.title)}</span>
        <span class="acts">
          <button class="icon" title="Play this now" data-active="${q.id}">▶</button>
          <button class="icon" title="Move to top" data-top="${q.id}">⤒</button>
          <button class="icon" title="Up" data-up="${q.id}">↑</button>
          <button class="icon" title="Down" data-down="${q.id}">↓</button>
        </span></div>`).join("")}
      ${queue.length > 8 ? `<div class="small faint" style="padding:4px">+ ${queue.length - 8} more in Library</div>` : ""}</div>` : ""}
  </section>`;
}

function viewLibrary() {
  const f = state.filter.toLowerCase();
  const list = items().filter((i) => !f || [i.title, i.creator, i.year, i.note].some((x) => x && String(x).toLowerCase().includes(f)))
    .sort((a, b) => Object.keys(MOMENTS).indexOf(a.moment) - Object.keys(MOMENTS).indexOf(b.moment) || Object.keys(STATUS_LABEL).indexOf(a.status) - Object.keys(STATUS_LABEL).indexOf(b.status) || byQueue(a, b));
  return `<div class="card">
    <div class="row" style="margin-bottom:10px"><input type="text" id="filter" placeholder="Search ${list.length} titles…" value="${esc(state.filter)}" style="max-width:340px">
      <span style="flex:1"></span><button class="btn primary" data-add="DECK">Add a title</button></div>
    <div style="overflow-x:auto"><table>
      <tr><th>Title</th><th>Moment</th><th>Status</th><th>Progress</th><th></th></tr>
      ${list.map((i) => `<tr>
        <td>${i.favorite === true ? `<span title="Favourite" style="color:#ffb454">★</span> ` : ""}<span class="title" data-edit="${i.id}" style="cursor:pointer">${esc(i.title)}</span>${i.rating ? ` <span class="faint small">${"★".repeat(i.rating)}</span>` : ""}</td>
        <td class="small">${MOMENTS[i.moment].emoji} ${MOMENTS[i.moment].label}</td>
        <td><span class="pill">${PLACE_LABEL[placeOf(i)]}</span></td>
        <td class="small muted">${esc(progressText(i))}</td>
        <td><button class="btn small" data-edit="${i.id}">Edit</button></td></tr>`).join("")}
    </table></div></div>`;
}

const SETTINGS = [
  ["dailyGoal", "Daily goal (moments a day)", "number"],
  ["bedtimeEnabled", "Bedtime reminder", "bool"],
  ["bedtimeHour", "Bedtime hour (0-23)", "number"],
  ["bedtimeMinute", "Bedtime minute", "number"],
  ["bedtimeEpisodes", "Episodes per night", "number"],
  ["windDown", "Bedtime wind-down", "bool"],
  ["windDownDnd", "Do Not Disturb during wind-down", "bool"],
  ["streakFreeze", "Streak freeze (one missed day a week)", "bool"],
  ["autoOpenListen", "Open Listen when the car connects", "bool"],
  ["driveEndPrompt", "Ask after a drive", "bool"],
  ["listenSync", "Follow what Listen plays", "bool"],
  ["shortsBlock", "Block YouTube Shorts & Reddit videos", "bool"],
  ["anilistUser", "AniList user name", "text"],
  ["steamId", "Steam ID", "text"],
  ["listenPackage", "Listen app package", "text"],
  ["mihonPackage", "Mihon app package", "text"],
];

function viewSettings() {
  const p = state.prefs;
  const st = state.status;
  const yes = (b) => (b ? "✓ connected" : "not connected");
  return `<div class="grid">
    <section class="card"><h2>🤖 Connect Claude</h2>
      <p class="muted small">Gives Claude (for example in the Claude desktop app) its own link to your Hobbies, so you can ask it to check or change anything. Its changes show up here and on your phone right away.</p>
      <div id="claude-new"></div>
      <button class="btn primary" id="make-key">Make a Claude link</button>
      ${state.keys.length ? `<table style="margin-top:12px"><tr><th>Link</th><th>Made</th><th>Last used</th><th></th></tr>
        ${state.keys.map((k) => `<tr><td>${esc(k.label)}</td><td class="small">${new Date(k.created_at).toLocaleDateString()}</td>
        <td class="small">${k.last_used ? new Date(k.last_used).toLocaleString() : "never"}</td>
        <td><button class="btn small danger" data-revoke="${k.token_hash}">Turn off</button></td></tr>`).join("")}</table>` : ""}
    </section>

    <section class="card"><h2>📱 Your phone</h2>
      ${st ? `<p class="small muted">Last report ${new Date(st.reportedAt).toLocaleString()} · app ${esc(st.appVersion)} · ${esc(st.device)}</p>
        <table>
          <tr><td>Steam</td><td class="small">${st.links?.steamKeySet && st.links?.steamId ? "✓ key and ID set" : st.links?.steamId ? "ID set, key missing" : "not set up"}</td></tr>
          <tr><td>PlayStation</td><td class="small">${yes(st.links?.playstationConnected)}${st.links?.playstationSignInEnds ? " · new code needed by " + esc(st.links.playstationSignInEnds) : ""}</td></tr>
          <tr><td>Trakt (Nuvio)</td><td class="small">${yes(st.links?.traktConnected)}</td></tr>
          <tr><td>AniList (Mihon)</td><td class="small">${st.links?.anilistUser ? "✓ " + esc(st.links.anilistUser) : "not set up"}</td></tr>
          <tr><td>Listen</td><td class="small">${st.links?.listenNotificationAccess ? "✓ following" : "notification access off"}</td></tr>
          <tr><td>Car Bluetooth</td><td class="small">${esc(st.carBluetooth)}</td></tr>
          ${Object.entries(st.lastLinkSync || {}).map(([k, v]) => `<tr><td class="faint small">Last ${esc(k)} sync</td><td class="small muted">${esc(v)}</td></tr>`).join("")}
        </table>
        <p class="faint small">Keys and passwords for these links stay on the phone.</p>`
      : `<p class="muted">Your phone hasn't reported yet. Sign in on the phone under Settings › Online profile.</p>`}
    </section>

    <section class="card"><h2>⚙️ App settings</h2>
      ${p ? `<div class="fields">${SETTINGS.map(([k, l, t]) => t === "bool"
        ? `<div><label>${l}</label><select data-pref="${k}" data-kind="bool"><option value="true" ${(p[k] ?? k === "shortsBlock") ? "selected" : ""}>On</option><option value="false" ${!(p[k] ?? k === "shortsBlock") ? "selected" : ""}>Off</option></select></div>`
        : `<div><label>${l}</label><input type="${t === "number" ? "number" : "text"}" data-pref="${k}" data-kind="${t}" value="${esc(p[k])}"></div>`).join("")}</div>
        <p class="faint small">Changes save as soon as you leave a field.</p>`
      : `<p class="muted">Settings appear once your phone has signed in.</p>`}
    </section>

    <section class="card"><h2>👤 Account</h2>
      <p class="small muted">Signed in as ${esc(state.session.user.email)}</p>
      <button class="btn danger" id="sign-out">Sign out</button>
    </section>
  </div>`;
}

// ------------------------------------------------------------------ dialogs

function dialog(html, onReady) {
  const d = document.createElement("dialog");
  d.innerHTML = html;
  document.body.appendChild(d);
  d.addEventListener("close", () => d.remove());
  d.showModal();
  onReady?.(d);
  return d;
}

function addDialog(moment) {
  dialog(`<h2>Add a title</h2>
    <label>Title</label><input type="text" id="a-title" autofocus>
    <div class="fields">
      <div><label>Moment</label><select id="a-moment">${Object.entries(MOMENTS).map(([k, m]) => `<option value="${k}" ${k === moment ? "selected" : ""}>${m.emoji} ${m.label}</option>`).join("")}</select></div>
      <div><label>Type</label><select id="a-type"></select></div>
      <div><label>Where</label><select id="a-where"><option value="bottom">End of Up next</option><option value="top">Top of Up next</option><option value="now">Play it now</option></select></div>
    </div>
    <div class="dialog-actions"><button class="btn" value="cancel" formmethod="dialog" id="a-cancel">Cancel</button><button class="btn primary" id="a-ok">Add</button></div>`,
  (d) => {
    const fillTypes = () => { const m = d.querySelector("#a-moment").value; d.querySelector("#a-type").innerHTML = MOMENTS[m].types.map((t) => `<option value="${t}">${TYPE_LABEL[t]}</option>`).join(""); };
    fillTypes();
    d.querySelector("#a-moment").onchange = fillTypes;
    d.querySelector("#a-cancel").onclick = () => d.close();
    const go = async () => {
      const t = d.querySelector("#a-title").value.trim(); if (!t) return;
      d.close();
      await addTitle(t, d.querySelector("#a-moment").value, d.querySelector("#a-type").value, d.querySelector("#a-where").value);
    };
    d.querySelector("#a-ok").onclick = go;
    d.querySelector("#a-title").onkeydown = (e) => { if (e.key === "Enter") go(); };
  });
}

const EDIT_FIELDS = {
  AUDIOBOOK: [["chapter", "Chapter"], ["totalChapters", "Total chapters"], ["minutesLeft", "Minutes left"], ["totalMinutes", "Total minutes"]],
  MANGA: [["chapter", "Chapter"], ["totalChapters", "Total chapters"]],
  EBOOK: [["percent", "% read"], ["minutesLeft", "Minutes left"], ["totalMinutes", "Total minutes"]],
  GAME: [["hoursPlayed", "Hours played"], ["percent", "% done"]],
  ANIME: [["season", "Season"], ["episode", "Episode"], ["seasonEpisodes", "Episodes per season (e.g. 12,12,24)"], ["episodeMinutes", "Minutes per episode"]],
  SERIES: [["season", "Season"], ["episode", "Episode"], ["seasonEpisodes", "Episodes per season (e.g. 8,8,8)"], ["episodeMinutes", "Minutes per episode"]],
};

function editDialog(id) {
  const i = state.items.get(String(id)); if (!i) return;
  const m = MOMENTS[i.moment];
  const num = (k) => !["seasonEpisodes"].includes(k);
  dialog(`<div class="pick" style="margin-bottom:6px">${cover(i, m)}<div class="info"><h2>${esc(i.title)}</h2>
      <div class="muted small">${m.emoji} ${m.label} · ${PLACE_LABEL[placeOf(i)]}${i.favorite === true ? " · ★ Favourite" : ""}</div>
      ${i.description ? `<p class="small faint" style="max-height:90px;overflow:auto">${esc(i.description)}</p>` : ""}</div></div>
    <label>Title</label><input type="text" data-f="title" value="${esc(i.title)}">
    <div class="fields">
      <div><label>Moment</label><select data-f="moment">${Object.entries(MOMENTS).map(([k, mm]) => `<option value="${k}" ${k === i.moment ? "selected" : ""}>${mm.emoji} ${mm.label}</option>`).join("")}</select></div>
      <div><label>Type</label><select data-f="type">${Object.keys(TYPE_LABEL).map((t) => `<option value="${t}" ${t === i.type ? "selected" : ""}>${TYPE_LABEL[t]}</option>`).join("")}</select></div>
      <div><label>Status</label><select data-f="place">${Object.entries(PLACE_LABEL).filter(([k]) => k === placeOf(i) || !refusesPlace(state.prefs, i.moment, k)).map(([k, l]) => `<option value="${k}" ${k === placeOf(i) ? "selected" : ""}>${l}</option>`).join("")}</select></div>
      <div><label>Favourite</label><label class="small" style="display:flex;gap:6px;align-items:center"><input type="checkbox" data-fav ${i.favorite === true ? "checked" : ""}> ★ Favourite</label></div>
      ${EDIT_FIELDS[i.type].map(([k, l]) => `<div><label>${l}</label><input type="${num(k) ? "number" : "text"}" step="any" data-f="${k}" value="${esc(i[k] ?? "")}"></div>`).join("")}
      <div><label>Rating (1-5)</label><input type="number" min="1" max="5" data-f="rating" value="${esc(i.rating ?? "")}"></div>
      <div><label>By</label><input type="text" data-f="creator" value="${esc(i.creator ?? "")}"></div>
    </div>
    <label>Note</label><input type="text" data-f="note" maxlength="140" value="${esc(i.note ?? "")}">
    <label>Favourite quote</label><textarea data-f="quote" rows="2" maxlength="280">${esc(i.quote ?? "")}</textarea>
    <label>Cover image link</label><input type="text" data-f="coverUrl" value="${esc(i.coverUrl ?? "")}">
    <div class="dialog-actions">
      <button class="btn danger" id="e-del">Delete</button><span class="grow"></span>
      <button class="btn" id="e-cancel">Cancel</button><button class="btn primary" id="e-save">Save</button>
    </div>`,
  (d) => {
    d.querySelector("#e-cancel").onclick = () => d.close();
    d.querySelector("#e-del").onclick = async () => {
      if (!confirm(`Delete "${i.title}" and its history for good?`)) return;
      d.close(); await removeItem(i.id);
    };
    d.querySelector("#e-save").onclick = async () => {
      const u = { ...i };
      let place = placeOf(i);
      d.querySelectorAll("[data-f]").forEach((el) => {
        const k = el.dataset.f; let v = el.value.trim();
        if (k === "place") { if (v) place = v; return; }
        if (["title", "moment", "type", "status"].includes(k)) { if (v) u[k] = v; return; }
        if (k === "quote") { Object.assign(u, memQuote(v, i)); return; }
        if (["note", "creator", "coverUrl", "seasonEpisodes"].includes(k)) { u[k] = v || null; return; }
        if (v === "") { u[k] = ["chapter", "percent", "hoursPlayed", "episode"].includes(k) ? 0 : k === "season" ? 1 : null; return; }
        const n = Number(v); u[k] = k === "hoursPlayed" ? n : Math.round(n);
      });
      if (!MOMENTS[u.moment].types.includes(u.type)) u.type = MOMENTS[u.moment].types[0];
      // P4-03 (D104): never a pick or Up next in a switched-off moment, never moved to Archived by hand; a title that
      // leaves its moment leaves the Archived shelf too (it becomes Paused there, as on the phone).
      const wanted = place !== placeOf(i) ? place : placeOf(i) === "ARCHIVED" && u.moment !== i.moment ? "PAUSED" : placeOf(i);
      if ((wanted !== placeOf(i) || u.moment !== i.moment) && refusesPlace(state.prefs, u.moment, wanted)) { toast(offText(MOMENTS[u.moment].label)); return; }
      if (place !== placeOf(i)) withPlace(u, i, place);
      else if (u.moment !== i.moment && placeOf(i) === "ARCHIVED") u.shelf = "";
      // B18: un-favouriting stores false (not nothing) so the change syncs.
      const fav = d.querySelector("[data-fav]").checked;
      if (fav !== (i.favorite === true)) u.favorite = fav;
      // B18: a title that joins Up next (e.g. from Someday) goes to the end of the queue.
      if (u.status === "UP_NEXT" && i.status !== "UP_NEXT" && u.moment === i.moment) u.queueOrder = Math.max(0, ...inMoment(u.moment, "UP_NEXT").map((x) => x.queueOrder)) + 1;
      // B17: choosing "Finished" here goes through the one completion path (FINISH log, next pick, finished once).
      const finishing = u.status === "FINISHED" && i.status !== "FINISHED";
      if (finishing) u.status = i.status;
      if (u.status !== "FINISHED") u.finishedAt = null;
      if (u.status === "ACTIVE") u.startedAt ??= Date.now();
      if (u.moment !== i.moment && u.status === "UP_NEXT") u.queueOrder = Math.max(0, ...inMoment(u.moment, "UP_NEXT").map((x) => x.queueOrder)) + 1;
      d.close();
      const saved = await saveItems([u, ...(u.status === "ACTIVE" ? demoteOthers(u) : [])]);
      // B17 closeout F04: the finish only follows when the other changes were saved; otherwise nothing is finished.
      if (finishing && !saved) { toast(`Your changes couldn't be saved, so ${u.title} was not marked finished. Nothing else changed.`); return; }
      if (finishing) await finish(u.id, null, null, null); else if (saved) toast("Saved ✓");
    };
  });
}

// B17: a quote is only written once set; clearing a set quote stores "" so the removal syncs (blank = no quote).
function memQuote(quote, cur) {
  if (quote == null) return {};
  const q = String(quote).trim().slice(0, 280);
  if (q) return { quote: q };
  return cur && cur.quote != null ? { quote: "" } : {};
}

function finishDialog(id) {
  const i = state.items.get(String(id));
  const next = inMoment(i.moment, "UP_NEXT")[0];
  dialog(`<h2>🎉 Finished ${esc(i.title)}?</h2>
    <label>Rating (optional)</label><select id="f-rating"><option value="">No rating</option>${[5, 4, 3, 2, 1].map((n) => `<option value="${n}">${"★".repeat(n)}</option>`).join("")}</select>
    <label>One-line note (optional)</label><input type="text" id="f-note" maxlength="140">
    <label>Favourite quote (optional)</label><textarea id="f-quote" rows="2" maxlength="280"></textarea>
    ${next ? `<p class="small muted">${promotesOnFinish(i.moment) ? "New current pick" : "Waits in Up next"}: <b>${esc(next.title)}</b> (nothing starts by itself)</p>` : `<p class="small muted">Nothing queued for this moment yet.</p>`}
    <div class="dialog-actions"><button class="btn" id="f-cancel">Cancel</button><button class="btn primary" id="f-ok">Finished</button></div>`,
  (d) => {
    d.querySelector("#f-cancel").onclick = () => d.close();
    d.querySelector("#f-ok").onclick = async () => {
      const r = d.querySelector("#f-rating").value; const n = d.querySelector("#f-note").value.trim(); const q = d.querySelector("#f-quote").value.trim();
      d.close(); await finish(id, r ? Number(r) : null, n || null, q || null);
    };
  });
}

// ------------------------------------------------------------------ Claude links

async function loadKeys() {
  const { data } = await sb.from("claude_keys").select("token_hash,label,created_at,last_used").order("created_at");
  state.keys = data || [];
}

async function sha256(s) {
  const buf = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(s));
  return [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

async function makeClaudeLink() {
  const bytes = crypto.getRandomValues(new Uint8Array(24));
  const secret = btoa(String.fromCharCode(...bytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
  const label = `Claude · ${new Date().toLocaleDateString()}`;
  const { error } = await sb.from("claude_keys").insert({ token_hash: await sha256(secret), label });
  if (error) return toast("Couldn't make a link: " + error.message);
  const url = `${cfg.supabaseUrl}/functions/v1/hobbies-mcp/${secret}`;
  await loadKeys();
  render();
  document.getElementById("claude-new").innerHTML = `
    <p><b>Your Claude link</b> (shown only once; keep it private, it works like a key):</p>
    <div class="secret mono" id="secret">${esc(url)}</div>
    <div class="row" style="margin:8px 0 12px"><button class="btn small" id="copy">Copy link</button></div>
    <ol class="small">
      <li>Open Claude (desktop app or claude.ai) › <b>Settings › Connectors</b>.</li>
      <li>Click <b>Add custom connector</b>. Name: <b>Hobbies</b>. URL: paste the link. Click <b>Add</b>.</li>
      <li>In a chat, turn on Hobbies in the tools menu and ask, for example: "What am I reading right now?" or "Put Elden Ring at the top of my Steam Deck list".</li>
    </ol>`;
  document.getElementById("copy").onclick = async () => { await navigator.clipboard.writeText(url); toast("Copied ✓"); };
}

// ------------------------------------------------------------------ login

function renderLogin(sentTo) {
  $app.innerHTML = `<div class="login card">
    <h1>🎮 Hobbies</h1>
    <p class="muted">Sign in with the same email as on your phone.</p>
    ${!sentTo ? `<label>Email</label><input type="email" id="email" autofocus>
      <div class="row" style="margin-top:12px"><button class="btn primary" id="send">Send sign-in link</button></div>
      <hr style="border:0;border-top:1px solid var(--line);margin:22px 0 14px">
      <p style="margin:0 0 4px"><b>📱 Sign in with your phone</b></p>
      <p class="muted small" style="margin:0">On your phone: Hobbies › Settings › ☁️ Online profile › <b>Sign in on a computer</b> › Get code. Then type it here:</p>
      <input type="text" id="paircode" placeholder="ABCD-1234" autocomplete="off" style="margin-top:10px;font-size:20px;letter-spacing:3px;text-transform:uppercase">
      <div class="row" style="margin-top:12px"><button class="btn" id="pair">Sign in</button></div>`
    : `<p>We emailed <b>${esc(sentTo)}</b>. Click the link in the email, or type the 6-digit code here:</p>
      <input type="text" id="code" inputmode="numeric" autocomplete="one-time-code" placeholder="123456">
      <div class="row" style="margin-top:12px"><button class="btn primary" id="verify">Sign in</button><button class="btn" id="back">Use another email</button></div>`}
  </div>`;
  if (!sentTo) {
    const send = async () => {
      const email = document.getElementById("email").value.trim(); if (!email.includes("@")) return;
      const { error } = await sb.auth.signInWithOtp({ email, options: { emailRedirectTo: location.origin + location.pathname } });
      if (error) return toast(error.message);
      localStorage.setItem("hobbies-pending", email);
      renderLogin(email);
    };
    document.getElementById("send").onclick = send;
    const pair = async () => {
      const code = document.getElementById("paircode").value.trim(); if (!code) return;
      try {
        const r = await fetch(`${cfg.supabaseUrl}/functions/v1/hobbies-pair`, {
          method: "POST", headers: { "Content-Type": "application/json", apikey: cfg.supabaseKey },
          body: JSON.stringify({ action: "redeem", code }),
        });
        const j = await r.json();
        if (!r.ok || !j.access_token) return toast(j.error || "That didn't work");
        const { error } = await sb.auth.setSession({ access_token: j.access_token, refresh_token: j.refresh_token });
        if (error) toast(error.message);
      } catch (e) { toast("Couldn't reach your profile. Check your internet."); }
    };
    document.getElementById("pair").onclick = pair;
    document.getElementById("paircode").onkeydown = (e) => e.key === "Enter" && pair();
    document.getElementById("email").onkeydown = (e) => e.key === "Enter" && send();
  } else {
    const verify = async () => {
      const token = document.getElementById("code").value.replace(/\D/g, "");
      const { error } = await sb.auth.verifyOtp({ email: sentTo, token, type: "email" });
      if (error) toast(error.message);
    };
    document.getElementById("verify").onclick = verify;
    document.getElementById("code").onkeydown = (e) => e.key === "Enter" && verify();
    document.getElementById("back").onclick = () => { localStorage.removeItem("hobbies-pending"); renderLogin(); };
  }
}

// ------------------------------------------------------------------ events

document.addEventListener("click", async (e) => {
  const t = e.target.closest("button, [data-edit]"); if (!t) return;
  const d = t.dataset;
  try {
    if (d.tab) { state.tab = d.tab; if (d.tab === "settings") await loadKeys(); render(); }
    else if (d.plus) await plusOne(d.plus);
    else if (d.edit) editDialog(d.edit);
    else if (d.finish) finishDialog(d.finish);
    else if (d.active) await makeActive(d.active);
    else if (d.top) await moveInQueue(d.top, "top");
    else if (d.up) await moveInQueue(d.up, -1);
    else if (d.down) await moveInQueue(d.down, 1);
    else if (d.add) addDialog(d.add);
    else if (d.revoke) { if (confirm("Turn off this Claude link? Claude won't be able to use it any more.")) { await sb.from("claude_keys").delete().eq("token_hash", d.revoke); await loadKeys(); render(); } }
    else if (t.id === "make-key") await makeClaudeLink();
    else if (t.id === "sign-out") { await sb.auth.signOut(); }
  } catch (err) { console.error(err); }
});

document.addEventListener("input", (e) => {
  if (e.target.id === "filter") {
    state.filter = e.target.value;
    const pos = e.target.selectionStart;
    render();
    const f = document.getElementById("filter"); f.focus(); f.setSelectionRange(pos, pos);
  }
});

document.addEventListener("change", async (e) => {
  const el = e.target; if (!el.dataset.pref) return;
  const k = el.dataset.pref, kind = el.dataset.kind;
  const v = kind === "bool" ? el.value === "true" : kind === "number" ? Math.round(Number(el.value)) : el.value.trim();
  state.prefs = { ...state.prefs, [k]: v };
  await save("prefs", [{ id: "main", data: state.prefs }]);
  toast("Saved ✓ Your phone picks it up in a moment.");
});

// ------------------------------------------------------------------ start

sb.auth.onAuthStateChange((event, session) => {
  const was = state.session?.user?.id;
  state.session = session;
  if (!session) { if (channel) sb.removeChannel(channel); channel = null; const p = localStorage.getItem("hobbies-pending"); renderLogin(p || undefined); return; }
  localStorage.removeItem("hobbies-pending");
  if (session.user.id !== was) { loadAll(); goLive(); }
  else if (event === "TOKEN_REFRESHED") sb.realtime.setAuth(session.access_token);
});

const { data: { session } } = await sb.auth.getSession();
if (!session) renderLogin(localStorage.getItem("hobbies-pending") || undefined);
