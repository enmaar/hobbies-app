// Test-gap pass (2026-12-16): fast unit cases for the shared safe-write rules of the web version (web/syncwrite.js) and
// the Claude connector (supabase/functions/hobbies-mcp/syncwrite.ts), plus the web page's write guard (web/profile.js),
// with fake database answers (no database, no network). The real database paths stay in supabase/tests/*-db.test.mjs.
// Run: node scripts/syncwrite-check.mjs   (the unit tests run it too: SyncwriteCheckTest)
import * as web from "../web/syncwrite.js";
import * as connector from "../supabase/functions/hobbies-mcp/syncwrite.ts";
import { makeProfile } from "../web/profile.js";

let fail = 0, ran = 0;
const check = (ok, m) => { ran++; if (!ok) { fail++; console.log("FAIL " + m); } };
const eq = (a, b, m) => check(JSON.stringify(a) === JSON.stringify(b), `${m}: got ${JSON.stringify(a)}, want ${JSON.stringify(b)}`);

/** A fake hobbies_write that answers from a list and records every call. */
function fakeCall(answers) {
  const calls = [];
  const call = async (args) => { calls.push(structuredClone(args)); const a = answers[Math.min(calls.length - 1, answers.length - 1)]; return typeof a === "function" ? a(args) : a; };
  return { call, calls };
}
const title = (id, episode, extra = {}) => ({ id, title: "T", episode, ...extra });
const plusOne = (item) => ({ writes: [{ kind: "item", id: String(item.id), data: { ...item, episode: item.episode + 1 } }] });

