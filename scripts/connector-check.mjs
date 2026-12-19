// P7-05c: the Claude connector (supabase/functions/hobbies-mcp/index.ts) run in node against a small fake database that
// follows hobbies_write's merge/replace answers: tags, Library filters, the Shorts setting and titles stored without
// their own `id` (read and written by their row number). Chained from web-parity-check.mjs (CI runs progression-check).
let handler; const writes = [];
let fail = 0, ran = 0;
const check = (name, got, want) => { ran++; const g = JSON.stringify(got), w = JSON.stringify(want); if (g !== w) { fail++; console.log(`FAIL connector ${name}\n  got  ${g}\n  want ${w}`); } };
globalThis.Deno ??= { env: { get: (k) => (k === "SUPABASE_URL" ? "http://db.invalid" : "test") }, serve: (h) => { handler = h; } };
const row = (id, data) => ({ id: String(id), data, rev: 10, updated_at: "2026-12-10T00:00:00Z", id_text: data.id == null ? null : String(data.id), item_text: data.itemId == null ? null : String(data.itemId) });
const base = { type: "MANGA", moment: "QUICK", status: "UP_NEXT", queueOrder: 1, addedAt: 1, chapter: 3, totalChapters: 20, hoursPlayed: 0, percent: 0, season: 1, episode: 0 };
const rows = {
  item: [
    row(3, { ...base, title: "No Id Manga" }),
    row(4, { ...base, id: 4, title: "Cozy Fav", tags: "cozy,short", favorite: true }),
    row(5, { ...base, id: 5, title: "Someday One", status: "ON_HOLD", shelf: "SOMEDAY", tags: ["list", "tags"] }),
    row(6, { ...base, id: 9, title: "Set Aside" }), // its own id names another number: never read
  ],
  log: [row(70, { id: 70, itemId: "3", moment: "QUICK", type: "MANGA", at: 1765000000000, minutes: 6, units: 1, kind: "PLUS" })],
  prefs: [{ id: "main", data: { dailyGoal: 2 }, rev: 1, updated_at: "x" }],
};
const realFetch = globalThis.fetch;
globalThis.fetch = async (url, init = {}) => {
  const u = decodeURIComponent(String(url));
  const ok = (v) => ({ ok: true, status: 200, text: async () => JSON.stringify(v) });
  if (u.includes("claude_keys")) return ok(init.method === "PATCH" ? null : [{ user_id: "u1" }]);
  if (u.includes("rpc/hobbies_head")) return ok({ epoch: "e1", wireMin: 1 });
  if (u.includes("rpc/hobbies_write")) {
    const b = JSON.parse(init.body); writes.push(b.p_writes);
    // Closeout F05: a merge puts only the fields that differ from its base onto the row AS STORED now (like
    // hobbies_write); a replace or create stores its data. The real database runs in supabase/tests/connector-db.test.mjs.
    const results = b.p_writes.map((w) => {
      const list = rows[w.kind] ??= []; let r = list.find((x) => x.id === w.id);
      if (!r) { r = { id: w.id, data: {}, rev: 0 }; list.push(r); }
      if (w.mode === "merge") {
        const cur = { ...r.data };
        for (const k of new Set([...Object.keys(w.base ?? {}), ...Object.keys(w.data)])) {
          if (JSON.stringify(w.data[k]) === JSON.stringify(w.base?.[k])) continue;
          if (k in w.data) cur[k] = w.data[k]; else delete cur[k];
        }
        r.data = cur;
      } else if (w.mode !== "delete") r.data = w.data;
      r.rev = (r.rev ?? 0) + 1;
      return { kind: w.kind, id: w.id, status: "applied", rev: r.rev, data: structuredClone(r.data) };
    });
    return ok({ status: "applied", results });
  }
  const kind = /kind=eq\.(\w+)/.exec(u)?.[1]; const id = /&id=eq\.([^&]+)/.exec(u)?.[1];
  let list = rows[kind] ?? []; if (id) list = list.filter((r) => r.id === id);
  // P7-05d review (C1): like PostgREST, at most 1000 rows per answer; limit/offset page through them.
  const lim = Math.min(1000, +(/[?&]limit=(\d+)/.exec(u)?.[1] ?? 1000)), off = +(/[?&]offset=(\d+)/.exec(u)?.[1] ?? 0);
  return ok(structuredClone(list.slice(off, off + lim)));
};
await import("../supabase/functions/hobbies-mcp/index.ts");
let n = 0;
async function call(name, args) {
  const res = await handler(new Request("http://x/functions/v1/hobbies-mcp/abcdefghijklmnopqrstuvwxyz123456", { method: "POST", body: JSON.stringify({ jsonrpc: "2.0", id: ++n, method: "tools/call", params: { name, arguments: args } }) }));
  const t = (await res.json()).result?.content?.[0]?.text ?? "";
  try { return JSON.parse(t); } catch { return t; }
}
const ids = (r) => r.items?.map((i) => i.id);
check("tag filter", ids(await call("list_items", { tag: " Cozy " })), [4]);
check("shelf filter", ids(await call("list_items", { shelf: "someday" })), [5]);
check("favourite filter", ids(await call("list_items", { favorite: true })), [4]);
check("all readable titles by number", ids(await call("list_items", {})).sort(), [3, 4, 5]);
check("tags shown", (await call("list_items", { tag: "short" })).items[0].tags, ["cozy", "short"]);
check("bad tag filter", await call("list_items", { tag: "a,b" }), `"tag" must be one tag, e.g. "cozy".`);
await call("update_item", { id: 3, changes: { tags: ["Funny", "cozy", "funny"] } });
const w1 = writes.at(-1)[0];
check("tags on a title without id: one merge to its row, no id change", [w1.id, w1.mode, w1.data.tags, w1.base.id === w1.data.id], ["3", "merge", "funny,cozy", true]);
await call("update_item", { id: 4, changes: { tags: [] } });
check("tags cleared", writes.at(-1)[0].data.tags, "");
const before = writes.length;
check("tags refused", [await call("update_item", { id: 4, changes: { tags: [{ a: 1 }] } }), writes.length], [`"tags" must be a list of words, e.g. ["cozy", "short"].`, before]);
await call("update_item", { id: 5, changes: { rating: 4 } });
check("list tags of another client left alone", writes.at(-1)[0].data.tags, ["list", "tags"]);
await call("update_settings", { changes: { shortsBlock: false } });
check("shorts setting", writes.at(-1)[0].data.shortsBlock, false);
check("unclear yes/no refused", await call("update_settings", { changes: { shortsBlock: "on" } }), `"shortsBlock" must be true or false.`);
await call("log_progress", { id: 3, operation_id: "op-check-1" });
const w2 = writes.at(-1);
check("+1 on a title without id: replace with its change number", [w2[0].id, w2[0].mode, w2[0].base_rev, w2[0].data.id, w2[0].data.chapter, w2[1].mode, w2[1].data.itemId], ["3", "replace", 11, 3, 4, "create", 3]); // rev 11: the tag edit above was stored
// D522: a season below 1 or above 1000 is refused and writes nothing; 1..1000 still saves.
{
  const n0 = writes.length;
  check("season 0 refused", [await call("update_item", { id: 3, changes: { season: 0 } }), writes.length], [`"season" must be between 1 and 1000.`, n0]);
  check("season -2 refused", [await call("update_item", { id: 3, changes: { season: "-2" } }), writes.length], [`"season" must be between 1 and 1000.`, n0]);
  check("season 1001 refused", [await call("update_item", { id: 3, changes: { season: 1001 } }), writes.length], [`"season" must be between 1 and 1000.`, n0]);
  check("season 0.4 refused (rounds to 0)", [await call("update_item", { id: 3, changes: { season: 0.4 } }), writes.length], [`"season" must be between 1 and 1000.`, n0]);
  check("a valid field next to a bad season writes nothing", [await call("update_item", { id: 3, changes: { title: "Renamed", tags: ["x"], season: 0 } }), writes.length], [`"season" must be between 1 and 1000.`, n0]);
  check("add_item with season 0 refused", [await call("add_item", { title: "S0 add", type: "SERIES", moment: "BEDTIME", fields: { season: 0 } }), writes.length], [`"season" must be between 1 and 1000.`, n0]);
  await call("update_item", { id: 3, changes: { season: 2 } });
  check("season 2 saved", rows.item.find((r) => r.id === "3").data.season, 2);
  // An old row with season 0 stays editable in other fields (only a season that is sent is checked).
  rows.item.find((r) => r.id === "3").data.season = 0;
  const n1 = writes.length; await call("update_item", { id: 3, changes: { note: "ok" } });
  check("an old season-0 row stays editable", [writes.length - n1, rows.item.find((r) => r.id === "3").data.season], [1, 0]);
  rows.item.find((r) => r.id === "3").data.season = 1;
}
check("set-aside title not found", await call("get_item", { id: 6 }), "No item with id 6. Use list_items to find the right id.");
check("sessions with a text itemId (the stored one and the +1's new one)", (await call("get_item", { id: 3 })).recentSessions.length, 2);
check("the stored row without id: the tag edit and the +1 are both kept", [rows.item.find((r) => r.id === "3").data.tags, rows.item.find((r) => r.id === "3").data.chapter], ["funny,cozy", 4]);
// P7-05d (D731): What now, stats, achievements and Hall of fame, read only (the rules are the web's, checked above).
{
  const n0 = writes.length;
  const fav = rows.item.find((r) => r.id === "4");
  fav.data.status = "ACTIVE";
  const wn = await call("what_now", { mood: "cozy" });
  check("what now: the current pick with its reasons", [wn.smart, wn.picks.map((p) => [p.id, p.moment]), Array.isArray(wn.picks[0]?.reasons)], [true, [[4, "QUICK"]], true]);
  check("what now: a mood that isn't one is refused", typeof (await call("what_now", { mood: "grumpy" })), "string");
  rows.prefs[0].data.smartWhatNow = false;
  check("what now: simple pick when smart What now is off", (await call("what_now", {})).picks.map((p) => p.id), [4]);
  delete rows.prefs[0].data.smartWhatNow;
  fav.data.status = "UP_NEXT";
  check("what now: nothing current", (await call("what_now", {})).picks, []);
  fav.data.status = "FINISHED"; fav.data.finishedAt = 1765000000000; fav.data.rating = 4;
  rows.status = [{ id: "phone", data: { timeZone: "Not/AZone", streak: { best: 8 }, scrollCatcher: { choseHobby: 1 }, achievements: ["✨ First step"] }, rev: 1, updated_at: "x" }];
  const st = await call("get_stats", { period: "all" });
  check("stats: only the allowed keys", Object.keys(st).sort(), ["achievements", "activeDays", "daysSoFar", "finished", "from", "hallOfFame", "highlights", "hobbyTime", "minutesPerMoment", "mostTime", "note", "period", "to", "topTitles"].sort());
  check("stats: hall of fame", [st.hallOfFame.line, st.hallOfFame.titles.map((t) => [t.id, t.rating])], ["1 finished · average 4.0★", [[4, 4]]]);
  const a = Object.fromEntries(st.achievements.list.map((x) => [x.title, x]));
  check("stats: achievements (phone streak, unlocked on the phone, counted on the phone)", [st.achievements.of, a["🔥 On fire"].unlocked, a["☄️ Unstoppable"].progressPercent, a["✨ First step"].unlocked, a["🏁 The end"].unlocked],
    [22, true, 26, true, true]);
  check("stats: a bad period is refused", typeof (await call("get_stats", { period: "DAY" })), "string");
  check("stats: hall of fame of another moment", (await call("get_stats", { moment: "CAR" })).hallOfFame.line, "0 finished");
  // Review C1: a history of more than 1000 sessions is read whole (pages of 1000).
  const keep = rows.log; rows.log = [...keep, ...Array.from({ length: 2345 }, (_, n) => row(90000 + n, { id: 90000 + n, itemId: 4, moment: "QUICK", type: "MANGA", at: 1765000000000 - n * 60000, minutes: 1, units: 1, kind: "PLUS" }))];
  const big = await call("get_stats", { period: "ALL" });
  check("stats: 2,345 extra sessions all counted", [big.hobbyTime.total, big.achievements.list.find((x) => x.title === "🥊 Never give up").unlocked], [2345 + 6 + 6, true]);
  rows.log = keep;
  rows.status = []; const st2 = await call("get_stats", {});
  check("stats: no phone report = streak counted on the phone", st2.achievements.list.find((x) => x.title === "🔥 Warming up").countedOnPhone, true);
  fav.data.status = "UP_NEXT"; delete fav.data.finishedAt; delete fav.data.rating;
  check("what now and stats write nothing", writes.length, n0);
}
globalThis.fetch = realFetch;
console.log(fail === 0 ? `PASS: ${ran} connector checks (tags, filters, Shorts setting, titles without id, What now, stats)` : `${fail} CONNECTOR FAILURES of ${ran}`);
if (fail) process.exitCode = 1;
