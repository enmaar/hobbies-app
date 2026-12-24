// Phase 8 web restyle (D948-D950): the web wears the phone's three skins (Arena, Archipelago, Orbit), plus the current
// look. Look only: the same pages, data and buttons.
//
// The choice is kept in THIS browser only (localStorage). It is never sent to the online profile, never read from it and
// never synced: the phone keeps its own skin on the phone (D812), and the web never writes the phone's look (look.js).
// Arena is the default, as on the phone (D810).
export const SKINS = ["ARENA", "ARCHIPELAGO", "ORBIT", "CLASSIC"];
export const DEFAULT_SKIN = "ARENA";
export const LABEL = { ARENA: "Arena", ARCHIPELAGO: "Archipelago", ORBIT: "Orbit", CLASSIC: "Current look" };
export const BLURB = {
  ARENA: "Night arena: deep navy, ice-blue buttons, bold type",
  ARCHIPELAGO: "Island sea: deep teal and warm gold",
  ORBIT: "Space station: near black and orange",
  CLASSIC: "The cozy violet look from before the skins",
};
const KEY = "hobbies.web.skin";

/** The skin for a stored name: unknown or missing names are the default. */
export const resolve = (stored) => (SKINS.includes(stored) ? stored : DEFAULT_SKIN);

/** This browser's skin. Never throws (private mode, blocked storage: the default). */
export function current(storage = globalThis.localStorage) {
  if (chosen) return chosen;
  try { return resolve(storage?.getItem(KEY)); } catch { return DEFAULT_SKIN; }
}
// Review A F4: when the browser refuses storage (private mode), the last pick still holds until the page reloads.
let chosen = null;

/** Keeps [skin] in this browser only. Returns the skin really kept (an unknown name is refused: the default). */
export function choose(skin, storage = globalThis.localStorage) {
  const s = resolve(skin);
  chosen = s;
  try { storage?.setItem(KEY, s); } catch { /* the page still shows it until reload (chosen) */ }
  return s;
}

/** True when the skin's own primary replaces the phone's accent choice (no mixing of skin identities, as on the phone). */
export const ownsAccent = (skin) => skin !== "CLASSIC";

/** Puts [skin] on the page: <html data-skin="arena">; style.css holds each skin's colours, type and backdrop. */
export function apply(skin, root = globalThis.document?.documentElement) {
  if (!root) return;
  root.dataset.skin = skin.toLowerCase();
  const meta = globalThis.document?.querySelector('meta[name="theme-color"]');
  if (meta) meta.setAttribute("content", THEME_COLOR[skin] ?? THEME_COLOR.CLASSIC);
}

/** The browser bar colour per skin (each skin's background, ui/theme/Skins.kt). */
export const THEME_COLOR = { ARENA: "#071629", ARCHIPELAGO: "#002228", ORBIT: "#090c10", CLASSIC: "#120f1a" };
