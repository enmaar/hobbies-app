// Hobbies web version: the same online profile as the phone, updated live both ways.
import { createClient } from "https://cdn.jsdelivr.net/npm/@supabase/supabase-js@2.45.4/+esm";
import { gameDay, zoneAt, calendarDay } from "./dayrules.js";
// B04a: the same progression rules as the phone and Claude (checked against shared cases in CI).
import { plus as planPlus, finish as planFinish, nextAfterFinish, promotesOnFinish, momentsToday, isDoubleTap, defaultStep, MAX_STEP, MAX_REPORTED_MINUTES } from "./progress.js";
import { runOperation, newOpId, mergeWrite, withFreshIds } from "./syncwrite.js";
import { makeProfile, PAGE_SELECT } from "./profile.js";
// P4-06 (D126, D127, D129): safe numbers, fresh numbers on a clash, and the wire version (checked in CI against shared cases).
import { newWebId } from "./ids.js";
import { withRowId } from "./rowid.js";
import { PLACE_LABEL, placeOf, withPlace, setAside, momentOff, refusesPlace, offText } from "./places.js";
// P7-05a (T1-T4, T13-T15): the phone's look, Library rules, duplicate check and session history (checked in CI against
// the phone's own results: test-fixtures/p7-05a/web-cases.json, scripts/web-parity-check.mjs).
import { uiFromPrefs, visibleMoments, ACCENT_COLOR, TEXT_SCALE } from "./look.js";
import * as Lib from "./library.js";
import { parse as parseTags, label as tagLabel, inUse as tagsInUse, withTags, STARTERS as TAG_STARTERS, normalize as tagNorm, MAX as TAG_MAX } from "./tags.js";
import { sessionText, sessionsOf, lastDays } from "./history.js";
// P7-05a2 (T6 show, T8, T9, T16): the phone's lengths, What now and Stats rules (shared cases: web-cases-2.json).
import * as Len from "./lengths.js";
import * as WN from "./whatnow.js";
import * as Stats from "./stats.js";
// P7-05d (T27, F14; D730): the phone's achievements and Hall of fame, read only (shared cases: web-cases-4.json).
import * as Fame from "./fame.js";
import { readHero } from "./heroview.js";
import { heroPage, heroWords, runsBlock } from "./hero.js";
import { outMoments } from "./look.js";
// P7-05a3/c closeout (F02-F04): the editor saves only what you changed, on the confirmed title, in the same profile.
import { planEdit, editBase, shownAfterEdit, memQuote } from "./edit.js";
// P7-05b (Wave B, D465): Undo of the last +1, corrections as SET, your own length, a safe top-of-Up-next insert.
// P7-09f (D715): a sign-in link is taken only when this browser asked for it.
import * as SignIn from "./signin.js";
// Phase 8 (D948): the phone's skins on the web, chosen in this browser only (never synced).
import * as Skin from "./skin.js";
import { undoOpen, planTop, editSpec, needsOp, undoOperation, editOperation, isManualLength, typedMinutes, MAX_LENGTH_MINUTES } from "./opsb.js";

const cfg = window.HOBBIES_CONFIG || {};
Skin.apply(Skin.current());
const $app = document.getElementById("app");

if (!cfg.supabaseUrl || !cfg.supabaseKey) {
  $app.innerHTML = `<div class="center"><div><h2>Almost ready</h2><p class="muted">The online profile isn't filled in yet (web/config.js).</p></div></div>`;
  throw new Error("Missing config");
}

// P7-09f (D715): Supabase never reads sign-in links on its own; takeLinkSession (below) decides.
const sb = createClient(cfg.supabaseUrl, cfg.supabaseKey, { auth: { persistSession: true, detectSessionInUrl: false, flowType: "implicit" } });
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

const state = {
  session: null, items: new Map(), logs: new Map(), prefs: null, status: null, keys: [], tab: "now", live: false, filter: "",
  // P7-05a: Library filters (the phone's groups; AND between groups, OR inside one) and its two views.
  lib: { moment: null, places: [], types: [], lengths: [], platforms: [], tags: [], favoritesOnly: false, sort: "SMART", view: "titles" },
  tabChosen: false, // the phone's start tab is used until you pick a tab here
  shared: Lib.sharedTitle(new URLSearchParams(location.search)), // P7-05a (T14): a title shared to the installed web app
};
// The share is read once; the address bar is cleaned so a reload or a bookmark never adds it again.
if (state.shared != null) history.replaceState(null, "", location.pathname + location.hash);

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
    default: { const c = seasonCounts(i)[Math.max(0, i.season - 1)]; return `Season ${i.season} · Episode ${i.episode}${c ? ` of ${c}` : ""}`; }
  }
}
function progressFraction(i) {
  switch (i.type) {
    case "AUDIOBOOK": case "MANGA":
      if (i.totalMinutes && i.minutesLeft != null) return 1 - i.minutesLeft / i.totalMinutes;
      return i.totalChapters ? i.chapter / i.totalChapters : null;
    case "EBOOK": return i.percent / 100;
    case "GAME": return i.percent ? i.percent / 100 : null;
    default: { const c = seasonCounts(i); if (!c.length) return null; const total = c.reduce((a, b) => a + b, 0); const done = c.slice(0, Math.max(0, i.season - 1)).reduce((a, b) => a + b, 0) + i.episode; return done / total; }
  }
}

// ------------------------------------------------------------------ data

// The online profile: reading, the base for safe writes, and writing (web/profile.js, tested in CI on a real database).
const profile = makeProfile({
  rpc: (name, args) => sb.rpc(name, args),
  page: (since) => sb.from("records").select(PAGE_SELECT).gt("rev", since).order("rev").limit(1000),
  one: (kind, id) => sb.from("records").select(PAGE_SELECT).eq("kind", kind).eq("id", id),
  state, toast: (t) => toast(t), render: () => render(), source: SOURCE,
});
const { seen, write, save, saveItems, createTitle, applyRow, loadAll } = profile;

let channel = null;
function goLive() {
  if (channel) sb.removeChannel(channel);
  channel = sb.channel("hobbies-web")
    .on("postgres_changes", { event: "*", schema: "public", table: "records", filter: `user_id=eq.${state.session.user.id}` }, (p) => {
      profile.live(p.new);
    })
    .subscribe((status) => {
      const was = state.live;
      state.live = status === "SUBSCRIBED";
      if (state.live && !was) loadAll(); // catch up on anything missed while offline
      renderHeader();
    });
}

// ------------------------------------------------------------------ actions (same rules as the phone)

// P7-05a3/c closeout (F03): a title as last confirmed online (the save base), never the screen's copy with a +1 that is
// still being saved: an edit or a move planned on it can't save that +1 without its session.
function confirmedOf(x) {
  const c = seen.get(`item:${x.id}`);
  return c && !c.deleted ? c.data : x;
}

function demoteOthers(keep) {
  const front = Math.min(0, ...inMoment(keep.moment, "UP_NEXT").map((x) => x.queueOrder)) - 1;
  return items().filter((x) => x.moment === keep.moment && x.status === "ACTIVE" && String(x.id) !== String(keep.id)).map((x) => ({ ...confirmedOf(x), status: "UP_NEXT", queueOrder: front }));
}

