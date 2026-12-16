// P7-05a (T7, read part): the phone's tag rules (Tags.kt, B22/D74), for showing and filtering tags. A title's tags are
// one comma-separated text: lowercase, trimmed, no duplicates, at most MAX tags of at most MAX_LEN letters. null = never
// set, "" = cleared. The web only READS tags here; writing them is a separate, sync-reviewed step.
// Checked against the phone in CI (test-fixtures/p7-05a/web-cases.json, scripts/web-parity-check.mjs).
export const MAX = 8;
export const MAX_LEN = 24;

// Java's \s (the phone's Regex("\\s+")) is ASCII whitespace only; JavaScript's \s also matches other spaces.
const JAVA_SPACES = /[ \t\n\x0B\f\r]+/g;

/** One tag in its stored spelling ("" when nothing is left). */
export function normalize(raw) {
  return String(raw ?? "").replace(/,/g, " ").trim().replace(JAVA_SPACES, " ").toLowerCase().slice(0, MAX_LEN).trim();
}

/** The tags of a stored text: normalized, without empties or duplicates, at most MAX. */
export function parse(stored) {
  if (stored == null || typeof stored !== "string") return [];
  const out = [];
  for (const t of stored.split(",").map(normalize)) if (t && !out.includes(t)) out.push(t);
  return out.slice(0, MAX);
}

/** "Comfort rewatch" for display. */
export const label = (tag) => (tag ? tag[0].toUpperCase() + tag.slice(1) : tag);

/** Every tag in use, most used first, then alphabetical (the Library filter chips). */
export function inUse(items) {
  const n = new Map();
  for (const i of items) for (const t of parse(i.tags)) n.set(t, (n.get(t) ?? 0) + 1);
  return [...n.entries()].sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : 0)).map(([t]) => t);
}
