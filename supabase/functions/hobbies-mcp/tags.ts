// @ts-nocheck: exact copy of web/tags.js (checked by scripts/web-parity-check.mjs): the phone's tag rules for the Claude connector.
// P7-05a (T7, read part): the phone's tag rules (Tags.kt, B22/D74), for showing and filtering tags. A title's tags are
// one comma-separated text: lowercase, trimmed, no duplicates, at most MAX tags of at most MAX_LEN letters. null = never
// set, "" = cleared. P7-05a3 (T7): the web also writes them, always as that one text (never a list), like the phone.
// Checked against the phone in CI (test-fixtures/p7-05a/web-cases.json, scripts/web-parity-check.mjs).
export const MAX = 8;
export const MAX_LEN = 24;

// Java's \s (the phone's Regex("\\s+")) is ASCII whitespace only; JavaScript's \s also matches other spaces.
const JAVA_SPACES = /[ \t\n\x0B\f\r]+/g;

// Kotlin's trim() (Char.isWhitespace): Java whitespace plus every space separator; unlike JavaScript's trim() it keeps
// U+FEFF and removes U+001C-U+001F.
const KT_EDGES = /^[\t\n\v\f\r\x1C-\x1F\p{Zs}\p{Zl}\p{Zp}]+|[\t\n\v\f\r\x1C-\x1F\p{Zs}\p{Zl}\p{Zp}]+$/gu;
const ktTrim = (s) => s.replace(KT_EDGES, "");

/** One tag in its stored spelling ("" when nothing is left). */
export function normalize(raw) {
  return ktTrim(ktTrim(String(raw ?? "").replace(/,/g, " ")).replace(JAVA_SPACES, " ").toLowerCase().slice(0, MAX_LEN));
}

/** The tags of a stored text: normalized, without empties or duplicates, at most MAX. */
export function parse(stored) {
  if (stored == null || typeof stored !== "string") return [];
  const out = [];
  for (const t of stored.split(",").map(normalize)) if (t && !out.includes(t)) out.push(t);
  return out.slice(0, MAX);
}

/** The one-tap starter tags (O19), as on the phone. */
export const STARTERS = ["cozy", "intense", "funny", "emotional", "comfort rewatch", "short"];

/** The stored text for a list of tags: "" for none (only for a title that had tags before; see withTags). */
export function encode(tags) {
  const out = [];
  for (const t of tags.map(normalize)) if (t && !out.includes(t)) out.push(t);
  return out.slice(0, MAX).join(",");
}

/**
 * [i] with these tags (a new object), or [i] itself when nothing changes for the sync: a title that never had tags
 * (null or missing) and gets none stays without the field, as on the phone (Tags.withTags).
 */
export function withTags(i, tags) {
  const enc = encode(tags);
  return enc === "" && i.tags == null ? i : { ...i, tags: enc };
}

/** Adds or removes one tag (Tags.toggle). */
export function toggle(i, tag) {
  const t = normalize(tag);
  if (!t) return i;
  const cur = parse(typeof i.tags === "string" ? i.tags : null);
  return withTags(i, cur.includes(t) ? cur.filter((x) => x !== t) : [...cur, t]);
}

/** "Comfort rewatch" for display. */
export const label = (tag) => (tag ? tag[0].toUpperCase() + tag.slice(1) : tag);

/** Every tag in use, most used first, then alphabetical (the Library filter chips). */
export function inUse(items) {
  const n = new Map();
  for (const i of items) for (const t of parse(i.tags)) n.set(t, (n.get(t) ?? 0) + 1);
  return [...n.entries()].sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : 0)).map(([t]) => t);
}