// B04a: a second +1 on the same title within 600 ms is a double tap, and a +1 still being saved blocks another one.
// The log gets its id before it is sent, so a retried request writes the same row again instead of a new one.
const plusBusy = new Set();
const lastPlusAt = new Map();
// P7-05e (T25, D758): [timed] = { amount, minutes, epoch } from "Log time": the same +1 operation with the time typed in
// (the connector's log_progress amount + minutes, ProgressRules.plus with reportedMinutes; a PLUS session, never a
// measured TIMER one). Without it this is the plain +1 (unchanged).
async function plusOne(id, timed = null) {
  const key = String(id);
  const i = state.items.get(key); if (!i || setAside(i)) return; // B18 closeout F04: Someday/Abandoned are set aside
  const now = Date.now();
  if (plusBusy.has(key) || (!timed && isDoubleTap(lastPlusAt.get(key), now))) return;
  const amount = timed?.amount ?? null, minutes = timed?.minutes ?? null;
  const plan = planPlus(i, amount, now, minutes);
  if (plan.refused === "AT_END") { toast(`${MOMENTS[i.moment].emoji} ${i.title} is already at the end. Mark it finished?`); return; }
  if (plan.refused) { if (timed) toast("That isn't a session the app can log (1 to 1440 minutes), so nothing was saved."); return; }
  plusBusy.add(key); lastPlusAt.set(key, now);
  const epoch = timed?.epoch ?? profile.epoch; // closeout F04: the +1 belongs to the profile it was tapped on
  let res;
  try {
    state.items.set(key, plan.after); render();
    // One operation: planned again on the newest title if the phone or Claude changed it meanwhile (both +1s count).
    // P4-06 (D127): if its new session number is taken online nothing was applied; a fresh number and id are tried.
    res = await withFreshIds(() => {
      const logId = newId();
      const opId = newOpId("web:plus");
      return runOperation({
        call: (args) => opCall(args, epoch),
        opId, intent: { kind: "PLUS", itemId: i.id, logId, ...(timed ? { amount, minutes } : {}) }, current: seen.get(`item:${key}`) ?? { data: i, rev: null },
        // ChatGPT closeout F02: checked again on the newer title of every conflict retry: set aside meanwhile = nothing
        // logged; a timed +1 whose title changed type meanwhile (its units no longer mean the same) = nothing logged.
        plan: (cur) => { if (setAside(cur)) return { refused: "SET_ASIDE" }; if (timed && cur.type !== i.type) return { refused: "TYPE" }; const p = planPlus(cur, amount, now, minutes); return p.refused ? { refused: p.refused } : { writes: [{ kind: "item", id: key, data: p.after }, { kind: "log", id: String(logId), mode: "create", data: { id: logId, ...p.log, opId } }], after: p.after, before: cur, logId }; },
        source: SOURCE,
      });
    });
  } finally { plusBusy.delete(key); }
  if (res.status !== "applied" && res.status !== "duplicate") {
    state.items.set(key, seen.get(`item:${key}`)?.data ?? i); render();
    toast(res.status === "deleted" ? `${i.title} was deleted on another device.` : res.status === "refused" ? (res.reason === "SET_ASIDE" ? `${i.title} was set aside on another device, so nothing was logged.` : res.reason === "TYPE" ? `${i.title} changed on another device, so nothing was logged.` : `${i.title} is already at the end.`) : (profile.wireBlock ?? "Couldn't save; nothing was changed."));
    return;
  }
  render();
  // P7-05b (T10): this +1 can be undone for 5 minutes, from this page, as on the phone. Only a +1 this page saw applied
  // (a repeated answer has no planned title to go back to) and only in the profile it was made in.
  const wrote = res.status === "applied" ? (res.results ?? []).find((r) => r.kind === "item" && String(r.id) === key && r.status === "applied") : null;
  lastPlus = wrote ? { key, id: i.id, title: i.title, logId: res.plan.logId, before: res.plan.before, after: wrote.data, at: now, epoch } : null;
  toast(`${MOMENTS[i.moment].emoji} ${i.title}: ${progressText(state.items.get(key) ?? plan.after)}${timed ? ` · ${Math.trunc(minutes)} min` : ""}`, lastPlus ? { label: "Undo", run: () => undoPlus() } : null);
}

// P7-05b (T10, D466): Undo of the last +1 made on this page, within 5 minutes (the phone's rule, ProgressRules.undo):
// the title's +1 fields go back only if nothing changed them since (a newer change wins, nothing is undone), and the
// session is removed online in the SAME request, with an operation id (a retried Undo counts once). Rewards follow by
// themselves: the phone works them out from the sessions that are still there (as after its own Undo).
let lastPlus = null;
async function undoPlus() {
  const n = lastPlus; if (!n) return;
  if (!undoOpen(n.at, Date.now())) { lastPlus = null; toast("That +1 is more than 5 minutes old, so it stays."); return; }
  if (n.epoch !== profile.epoch) { lastPlus = null; toast("Your online profile was replaced meanwhile, so nothing was undone."); return; }
  if (plusBusy.has(n.key)) return;
  plusBusy.add(n.key);
  let res;
  try {
    // Review L3: the session is read again right before Undo (the server deletes without a change-number check), so a
    // session already deleted elsewhere is not "undone" a second time from an older view.
    // ChatGPT closeout F03: a session that couldn't be read again is never undone from the older copy (fail closed); the
    // database checks it once more in the Undo request itself (opsb.js undoOperation).
    if (!(await profile.reread("log", String(n.logId)))) res = { status: "unread" };
    else res = await undoOperation({ call: (args) => opCall(args, n.epoch), note: n, seen, opId: newOpId("web:undo"), source: SOURCE });
  } finally { plusBusy.delete(n.key); }
  if (res.status === "unread") { toast("Couldn't check that +1 online, so nothing was undone. Try again.", { label: "Undo", run: () => undoPlus() }); return; }
  if (lastPlus === n) lastPlus = null;
  if (res.status === "applied" || res.status === "duplicate") { lastPlusAt.delete(n.key); render(); toast(`↩ Undone: ${n.title}`); return; }
  render();
  toast(res.status === "refused" ? (res.reason === "STALE" ? `${n.title} changed since that +1, so it stays.` : res.reason === "UNSURE" ? "Couldn't check that +1 safely here, so nothing was undone. Correct it in Edit instead." : "That +1 was already undone.")
    : res.status === "logchanged" ? "That +1 was already undone or changed on another device, so nothing was changed."
    : res.status === "deleted" ? `${n.title} was deleted on another device.` : (profile.wireBlock ?? "Couldn't undo; nothing was changed."));
}

// One operation call. P7-05a3 (T23): a newer title the server answers with (a conflict) is planned again by its row
// number, also when that old row has no `id` field of its own (syncwrite.js matches the title by `data.id`).
// Closeout (F04): bound to the save history the operation was planned on (opCallAt(epoch)).
async function opCall(args, epoch = profile.epoch) {
  const res = await write(args.p_writes, { atomic: true, opId: args.p_op_id, opHash: args.p_op_hash, epoch }).catch((e) => ({ status: "failed", message: e.message }));
  if (!Array.isArray(res?.results)) return res;
  return { ...res, results: res.results.map((r) => (r && r.data && (r.kind === "item" || r.kind === "log") ? { ...r, data: withRowId(r.kind, String(r.id), r.data, r.deleted) } : r)) };
}

async function makeActive(id) {
  const i = state.items.get(String(id)); if (!i) return;
  // P4-03 (D104): no current pick in a switched-off moment.
  if (refusesPlace(state.prefs, i.moment, "ACTIVE")) { toast(offText(MOMENTS[i.moment].label)); return; }
  // B18 closeout F03: leaving Someday, Paused or Abandoned clears the shelf ("" so it syncs).
  const b = confirmedOf(i);
  const u = withPlace({ ...b, startedAt: b.startedAt ?? Date.now(), finishedAt: null }, b, "ACTIVE");
  await saveItems([u, ...demoteOthers(u)]);
  toast(`${MOMENTS[i.moment].emoji} Now: ${i.title}`);
}

// B04a: finishing twice does nothing the second time; title, next pick and FINISH log are saved in one request.
// At Bedtime the next show is not started: it waits first in Up next (as on the phone, nothing starts by itself at night).
// B17: the same rule on the phone now (D34 revised): the first Up next title becomes the current pick, nothing is opened.
// Optional rating, note and favourite quote (B17) are saved with it and can be changed later in the title's editor.
async function finish(id, rating, note, quote, epoch = profile.epoch) {
  const i = state.items.get(String(id)); if (!i) return;
  const now = Date.now();
  const plan = planFinish(i, now);
  if (plan.refused) { toast(`${i.title} is already finished`); return; }
  const done = { ...plan.after, rating: rating ?? i.rating, note: note ?? i.note, ...memQuote(quote, i) };
  const promote = promotesOnFinish(i.moment);
  // P4-03 closeout F06: a switched-off moment gets no new current pick (nor an Up next suggestion) when a title finishes.
  const next = momentOff(state.prefs, i.moment) ? null : nextAfterFinish(i, items().map(confirmedOf), promote, now); // closeout F03: confirmed titles
  // One operation (finished title, next pick, FINISH log); finishing what is already finished online does nothing.
  // P4-06 (D127): a FINISH log number taken online applies nothing; a fresh number and id are tried.
  // P7-05b (review A M1): the next title's merge base is taken once, so a retry never sends older values over it.
  const nxBase = next && promote ? seen.get(`item:${next.id}`)?.data ?? null : null;
  const res = await withFreshIds(() => {
    const logId = newId();
    const opId = newOpId("web:finish");
    return runOperation({
      call: (args) => opCall(args, epoch),
      opId, intent: { kind: "FINISH", itemId: i.id }, current: seen.get(`item:${i.id}`) ?? { data: i, rev: null },
      plan: (cur) => {
        const p = planFinish(cur, now); if (p.refused) return { refused: p.refused };
        return { writes: [
          { kind: "item", id: String(i.id), data: { ...p.after, rating: rating ?? cur.rating, note: note ?? cur.note, ...memQuote(quote, cur) } },
          ...(nxBase ? [mergeWrite("item", nxBase, next)] : []),
          { kind: "log", id: String(logId), mode: "create", data: { id: logId, ...p.log, opId } },
        ] };
      },
      source: SOURCE,
    });
  });
  if (res.status === "refused") { toast(`${i.title} is already finished`); return; }
  if (res.status !== "applied" && res.status !== "duplicate") { toast(res.status === "deleted" ? `${i.title} was deleted on another device.` : (profile.wireBlock ?? "Couldn't save; nothing was changed.")); return; }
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
  await saveItems(q.map((x, n) => ({ ...confirmedOf(x), queueOrder: n })).filter((x) => state.items.get(String(x.id)).queueOrder !== x.queueOrder));
}

