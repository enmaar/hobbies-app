// @ts-nocheck: exact copy of web/opsb.js (imports end in .ts; checked by scripts/web-parity-check.mjs), for the Claude connector (P7-05e, D756).
// P7-05b (Wave B, D465): the phone's operation rules the web version did not have yet, as pure functions.
// - Undo of the last +1 (B04a/B04b, T10): ProgressRules.undo + threeWay. The +1's fields go back only if nothing changed
//   them since (a newer change wins), and its session is removed in the SAME request (atomic, with an operation id).
// - A correction typed in (SET, T11): the phone's OpReplay "SET" rule. When any progress field is edited, all progress
//   fields of the edit are set on the title as it is online (the latest correction wins, as on the phone).
// - Your own length (T6): LengthEstimate.manual / clearManual, with a shape check so the web never writes a `length`
//   the phone can't read.
// - Top of Up next (T12, DEFERRED B17): the new front place plus a "witness" (the current front title, written back
//   unchanged with its change number), so two clients putting a title at the top in the same seconds can't both win.
// Checked against the phone's real code with the shared cases in test-fixtures/p7-05b/ (P705bFixtureTest,
// scripts/web-parity-check.mjs) and on a real database (supabase/tests/p705b-db.test.mjs). Pure: no saving, no clock
// (the database call is passed in).
import { runOperation, mergeWrite } from "./syncwrite.ts";

/** ProgressFields.NAMES: the fields only progress operations change. */
export const PROGRESS = ["chapter", "minutesLeft", "hoursPlayed", "percent", "season", "episode", "lastActivityAt", "achievementPct"];
/** The phone's Undo window (Repository.undoLast): 5 minutes. */
export const UNDO_MS = 5 * 60_000;
/** LengthEstimate.MAX_MINUTES: 2000 hours. */
export const MAX_LENGTH_MINUTES = 2000 * 60;

/** A JSON value with its object keys sorted, so two equal values always have the same text. Missing = null. */
export function canon(v) {
  if (v === undefined) return "null";
  if (v === null || typeof v !== "object") return JSON.stringify(v);
  if (Array.isArray(v)) return `[${v.map(canon).join(",")}]`;
  return `{${Object.keys(v).sort().filter((k) => v[k] !== undefined).map((k) => `${JSON.stringify(k)}:${canon(v[k])}`).join(",")}}`;
}
const same = (a, b) => canon(a) === canon(b);

/**
 * ProgressRules.threeWay: the fields that differ between [base] and [target] are set on [cur], but only if [cur] still
 * holds [base]'s value for each of them. Null when one of them changed meanwhile (or the ids differ).
 */
export function threeWay(base, target, cur) {
  if (String(base?.id) !== String(cur?.id) || String(target?.id) !== String(cur?.id)) return null;
  const keys = [...new Set([...Object.keys(base), ...Object.keys(target)])];
  const changed = keys.filter((k) => !same(target[k], base[k]));
  if (changed.some((k) => !same(cur[k], base[k]))) return null;
  const out = { ...cur };
  for (const k of changed) { if (target[k] === undefined) delete out[k]; else out[k] = target[k]; }
  return out;
}

/**
 * ProgressRules.undo for the web: [undo] = { before, after, logId } of a +1 made on this page; [logLive] = its session is
 * still online. Returns { after } (the title to write) or { refused: NOT_FOUND | NOTHING_TO_UNDO | STALE }.
 */
export function planUndo(cur, undo, logLive) {
  if (!cur) return { refused: "NOT_FOUND" };
  if (!logLive) return { refused: "NOTHING_TO_UNDO" };
  const after = undo?.after;
  if (!after || !undo.before) return { refused: "NOTHING_TO_UNDO" };
  // A newer title change (finished, put on hold, made the pick, moved to another moment) also wins.
  if (cur.status !== after.status || cur.moment !== after.moment) return { refused: "STALE" };
  const back = threeWay(after, undo.before, cur);
  return back ? { after: back } : { refused: "STALE" };
}

/** Whether a +1 made at [at] can still be undone at [now] (the phone's 5 minutes; a clock set back never extends it). */
export const undoOpen = (at, now) => typeof at === "number" && now - at >= 0 && now - at <= UNDO_MS;

/**
 * The progress fields of a title, as the phone's ProgressFields of the decoded title: a missing field takes the phone's
 * default (chapter 0, hours 0, percent 0, season 1, episode 0; the others none), never a `null` the phone can't read.
 */
