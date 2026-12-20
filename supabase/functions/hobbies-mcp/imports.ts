// @ts-nocheck: exact copy of web/imports.js (imports end in .ts; checked by scripts/web-parity-check.mjs), for the Claude connector (Phase 7 audit F02, D782).
// Phase 7 audit F02 (D782): the phone's imported-history rules (app/.../importx/Imports.kt, P7-08, D351/D720), read only,
// so the web and Claude count imported titles exactly like the phone. A title is imported when its row carries
// `importId` or `importBase`. It is DORMANT (left out of achievements and counts) until a waking session (after the
// import, adding minutes or progress); an imported finish never wakes; a title not imported as finished also wakes when
// made the current pick or finished after the import; a marker that can't be read keeps it dormant for good (fail closed).
// The connector's imports.ts is an exact copy (scripts/web-parity-check.mjs). Pure: no network, no page.
import { isNewKindId } from "./ids.ts";

const KEYS = ["t", "src", "ext", "ch", "pct", "hm", "s", "ep", "ml", "tm", "fin", "fp"];
const KEYS_V1 = ["t", "src", "ext", "ch", "pct", "hm", "s", "ep", "fin", "fp"];
const SOURCES = ["GOODREADS", "MAL", "STEAM", "PORTABLE"];
const EXT = /^[A-Za-z0-9:._-]{1,64}$/;
const FP = /^[0-9a-f]{16}$/;
const MAX_UNITS = 1000000n;
const LONG_MAX = 9223372036854775807n;

/** Imports.parse: exactly the phone's spelling (v2, or the older v1 of test builds); else null. */
export function parse(text) {
  if (typeof text !== "string" || text.length > 400) return null;
  const parts = text.split(";");
  const v1 = parts[0] === "v1";
  const keys = v1 ? KEYS_V1 : KEYS;
  if (parts.length !== keys.length + 1 || (parts[0] !== "v2" && !v1)) return null;
  const v = {};
  for (let k = 0; k < keys.length; k++) {
    const p = parts[k + 1]; const eq = p.indexOf("=");
    if (eq <= 0 || p.slice(0, eq) !== keys[k]) return null;
    v[keys[k]] = p.slice(eq + 1);
  }
  const num = (k, max) => {
    const x = v[k];
    if (typeof x !== "string" || !x.length || x.length > 19 || !/^[0-9]+$/.test(x) || (x !== "0" && x[0] === "0")) return null;
    const n = BigInt(x); return n <= max ? n : null;
  };
  const t = num("t", LONG_MAX); if (t == null || t <= 0n) return null;
  if (!SOURCES.includes(v.src) || !EXT.test(v.ext ?? "")) return null;
  for (const k of ["ch", "hm", "s", "ep"]) if (num(k, MAX_UNITS) == null) return null;
  if (num("pct", 100n) == null) return null;
  if (!v1) for (const k of ["ml", "tm"]) if (v[k] !== "" && num(k, MAX_UNITS) == null) return null;
  const fin = v.fin === "0" ? false : v.fin === "1" ? true : null; if (fin == null) return null;
  if (!FP.test(v.fp ?? "")) return null;
  return { t: Number(t), fin };
}

const present = (x) => x !== undefined && x !== null;
/** Imports.isImported: the row carries a marker (whatever its shape: a broken one counts, fail closed). */
export function isImported(i) { return present(i.importId) || present(i.importBase); }
/** Imports.baseOf: the base of a whole, valid marker; null for every other title. */
export function baseOf(i) {
  return typeof i.importId === "string" && i.importId.startsWith("imp_") && isNewKindId(i.importId) ? parse(i.importBase) : null;
}
const fin0 = (i) => i.finishedAt === undefined || i.finishedAt === null;
/** Imports.importedFinish: still the imported finish (Finished, no finish date or the imported one); a broken marker too. */
export function importedFinish(i) {
  if (!isImported(i)) return false;
  const b = baseOf(i); if (!b) return true;
  return b.fin && i.status === "FINISHED" && (fin0(i) || Number(i.finishedAt) <= b.t);
}
const num0 = (v) => (typeof v === "number" && Number.isFinite(v) ? v : 0);
/** Imports.dormant; [logs] = all sessions (only this title's are read). */
export function dormant(i, logs) {
  if (!isImported(i)) return false;
  const b = baseOf(i); if (!b) return true;
  if (importedFinish(i)) return true;
  if (!b.fin && (i.status === "ACTIVE" || i.status === "FINISHED")) return false;
  return !logs.some((l) => String(l.itemId) === String(i.id) && num0(l.at) > b.t && (num0(l.minutes) > 0 || num0(l.units) > 0));
}
/** Imports.awake: the titles achievements count (dormant imported titles left out). */
export function awake(items, logs) {
  if (!items.some(isImported)) return items;
  return items.filter((i) => !dormant(i, logs));
}