async function addTitle(title, moment, type, where) {
  // ChatGPT closeout F02: the new title belongs to the profile and account it was asked in; every try (a fresh number,
  // or a new plan after the queue changed) is planned again on the titles as last confirmed online: whether the moment
  // is switched off, whether it has a pick, and the queue place are all worked out inside make().
  const epoch = profile.epoch, user = state.session?.user?.id;
  const i = await createTitle(() => {
    // P4-03 (D102): a title for a switched-off moment waits in Someday (never the current pick or Up next).
    if (momentOff(state.prefs, moment)) return [blankItem({ title: title.trim(), moment, type, status: "ON_HOLD", shelf: "SOMEDAY", queueOrder: 0, startedAt: null })];
    const status = where === "now" || inMoment(moment, "ACTIVE").length === 0 ? "ACTIVE" : "UP_NEXT";
    const q = inMoment(moment, "UP_NEXT").map(confirmedOf);
    // P7-05b (T12, D467): at the top, the current front title (or the pick) is the witness: a title someone else put
    // at the top in the same seconds makes this request write nothing, and it is planned again on the new queue.
    const top = where === "top" && status === "UP_NEXT" ? planTop(q, inMoment(moment, "ACTIVE").map(confirmedOf)[0] ?? null) : null;
    const n = blankItem({ title: title.trim(), moment, type, status, queueOrder: top ? top.queueOrder : Math.max(0, ...q.map((x) => x.queueOrder)) + 1, startedAt: status === "ACTIVE" ? Date.now() : null });
    return [n, ...(status === "ACTIVE" ? demoteOthers(n) : []), ...(top?.witness ? [{ id: top.witness, witness: true }] : [])];
  }, { epoch, still: () => state.session?.user?.id === user });
  if (!i) return;
  toast(i.shelf === "SOMEDAY" ? `Added ${i.title} to Someday: ${offText(MOMENTS[moment].label)}` : `Added ${i.title}. Your phone will fill in the cover.`);
}

async function removeItem(id, epoch = profile.epoch) {
  const i = state.items.get(String(id)); if (!i) return;
  const logs = [...state.logs.values()].filter((l) => String(l.itemId) === String(i.id));
  state.items.delete(String(id)); logs.forEach((l) => state.logs.delete(String(l.id)));
  render();
  await save("item", [{ id: i.id, data: i, deleted: true }], { epoch }); // its sessions are deleted with it, in the same step
  logs.forEach((l) => state.logs.delete(String(l.id)));
  toast(`Removed ${i.title}`);
}

// ------------------------------------------------------------------ rendering

const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
// P7-05b: a message may carry one button (Undo after a +1); it then stays a little longer.
function toast(msg, action = null) {
  const t = document.getElementById("toast"); t.textContent = msg;
  if (action) { const b = document.createElement("button"); b.className = "btn small"; b.textContent = action.label; b.style.marginLeft = "10px"; b.onclick = () => { t.classList.remove("show"); action.run(); }; t.appendChild(b); }
  t.classList.toggle("act", !!action); t.classList.add("show"); clearTimeout(toast.t); toast.t = setTimeout(() => t.classList.remove("show"), action ? 8000 : 2800);
}
// Leftovers pass 3 (D500, Bug Check dry run): quotes, brackets, backslashes, spaces and control characters in a cover
// link are percent-encoded, so the link can't end the CSS url('...') early (then HTML-escaped for the attribute).
const cssUrl = (u) => String(u).replace(/[\\'"()<>\s\x00-\x1f\x7f]/g, (c) => {
  const n = c.charCodeAt(0); // encodeURIComponent keeps ' ( ) as they are, so ASCII is encoded by hand
  return n < 0x80 ? "%" + n.toString(16).toUpperCase().padStart(2, "0") : encodeURIComponent(c);
});
const cover = (i, m) => i.coverUrl ? `<div class="cover" style="background-image:url('${esc(cssUrl(i.coverUrl))}')"></div>` : `<div class="cover">${m.emoji}</div>`;

function renderHeader() {
  const el = document.querySelector(".live");
  if (el) { el.classList.toggle("on", state.live); el.textContent = state.live ? "Live" : "Connecting…"; }
}

// P7-05a (T1): the phone's look (accent, text size, density, covers, calm motion), read from the settings row. Read only:
// the web never writes these fields.
function applyLook() {
  const ui = uiFromPrefs(state.prefs);
  const root = document.documentElement;
  // D948: a skin's own primary wins over the accent choice (as on the phone); the current look keeps the accent.
  const skin = Skin.current();
  Skin.apply(skin);
  if (Skin.ownsAccent(skin)) root.style.removeProperty("--violet"); else root.style.setProperty("--violet", ACCENT_COLOR[ui.accent]);
  // Text size: the whole page scales (zoom), like the phone's extra size on top of the system font size.
  // Review F1: sizes in vw/vh inside a zoomed page grow with the zoom, so dialogs and the toast divide by --zoom (style.css).
  document.body.style.zoom = TEXT_SCALE[ui.textSize] === 1 ? "" : String(TEXT_SCALE[ui.textSize]);
  root.style.setProperty("--zoom", String(TEXT_SCALE[ui.textSize]));
  document.body.dataset.density = ui.density;
  document.body.dataset.covers = ui.covers ? "on" : "off";
  document.body.dataset.motion = ui.motion;
  // The phone's start tab, until a tab is picked here (Stats has no web tab yet: Now).
  if (!state.tabChosen && state.prefs) state.tab = ui.startTab === "LIBRARY" ? "library" : ui.startTab === "STATS" ? "stats" : ui.startTab === "HERO" ? "hero" : "now";
  return ui;
}

function render() {
  if (!state.session) return renderLogin();
  const ui = applyLook();
  const tabs = [["now", "Now"], ["hero", "Hero"], ["library", "Library"], ["stats", "Stats"], ["settings", "Settings"]];
  $app.innerHTML = `
    <header>
      <h1>Hobbies</h1>
      <nav>${tabs.map(([k, l]) => `<button data-tab="${k}" class="${state.tab === k ? "on" : ""}">${l}</button>`).join("")}</nav>
      <div class="grow"></div>
      <span class="live"></span>
    </header>
    <main>${state.tab === "now" ? viewNow(ui) : state.tab === "hero" ? viewHero() : state.tab === "library" ? viewLibrary() : state.tab === "stats" ? viewStats() : viewSettings()}</main>`;
  renderHeader();
  // P7-05a (T14): a title shared to the installed web app opens Add, filled in, once you are signed in.
  // Only once the library is read, so the duplicate check sees every title.
  if (state.shared != null && state.loaded) { const t = state.shared; state.shared = null; addDialog(null, t); }
}

function viewNow(ui) {
  // B03b: "today" is the game day (04:00 to 04:00) in the phone's time zone, as on the phone.
  const tz = state.status?.timeZone || Intl.DateTimeFormat().resolvedOptions().timeZone;
  // B04a: the daily goal counts DIFFERENT moments (as the phone does), not the number of logs.
  // B04b: the same days as the phone: each session in the zone the phone was in then (hero zone history), else tz.
  const done = momentsToday([...state.logs.values()], (t) => zoneAt(state.zones, t, tz), Date.now());
  const goal = state.prefs?.dailyGoal ?? 2;
  const streak = state.status?.streak?.current;
  // P7-05a2 (T9, B13): the one-tap pick (the phone's Continue bar rule: Smart What now on = the ranker, off = the old
  // suggestion); with Smart Home order its moment comes first, as on the phone.
  const pick = quickPickNow(ui, tz);
  const order = visibleMoments(ui, ui.homeOrder === "SMART" ? pick?.moment ?? null : null);
  return `
    <div class="row" style="margin:0 0 12px"><p class="muted" style="margin:0">Today: ${done} of ${goal} moments${streak != null ? ` · 🔥 ${streak}-day streak` : ""}</p>
      <span style="flex:1"></span><button class="btn" id="whatnow">✨ What now?</button></div>
    ${continueBar(pick, order)}
    <div class="grid">${order.map((key) => momentCard(key, MOMENTS[key])).join("")}</div>
    ${hiddenNote(ui)}
    ${heroCard()}`;
}

