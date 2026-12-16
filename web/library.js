// P7-05a (T2, T3, T4, T13): the phone's Library rules (LibraryQuery.kt, B18/B22) and duplicate check (QuickAdd.kt,
// B19), pure, for the web Library. Checked against the phone in CI (test-fixtures/p7-05a/web-cases.json).
// P7-05a2: the length filter and the Length sort use the phone's length rules (lengths.js).
import { placeOf } from "./places.js";
import { lengthGroup, totalMinutes } from "./lengths.js";
import { parse as parseTags } from "./tags.js";

/** The phone's Place order (Model.kt Place): the web calls the current pick ACTIVE. */
export const PLACE_ORDER = ["ACTIVE", "UP_NEXT", "SOMEDAY", "PAUSED", "CAUGHT_UP", "ABANDONED", "FINISHED", "ARCHIVED"];
export const MOMENT_ORDER = ["CAR", "QUICK", "KOBO", "DECK", "BIG_SCREEN", "BEDTIME"];
export const SORTS = { SMART: "Smart order", RECENT: "Recently active", ADDED: "Date added", TITLE: "Title A–Z", RATING: "Rating", LENGTH: "Length" };

const JAVA_SPACES = /[ \t\n\x0B\f\r]+/;
const MARKS = /\p{M}+/gu;

/** LibraryQuery.fold: accents and case ignored ("Pokémon" -> "pokemon"). */
export const fold = (s) => String(s ?? "").normalize("NFD").replace(MARKS, "").toLowerCase().trim();

const quoteText = (i) => (typeof i.quote === "string" && i.quote.trim() ? i.quote : null);

/** Every word appears in the title, creator, year, note, quote or tags. */
export function matches(i, words) {
  if (!words.length) return true;
  const hay = fold([i.title, i.creator, i.year, i.note, quoteText(i)].filter((x) => x != null).map(String).concat(parseTags(i.tags)).join(" "));
  return words.every((w) => hay.includes(w));
}

/** Platform of a title (LibraryQuery.platform). */
export function platform(i) {
  const s = i.linkSource;
  if (s == null || s === "") return "Not linked";
  return { steam: "Steam", psn: "PlayStation", anilist: "AniList", trakt: "Trakt", listen: "Listen" }[s] ?? s[0].toUpperCase() + s.slice(1);
}

/** The platforms that occur in [items], "Not linked" last (LibraryQuery.platforms; the filter chips). */
export function platforms(items) {
  const all = [...new Set(items.map(platform))];
  return all.sort((a, b) => ((a === "Not linked") - (b === "Not linked")) || (a < b ? -1 : a > b ? 1 : 0));
}

/**
 * LibraryQuery.apply. f = { text, moment (null = all; ignored while searching), places [], types [], lengths [], platforms [],
 * tags [], favoritesOnly, sort }. AND between groups, OR inside one.
 */
export function apply(all, f) {
  const words = fold(f.text ?? "").split(JAVA_SPACES).filter(Boolean);
  const searching = String(f.text ?? "").trim() !== "";
  const has = (a) => Array.isArray(a) && a.length > 0;
  const out = all.filter((i) =>
    (searching || f.moment == null || i.moment === f.moment) &&
    matches(i, words) &&
    (!has(f.places) || f.places.includes(placeOf(i))) &&
    (!has(f.types) || f.types.includes(i.type)) &&
    (!has(f.lengths) || f.lengths.includes(lengthGroup(i))) &&
    (!has(f.platforms) || f.platforms.includes(platform(i))) &&
    (!has(f.tags) || parseTags(i.tags).some((t) => f.tags.includes(t))) &&
    (!f.favoritesOnly || i.favorite === true));
  return sort(out, f.sort ?? "SMART");
}