for (const [name, sw] of [["web", web], ["connector", connector]]) {
  // opHash: the same request in any key order is the same hash; null and missing are the same; values matter.
  eq(sw.opHash({ a: 1, b: "x" }), sw.opHash({ b: "x", a: 1 }), `${name} opHash key order`);
  eq(sw.opHash({ a: 1, b: null }), sw.opHash({ b: undefined, a: 1 }), `${name} opHash null = missing`);
  check(sw.opHash({ a: 1 }) !== sw.opHash({ a: 2 }), `${name} opHash values differ`);
  check(sw.opHash({ a: 1 }) !== sw.opHash({ a: "1" }), `${name} opHash number vs text differ`);

  // newOpId: prefixed and unique.
  const ids = new Set(Array.from({ length: 200 }, () => sw.newOpId("web")));
  check(ids.size === 200 && [...ids].every((i) => i.startsWith("web:")), `${name} newOpId unique and prefixed`);

  // Applied first time: the title write is a compare-and-set replace on the read change number; the op id and hash travel.
  {
    const { call, calls } = fakeCall([{ status: "applied", results: [{ kind: "item", id: "7", status: "applied", rev: 11 }] }]);
    const r = await sw.runOperation({ call, opId: "web:1", intent: { op: "plus", id: "7" }, current: { data: title(7, 3), rev: 10 }, plan: plusOne, source: "web" });
    eq(r.status, "applied", `${name} applied`);
    eq(calls.length, 1, `${name} one call`);
    eq(calls[0].p_writes[0].mode, "replace", `${name} replace mode`);
    eq(calls[0].p_writes[0].base_rev, 10, `${name} base_rev`);
    eq(calls[0].p_writes[0].data.episode, 4, `${name} planned +1`);
    eq([calls[0].p_op_id, calls[0].p_atomic, calls[0].p_source], ["web:1", true, "web"], `${name} op id, atomic, source`);
    eq(calls[0].p_op_hash, sw.opHash({ op: "plus", id: "7" }), `${name} hash sent`);
  }

  // Conflict: planned again on the NEWER title with the SAME op id and hash, so two real +1s both count.
  {
    const newer = { status: "conflict", results: [{ kind: "item", id: "7", status: "conflict", rev: 12, data: title(7, 5) }] };
    const { call, calls } = fakeCall([newer, { status: "applied", results: [] }]);
    const r = await sw.runOperation({ call, opId: "web:2", intent: { op: "plus" }, current: { data: title(7, 3), rev: 10 }, plan: plusOne, source: "web" });
    eq(r.status, "applied", `${name} conflict then applied`);
    eq(calls.map((c) => c.p_op_id), ["web:2", "web:2"], `${name} same op id on retry`);
    eq([calls[1].p_writes[0].base_rev, calls[1].p_writes[0].data.episode], [12, 6], `${name} re-planned on the newer title`);
  }

  // A retried op the server already has: duplicate, nothing counted twice; its first results come back.
  {
    const { call } = fakeCall([{ status: "duplicate", result: { results: [{ kind: "item", id: "7", rev: 11 }] } }]);
    const r = await sw.runOperation({ call, opId: "web:3", intent: {}, current: { data: title(7, 3), rev: 10 }, plan: plusOne });
    eq([r.status, r.results.length], ["duplicate", 1], `${name} duplicate`);
  }

  // Refused by the plan, deleted before or by the server, set aside online, other answers.
  {
    const { call, calls } = fakeCall([{ status: "applied" }]);
    eq((await sw.runOperation({ call, opId: "o", intent: {}, current: { data: title(7, 3), rev: 1 }, plan: () => ({ refused: "finished" }) })).status, "refused", `${name} refused`);
    eq((await sw.runOperation({ call, opId: "o", intent: {}, current: null, plan: plusOne })).status, "deleted", `${name} no title`);
    eq((await sw.runOperation({ call, opId: "o", intent: {}, current: { data: title(7, 3), rev: 1, deleted: true }, plan: plusOne })).status, "deleted", `${name} tombstone`);
    eq(calls.length, 0, `${name} refused/deleted send nothing`);
  }
  for (const [answer, want] of [[{ status: "deleted" }, "deleted"], [{ status: "aside" }, "failed"], [{ status: "epoch", message: "replaced" }, "epoch"], [{ status: "mismatch" }, "mismatch"]]) {
    const { call } = fakeCall([answer]);
    eq((await sw.runOperation({ call, opId: "o", intent: {}, current: { data: title(7, 3), rev: 1 }, plan: plusOne })).status, want, `${name} answer ${answer.status}`);
  }
  // A conflict that doesn't carry the newer title is a failure, never a guess.
  {
    const { call } = fakeCall([{ status: "conflict", results: [{ kind: "item", id: "8", rev: 3, data: title(8, 1) }] }]);
    eq((await sw.runOperation({ call, opId: "o", intent: {}, current: { data: title(7, 3), rev: 1 }, plan: plusOne })).status, "failed", `${name} conflict without newer title`);
  }
  // Endless conflicts stop after maxTries.
  {
    const { call, calls } = fakeCall([(a) => ({ status: "conflict", results: [{ kind: "item", id: "7", rev: 100 + a.p_writes[0].base_rev, data: title(7, 1) }] })]);
    const r = await sw.runOperation({ call, opId: "o", intent: {}, current: { data: title(7, 3), rev: 1 }, plan: plusOne, maxTries: 3 });
    eq([r.status, calls.length], ["failed", 3], `${name} maxTries`);
  }
  // A write the plan already shaped (merge/create, or another title) is sent as planned, without a base_rev.
  {
    const { call, calls } = fakeCall([{ status: "applied", results: [] }]);
    await sw.runOperation({ call, opId: "o", intent: {}, current: { data: title(7, 3), rev: 9 }, plan: () => ({ writes: [
      { kind: "item", id: "7", mode: "merge", base: {}, data: {} }, { kind: "log", id: "55", mode: "create", data: {} }, { kind: "item", id: "8", data: {} }] }) });
    eq(calls[0].p_writes.map((w) => [w.mode ?? null, w.base_rev ?? null]), [["merge", null], ["create", null], [null, null]], `${name} other writes untouched`);
  }

  // D127: a created number that is taken online is a clash (nothing applied), not "deleted" or a re-plan.
  {
    const writes = [{ kind: "log", id: "900", mode: "create", data: {} }];
    check(sw.createClash({ results: [{ kind: "log", id: "900", status: "conflict", rev: 4 }] }, writes), `${name} clash conflict`);
    check(sw.createClash({ result: { results: [{ kind: "log", id: "900", status: "deleted", rev: 4 }] } }, writes), `${name} clash via result.results`);
    check(!sw.createClash({ results: [{ kind: "log", id: "900", status: "conflict", rev: null }] }, writes), `${name} no rev = no clash`);
    check(!sw.createClash({ results: [{ kind: "log", id: "901", status: "conflict", rev: 4 }] }, writes), `${name} other id = no clash`);
    check(!sw.createClash({ results: [{ kind: "log", id: "900", status: "applied", rev: 4 }] }, writes), `${name} applied = no clash`);
    check(!sw.createClash({ results: [{ kind: "prefs", id: "main", status: "conflict", rev: 4 }] }, [{ kind: "prefs", id: "main", mode: "create" }]), `${name} prefs never clash`);
    check(!sw.createClash(null, writes) && !sw.createClash({ results: "x" }, writes) && !sw.createClash({ results: [] }, null), `${name} odd answers = no clash`);
    const { call } = fakeCall([{ status: "conflict", results: [{ kind: "log", id: "900", status: "conflict", rev: 4 }] }]);
    eq((await sw.runOperation({ call, opId: "o", intent: {}, current: { data: title(7, 3), rev: 1 }, plan: (t) => ({ writes: [plusOne(t).writes[0], writes[0]] }) })).status, "clash", `${name} runOperation clash`);
  }

  // withFreshIds: tries again only on a clash, at most `tries` times, and says how many it took.
  {
    let n = 0;
    eq(await sw.withFreshIds(async (k) => { n++; return k < 2 ? { status: "clash" } : { status: "applied", k }; }), { status: "applied", k: 2, tries: 2 }, `${name} fresh ids second try`);
    eq(n, 2, `${name} fresh ids attempts`);
    const r = await sw.withFreshIds(async () => ({ status: "clash" }), 3);
    eq([r.status, r.tries], ["failed", 3], `${name} fresh ids gives up`);
    eq((await sw.withFreshIds(async () => ({ status: "refused" }))).tries, 1, `${name} other results are not retried`);
  }

  // mergeWrite: id from the data, else the base, else "main".
  eq(sw.mergeWrite("item", { id: 3 }, { id: 4, x: 1 }), { kind: "item", id: "4", mode: "merge", base: { id: 3 }, data: { id: 4, x: 1 } }, `${name} mergeWrite`);
  eq(sw.mergeWrite("prefs", null, { goal: 2 }).id, "main", `${name} mergeWrite main`);
  eq(sw.mergeWrite("item", { id: 5 }, {}).id, "5", `${name} mergeWrite base id`);
}

