// P4-06 (D125-D129): title and session numbers and new record ids, shared by the web version and the Claude connector
// (supabase/functions/hobbies-mcp/ids.ts is an exact copy, checked in CI). The phone's twin is app/.../data/Ids.kt; all
// three run test-fixtures/p4-06/ids-golden.json. Pure: no network, no page.

/** D129: the version of the online row/operation contract this client speaks (master-kit/WIRE_CONTRACT.md). */
export const WIRE = 1;
/** 2^53 - 1: the largest whole number JavaScript holds exactly. */
export const MAX_SAFE = Number.MAX_SAFE_INTEGER;
/** Phone numbers stay below this; web/Claude numbers made before P4-06 are from here up to 2^52. */
export const PHONE_END = 1e14;
/** D126: new web/Claude numbers are random from 2^52 up, above every number made before P4-06. */
export const WEB_NEW_START = 2 ** 52;

/**
 * D126: the title or session number in `v`, or null when `v` is not one. Text must be plain digits without a leading
 * zero; a number must be a safe whole number. So "007", "7.0", "1e3", "+7", 0, 1.5 and 2^53 are all refused.
 */
export function idNumber(v) {
  if (typeof v === "number") return Number.isSafeInteger(v) && v >= 1 ? v : null;
  if (typeof v !== "string" || !/^[1-9][0-9]{0,15}$/.test(v)) return null;
  const n = Number(v);
  return Number.isSafeInteger(n) ? n : null;
}

/** The one spelling of a title or session number (throws on anything that isn't one). */
export function idText(v) {
  const n = idNumber(v);
  if (n == null) throw new Error(`not a safe title or session number: ${String(v)}`);
  return String(n);
}

export function idBand(n) {
  if (idNumber(n) == null) return null;
  return n < PHONE_END ? "PHONE" : n < WEB_NEW_START ? "WEB_LEGACY" : "WEB";
}

function randomBytes(k) {
  const b = new Uint8Array(k);
  globalThis.crypto.getRandomValues(b);
  return b;
}

/** D126: a fresh web/Claude number: 2^52 plus 52 random bits (secure random), so always in 2^52 .. 2^53 - 1. */
export function newWebId() {
  const b = randomBytes(7);
  // 52 bits: 6 whole bytes (48) + 4 bits of the 7th.
  let r = 0;
  for (let i = 0; i < 6; i++) r = r * 256 + b[i];
  r = r * 16 + (b[6] & 15);
  return WEB_NEW_START + r;
}

// ------------------------------------------------------------------ D128: text ids for new kinds of records

// P4-09b (D136, P4-09a design §3): apr / fint / fatt / frec are the financial journal's minted ids. They live only in
// the separate journal database, never in sync rows; registered here so no other record ever reuses the names.
export const KINDS = ["run", "enc", "rwd", "ent", "ast", "job", "imp", "apr", "fint", "fatt", "frec", "arc", "sent", "snd", "fact", "choice", "unlock", "goal"];
const PART = /^[a-z0-9-]{1,64}$/;
const MINTED = /^([a-z]{2,4})_([0-9a-f]{32})$/;

/** A part made only of digits is a number and has one spelling: no leading zero ("0" itself is fine). */
function canonicalPart(p) { return p[0] !== "0" || p === "0" || !/^[0-9]+$/.test(p); }

/** A derived id `<kind>:<part>[:<part>...]` from stable sources; throws on anything that could be spelled two ways. */
export function derivedId(kind, ...parts) {
  if (!KINDS.includes(kind)) throw new Error(`unknown id kind: ${kind}`);
  if (!parts.length) throw new Error("a derived id needs at least one part");
  return kind + ":" + parts.map((p) => {
    if (typeof p === "number") { if (!Number.isSafeInteger(p) || p < 0) throw new Error(`bad part: ${p}`); return String(p); }
    if (typeof p === "string" && PART.test(p) && canonicalPart(p)) return p;
    throw new Error(`bad part: ${p}`);
  }).join(":");
}