function quickPickNow(ui, tz) {
  return WN.quickPick(items(), [...state.logs.values()], ui.smartWhatNow, outMoments(ui), WN.bedtimeOf(state.prefs), Date.now(), tz);
}

// The Continue bar: the pick's title, its next step and why, with +1. Left out when the first card already is that
// moment (the phone hides the bar when the top card repeats it).
function continueBar(pick, order) {
  if (!pick || order[0] === pick.moment) return "";
  const i = inMoment(pick.moment, "ACTIVE")[0]; if (!i) return "";
  const m = MOMENTS[i.moment];
  return `<section class="card continue"><div class="row">
    <span style="font-size:22px">${m.emoji}</span>
    <div style="flex:1;min-width:0"><div><b>Continue:</b> <span class="title" data-edit="${i.id}" style="cursor:pointer">${esc(i.title)}</span></div>
      <div class="small muted">${esc(WN.story(i))} · ${esc(pick.reason)}</div></div>
    ${setAside(i) ? "" : `<button class="btn primary small" data-plus="${i.id}">${PLUS_LABEL[i.type]}</button>`}</div></section>`;
}

// Smart off: the simple pick (quickPick without learning) shown like one ranked row.
function basicPick(ui, tz) {
  const p = WN.quickPick(items(), [...state.logs.values()], false, outMoments(ui), WN.bedtimeOf(state.prefs), Date.now(), tz);
  const i = p && inMoment(p.moment, "ACTIVE")[0];
  return i ? [{ item: i, moment: p.moment, reasons: [p.reason] }] : [];
}

// P7-05a2 (T8): the adaptive What now (mood and time are asked here and never saved).
function whatNowDialog() {
  const ask = { time: null, mood: null };
  const tz = state.status?.timeZone || Intl.DateTimeFormat().resolvedOptions().timeZone;
  const ui = uiFromPrefs(state.prefs);
  // Phone Sheets.kt (DEF-29): with Smart What now off there is no ranking and no questions, only the Continue bar's pick.
  const smart = ui.smartWhatNow;
  dialog(`<h2>✨ What now?</h2><p class="small muted" style="margin:0 0 6px">${smart ? "Your current picks, ranked for right now. Nothing you pick here is saved." : "Smart What now is off in your phone's settings: this is the simple pick."}</p>
    ${smart ? `<div class="row chips" id="wn-time">${Object.entries(WN.TIMES).map(([k, [, l]]) => `<button class="chip" data-wntime="${k}">${l}</button>`).join("")}</div>
    <div class="row chips" id="wn-mood">${Object.entries(WN.MOODS).map(([k, [e, l]]) => `<button class="chip" data-wnmood="${k}">${e} ${l}</button>`).join("")}</div>` : ""}
    <div id="wn-list"></div>
    <div class="dialog-actions"><button class="btn" id="wn-close">Close</button></div>`, (d) => {
    const draw = () => {
      d.querySelectorAll("[data-wntime]").forEach((b) => b.classList.toggle("on", b.dataset.wntime === ask.time));
      d.querySelectorAll("[data-wnmood]").forEach((b) => b.classList.toggle("on", b.dataset.wnmood === ask.mood));
      const r = smart ? WN.rank(items(), [...state.logs.values()], ask, Date.now(), tz, outMoments(ui), WN.bedtimeOf(state.prefs)) : basicPick(ui, tz);
      d.querySelector("#wn-list").innerHTML = r.length ? r.map((x, n) => `<div class="wn ${n === 0 ? "top" : ""}">
          <div style="flex:1;min-width:0"><div><b>${MOMENTS[x.moment].emoji} ${esc(x.item.title)}</b></div>
          <div class="small muted">${esc(WN.story(x.item))}</div><div class="small">${x.reasons.map(esc).join(" · ")}</div></div>
          <button class="btn small ${n === 0 ? "primary" : ""}" data-wnplus="${x.item.id}">${PLUS_LABEL[x.item.type]}</button></div>`).join("")
        : `<p class="muted">Nothing to suggest: no current pick in a moment that is shown (the car is never suggested).</p>`;
    };
    d.addEventListener("click", async (e) => {
      const b = e.target.closest("button"); if (!b) return;
      if (b.dataset.wntime) { ask.time = ask.time === b.dataset.wntime ? null : b.dataset.wntime; draw(); }
      else if (b.dataset.wnmood) { ask.mood = ask.mood === b.dataset.wnmood ? null : b.dataset.wnmood; draw(); }
      else if (b.dataset.wnplus) { d.close(); await plusOne(b.dataset.wnplus); }
      else if (b.id === "wn-close") d.close();
    });
    draw();
  });
}

// P7-05a2 (T16): hobby time from your sessions (timed vs estimated), per moment, top titles and highlights. Scrolling
// time and pop-up counts are measured on the phone only and are not online, so they are not shown or guessed here.
function viewStats() {
  const tz = zoneOk(state.status?.timeZone) ? state.status.timeZone : Intl.DateTimeFormat().resolvedOptions().timeZone;
  const now = Date.now();
  const today = calendarDay(now, tz);
  const p = state.statsPeriod ?? "WEEK";
  const s = Stats.summary(p, items(), [...state.logs.values()], today, tz, now);
  const max = Math.max(1, ...Object.values(s.perMoment));
  const name = { WEEK: "This week", MONTH: "This month", YEAR: "This year", ALL: "All time" };
  return `<div class="grid">
    <section class="card"><div class="row chips">${Object.entries(name).map(([k, l]) => `<button class="chip ${p === k ? "on" : ""}" data-statsp="${k}">${l}</button>`).join("")}</div>
      <h2 style="margin-top:8px">${esc(Stats.timeLine(s.time))}</h2>
      <p class="small muted">${s.activeDays} of ${s.daysSoFar} day${s.daysSoFar === 1 ? "" : "s"} with a hobby · ${s.finished} finished${s.bestMoment ? ` · most time: ${MOMENTS[s.bestMoment].emoji} ${MOMENTS[s.bestMoment].label}` : ""}</p>
      ${Object.keys(MOMENTS).filter((m) => s.perMoment[m]).map((m) => `<div class="small" style="margin-top:8px">${MOMENTS[m].emoji} ${MOMENTS[m].label} · ${Stats.duration(s.perMoment[m])}</div>
        <div class="bar" style="margin:4px 0 0"><i style="width:${Math.round(s.perMoment[m] / max * 100)}%;background:${MOMENTS[m].color}"></i></div>`).join("") || `<p class="muted">No sessions in this period.</p>`}
    </section>
    <section class="card"><h2>Top titles</h2>
      ${s.topTitles.length ? `<table>${s.topTitles.map((t) => `<tr><td>${MOMENTS[t.moment]?.emoji ?? ""} ${state.items.has(t.itemId) ? `<span class="title" data-edit="${esc(t.itemId)}" style="cursor:pointer">${esc(t.title)}</span>` : esc(t.title)}</td><td class="small muted">${Stats.duration(t.minutes)}</td></tr>`).join("")}</table>` : `<p class="muted">Nothing yet.</p>`}
      ${s.highlights.length ? `<h3 class="dayhead">Highlights</h3>${s.highlights.map((h) => `<div class="small">${esc(h)}</div>`).join("")}` : ""}
      <p class="faint small">Scrolling time and pop-ups are measured on your phone only and stay there.</p>
    </section>
    ${viewAchievements(tz)}
    ${viewFame()}</div>`;
}

// P7-05d review: a time zone the phone reported that this browser doesn't know falls back to the browser's own.
function zoneOk(z) { if (typeof z !== "string" || !z) return false; try { new Intl.DateTimeFormat("en", { timeZone: z }); return true; } catch { return false; } }

