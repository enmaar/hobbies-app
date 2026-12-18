// @ts-nocheck: exact copy of web/look.js (imports end in .ts; checked by scripts/web-parity-check.mjs), for the Claude connector (P7-05d, D731).
// P7-05a (T1): the look and Home order the phone syncs in the settings row (UiPrefs.kt, B12/B13, P4-03), applied on
// the web. The web only READS these "ui.*" fields; it never writes them (its settings saves send only the fields that
// changed, so the phone's look stays exactly as it is). Checked against the phone in CI (web-cases.json).
export const MOMENT_ORDER = ["CAR", "QUICK", "KOBO", "DECK", "BIG_SCREEN", "BEDTIME"];

const ENUMS = {
  density: ["COMPACT", "NORMAL", "LARGE"],
  textSize: ["SMALLER", "DEFAULT", "LARGER", "LARGEST"],
  motion: ["FULL", "REDUCED", "OFF"],
  holo: ["OFF", "SOFT", "FULL"],
  accent: ["VIOLET", "ROSE", "AMBER", "TEAL", "MOON"],
  startTab: ["HOME", "HERO", "LIBRARY", "STATS"],
  homeOrder: ["SMART", "PINNED"],
};
export const DEFAULTS = Object.freeze({
  density: "NORMAL", textSize: "DEFAULT", covers: true, motion: "FULL", holo: "FULL", accent: "VIOLET", startTab: "HOME",
  homeOrder: "SMART", momentOrder: MOMENT_ORDER, hidden: [], smartWhatNow: true, kobo: false,
});
export const ACCENT_COLOR = { VIOLET: "#a78bfa", ROSE: "#ff7ab6", AMBER: "#ffb454", TEAL: "#5eead4", MOON: "#8ea2ff" };
export const TEXT_SCALE = { SMALLER: 0.9, DEFAULT: 1, LARGER: 1.15, LARGEST: 1.3 };

const isStr = (v) => typeof v === "string";
const isBool = (v) => typeof v === "boolean";
// The phone reads these switches with booleanOrNull, which also takes the texts "true" and "false".
const jbool = (v) => (v === true || v === "true" ? true : v === false || v === "false" ? false : null);
const enumOr = (k, v) => (ENUMS[k].includes(v) ? v : DEFAULTS[k]);

/** UiPrefs.offMoments: only Kobo can be switched off (off unless switched on). */
const offMoments = (u) => (u.kobo ? [] : ["KOBO"]);

/** UiPrefs.normalized(): unknown names become the defaults; every moment once, in your order; never every moment hidden. */
export function normalized(u) {
  const order = [...(Array.isArray(u.momentOrder) ? u.momentOrder : []).filter((n) => MOMENT_ORDER.includes(n)), ...MOMENT_ORDER]
    .filter((n, k, a) => a.indexOf(n) === k);
  let hidden = (Array.isArray(u.hidden) ? u.hidden : []).filter((n) => MOMENT_ORDER.includes(n));
  hidden = [...new Set(hidden)];
  if (new Set([...hidden, ...offMoments(u)]).size >= MOMENT_ORDER.length) hidden = [];
  return {
    density: enumOr("density", u.density), textSize: enumOr("textSize", u.textSize), covers: u.covers !== false,
    motion: enumOr("motion", u.motion), holo: enumOr("holo", u.holo), accent: enumOr("accent", u.accent),
    startTab: enumOr("startTab", u.startTab), homeOrder: enumOr("homeOrder", u.homeOrder),
    momentOrder: order, hidden: order.filter((n) => hidden.includes(n)), smartWhatNow: u.smartWhatNow !== false, kobo: u.kobo === true,
  };
}

/**
 * The legacy nested "ui" object (test builds 146-152), read only when the row has no "ui." fields at all
 * (UiPrefs.fromJson, a lenient reader): a number or true/false where a name is expected is read as its text (an unknown
 * name then gives the default), "true"/"false" texts count as switches, a null field keeps its default; a field of a kind
 * that can't be read that way (an object, or a list where a name belongs) drops the whole object (defaults).
 */
function fromLegacy(o) {
  if (o == null || typeof o !== "object" || Array.isArray(o)) return null;
  const prim = (v) => v === null || ["string", "number", "boolean"].includes(typeof v);
  const u = { ...DEFAULTS };
  for (const k of ["density", "textSize", "motion", "holo", "accent", "startTab", "homeOrder"]) {
    if (o[k] == null) continue; if (!prim(o[k])) return null; u[k] = String(o[k]);
  }
  for (const k of ["covers", "smartWhatNow", "kobo"]) {
    if (o[k] == null) continue; const b = jbool(o[k]); if (b == null) return null; u[k] = b;
  }
  for (const k of ["momentOrder", "hidden"]) {
    if (o[k] == null) continue; if (!Array.isArray(o[k]) || !o[k].every((x) => x !== null && prim(x))) return null; u[k] = o[k].map(String);
  }
  return normalized(u);
}

/**
 * The look of a whole settings row as the phone reads a COMPLETE row (UiPrefs.fromSyncFields(row, defaults, complete =
 * true)): each "ui." field that is there, on top of the defaults; a row without the Kobo field means Kobo off (D100).
 */
export function uiFromPrefs(prefs) {
  const o = prefs && typeof prefs === "object" ? prefs : {};
  const keys = Object.keys(o);
  if (!keys.some((k) => k.startsWith("ui."))) {
    // A complete row without "ui.momentOn.KOBO" is a profile from before P4-03: Kobo off (P4-03 closeout F03), whatever
    // the legacy object says.
    const legacy = fromLegacy(o.ui);
    return normalized({ ...(legacy ?? DEFAULTS), kobo: false });
  }
  const u = { ...DEFAULTS, hidden: [] };
  for (const k of ["density", "textSize", "motion", "holo", "accent", "startTab", "homeOrder"]) if (isStr(o["ui." + k])) u[k] = o["ui." + k];
  if (jbool(o["ui.covers"]) != null) u.covers = jbool(o["ui.covers"]);
  if (jbool(o["ui.smartWhatNow"]) != null) u.smartWhatNow = jbool(o["ui.smartWhatNow"]);
  // Missing or not true: off (complete row, P4-03 closeout F03 / D100). Exactly the rule of places.js momentOff, so the
  // moments shown here and the places the web refuses always agree.
  u.kobo = o["ui.momentOn.KOBO"] === true;
  if (Array.isArray(o["ui.momentOrder"])) u.momentOrder = o["ui.momentOrder"].filter((x) => x != null && typeof x !== "object").map(String);
  const hidden = new Set();
  for (const m of MOMENT_ORDER) if (jbool(o["ui.hidden." + m]) === true) hidden.add(m);
  u.hidden = [...hidden];
  return normalized(u);
}

/** The moments hidden from Home now (never every moment that is switched on). */
export const hiddenMoments = (u) => u.hidden;
/** Left out of Home, the Continue bar and What now: hidden or switched off (UiPrefs.outMoments). */
export const outMoments = (u) => [...new Set([...u.hidden, ...offMoments(u)])];

/**
 * HomeOrder.visible: the moments Home shows, top to bottom. Smart: [recommended] first when it is shown, then your
 * order; Your order: exactly your order. Hidden and switched-off moments are left out.
 */
export function visibleMoments(u, recommended = null) {
  const out = outMoments(u);
  const shown = u.momentOrder.filter((m) => !out.includes(m));
  return u.homeOrder === "SMART" && recommended && shown.includes(recommended) ? [recommended, ...shown.filter((m) => m !== recommended)] : shown;
}