/** A minted id `<kind>_<32 hex>` (128 random bits) for a record with no stable source. */
export function mintedId(kind) {
  if (!KINDS.includes(kind)) throw new Error(`unknown id kind: ${kind}`);
  return kind + "_" + [...randomBytes(16)].map((x) => x.toString(16).padStart(2, "0")).join("");
}

export function isNewKindId(id) {
  if (typeof id !== "string") return false;
  const m = MINTED.exec(id);
  if (m) return KINDS.includes(m[1]);
  const parts = id.split(":");
  if (parts.length < 2 || !KINDS.includes(parts[0])) return false;
  return parts.slice(1).every((p) => PART.test(p) && canonicalPart(p));
}

// ------------------------------------------------------------------ D129: wire version

/** null when this client may write to the profile whose head is `head`; otherwise the plain reason it may not. */
export function wireMin(head) {
  const v = head ? head.wireMin : undefined;
  if (v === undefined || v === null) return 1;
  const t = typeof v === "number" ? String(v) : v;
  return typeof t === "string" && /^[0-9]{1,9}$/.test(t) ? Number(t) : Infinity; // anything unreadable blocks
}

/**
 * The number of a title or session row, or null when it must be set aside (never read as another title): the row id is
 * a safe number; a live row's own `id` field, when present and not null, names the same number; a live session's
 * `itemId`, when present and not null, is a safe number.
 *
 * P4-06 closeout (correction 4): `texts` = { id, itemId } are the EXACT texts of those two fields as the server reads
 * them (PostgREST `data->>id`, `data->>itemId`), fetched with the row. JavaScript rounds a number such as
 * 7.0000000000000001 to 7 while reading JSON, so whenever a row comes from the server its fields are judged by these
 * texts (the phone reads the same raw text; the server's hobbies_row_ok agrees). Without `texts` (a row this client
 * built itself) the values in `data` are used.
 */
export function rowNumber(kind, id, data, deleted, texts) {
  const n = idNumber(id);
  if (n == null) return null;
  if (deleted || (kind !== "item" && kind !== "log") || !data || typeof data !== "object") return n;
  const t = texts ?? { id: plain(data.id), itemId: plain(data.itemId) };
  // A field that is absent or JSON null has no text (null); anything else must spell a safe number exactly.
  if (t.id != null && idNumber(t.id) !== n) return null;
  if (kind === "log" && t.itemId != null && idNumber(t.itemId) == null) return null;
  return n;
}

/**
 * P7-05a3 (T23, DEFERRED P4-06 closeout row 40): the data of a live title or session row as this page uses it. Its `id`
 * is the row's number, like the phone (CloudRows.itemOf / logOf take the id from the row key), also when an old or
 * hand-made row has no `id` field, `id: null` or the number as text. Anything else is returned as it is: other kinds,
 * deleted rows, data that is not an object, and rows that must be set aside (rowNumber null; applyRow drops those).
 */
export function withRowId(kind, key, data, deleted, texts) {
  if ((kind !== "item" && kind !== "log") || deleted || !data || typeof data !== "object" || Array.isArray(data)) return data;
  const n = rowNumber(kind, key, data, deleted, texts);
  return n == null || data.id === n ? data : { ...data, id: n };
}

/** The text a JSON value has as the server prints it with ->> (only used for rows this client built itself). */
function plain(v) {
  if (v === undefined || v === null) return null;
  if (typeof v === "string") return v;
  if (typeof v === "number") return Number.isFinite(v) ? String(v) : "NaN";
  return JSON.stringify(v); // an object, list or true/false never spells a number
}

export function wireRefusal(head) {
  const min = wireMin(head);
  return min > WIRE ? "Your online profile now needs a newer version of this app. Update it (reload the page) to keep syncing; nothing was sent." : null;
}