// P7-05d (T27): the phone's achievements. Streak and "picked a hobby over scrolling" come from what the phone reports
// (they count things that stay on the phone); everything else from your titles and sessions. Read only.
function viewAchievements(tz) {
  const list = Fame.achievements(items(), [...state.logs.values()], tz, state.status);
  const shown = (a) => a.target >= 600 && a.from === "minutes" ? `${Stats.duration(Math.min(a.value, a.target))} of ${Stats.duration(a.target)}` : `${Math.floor(Math.min(a.value, a.target) * 10) / 10} of ${a.target}`;
  return `<section class="card"><div class="row" style="justify-content:space-between;align-items:baseline"><h2>Achievements</h2><span class="muted small">${list.filter((a) => a.unlocked).length} / ${list.length}</span></div>
    <div class="achs">${list.map((a) => `<div class="ach ${a.unlocked ? "on" : ""}" title="${esc(a.description)}"><span class="emoji" aria-hidden="true">${a.unlocked ? a.emoji : "🔒"}</span>
      <div class="info"><div class="small"><b>${esc(a.title)}</b>${a.unlocked ? ` <span class="faint">· unlocked</span>` : ""}</div><div class="faint small">${esc(a.description)}</div>
      ${a.unlocked ? "" : a.progress == null ? `<div class="faint small">Counted on your phone</div>` : `<div class="bar" style="margin:4px 0 0" role="progressbar" aria-valuemin="0" aria-valuemax="100" aria-valuenow="${Math.round(a.progress * 100)}" aria-label="${esc(a.title)}"><i style="width:${Math.round(a.progress * 100)}%;background:var(--violet)"></i></div><div class="faint small">${shown(a)}${a.phoneOnly ? " · from your phone" : ""}</div>`}</div></div>`).join("")}</div>
  </section>`;
}

// P7-05d (F14): Hall of fame, every finished title with your stars, newest first (as on the phone). Read only.
function viewFame() {
  const f = state.fameMoment ?? null;
  const h = Fame.hallOfFame(items(), f);
  return `<section class="card"><h2>🏆 Hall of fame</h2><p class="muted small" style="margin:2px 0 8px">${esc(h.line)}</p>
    <div class="row chips"><button class="chip ${f == null ? "on" : ""}" data-fame="">All</button>${Object.keys(MOMENTS).map((m) => `<button class="chip ${f === m ? "on" : ""}" data-fame="${m}" aria-label="${esc(MOMENTS[m].label)}">${MOMENTS[m].emoji}</button>`).join("")}</div>
    ${h.titles.length ? `<div class="fame">${h.titles.map((i) => { const m = MOMENTS[i.moment] ?? { emoji: "", label: "" };
      return `<div class="tile" data-edit="${esc(i.id)}" style="cursor:pointer">${cover(i, m)}<div class="small title">${esc(i.title)}</div>${typeof i.rating === "number" && i.rating > 0 ? `<div class="faint small" aria-label="${Math.min(5, Math.trunc(i.rating))} stars">${"★".repeat(Math.min(5, Math.trunc(i.rating)))}</div>` : ""}</div>`; }).join("")}</div>`
      : `<p class="muted">Nothing here yet. Your first finished title will shine here.</p>`}
  </section>`;
}

// P7-05a (T1): moments hidden on the phone stay hidden here too; their titles are still in Library.
function hiddenNote(ui) {
  const hidden = ui.hidden.filter((m) => !momentOff(state.prefs, m));
  return hidden.length ? `<p class="faint small" style="margin-top:12px">Hidden on your phone: ${hidden.map((m) => `${MOMENTS[m].emoji} ${MOMENTS[m].label}`).join(", ")}. Their titles are in Library.</p>` : "";
}

// P7-06 C2: the hero as the phone's display rows show it (web/heroview.js reads them strictly; web/hero.js draws it).
// Today's game day is the phone's (04:00 to 04:00 in the zone the phone is in now), as on the Now tab.
function heroNow() {
  const tz = state.status?.timeZone || Intl.DateTimeFormat().resolvedOptions().timeZone;
  const now = Date.now();
  const rows = state.heroRows ?? {};
  return readHero({ hero: rows.hero, view: rows.hero_view, today: rows.hero_today, head: state.heroHead }, gameDay(now, zoneAt(state.zones, now, tz)));
}

function viewHero() {
  return heroPage(heroNow(), { items: state.items, moments: MOMENTS, ui: { allEvents: state.heroAllEvents === true }, loaded: state.loaded });
}