const PROGRESS_DEFAULT = { chapter: 0, minutesLeft: null, hoursPlayed: 0, percent: 0, season: 1, episode: 0, lastActivityAt: null, achievementPct: null };
export const progressOf = (i) => Object.fromEntries(PROGRESS.map((k) => [k, i?.[k] ?? PROGRESS_DEFAULT[k]]));
/** Whether an edit from [base] to [edited] changes any progress field. */
export const progressChanged = (base, edited) => !same(progressOf(base), progressOf(edited));

/**
 * OpReplay "SET": every progress field of [set] put on [cur] (the title as it is online now). A field the phone leaves
 * null stays out of the row when [cur] doesn't have it either (no new `null` keys on an old title).
 */
export function applySet(cur, set) {
  const out = { ...cur };
  const s = progressOf(set);
  for (const k of PROGRESS) {
    const v = s[k];
    if (v === null && !(k in cur)) continue;
    out[k] = v;
  }
  return out;
}

/**
 * One editor save planned on the title as it is online now ([cur]), the web's twin of the phone's edit screen:
 * - [changes]: the plain fields you edited (key -> new value; a missing value removes the field), put on [cur] like the
 *   server's merge does (newer changes to other fields stay);
 * - [set]: the edited title's progress fields (or null when none was edited), applied as a SET;
 * - [length]: { minutes } for your own length, { clear: true } for "Clear mine", or null; worked out on [cur]'s length,
 *   so a look-up that arrived meanwhile is kept in `found`.
 * Returns { after } or { refused: text }.
 */
export function planEditOp(cur, { changes = {}, set = null, length = null, now }) {
  if (!cur) return { refused: "That title was deleted on another device, so nothing was saved." };
  // ChatGPT closeout F05: a correction the phone couldn't read back (a number too big for it, not whole, or empty) is
  // never written: the whole title would become unreadable there.
  if (set && !progressOk(set)) return { refused: NOT_STORABLE };
  let out = { ...cur };
  for (const [k, v] of Object.entries(changes)) { if (v === undefined) delete out[k]; else out[k] = v; }
  if (set) out = applySet(out, set);
  if (length) {
    const prev = cur.length;
    if (prev != null && !lengthOk(prev)) return { refused: "This title's length can only be changed on your phone." };
    if (length.clear && prev?.source !== "manual") {
      // ChatGPT closeout F01: "Clear mine" is worked out on the length as it is online NOW. When your own length is
      // already gone there (another page or the phone cleared it, maybe a new look-up arrived since), there is nothing
      // of yours to clear: the length online is kept as it is, never turned into "unknown".
      if (!Object.keys(changes).length && !set) return { refused: CLEARED_ELSEWHERE };
    } else {
      const next = length.clear ? clearManual(prev) : manualLength(length.minutes, now, prev);
      if (next == null || !lengthOk(next)) return { refused: "That length isn't a sensible length (1 minute to 2000 hours)." };
      out.length = next;
    }
  }
  return { after: out };
}
export const CLEARED_ELSEWHERE = "Your own length was already cleared on another device, so nothing changed.";
export const NOT_STORABLE = "That number is too big or not a whole number, so nothing was saved.";

/**
 * Whether a correction's progress fields are what the phone's title holds (Item: chapter, percent, season, episode are
 * Int; minutesLeft, achievementPct Int or none; hoursPlayed a Double; lastActivityAt a Long or none). Checked against the
 * phone's real decoding with the "progress" cases in test-fixtures/p7-05b (P705bFixtureTest.progressShapeIsSafe).
 */
export function progressOk(set) {
  const s = progressOf(set);
  return isInt(s.chapter) && isInt(s.percent) && isInt(s.season) && isInt(s.episode) && intOrNull(s.minutesLeft)
    && intOrNull(s.achievementPct) && typeof s.hoursPlayed === "number" && Number.isFinite(s.hoursPlayed)
    && (s.lastActivityAt == null || isLong(s.lastActivityAt));
}

// ------------------------------------------------------------------ lengths (LengthEstimate)

const INT_MIN = -2147483648, INT_MAX = 2147483647;
const isInt = (v) => typeof v === "number" && Number.isInteger(v) && v >= INT_MIN && v <= INT_MAX;
const isLong = (v) => typeof v === "number" && Number.isSafeInteger(v);
const intOrNull = (v) => v == null || isInt(v);
const LENGTH_KEYS = new Set(["minutes", "low", "high", "source", "confidence", "at", "ongoing", "note", "episodes", "planned", "episodeMinutes", "chapters", "found"]);

/**
 * Whether [l] is a `length` the phone reads (Item.length: LengthEstimate, decoded strictly; a wrong type makes the whole
 * title unreadable there). Unknown keys are refused too, so the web never writes anything the phone would drop.
 */