// ------------------------------------------------------------------ web/profile.js: nothing is written without a head answer
function profileWith({ head, writeAnswer, rows = [] }) {
  const calls = [];
  const toasts = [];
  const state = { items: new Map(), logs: new Map(), prefs: null, status: null, zones: null };
  const rpc = async (name, args) => { calls.push(name); if (name === "hobbies_head") return head(); return { data: writeAnswer(args), error: null }; };
  const page = async () => ({ data: rows, error: null });
  const prof = makeProfile({ rpc, page, one: async () => ({ data: [], error: null }), state, toast: (t) => toasts.push(t) });
  return { prof, calls, toasts, state };
}
{
  // No head answer: the write is refused before hobbies_write is ever called, and the page says why.
  const { prof, calls, toasts } = profileWith({ head: async () => { throw new Error("offline"); }, writeAnswer: () => ({ status: "applied", results: [] }) });
  check(prof.wireBlock != null, "profile starts closed");
  eq(await prof.saveItems([{ id: 7, title: "T" }]), false, "profile save without head");
  check(!calls.includes("hobbies_write"), "profile never writes without a head answer");
  check(toasts.some((t) => t.includes("nothing was saved")), "profile tells why");
}
{
  // A head that needs a newer wire version blocks writes too; a readable one allows them.
  const old = profileWith({ head: async () => ({ data: { wireMin: 99, epoch: "e1" } }), writeAnswer: () => ({ status: "applied", results: [] }) });
  eq(await old.prof.saveItems([{ id: 7 }]), false, "profile newer wire refused");
  check(!old.calls.includes("hobbies_write"), "profile newer wire sends nothing");
  const bad = profileWith({ head: async () => ({ data: { wireMin: "1; drop" } }), writeAnswer: () => ({ status: "applied", results: [] }) });
  eq(await bad.prof.saveItems([{ id: 7 }]), false, "profile unreadable wire refused");
  const ok = profileWith({ head: async () => ({ data: { wireMin: 1 } }), writeAnswer: (a) => ({ status: "applied", results: a.p_writes.map((w) => ({ kind: w.kind, id: w.id, status: "applied", rev: 2, data: w.data })) }) });
  eq(await ok.prof.saveItems([{ id: 7, title: "T" }]), true, "profile writes after a good head");
  eq(ok.state.items.get("7")?.title, "T", "profile shows the saved title");
}
{
  // Rows whose number isn't a safe plain number are never shown (D126); prefs and status rows are read as they are.
  const { prof, state } = profileWith({ head: async () => ({ data: { wireMin: 1 } }), writeAnswer: () => ({}), rows: [
    { kind: "item", id: "7", data: { id: 7, title: "ok" }, rev: 1, id_text: "7", item_text: null },
    { kind: "item", id: "007", data: { id: 7, title: "old spelling" }, rev: 2, id_text: "7", item_text: null },
    { kind: "item", id: "9", data: { id: 10, title: "names another number" }, rev: 3, id_text: "10", item_text: null },
    { kind: "item", id: "11", data: { id: 11 }, rev: 4, deleted: true },
    { kind: "prefs", id: "main", data: { dailyGoal: 3 }, rev: 5 },
    { kind: "status", id: "phone", data: { ok: true }, rev: 6, updated_at: "2026-12-16T00:00:00Z" },
  ] });
  await prof.loadAll();
  eq([...state.items.keys()], ["7"], "profile keeps only safe title rows");
  eq(state.prefs, { dailyGoal: 3 }, "profile prefs");
  eq(state.status, { ok: true, reportedAt: "2026-12-16T00:00:00Z" }, "profile phone status");
}

console.log(`syncwrite-check: ${ran} checks, ${fail} failed`);
if (fail) process.exit(1);