// P5-04a (D194): the universal hero's words, read only (made and changed on the phone only).
// P7-06 C2: from the fresh display row (`words`), no longer from the hero row itself.
function heroCard() {
  const h = heroWords(heroNow());
  if (!h) return "";
  const who = [h.personality, h.relationship].filter(Boolean).join(" · ");
  return `<section class="card" style="margin-top:16px"><h2>🧑‍🎨 ${esc(h.name || "Your hero")}</h2>
    <p class="small">${esc(h.description)}</p>${who ? `<p class="muted small">${esc(who)}</p>` : ""}
    <p class="muted small">Made on your phone. Shown here read-only.</p></section>`;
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
        <div class="small">${esc(progressText(active))}${leftLine(active)}</div>
        <div class="row" style="margin-top:10px">
          <button class="btn primary small" data-plus="${active.id}">${PLUS_LABEL[active.type]}</button>
          <button class="btn small" data-time="${active.id}" title="Log a session with how long it took">⏱ Log time</button>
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

// P7-05a (T2-T4, T15): the phone's Library: one search over every moment, filter groups (moment, place, type, tag,
// favourites), the phone's sort orders, the Someday and Caught up shelves with a way back to Up next, and the sessions of
// the last week. Length filters and the Length sort follow with the phone's length rules.
const LIB_PLACES = ["ACTIVE", "UP_NEXT", "SOMEDAY", "PAUSED", "CAUGHT_UP", "ABANDONED", "FINISHED", "ARCHIVED"];
const BACK_FROM = ["SOMEDAY", "PAUSED", "CAUGHT_UP", "ABANDONED"];

// P7-05a2 (T6, show only): time left in the phone's words and by meaning (LengthText.of): "This season", "Catch up to
// the latest episode", never catch-up time dressed as time to finish. The Home card shows the first such line.
function leftLine(i) {
  const first = Len.lines(i, Date.now()).left[0];
  return first ? ` · ${esc(first)}` : "";
}
function lengthBlock(i) {
  const t = Len.lines(i, Date.now());
  const shown = t.source == null ? "" : `<p class="small" style="margin:0">${esc(t.length)} · ${esc(t.source)}${t.left.map((x) => `<br>${esc(x)}`).join("")}</p>`;
  // P7-05b (T6, D468): your own length, as on the phone (LengthEstimate.manual / clearManual). A look-up never replaces it.
  return `<label>Length</label>${shown}
    <div class="row" style="gap:6px;align-items:center;margin-top:4px"><span class="small faint">Your own length:</span>
      <input type="number" min="0" step="1" data-len="h" placeholder="hours" style="width:90px">
      <input type="number" min="0" step="1" data-len="m" placeholder="min" style="width:80px">
      ${isManualLength(i.length) ? `<label class="small" style="display:flex;gap:4px;align-items:center"><input type="checkbox" data-len="clear"> Clear mine</label>` : ""}</div>`;
}

function viewLibrary() {
  const L = state.lib;
  const all = items();
  const chip = (attr, value, on, text) => `<button class="chip ${on ? "on" : ""}" data-${attr}="${esc(value)}">${text}</button>`;
  const views = `<div class="row" style="margin-bottom:10px">${chip("libview", "titles", L.view === "titles", "Titles")}${chip("libview", "sessions", L.view === "sessions", "Sessions this week")}
    <span style="flex:1"></span><button class="btn primary" data-add="DECK">Add a title</button></div>`;
  if (L.view === "sessions") return `<div class="card">${views}${viewSessions()}</div>`;
  const f = { text: state.filter, moment: L.moment, places: L.places, types: L.types, lengths: L.lengths, platforms: L.platforms, tags: L.tags, favoritesOnly: L.favoritesOnly, sort: L.sort };
  const list = Lib.apply(all, f);
  const tags = tagsInUse(all);
  const searching = state.filter.trim() !== "";
  return `<div class="card">${views}
    <div class="row" style="margin-bottom:8px">
      <input type="text" id="filter" placeholder="Search all ${all.length} titles…" value="${esc(state.filter)}" style="max-width:340px">
      <select id="lib-moment" title="Moment" style="max-width:190px" ${searching ? "disabled" : ""}><option value="">All moments</option>${Object.entries(MOMENTS).map(([k, m]) => `<option value="${k}" ${L.moment === k ? "selected" : ""}>${m.emoji} ${m.label}</option>`).join("")}</select>
      <select id="lib-sort" title="Sort" style="max-width:170px">${Object.entries(Lib.SORTS).map(([k, l]) => `<option value="${k}" ${L.sort === k ? "selected" : ""}>${l}</option>`).join("")}</select>
    </div>
    <div class="row chips">${LIB_PLACES.map((p) => chip("libplace", p, L.places.includes(p), PLACE_LABEL[p])).join("")}</div>
    <div class="row chips">${Object.entries(TYPE_LABEL).map(([t, l]) => chip("libtype", t, L.types.includes(t), l)).join("")}
      ${chip("libfav", "1", L.favoritesOnly, "★ Favourites")}</div>
    <div class="row chips">${Object.entries(Len.LENGTH_LABEL).map(([k, l]) => chip("liblen", k, L.lengths.includes(k), l)).join("")}</div>
    ${Lib.platforms(all).length > 1 ? `<div class="row chips">${Lib.platforms(all).map((p) => chip("libplatform", p, L.platforms.includes(p), esc(p))).join("")}</div>` : ""}
    ${tags.length ? `<div class="row chips">${tags.map((t) => chip("libtag", t, L.tags.includes(t), "# " + esc(tagLabel(t)))).join("")}</div>` : ""}
    ${searching ? `<p class="faint small" style="margin:4px 0">Searching every moment.</p>` : ""}
    ${list.length ? `<div style="overflow-x:auto"><table>
      <tr><th>Title</th><th>Moment</th><th>Place</th><th>Progress</th><th></th></tr>
      ${list.map((i) => `<tr>
        <td>${i.favorite === true ? `<span title="Favourite" style="color:#ffb454">★</span> ` : ""}<span class="title" data-edit="${i.id}" style="cursor:pointer">${esc(i.title)}</span>${i.rating ? ` <span class="faint small">${"★".repeat(i.rating)}</span>` : ""}
          ${parseTags(i.tags).length ? `<div class="small faint">${parseTags(i.tags).map((t) => "#" + esc(t)).join(" ")}</div>` : ""}</td>
        <td class="small">${MOMENTS[i.moment].emoji} ${MOMENTS[i.moment].label}</td>
        <td><span class="pill">${PLACE_LABEL[placeOf(i)]}</span></td>
        <td class="small muted">${esc(progressText(i))}</td>
        <td><div class="row" style="flex-wrap:nowrap">${BACK_FROM.includes(placeOf(i)) && !refusesPlace(state.prefs, i.moment, "UP_NEXT") ? `<button class="btn small" data-back="${i.id}" title="Back to the end of Up next">↩ Up next</button>` : ""}<button class="btn small" data-edit="${i.id}">Edit</button></div></td></tr>`).join("")}
    </table></div>` : `<p class="muted">${esc(Lib.emptyText(f, all.length === 0))}</p>`}</div>`;
}

// P7-05a (T15): the sessions of the last 7 game days (04:00 to 04:00 in the phone's time zone), read only.
function viewSessions() {
  const tz = state.status?.timeZone || Intl.DateTimeFormat().resolvedOptions().timeZone;
  const days = lastDays([...state.logs.values()], (t) => zoneAt(state.zones, t, tz), Date.now(), 7);
  if (!days.length) return `<p class="muted">No sessions in the last 7 days.</p>`;
  const name = (l) => state.items.get(String(l.itemId))?.title ?? "A deleted title";
  return days.map((d) => `<h3 class="dayhead">${esc(new Date(d.day + "T12:00:00Z").toLocaleDateString(undefined, { weekday: "long", day: "numeric", month: "short", timeZone: "UTC" }))}
      <span class="faint small">${d.sessions.length} session${d.sessions.length === 1 ? "" : "s"}${d.minutes ? ` · about ${Math.round(d.minutes)} min` : ""}</span></h3>
    <table>${d.sessions.map((l) => `<tr><td class="small faint" style="width:64px">${esc(new Date(l.at).toLocaleTimeString(undefined, { hour: "2-digit", minute: "2-digit", timeZone: zoneAt(state.zones, l.at, tz) }))}</td>
      <td>${MOMENTS[l.moment]?.emoji ?? ""} ${state.items.has(String(l.itemId)) ? `<span class="title" data-edit="${l.itemId}" style="cursor:pointer">${esc(name(l))}</span>` : `<span class="muted">${esc(name(l))}</span>`}</td>
      <td class="small muted">${esc(sessionText(l))}</td></tr>`).join("")}</table>`).join("");
}

// P7-05a (T3/T4): a Someday, Paused, Caught up or Abandoned title back to the end of its moment's Up next (the phone's
// PlaceRules.move; never into a switched-off moment).
async function backToUpNext(id) {
  const i = state.items.get(String(id)); if (!i) return;
  if (refusesPlace(state.prefs, i.moment, "UP_NEXT")) { toast(offText(MOMENTS[i.moment].label)); return; }
  const u = Lib.backToUpNext(items(), confirmedOf(i)); // closeout F03: on the confirmed title
  if (!u) return;
  if (await saveItems([u])) toast(`${MOMENTS[i.moment].emoji} ${i.title} is back in Up next.`);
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

const SKIN_DOT = { ARENA: "#a3dbff", ARCHIPELAGO: "#ffca55", ORBIT: "#ff902c", CLASSIC: "#a78bfa" };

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

    <section class="card"><h2>🎨 Look on this computer</h2>
      <p class="small muted">The phone's skins for this browser. Kept on this computer only: not synced, and your phone keeps its own look.</p>
      <div class="skins">${Skin.SKINS.map((k) => `<button class="skin-pick ${Skin.current() === k ? "on" : ""}" data-skin="${k}" aria-pressed="${Skin.current() === k}">
        <div class="sw sw-${k.toLowerCase()}"></div><div class="nm"><span class="dot" style="background:${SKIN_DOT[k]}"></span>${Skin.LABEL[k]}${Skin.current() === k ? " ✓" : ""}</div>
        <div class="ds">${Skin.BLURB[k]}</div></button>`).join("")}</div>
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

function addDialog(moment, prefill = "") {
  // A title shared to the web app has no moment yet: the first one shown on Home.
  moment ??= visibleMoments(uiFromPrefs(state.prefs), null)[0] ?? "DECK";
  dialog(`<h2>Add a title</h2>
    <label>Title</label><input type="text" id="a-title" autofocus value="${esc(prefill)}">
    <div id="a-dups" class="small"></div>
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
    // P7-05a (T13): the phone's duplicate check (B19) over the whole library, shown while you type; never merged or
    // skipped silently: with a match, Add asks once more ("Add it anyway").
    let ackFor = null;
    const dupsOf = (t) => Lib.duplicates(items(), t);
    const showDups = () => {
      const t = d.querySelector("#a-title").value.trim();
      const dups = t ? dupsOf(t) : [];
      ackFor = null;
      d.querySelector("#a-ok").textContent = "Add";
      d.querySelector("#a-dups").innerHTML = dups.length ? `<p class="warn">Already in your library: ${dups.slice(0, 5).map((x) => `<b>${esc(x.title)}</b> (${MOMENTS[x.moment]?.emoji ?? ""} ${esc(MOMENTS[x.moment]?.label ?? x.moment)} · ${esc(PLACE_LABEL[placeOf(x)])})`).join(", ")}${dups.length > 5 ? ` and ${dups.length - 5} more` : ""}</p>` : "";
    };
    d.querySelector("#a-title").oninput = showDups;
    showDups();
    const go = async () => {
      const t = d.querySelector("#a-title").value.trim(); if (!t) return;
      if (dupsOf(t).length && ackFor !== t) { ackFor = t; d.querySelector("#a-ok").textContent = "Add it anyway"; return; }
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

// ChatGPT closeout F04: after a save that failed, the screen shows each title only as last confirmed online in the SAME
// profile: a title deleted (or never confirmed) there leaves the screen, and after a profile replacement (or while it is
// being read again) the screen is left to that read; an old copy is never put back.
function restoreConfirmed(list, epoch) {
  if (epoch !== profile.epoch || profile.loading) return;
  for (const x of list) {
    const k = String(x.id), c = seen.get(`item:${k}`);
    if (c && !c.deleted) state.items.set(k, c.data); else state.items.delete(k);
  }
}

// P7-05b (T11, T6): an editor save with a correction or a length, as one operation (web/opsb.js planEditOp).
async function editOp(u, spec, others, epoch) {
  const key = String(u.id);
  const res = await editOperation({ call: (args) => opCall(args, epoch), id: u.id, spec, others, seen, opId: newOpId(spec.set ? "web:set" : "web:length"), source: SOURCE });
  if (res.status === "applied" || res.status === "duplicate") { render(); return true; }
  restoreConfirmed([u, ...others], epoch); render();
  toast(res.status === "refused" ? res.reason : res.status === "deleted" ? `${u.title} was deleted on another device.` : (profile.wireBlock ?? "Couldn't save; nothing was changed."));
  return false;
}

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
      ${EDIT_FIELDS[i.type].map(([k, l]) => `<div><label>${l}</label><input type="${num(k) ? "number" : "text"}" step="any"${k === "season" ? ' min="1" max="1000"' : ""} data-f="${k}" value="${esc(i[k] ?? "")}"></div>`).join("")}
      <div><label>Rating (1-5)</label><input type="number" min="1" max="5" data-f="rating" value="${esc(i.rating ?? "")}"></div>
      <div><label>By</label><input type="text" data-f="creator" value="${esc(i.creator ?? "")}"></div>
    </div>
    <label>Note</label><input type="text" data-f="note" maxlength="140" value="${esc(i.note ?? "")}">
    <label>Favourite quote</label><textarea data-f="quote" rows="2" maxlength="280">${esc(i.quote ?? "")}</textarea>
    <label>Cover image link</label><input type="text" data-f="coverUrl" value="${esc(i.coverUrl ?? "")}">
    <label>Tags <span class="faint">(commas between them; up to 8)</span></label><input type="text" data-tags maxlength="240" value="${esc(parseTags(typeof i.tags === "string" ? i.tags : null).join(", "))}">
    <div class="small faint" data-tagsover hidden></div>
    <div class="row chips" style="margin-top:4px">${TAG_STARTERS.map((t) => `<button type="button" class="chip" data-tagstart="${esc(t)}">#${esc(t)}</button>`).join("")}</div>
    ${lengthBlock(i)}
    ${historyBlock(i)}
    ${runsBlock(heroNow(), i.id, i.type)}
    <div class="dialog-actions">
      <button class="btn danger" id="e-del">Delete</button><span class="grow"></span>
      <button class="btn" id="e-cancel">Cancel</button><button class="btn primary" id="e-save">Save</button>
    </div>`,
  (d) => {
    d.querySelector("#e-cancel").onclick = () => d.close();
    // P7-05a3 (T7): a starter tag is added to (or taken out of) the tags field; nothing is saved until Save.
    const tagBox = d.querySelector("[data-tags]");
    // Leftovers pass 3 (D500): a tag past the 8th is not kept; say so instead of dropping it silently. (Counted here, not
    // in tags.js: the connector's tags.ts must stay an exact copy of that file.)
    const tagsExtra = (text) => Math.max(0, new Set(String(text).split(",").map(tagNorm).filter(Boolean)).size - TAG_MAX);
    const tagOver = d.querySelector("[data-tagsover]");
    const tagChips = () => {
      const cur = parseTags(tagBox.value); d.querySelectorAll("[data-tagstart]").forEach((b) => b.classList.toggle("on", cur.includes(b.dataset.tagstart)));
      const n = tagsExtra(tagBox.value); tagOver.hidden = n === 0;
      tagOver.textContent = n ? `Only the first ${TAG_MAX} tags are kept; ${n === 1 ? "the last one" : `the last ${n}`} won't be saved.` : "";
    };
    d.querySelectorAll("[data-tagstart]").forEach((b) => b.onclick = () => {
      const cur = parseTags(tagBox.value); const t = b.dataset.tagstart;
      if (!cur.includes(t) && cur.length >= TAG_MAX) { tagOver.hidden = false; tagOver.textContent = `Up to ${TAG_MAX} tags: take one out first.`; return; }
      tagBox.value = (cur.includes(t) ? cur.filter((x) => x !== t) : [...cur, t]).join(", "); tagChips();
    });
    tagBox.oninput = tagChips; tagChips();
    // P7-05a3/c closeout (F02, F04): what every control holds now (read at open and at Save), and the profile (account
    // and save history) this dialog was opened on.
    const readForm = () => ({
      f: Object.fromEntries([...d.querySelectorAll("[data-f]")].map((el) => [el.dataset.f, el.value.trim()])),
      fav: d.querySelector("[data-fav]").checked, tags: tagBox.value,
    });
    const before = readForm();
    const opened = { epoch: profile.epoch, user: state.session?.user?.id, key: String(i.id) };
    const now = () => editBase({ opened, epoch: profile.epoch, user: state.session?.user?.id, seen, loading: profile.loading || !state.loaded });
    d.querySelector("#e-del").onclick = async () => {
      if (!confirm(`Delete "${i.title}" and its history for good?`)) return;
      const ok = now();
      d.close();
      if (ok.refused) { toast(ok.refused.replace("saved", "deleted")); return; }
      await removeItem(i.id, opened.epoch);
    };
    d.querySelector("#e-save").onclick = async () => {
      const ok = now();
      if (ok.refused) { d.close(); toast(ok.refused); return; }
      const plan = planEdit({
        base: ok.base, before, after: readForm(), moments: MOMENTS, prefs: state.prefs,
        queueEnd: (moment, id) => Math.max(0, ...inMoment(moment, "UP_NEXT").filter((x) => String(x.id) !== String(id)).map((x) => x.queueOrder)) + 1,
      });
      if (plan.refused) { toast(plan.refused); return; }
      // P7-05b (T6): your own length typed in hours and minutes, or "Clear mine".
      const lenH = d.querySelector('[data-len="h"]').value, lenM = d.querySelector('[data-len="m"]').value;
      const typedLen = typedMinutes(lenH, lenM);
      const lenClear = d.querySelector('[data-len="clear"]')?.checked === true;
      if (typedLen != null && !(Number.isInteger(typedLen) && typedLen >= 1 && typedLen <= MAX_LENGTH_MINUTES)) { toast("That length isn't a sensible length (1 minute to 2000 hours)."); return; }
      const lengthAsk = lenClear ? { clear: true } : typedLen != null ? { minutes: typedLen } : null;
      d.close();
      if (!plan.changed && !lengthAsk) return;
      const u = plan.item;
      const list = [u, ...(plan.becomesActive ? demoteOthers(u) : [])];
      // The screen keeps any +1 still being saved; only the edited fields change there.
      list.forEach((x) => state.items.set(String(x.id), shownAfterEdit(state.items.get(String(x.id)), confirmedOf(x), x)));
      render();
      // P7-05b (T11, T6): a changed progress field (a correction, SET) or a length goes as ONE operation with an id, planned
      // on the title as it is online (re-planned if it changed meanwhile); other edits stay a merge, as before.
      const spec = editSpec(ok.base, u, lengthAsk);
      const saved = needsOp(spec) ? await editOp(u, spec, list.slice(1), opened.epoch) : await save("item", list.map((x) => ({ id: x.id, data: x })), { epoch: opened.epoch });
      // B17 closeout F04: the finish only follows when the other changes were saved; otherwise nothing is finished.
      if (plan.finishing && !saved) { toast(`Your changes couldn't be saved, so ${u.title} was not marked finished. Nothing else changed.`); return; }
      if (plan.finishing) await finish(u.id, null, null, null, opened.epoch); else if (saved) toast("Saved ✓");
    };
  });
}