export function lengthOk(l, nested = false) {
  if (l === null || typeof l !== "object" || Array.isArray(l)) return false;
  for (const k of Object.keys(l)) if (!LENGTH_KEYS.has(k)) return false;
  if (l.minutes !== undefined && !isInt(l.minutes)) return false;
  if (!intOrNull(l.low) || !intOrNull(l.high) || !intOrNull(l.planned) || !intOrNull(l.episodeMinutes) || !intOrNull(l.chapters)) return false;
  if (l.source !== undefined && typeof l.source !== "string") return false;
  if (l.confidence !== undefined && typeof l.confidence !== "string") return false;
  if (l.at !== undefined && !isLong(l.at)) return false;
  if (l.ongoing != null && typeof l.ongoing !== "boolean") return false;
  if (l.note != null && typeof l.note !== "string") return false;
  if (l.episodes != null && !(Array.isArray(l.episodes) && l.episodes.every(isInt))) return false;
  if (l.found != null && (nested || !lengthOk(l.found, true))) return false;
  return true;
}

/** Drops unset parts (null / undefined), as the phone writes a LengthEstimate (encodeDefaults off, no explicit nulls). */
function tidy(o) {
  const out = {};
  for (const [k, v] of Object.entries(o)) if (v !== null && v !== undefined) out[k] = v;
  return out;
}

/**
 * LengthEstimate.manual: your own length (whole minutes, 1 to 2000 hours) or null. What the source knows besides the
 * length (aired / planned episodes, minutes per episode, chapters, "still running") is kept, and the look-up it overrides
 * is remembered in `found` for "Clear mine". [prev] must already be a readable length (lengthOk) or null.
 */
export function manualLength(minutes, now, prev = null) {
  if (!(isInt(minutes) && minutes >= 1 && minutes <= MAX_LENGTH_MINUTES)) return null;
  const p = prev ?? null;
  const src = typeof p?.source === "string" ? p.source : "";
  const lookUp = src === "manual" ? (p.found ?? null) : src.trim() !== "" ? p : null;
  return tidy({
    minutes, source: "manual", confidence: "HIGH", at: now,
    ongoing: p?.ongoing ?? null, episodes: p?.episodes ?? null, planned: p?.planned ?? null,
    episodeMinutes: p?.episodeMinutes ?? null, chapters: p?.chapters ?? null,
    found: lookUp ? (() => { const f = { ...lookUp }; delete f.found; return f; })() : null,
  });
}

/** LengthEstimate.clearManual ("Clear mine"): back to the look-up your length overrode, else unknown (CLEARED = {}). */
export function clearManual(cur) {
  if (cur && cur.source === "manual" && cur.found) return { ...cur.found };
  return {};
}

/** Whether a title's length is your own (LengthEstimate.isManual). */
export const isManualLength = (l) => !!l && typeof l === "object" && isInt(l.minutes) && l.minutes > 0 && l.source === "manual";

/** "h:mm"-free input: hours and minutes typed in the editor, as whole minutes (null when empty or not sensible). */
export function typedMinutes(hours, minutes) {
  const h = String(hours ?? "").trim(), m = String(minutes ?? "").trim();
  if (h === "" && m === "") return null;
  const hn = h === "" ? 0 : Number(h), mn = m === "" ? 0 : Number(m);
  if (!Number.isFinite(hn) || !Number.isFinite(mn) || hn < 0 || mn < 0) return NaN;
  return Math.round(hn * 60 + mn);
}

// ------------------------------------------------------------------ top of Up next (T12)

/**
 * Where a title put at the TOP of a moment's Up next goes, from that queue as last confirmed online ([queue]: the
 * moment's UP_NEXT titles, each { id, queueOrder, addedAt }): `queueOrder` one before the current front (never above -1:
 * the same rule as the server's demotion), and `witness` = the current front title's id, or, for an empty queue, the
 * moment's current pick ([pick], or null).
 * The witness is written back unchanged with its change number in the same request: if another client changed it
 * meanwhile (it put its own title in front and wrote the same witness), that number no longer matches, nothing is
 * written, and the page reads the profile again and plans once more.
 */
export function planTop(queue, pick = null) {
  const sorted = [...queue].sort((a, b) => a.queueOrder - b.queueOrder || (a.addedAt ?? 0) - (b.addedAt ?? 0));
  const front = sorted[0] ?? null;
  return { queueOrder: Math.min(0, front ? front.queueOrder : 0) - 1, witness: front ? String(front.id) : pick != null ? String(pick.id ?? pick) : null };
}

