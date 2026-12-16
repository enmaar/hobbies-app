// P7-05a3 shared cases (web-cases-3.json): tag writing (Tags.encode / withTags / toggle) and the row-number fallback for
// old or hand-made rows without their own `id` (T23). Run: node test-fixtures/p7-05a/generate-3.mjs. The web's answers
// are written here; the phone's P705a3FixtureTest and scripts/web-parity-check.mjs must agree with them.
import { writeFileSync } from "node:fs";
const T = await import(new URL("../../web/tags.js", import.meta.url).href);
const I = { ...(await import(new URL("../../web/ids.js", import.meta.url).href)), ...(await import(new URL("../../web/rowid.js", import.meta.url).href)) };

const lists = [[], ["cozy"], [" Cozy ", "cozy", "COZY"], ["a,b", "  x   y  "], ["comfort rewatch", "short"], ["1", "2", "3", "4", "5", "6", "7", "8", "9"],
  ["abcdefghijklmnopqrstuvwxyz0123"], ["", "  ", ","], ["Émotionnel", "ÇA"], ["tab\there", "line\nbreak"], ["x y"], ["cozy\u001f", "\ufeffcozy", "\u2028short\u3000", "\u00a0funny\u00a0"]];
const encode = lists.map((l) => ({ tags: l, encoded: T.encode(l) }));
const starts = [null, "", "cozy", "cozy,short", "Cozy, SHORT ,cozy"];
const withTags = starts.flatMap((s) => [[], ["cozy"], ["funny", "cozy"]].map((l) => ({ stored: s, tags: l, result: T.withTags(s == null ? {} : { tags: s }, l).tags ?? null })));
const toggle = starts.flatMap((s) => ["cozy", "Funny", "  ", "short"].map((t) => ({ stored: s, tag: t, result: T.toggle(s == null ? {} : { tags: s }, t).tags ?? null })));

const item = { title: "Made-up title", type: "GAME", moment: "DECK", status: "UP_NEXT" };
const log = { moment: "DECK", type: "GAME", minutes: 30, units: 1, kind: "PLUS", at: 1765000000000 };
const rows = [
  ["item", "7", item], ["item", "7", { ...item, id: null }], ["item", "7", { ...item, id: 7 }], ["item", "7", { ...item, id: "7" }],
  ["item", "7", { ...item, id: 8 }], ["item", "7", { ...item, id: "07" }], ["item", "7", { ...item, id: "seven" }], ["item", "007", item],
  ["item", "123456789", item], ["item", "1234567890", item],
  ["log", "12", { ...log, itemId: 7 }], ["log", "12", { ...log, id: "12", itemId: 7 }], ["log", "12", { ...log, id: 13, itemId: 7 }],
  ["log", "12", { ...log, itemId: "x" }], ["log", "12", { ...log, itemId: null }], ["log", "12", { ...log, id: null, itemId: "7" }],
].map(([kind, key, data]) => {
  const n = I.rowNumber(kind, key, data, false);
  const d = I.withRowId(kind, key, data, false);
  return { kind, key, data, number: n, id: n == null ? null : d.id };
});
const fx = { about: "P7-05a3 shared cases: tag writing and the row-number fallback (phone P705a3FixtureTest, web scripts/web-parity-check.mjs).", encode, withTags, toggle, rows };
const line = (v) => JSON.stringify(v);
writeFileSync(new URL("./web-cases-3.json", import.meta.url), "{\n" + Object.entries(fx).map(([k, v]) => ` ${line(k)}: ` + (Array.isArray(v) ? "[\n" + v.map((x) => "  " + line(x)).join(",\n") + "\n ]" : line(v))).join(",\n") + "\n}\n");
console.log(encode.length, withTags.length, toggle.length, rows.length, rows.map((r) => r.id).join(","));
