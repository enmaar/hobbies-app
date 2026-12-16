// P7-05a3/c ChatGPT closeout (F02, F03, F04): how the web title editor turns what you changed into a safe edit.
// Kept out of app.js (which needs a browser) so CI runs these exact functions against a real database
// (supabase/tests/p705a3-closeout-db.test.mjs).
// - F02: an edit is built only from the controls you actually changed: the dialog remembers what every control held
//   when it opened, and a field you didn't touch is never written (a missing field never becomes null, 0 or 1).
// - F03: the edit is put on the title as last CONFIRMED online (the save base), never on the screen's copy, which may
//   hold a +1 that is still being saved: that +1 stays its own operation (one step, one session).
// - F04: Save and Delete only work on the profile (account and save history) the dialog was opened on, and only for a
//   title that still exists there; a stale dialog never creates, changes or deletes anything in a newer profile.
import { placeOf, withPlace, refusesPlace, offText } from "./places.js";
import { parse as parseTags, withTags } from "./tags.js";

/** The text fields the editor shows (besides title, moment, type and place). */
const TEXTS = ["note", "creator", "coverUrl", "seasonEpisodes"];
const ZERO_WHEN_EMPTY = ["chapter", "percent", "hoursPlayed", "episode"];
/** D521: what the editor says when a season below 1 is typed (nothing is saved). */
export const SEASON_REFUSED = "Season must be between 1 and 1000.";

/**
 * What the editor's controls hold for title [i] when it opens (the same text each control shows): `f` the fields by
 * name (trimmed text, as read back from the control), `fav` the favourite box, `tags` the tags box. app.js reads the
 * real controls at open and at Save; tests use this.
 */
export function formOf(i, fields) {
  const f = { title: String(i.title ?? "").trim(), moment: i.moment ?? "", type: i.type ?? "", place: placeOf(i) };
  for (const k of [...fields, "rating", "creator", "note", "quote", "coverUrl"]) f[k] = String(i[k] ?? "").trim();
  return { f, fav: i.favorite === true, tags: parseTags(typeof i.tags === "string" ? i.tags : null).join(", ") };
}

/** B17: a quote is only written once set; clearing a set quote stores "" so the removal syncs (blank = no quote). */
export function memQuote(quote, cur) {
  if (quote == null) return {};
  const q = String(quote).trim().slice(0, 280);
  if (q) return { quote: q };
  return cur && cur.quote != null ? { quote: "" } : {};
}

/**
 * The edit for [base] (the title as last confirmed online) from the controls at open ([before]) and at Save ([after]).
 * - moments: { [moment]: { types: [...], label } }; prefs: the profile's settings (switched-off moments);
 * - queueEnd(moment, id): the queue place at the end of that moment's Up next.
 * Returns { refused: text } or { item, finishing, becomesActive, changed } (changed = false when nothing was edited).
 */
export function planEdit({ base, before, after, moments, prefs, queueEnd, now = Date.now() }) {
  const touched = (k) => before.f[k] !== after.f[k];
  const u = { ...base };
  let changed = false;
  for (const k of Object.keys(after.f)) {
    if (k === "place" || !touched(k)) continue;
    const v = after.f[k];
    changed = true;
    if (["title", "moment", "type"].includes(k)) { if (v) u[k] = v; continue; }
    if (k === "quote") { Object.assign(u, memQuote(v, base)); continue; }
    if (TEXTS.includes(k)) { u[k] = v || null; continue; }
    if (v === "") { u[k] = ZERO_WHEN_EMPTY.includes(k) ? 0 : k === "season" ? 1 : null; continue; }
    const n = Number(v);
    // D521: a season is 1 to 1000 (a season of 0 or less used to stop the phone's reward round, D520; 1000 = the phone's season bound).
    if (k === "season" && !(Math.round(n) >= 1 && Math.round(n) <= 1000)) return { refused: SEASON_REFUSED };
    u[k] = k === "hoursPlayed" ? n : Math.round(n);
  }
  if ((touched("moment") || touched("type")) && !moments[u.moment].types.includes(u.type)) u.type = moments[u.moment].types[0];
  // P4-03 (D104): never a pick or Up next in a switched-off moment, never moved to Archived by hand; a title that leaves
  // its moment leaves the Archived shelf too (it becomes Paused there, as on the phone).
  const was = placeOf(base);
  const asked = touched("place") && after.f.place ? after.f.place : null;
  const wanted = asked ?? (was === "ARCHIVED" && u.moment !== base.moment ? "PAUSED" : was);
  if ((wanted !== was || u.moment !== base.moment) && refusesPlace(prefs, u.moment, wanted)) return { refused: offText(moments[u.moment].label) };
  if (asked && asked !== was) { withPlace(u, base, asked); changed = true; }
  else if (u.moment !== base.moment && was === "ARCHIVED") u.shelf = "";
  // P7-05a3 (T7): tags are written only when they changed, always as the phone's one text ("" clears; a title that never
  // had tags and gets none stays without the field). Two edits at once: the last one wins, as for any field. Tags that
  // aren't text (another client's list) are left as they are unless you type new ones.
  const tagsNow = parseTags(after.tags);
  if (tagsNow.join(",") !== parseTags(before.tags).join(",")) { u.tags = withTags(base, tagsNow).tags; changed = true; }
  // B18: un-favouriting stores false (not nothing) so the change syncs.
  if (after.fav !== before.fav) { u.favorite = after.fav; changed = true; }
  // B17: choosing "Finished" here goes through the one completion path (FINISH log, next pick, finished once).
  const finishing = u.status === "FINISHED" && base.status !== "FINISHED";
  if (finishing) u.status = base.status;
  // Dates and the queue place follow only a real change of status or moment (never written for an untouched title).
  if (u.status !== "FINISHED" && base.status === "FINISHED") u.finishedAt = null;
  if (u.status === "ACTIVE" && base.status !== "ACTIVE") u.startedAt ??= now;
  // B18: a title that joins Up next (from Someday, Paused, another moment...) goes to the end of the queue.
  if (u.status === "UP_NEXT" && (base.status !== "UP_NEXT" || u.moment !== base.moment)) u.queueOrder = queueEnd(u.moment, u.id);
  const becomesActive = u.status === "ACTIVE" && (base.status !== "ACTIVE" || u.moment !== base.moment);
  return { item: u, finishing, becomesActive, changed: changed || finishing };
}

/**
 * F04: what a dialog opened at [opened] ({ epoch, user, key }) may still change now (loading: the page is reading the
 * profile again, so its confirmed copies are not complete yet). The write itself is also bound to opened.epoch
 * (profile.js write). Returns { refused: text } or
 * { base }: the title as last confirmed online in the SAME profile (account and save history).
 */
export function editBase({ opened, epoch, user, seen, loading = false }) {
  if (opened.epoch !== epoch || opened.user !== user) return { refused: "Your online profile changed while this was open, so nothing was saved. Open the title again." };
  if (loading) return { refused: "Your online profile is still loading, so nothing was saved. Try again in a moment." };
  const conf = seen.get(`item:${opened.key}`);
  if (!conf || conf.deleted) return { refused: "That title was deleted on another device, so nothing was saved." };
  return { base: conf.data };
}

/** The display copy after an edit: the screen's title (with any +1 still being saved) plus only the edited fields. */
export function shownAfterEdit(shown, base, edited) {
  if (!shown) return edited;
  const out = { ...shown };
  for (const k of new Set([...Object.keys(base), ...Object.keys(edited)])) if (JSON.stringify(base[k]) !== JSON.stringify(edited[k])) out[k] = edited[k];
  return out;
}