/** Java's String.CASE_INSENSITIVE_ORDER (the phone's title order). */
function upper1(c) { const u = c.toUpperCase(); return u.length === 1 ? u : c; }
function lower1(c) { const l = c.toLowerCase(); return l.length === 1 ? l : c; }
export function caseInsensitive(a, b) {
  const n = Math.min(a.length, b.length);
  for (let k = 0; k < n; k++) {
    let c1 = a[k], c2 = b[k];
    if (c1 === c2) continue;
    c1 = upper1(c1); c2 = upper1(c2);
    if (c1 === c2) continue;
    c1 = lower1(c1); c2 = lower1(c2);
    if (c1 !== c2) return c1.charCodeAt(0) - c2.charCodeAt(0);
  }
  return a.length - b.length;
}
const num = (v) => (typeof v === "number" ? v : v == null ? 0 : Number(v) || 0);
// Ids are compared as exact numbers: a page only ever holds safe ids (ids.js), but BigInt keeps the order exact anyway.
const byId = (a, b) => { const x = BigInt(String(a.id)), y = BigInt(String(b.id)); return x < y ? -1 : x > y ? 1 : 0; };
const byTitle = (a, b) => caseInsensitive(String(a.title ?? ""), String(b.title ?? "")) || byId(a, b);
const recent = (i) => Math.max(num(i.lastActivityAt), num(i.finishedAt), num(i.startedAt), num(i.addedAt));
const cmp = (x, y) => (x < y ? -1 : x > y ? 1 : 0);

export function sort(items, s) {
  const list = [...items];
  const place = (i) => PLACE_ORDER.indexOf(placeOf(i));
  const mo = (i) => MOMENT_ORDER.indexOf(i.moment);
  switch (s) {
    case "RECENT": return list.sort((a, b) => cmp(recent(b), recent(a)) || byTitle(a, b));
    case "ADDED": return list.sort((a, b) => cmp(num(b.addedAt), num(a.addedAt)) || byTitle(a, b));
    case "TITLE": return list.sort(byTitle);
    // Rated titles first (5 -> 1), unrated after them.
    case "RATING": return list.sort((a, b) => cmp(num(b.rating), num(a.rating)) || byTitle(a, b));
    // Shortest first, unknown lengths last.
    case "LENGTH": return list.sort((a, b) => cmp(totalMinutes(a) ?? 2147483647, totalMinutes(b) ?? 2147483647) || byTitle(a, b));
    default: {
      const nowOrNext = (i) => ["ACTIVE", "UP_NEXT"].includes(placeOf(i));
      const upNext = (i) => placeOf(i) === "UP_NEXT";
      return list.sort((a, b) => cmp(place(a), place(b))
        || cmp(nowOrNext(a) ? mo(a) : 0, nowOrNext(b) ? mo(b) : 0)
        || cmp(upNext(a) ? num(a.queueOrder) : 0, upNext(b) ? num(b.queueOrder) : 0)
        || cmp(upNext(a) ? num(a.addedAt) : 0, upNext(b) ? num(b.addedAt) : 0)
        || cmp(placeOf(b) === "FINISHED" ? num(b.finishedAt) : recent(b), placeOf(a) === "FINISHED" ? num(a.finishedAt) : recent(a))
        || cmp(mo(a), mo(b)) || byTitle(a, b));
    }
  }
}

/** What an empty result says (LibraryQuery.emptyText). */
export function emptyText(f, libraryEmpty) {
  const only = (p) => Array.isArray(f.places) && f.places.length === 1 && f.places[0] === p;
  const count = ["places", "types", "lengths", "platforms", "tags"].reduce((n, k) => n + (f[k]?.length ?? 0), 0) + (f.favoritesOnly ? 1 : 0);
  if (libraryEmpty) return "Nothing here yet. Add a title or paste a whole list.";
  if (String(f.text ?? "").trim()) return `Nothing matches “${String(f.text).trim()}” in any moment.`;
  if (only("SOMEDAY")) return "Your Someday list is empty. Save titles here that you don't want in Up next yet.";
  if (only("ABANDONED")) return "Nothing abandoned. Good taste, or great patience.";
  if (only("PAUSED")) return "Nothing paused. Pause something from its page.";
  if (only("CAUGHT_UP")) return "Nothing caught up. When you reach the newest chapter or episode of something still running, it can wait here.";
  if (only("FINISHED")) return "Nothing finished yet. You've got this.";
  if (only("ARCHIVED")) return "Nothing archived. Books of a switched-off moment (Kobo reading) wait here, with all their progress.";
  if (count > 0) return "No titles match these filters.";
  return "Nothing here yet. Add a title or paste a whole list.";
}

