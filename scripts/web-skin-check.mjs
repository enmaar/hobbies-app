// D948-D950: the web's per-browser look choice (web/skin.js). Run: node scripts/web-skin-check.mjs
// (CI runs it from scripts/web-parity-check.mjs). Closes review-2 L1: resolve, blocked storage and ownsAccent are covered.
import { readFileSync } from "node:fs";
import * as Skin from "../web/skin.js";

let fail = 0, ran = 0;
const check = (name, got, want) => { ran++; if (JSON.stringify(got) !== JSON.stringify(want)) { fail++; console.log(`FAIL ${name}\n  got      ${JSON.stringify(got)}\n  expected ${JSON.stringify(want)}`); } };

const mem = () => { const m = new Map(); return { getItem: (k) => m.get(k) ?? null, setItem: (k, v) => m.set(k, String(v)), m }; };
const blocked = { getItem() { throw new Error("SecurityError"); }, setItem() { throw new Error("QuotaExceededError"); } };

check("unknown name is the default", Skin.resolve("nope"), "ARENA");
check("missing name is the default", Skin.resolve(null), "ARENA");
check("each skin resolves to itself", Skin.SKINS.map(Skin.resolve), Skin.SKINS);
check("default is Arena (D810)", Skin.DEFAULT_SKIN, "ARENA");
check("blocked storage reads as the default", Skin.current(blocked), "ARENA");
const s = mem();
check("nothing stored reads as the default", Skin.current(s), "ARENA");
check("a pick is kept in this browser only, under one key", [Skin.choose("ORBIT", s), [...s.m.entries()]], ["ORBIT", [["hobbies.web.skin", "ORBIT"]]]);
check("an unknown pick is refused (default kept)", Skin.choose("<script>", s), "ARENA");
check("blocked storage: the last pick still holds until reload", [Skin.choose("ARCHIPELAGO", blocked), Skin.current(blocked)], ["ARCHIPELAGO", "ARCHIPELAGO"]);
check("only the current look keeps the phone's accent colour", Skin.SKINS.map(Skin.ownsAccent), [true, true, true, false]);
check("every skin has a label, blurb and bar colour", Skin.SKINS.every((k) => Skin.LABEL[k] && Skin.BLURB[k] && /^#[0-9a-f]{6}$/.test(Skin.THEME_COLOR[k])), true);
// Never synced: the module talks to no server and the app never sends the choice anywhere.
const src = readFileSync(new URL("../web/skin.js", import.meta.url), "utf8");
check("skin.js has no network or sync call", /fetch\(|supabase|\.rpc\(|upsert|from\(/i.test(src.replace(/^\s*\/\/.*$/gm, "")), false);
const app = readFileSync(new URL("../web/app.js", import.meta.url), "utf8");
check("app.js uses only the module's read, pick, apply and picker texts", [...new Set(app.match(/Skin\.[a-zA-Z]+/g))].sort(), ["Skin.BLURB", "Skin.LABEL", "Skin.SKINS", "Skin.apply", "Skin.choose", "Skin.current", "Skin.ownsAccent"]);

console.log(`web-skin-check: ${ran - fail}/${ran} ok`);
if (fail) process.exitCode = 1;