// ------------------------------------------------------------------ the editor's save as one operation

/**
 * What an editor save asks for, from the title as last confirmed online ([base]) and the edited copy ([edited], from
 * planEdit): the plain fields that changed, the progress fields when any of them changed (a SET), and the length ask.
 */
export function editSpec(base, edited, length = null) {
  const changes = {};
  for (const k of new Set([...Object.keys(base), ...Object.keys(edited)])) {
    if (PROGRESS.includes(k) || k === "length") continue;
    if (!same(base[k], edited[k])) changes[k] = edited[k];
  }
  return { changes, set: progressChanged(base, edited) ? progressOf(edited) : null, length };
}

/** Whether a save has to go as an operation (a correction or a length); a plain edit stays a merge (unchanged). */
export const needsOp = (spec) => spec.set != null || spec.length != null;

/** The operation's fixed request text (its id may only ever stand for this; web/syncwrite.js opHash). */
export const editIntent = (itemId, spec) => ({
  kind: spec.set ? "SET" : "LENGTH", itemId: String(itemId), changes: canon(spec.changes),
  set: spec.set ? canon(spec.set) : null, length: spec.length ? canon(spec.length) : null,
});

// ------------------------------------------------------------------ the operations themselves (app.js and the DB test run these)

/**
 * Undo of a +1 made on this page ([note] = { key, id, logId, before, after }), as one operation: the title's +1 fields put
 * back and its session deleted in ONE atomic request with the id [opId], planned on the title as last read ([seen]) and
 * again on a newer one if it changed meanwhile. The session must still be online as last read.
 */
export function undoOperation({ call, note, seen, opId, source = "web" }) {
  const logId = String(note.logId);
  return runOperation({
    // ChatGPT closeout F03: the session is checked by the database itself, in the same atomic request: it is first
    // written back exactly as last read, with its change number (a compare-and-set, like the top-of-queue witness), and
    // only then deleted. If it was deleted or changed anywhere after this page read it, that check fails and NOTHING is
    // written (title included). The answer is then "logchanged" (never planned again on an older view).
    call: async (args) => {
      const res = await call(args);
      if (res?.status === "applied" || res?.status === "duplicate") return res;
      const mine = (res?.results ?? []).find((r) => r?.kind === "log" && String(r.id) === logId && ["conflict", "deleted", "aside"].includes(r.status));
      return mine ? { ...res, status: "logchanged" } : res;
    },
    opId, intent: { kind: "UNDO", itemId: String(note.id), logId }, current: seen.get(`item:${note.key}`),
    plan: (cur) => {
      const log = seen.get(`log:${logId}`);
      const p = planUndo(cur, note, !!log && !log.deleted);
      if (p.refused) return { refused: p.refused };
      // A session this page could not hold exactly (fixed-up id, a number too big for JavaScript) can't be written back
      // unchanged, so it can't be checked: fail closed.
      if (!log.exact || log.rev == null) return { refused: "UNSURE" };
      return { writes: [{ kind: "item", id: note.key, data: p.after },
        { kind: "log", id: logId, mode: "replace", base_rev: log.rev, data: log.data },
        { kind: "log", id: logId, mode: "delete" }] };
    },
    source,
  });
}

/**
 * An editor save with a correction or a length ([spec] from editSpec) for title [id], as one operation; [others] are the
 * titles it moves in the same request (the old current pick going back to Up next), each a merge on its confirmed copy.
 */
// P7-05e review (F1): [intent] = the request as it was ASKED (the Claude connector passes its own), so a retry is known by
// what was asked, never by values read from the title meanwhile; the web keeps editIntent (default).
export function editOperation({ call, id, spec, others = [], seen, opId, source = "web", clock = Date.now, intent = null }) {
  const key = String(id);
  // Review A M1: each moved title's merge base is taken ONCE, with the change itself: a retry after a conflict then
  // still sends only what this save changed (status, queue place), never older values over a newer change elsewhere.
  const bases = new Map(others.map((x) => [String(x.id), seen.get(`item:${x.id}`)?.data ?? null]));
  return runOperation({
    call, opId, intent: intent ?? editIntent(id, spec), current: seen.get(`item:${key}`),
    plan: (cur) => {
      const p = planEditOp(cur, { ...spec, now: clock() });
      return p.refused ? { refused: p.refused } : { writes: [{ kind: "item", id: key, data: p.after }, ...others.map((x) => mergeWrite("item", bases.get(String(x.id)), x))] };
    },
    source,
  });
}