// ---------- Duplicates (QuickAdd.kt, B19) ----------

const LETTER_OR_DIGIT = /^[\p{L}\p{Nd}]$/u;
/** "The Witcher 3: Wild Hunt" -> "witcher3wildhunt" (case, accents, punctuation and a leading "the"/"a"/"an" ignored). */
export function norm(s) {
  const plain = String(s ?? "").toLowerCase().normalize("NFKD").replace(MARKS, "");
  // One UTF-16 unit at a time, like the phone's Char.isLetterOrDigit (a lone surrogate half is neither).
  return plain.replace(/^(the|a|an)[ \t\n\x0B\f\r]+/, "").split("").filter((c) => LETTER_OR_DIGIT.test(c)).join("");
}
const mainPart = (s) => String(s ?? "").split(/[:–—(]/)[0];

/** Same title: equal after norm, or equal before a subtitle (at least 4 letters, so "It" never matches "It: Welcome"). */
export function sameTitle(a, b) {
  const na = norm(a), nb = norm(b);
  if (!na || !nb) return false;
  if (na === nb) return true;
  const ma = norm(mainPart(a)), mb = norm(mainPart(b));
  return (ma.length >= 4 && ma === nb) || (mb.length >= 4 && mb === na) || (ma.length >= 4 && ma === mb && (ma === na || mb === nb));
}

/** Every title in the whole library that looks like [title] (shown to you; never merged or skipped silently). */
export const duplicates = (library, title) => library.filter((i) => sameTitle(i.title, title));

// ---------- Moving a set-aside title back (PlaceRules.move, B18/B21) ----------

/**
 * [i] (Someday, Paused, Caught up or Abandoned) back to the end of its moment's Up next ([top] = the front). Leaving the
 * shelf clears it ("" so the change syncs). Progress, history, rating and favourite are untouched. null when [i] is
 * already in Up next.
 */
export function backToUpNext(all, i, top = false) {
  if (placeOf(i) === "UP_NEXT") return null;
  const q = all.filter((x) => x.moment === i.moment && x.status === "UP_NEXT" && String(x.id) !== String(i.id)).map((x) => num(x.queueOrder));
  const queueOrder = top ? (q.length ? Math.min(...q) : 0) - 1 : (q.length ? Math.max(...q) : 0) + 1;
  return { ...i, status: "UP_NEXT", ...(i.shelf != null ? { shelf: "" } : {}), finishedAt: null, queueOrder };
}

// ---------- A title shared to the installed web app (T14) ----------

/**
 * The title a share brings (manifest share_target: share_title, share_text, share_url): the shared title, else the first
 * line of the shared text without links; at most 200 letters (the phone's limit). null when nothing usable was shared.
 * Only a title is taken: links are never fetched or stored.
 */
export function sharedTitle(params) {
  const get = (k) => (params && typeof params.get === "function" ? params.get(k) : null);
  if (get("share_title") == null && get("share_text") == null && get("share_url") == null) return null;
  const clean = (s) => String(s ?? "").replace(/https?:\/\/\S+/gi, " ").split(/\r?\n/).map((x) => x.replace(/\s+/g, " ").trim()).find(Boolean) ?? "";
  const t = clean(get("share_title")) || clean(get("share_text"));
  return t ? t.slice(0, 200) : "";
}