// P7-05a (T15): the title's sessions, newest first (read only).
function historyBlock(i) {
  const list = sessionsOf([...state.logs.values()], i.id);
  if (!list.length) return `<label>History</label><p class="faint small" style="margin:0">No sessions yet.</p>`;
  const tz = state.status?.timeZone || Intl.DateTimeFormat().resolvedOptions().timeZone;
  return `<label>History · ${list.length} session${list.length === 1 ? "" : "s"}</label><div class="history"><table>${list.slice(0, 30).map((l) => `<tr>
    <td class="small faint">${esc(new Date(l.at).toLocaleString(undefined, { day: "numeric", month: "short", year: "numeric", hour: "2-digit", minute: "2-digit", timeZone: zoneAt(state.zones, l.at, tz) }))}</td>
    <td class="small">${esc(sessionText(l))}</td></tr>`).join("")}</table>${list.length > 30 ? `<p class="faint small">and ${list.length - 30} older</p>` : ""}</div>`;
}

// B17: memQuote (a cleared quote stores "" so the removal syncs) lives in edit.js.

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
    // Closeout (F04): the finish belongs to the profile (account and save history) this dialog was opened on.
    const opened = { epoch: profile.epoch, user: state.session?.user?.id, key: String(id) };
    d.querySelector("#f-cancel").onclick = () => d.close();
    d.querySelector("#f-ok").onclick = async () => {
      const r = d.querySelector("#f-rating").value; const n = d.querySelector("#f-note").value.trim(); const q = d.querySelector("#f-quote").value.trim();
      const ok = editBase({ opened, epoch: profile.epoch, user: state.session?.user?.id, seen, loading: profile.loading || !state.loaded });
      d.close();
      if (ok.refused) { toast(ok.refused); return; }
      await finish(id, r ? Number(r) : null, n || null, q || null, opened.epoch);
    };
  });
}

// P7-05e (T25, D758): "Log time": a session with how long it took (1 to 1440 minutes), like log_progress with minutes.
// Games: the hours played go up by that time. Others: how far you got (default the usual step) plus the time.
const TIME_UNIT = { AUDIOBOOK: "Chapters", MANGA: "Chapters", EBOOK: "Percent read", ANIME: "Episodes", SERIES: "Episodes" };
function timeDialog(id) {
  const i = state.items.get(String(id)); if (!i || setAside(i)) return;
  const game = i.type === "GAME";
  dialog(`<h2>⏱ Log time: ${esc(i.title)}</h2>
    <label>How long? (minutes)</label><input type="number" id="t-min" min="1" max="${MAX_REPORTED_MINUTES}" step="1" inputmode="numeric">
    ${game ? `<p class="small muted">The hours played go up by this time.</p>` : `<label>${TIME_UNIT[i.type]}</label><input type="number" id="t-amount" min="1" step="1" value="${defaultStep(i.type)}" inputmode="numeric">`}
    <div class="dialog-actions"><button class="btn" id="t-cancel">Cancel</button><button class="btn primary" id="t-ok">Log</button></div>`,
  (d) => {
    // Like Finish (closeout F04): the session belongs to the profile this dialog was opened on.
    const opened = { epoch: profile.epoch, user: state.session?.user?.id, key: String(id) };
    d.querySelector("#t-cancel").onclick = () => d.close();
    d.querySelector("#t-ok").onclick = async () => {
      const minutes = Number(d.querySelector("#t-min").value);
      const amount = game ? minutes / 60 : Number(d.querySelector("#t-amount").value);
      if (!Number.isInteger(minutes) || minutes < 1 || minutes > MAX_REPORTED_MINUTES) { toast(`Type whole minutes from 1 to ${MAX_REPORTED_MINUTES}.`); return; }
      if (!game && !(Number.isInteger(amount) && amount >= 1 && amount <= MAX_STEP)) { toast(`Type a whole number from 1 to ${MAX_STEP}.`); return; }
      const ok = editBase({ opened, epoch: profile.epoch, user: state.session?.user?.id, seen, loading: profile.loading || !state.loaded });
      d.close();
      if (ok.refused) { toast(ok.refused); return; }
      await plusOne(id, { amount, minutes, epoch: opened.epoch });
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
      localStorage.setItem(SignIn.PENDING_KEY, email);
      localStorage.setItem(SignIn.PENDING_AT_KEY, String(Date.now()));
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
    document.getElementById("back").onclick = () => { clearPending(); renderLogin(); };
  }
}

// ------------------------------------------------------------------ events

document.addEventListener("click", async (e) => {
  const t = e.target.closest("button, [data-edit]"); if (!t) return;
  const d = t.dataset;
  try {
    if (d.tab) { state.tab = d.tab; state.tabChosen = true; if (d.tab === "settings") await loadKeys(); render(); }
    else if (d.libview) { state.lib.view = d.libview; render(); }
    else if (d.libplace) { state.lib.places = toggle(state.lib.places, d.libplace); render(); }
    else if (d.libtype) { state.lib.types = toggle(state.lib.types, d.libtype); render(); }
    else if (d.liblen) { state.lib.lengths = toggle(state.lib.lengths, d.liblen); render(); }
    else if (d.statsp) { state.statsPeriod = d.statsp; render(); }
    else if (d.skin) { Skin.apply(Skin.choose(d.skin)); render(); }
    else if (d.heroevents !== undefined) { state.heroAllEvents = !state.heroAllEvents; render(); }
    else if (d.fame !== undefined) { state.fameMoment = d.fame && d.fame !== state.fameMoment ? d.fame : null; render(); }
    else if (t.id === "whatnow") whatNowDialog();
    else if (d.libplatform) { state.lib.platforms = toggle(state.lib.platforms, d.libplatform); render(); }
    else if (d.libtag) { state.lib.tags = toggle(state.lib.tags, d.libtag); render(); }
    else if (d.libfav) { state.lib.favoritesOnly = !state.lib.favoritesOnly; render(); }
    else if (d.back) await backToUpNext(d.back);
    else if (d.plus) await plusOne(d.plus);
    else if (d.time) timeDialog(d.time);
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

const toggle = (list, v) => (list.includes(v) ? list.filter((x) => x !== v) : [...list, v]);

document.addEventListener("change", async (e) => {
  const el = e.target;
  if (el.id === "lib-moment") { state.lib.moment = el.value || null; render(); return; }
  if (el.id === "lib-sort") { state.lib.sort = el.value; render(); return; }
  if (!el.dataset.pref) return;
  const k = el.dataset.pref, kind = el.dataset.kind;
  const v = kind === "bool" ? el.value === "true" : kind === "number" ? Math.round(Number(el.value)) : el.value.trim();
  state.prefs = { ...state.prefs, [k]: v };
  await save("prefs", [{ id: "main", data: state.prefs }]);
  toast("Saved ✓ Your phone picks it up in a moment.");
});

// ------------------------------------------------------------------ start

// Review F1: while a sign-in link's account is being checked, auth events wait (nothing loads or goes live for it).
let authHeld = null;
sb.auth.onAuthStateChange((event, session) => {
  if (authHeld) { authHeld.last = [event, session]; return; }
  onAuth(event, session);
});
function onAuth(event, session) {
  const was = state.session?.user?.id;
  state.session = session;
  if (!session) { if (channel) sb.removeChannel(channel); channel = null; const p = localStorage.getItem(SignIn.PENDING_KEY); renderLogin(p || undefined); return; }
  clearPending();
  if (session.user.id !== was) { state.loaded = false; loadAll().finally(() => { state.loaded = true; render(); }); goLive(); }
  else if (event === "TOKEN_REFRESHED") sb.realtime.setAuth(session.access_token);
}

function clearPending() { localStorage.removeItem(SignIn.PENDING_KEY); localStorage.removeItem(SignIn.PENDING_AT_KEY); }

// P7-09f (D715): a sign-in link's session (in the address's #fragment) is taken only for a sign-in started in this
// browser within the hour, for that same email, while signed out. The tokens never stay in the address bar.
async function takeLinkSession() {
  const link = SignIn.readLinkHash(location.hash);
  if (!link) return;
  history.replaceState(null, "", location.pathname + location.search);
  const { data: { session: current } } = await sb.auth.getSession();
  const d = SignIn.decide({ link, pendingEmail: localStorage.getItem(SignIn.PENDING_KEY), pendingAt: localStorage.getItem(SignIn.PENDING_AT_KEY), now: Date.now(), signedIn: !!current });
  if (!d.accept) { toast(SignIn.REFUSED_TEXT[d.why] || SignIn.REFUSED_TEXT.link_error); return; }
  const pendingEmail = localStorage.getItem(SignIn.PENDING_KEY);
  authHeld = { last: null };
  let ok = false;
  try {
    const { data, error } = await sb.auth.setSession({ access_token: link.access_token, refresh_token: link.refresh_token });
    if (error) { toast("That sign-in link didn't work. Send a new one."); return; }
    // Review F1: the server's answer decides, not the link's own words: another account is signed out here at once.
    ok = SignIn.sameAccount(data?.user, pendingEmail, link.access_token);
    if (!ok) { await sb.auth.signOut({ scope: "local" }); toast(SignIn.REFUSED_TEXT.other_email); }
  } catch {
    // Fix check: a damaged link token makes the library throw; the page must still start (login screen, plain message).
    toast("That sign-in link didn't work. Send a new one.");
  } finally {
    const last = authHeld.last;
    authHeld = null;
    if (ok && last) onAuth(...last);
  }
}
await takeLinkSession();

const { data: { session } } = await sb.auth.getSession();
if (!session) renderLogin(localStorage.getItem(SignIn.PENDING_KEY) || undefined);
