// Hobbies connector for Claude (a remote MCP server).
//
// Claude reaches it at  https://<project>.supabase.co/functions/v1/hobbies-mcp/<secret>
// The secret is made in the Hobbies web version (Settings › Connect Claude). Only its SHA-256
// fingerprint is stored, in the claude_keys table. Every change Claude makes lands in the
// same `records` table the phone and the web version sync with, so it shows up there live.
//
// Deploy with JWT verification OFF (Claude doesn't have a Supabase login; the secret is the key).
// No npm packages: it talks to the database over plain HTTP with the service key, always
// filtered to the one user the secret belongs to.

import { gameDay, calendarDay, RESET_HOUR, zoneAt } from "./dayrules.ts";
// B04a: the same progression rules as the phone and the web version (checked against shared cases in CI).
import { plus as planPlus, finish as planFinish, nextAfterFinish, promotesOnFinish, momentsToday } from "./progress.ts";
import { runOperation, newOpId, mergeWrite, opHash, createClash, withFreshIds } from "./syncwrite.ts";
// P4-06 (D126, D127, D129): safe numbers, fresh numbers on a clash and the wire version (shared cases in CI).
import { newWebId, idNumber, rowNumber, wireRefusal } from "./ids.ts";
// P7-05a (T7): the phone's tag rules (an exact copy of web/tags.js, checked in CI).
import { parse as parseTags, withTags, normalize as normTag } from "./tags.ts";
import { isArchived, setAside as sharedSetAside, momentOff as offIn, placeOf as placeIn, refusesPlace } from "./eligibility.ts";
// P7-05d (D731): the phone's What now, Stats, achievements and Hall of fame, read only (exact copies of the web's modules,
// which run the phone's shared cases in CI: web-cases-2.json, web-cases-4.json).
import * as WN from "./whatnow.ts";
import * as Stats from "./stats.ts";
import * as Fame from "./fame.ts";
import { uiFromPrefs, outMoments } from "./look.ts";
import * as HT from "./herotools.ts";
// P7-05e (D755-D757): the web's Undo, correction (SET) and own-length rules (an exact copy of web/opsb.js, whose rules run
// the phone's shared cases in CI: test-fixtures/p7-05b, P705bFixtureTest).
import { undoOperation, editOperation, editSpec, needsOp, progressOk, progressOf, undoOpen, canon, PROGRESS, NOT_STORABLE, CLEARED_ELSEWHERE, MAX_LENGTH_MINUTES } from "./opsb.ts";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const SOURCE = "claude";

// ---------------------------------------------------------------- app model

const MOMENTS: Record<string, { label: string; emoji: string; types: string[] }> = {
  CAR: { label: "In the car", emoji: "🚗", types: ["AUDIOBOOK"] },
  QUICK: { label: "Quick moments", emoji: "📖", types: ["MANGA"] },
  KOBO: { label: "Kobo reading", emoji: "📚", types: ["EBOOK"] },
  DECK: { label: "Steam Deck", emoji: "🎮", types: ["GAME"] },
  BIG_SCREEN: { label: "Big screen", emoji: "📺", types: ["GAME"] },
  BEDTIME: { label: "Bedtime", emoji: "🌙", types: ["ANIME", "SERIES"] },
};
const TYPES = ["AUDIOBOOK", "MANGA", "EBOOK", "GAME", "ANIME", "SERIES"];
const STATUSES = ["ACTIVE", "UP_NEXT", "ON_HOLD", "FINISHED"];

// Fields of an item that may be changed. Everything else (id) is fixed.
const ITEM_FIELDS: Record<string, string> = {
  title: "string", type: "enum:type", moment: "enum:moment", status: "enum:status", queueOrder: "int",
  coverUrl: "string?", bannerUrl: "string?", description: "string?", creator: "string?", year: "string?",
  source: "string?", externalId: "string?",
  chapter: "int", totalChapters: "int?", minutesLeft: "int?", totalMinutes: "int?",
  hoursPlayed: "number", percent: "int",
  season: "int", episode: "int", seasonEpisodes: "string?", episodeMinutes: "int?",
  addedAt: "int", startedAt: "int?", finishedAt: "int?", lastActivityAt: "int?",
  rating: "int?", note: "string?", linkSource: "string?", linkId: "string?", achievementPct: "int?",
  // B17: favourite quote (only written once set; "" = cleared).
  quote: "string?",
  // B18: for ON_HOLD titles, which shelf: "SOMEDAY" (wishlist, apart from Up next), "ABANDONED" (stopped on purpose),
  // "" = paused. Favourite: true/false.
  shelf: "enum:shelf",
  favorite: "bool",
  // P7-05a (T7): tags as a list of words (or one comma text); stored as the phone's one text ("" clears).
  tags: "tags",
};
// B21 (D66): "CAUGHT_UP" = caught up with a title still running (waiting for more to come out).
const SHELVES = ["SOMEDAY", "ABANDONED", "CAUGHT_UP", ""];

const SETTINGS_FIELDS: Record<string, string> = {
  dailyGoal: "int", bedtimeEnabled: "bool", bedtimeHour: "int", bedtimeMinute: "int", bedtimeEpisodes: "int",
  streakFreeze: "bool", windDown: "bool", windDownDnd: "bool", autoOpenListen: "bool", driveEndPrompt: "bool",
  listenPackage: "string", mihonPackage: "string", anilistUser: "string", steamId: "string", listenSync: "bool",
  // P7-05a (T20): block YouTube Shorts and Reddit videos (already synced by the phone; on by default there).
  shortsBlock: "bool",
};

type Item = Record<string, any> & { id: number; title: string; type: string; moment: string; status: string };

function newItem(p: Partial<Item>): Item {
  return {
    id: newId(), title: "", type: "GAME", moment: "DECK", status: "UP_NEXT", queueOrder: 0,
    coverUrl: null, bannerUrl: null, description: null, creator: null, year: null, source: null, externalId: null,
    chapter: 0, totalChapters: null, minutesLeft: null, totalMinutes: null, hoursPlayed: 0, percent: 0,
    season: 1, episode: 0, seasonEpisodes: null, episodeMinutes: null,
    addedAt: Date.now(), startedAt: null, finishedAt: null, lastActivityAt: null,
    rating: null, note: null, linkSource: null, linkId: null, achievementPct: null,
    ...p,
  } as Item;
}

/** P4-06 (D126): new titles and sessions get random numbers from 2^52 up, apart from every number made before. */
function newId(): number {
  return newWebId();
}

// ---------------------------------------------------------------- database

/** P4-06 closeout (correction 4): the row columns read, with the exact texts of a row's `id` and a session's `itemId`. */
const ROW_SELECT = "id,data,rev,updated_at,id_text:data->>id,item_text:data->>itemId";
/**
 * P7-05a (T23, DEFERRED P4-06 closeout row 40): the data of a readable title or session row with its `id` taken from the
 * row number, like the phone (which reads the id from the row key) and the web (web/rowid.js), also for an old or
 * hand-made row without an `id` field, `id: null` or the number as text. Other rows are returned as they are.
 */
function withRowId(kind: string, key: string, data: any, texts?: { id: string | null; itemId: string | null }): any {
  if ((kind !== "item" && kind !== "log") || !data || typeof data !== "object" || Array.isArray(data)) return data;
  const n = rowNumber(kind, key, data, false, texts);
  return n == null || data.id === n ? data : { ...data, id: n };
}
const textsOf = (r: any) => ("id_text" in (r ?? {}) ? { id: r.id_text ?? null, itemId: r.item_text ?? null } : undefined);

/** Whether a title or session row read with [ROW_SELECT] is one of its own (ids.ts rowNumber on the exact texts). */
function readable(kind: string, r: any): boolean {
  return rowNumber(kind, r.id, r.data, false, { id: r.id_text ?? null, itemId: r.item_text ?? null }) != null;
}

/** Rows per read request (the server's default maximum). */
const PAGE = 1000;

async function db(path: string, init: RequestInit = {}): Promise<any> {
  const r = await fetch(`${SUPABASE_URL}/rest/v1/${path}`, {
    ...init,
    headers: {
      apikey: SERVICE_KEY,
      Authorization: `Bearer ${SERVICE_KEY}`,
      "Content-Type": "application/json",
      ...(init.headers ?? {}),
    },
  });
  const text = await r.text();
  if (!r.ok) throw new Error(`Database error ${r.status}: ${text}`);
  return text ? JSON.parse(text) : null;
}

async function sha256(s: string): Promise<string> {
  const buf = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(s));
  return [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

async function userForSecret(secret: string): Promise<string | null> {
  // B05a: the secret is 32 characters (24 random bytes) from the web version; anything else is refused before a lookup.
  if (!secret || secret.length < 20 || secret.length > 200 || !/^[A-Za-z0-9_-]+$/.test(secret)) return null;
  const hash = await sha256(secret);
  const rows = await db(`claude_keys?token_hash=eq.${hash}&select=user_id`);
  if (!rows?.length) return null;
  db(`claude_keys?token_hash=eq.${hash}`, { method: "PATCH", body: JSON.stringify({ last_used: new Date().toISOString() }) }).catch(() => {});
  return rows[0].user_id;
}

/**
 * B04b: the profile through the database function hobbies_write (never direct upserts): edits send only the fields that
 * changed since they were read, progress is an operation with an id (applied once; re-planned on the newest title when
 * the phone changed it meanwhile), deleted titles stay deleted, and nothing is written into a replaced profile.
 */
class Store {
  readonly user: string;
  /**
   * Each row as FIRST read in this request ({ data, rev }): the base for safe writes. P7-05a3/c closeout (F01): a later
   * read in the same request returns this same copy (until this request writes the row), so an edit is planned and
   * compared on one version of the title and a phone change that lands between two reads is never sent back as an edit.
   */
  readonly seen = new Map<string, { data: any; rev: number }>();
  private headAsk: Promise<any> | null = null;
  constructor(user: string) { this.user = user; }

  private keep(kind: string, rows: any[]) {
    // P7-05a (T23): titles and sessions are read (and later written) by their row number.
    for (const r of rows ?? []) {
      const key = `${kind}:${r.id}`; const first = this.seen.get(key);
      if (first) { r.data = structuredClone(first.data); r.rev = first.rev; continue; }
      r.data = withRowId(kind, String(r.id), r.data, textsOf(r));
      this.seen.set(key, { data: structuredClone(r.data), rev: r.rev });
    }
    return rows;
  }
  async rows(kind: string): Promise<{ id: string; data: any; updated_at: string; rev: number }[]> {
    await this.epoch(); // F04: the save history is fixed before any record is read
    // B05a: every value in a query is encoded, so no text can add filters (the user filter always applies).
    // P7-05d review (C1): read in pages of 1000 in a fixed order (the server answers at most 1000 rows per request), so a
    // long history is read whole, never a silent part of it.
    const got: any[] = [];
    for (let offset = 0; ; offset += PAGE) {
      const page = await db(`records?user_id=eq.${this.user}&kind=eq.${encodeURIComponent(kind)}&deleted=is.false&select=${ROW_SELECT}&order=id.asc&limit=${PAGE}&offset=${offset}`);
      if (!Array.isArray(page)) break;
      got.push(...page);
      if (page.length < PAGE) break;
      if (offset >= 1000 * PAGE) throw new Error("Too many records to read."); // a server that ignores paging: never loop forever
    }
    // P4-06 (D126): a title or session row without a safe number of its own (an old "007", one too big, an `id` field
    // naming another number, a session pointing at an unsafe title) is left aside, never read as another title.
    // Closeout (correction 4): judged by the exact texts of those fields (read with the row, before JavaScript can round
    // a number), and only rows that pass become a base for writes (the same key everywhere).
    return this.keep(kind, kind === "item" || kind === "log" ? (got ?? []).filter((r: any) => readable(kind, r)) : got);
  }
  async items(): Promise<Item[]> {
    // P4-06 (D126): a row whose number isn't a safe plain number (an old "007", or too big) is left aside.
    return (await this.rows("item")).map((r) => r.data as Item);
  }
  async item(id: number | string): Promise<Item> {
    if (idNumber(typeof id === "string" ? id : Number(id)) == null) throw new UserError(`No item with id ${id}. Use list_items to find the right id.`);
    await this.epoch(); // F04
    const got = await db(`records?user_id=eq.${this.user}&kind=eq.item&id=eq.${encodeURIComponent(String(id))}&deleted=is.false&select=${ROW_SELECT}`);
    const rows = this.keep("item", (got ?? []).filter((r: any) => readable("item", r)));
    if (!rows?.length) throw new UserError(`No item with id ${id}. Use list_items to find the right id.`);
    return rows[0].data;
  }
  async one(kind: string, id: string): Promise<any | null> {
    await this.epoch(); // F04
    const rows = this.keep(kind, await db(`records?user_id=eq.${this.user}&kind=eq.${encodeURIComponent(kind)}&id=eq.${encodeURIComponent(id)}&deleted=is.false&select=id,data,rev,updated_at`));
    return rows?.[0] ?? null;
  }
  async rpc(fn: string, args: Record<string, unknown>): Promise<any> {
    return await db(`rpc/${fn}`, { method: "POST", body: JSON.stringify({ ...args, p_user: this.user }) });
  }
  /**
   * P7-05a3/c closeout (F04): the profile's save history (epoch), read once per request BEFORE the first record is read
   * (rows, item, one), so every write carries the history its plan was made on: after a replacement from the phone (a
   * new history that may reuse the same numbers for other titles) the database refuses it ("epoch") and nothing lands.
   */
  epoch(): Promise<string | null> {
    return this.head().then((head) => head?.epoch ?? null);
  }
  /** The profile's head, asked once per request (P7-06 C4: also the hero generation the display rows are checked against). */
  head(): Promise<any> {
    // Closeout review: one question per request, also when reads start at the same time (the answer is shared).
    this.headAsk ??= this.rpc("hobbies_head", {}).then((head) => { this.wireBlock = wireRefusal(head); return head ?? null; });
    return this.headAsk;
  }
  /** P4-06 (D129): why this connector may not write to the profile (it needs a newer contract version), or null. */
  private wireBlock: string | null = null;
  async write(writes: any[], o: { atomic?: boolean; opId?: string | null; opHash?: string | null } = {}): Promise<any> {
    const epoch = await this.epoch();
    if (this.wireBlock) throw new UserError("The online profile needs a newer version of the Claude connector. Nothing was changed.");
    const res = await this.rpc("hobbies_write", {
      p_writes: writes, p_atomic: !!o.atomic, p_op_id: o.opId ?? null, p_op_hash: o.opHash ?? null,
      p_epoch: epoch, p_device: SOURCE, p_source: SOURCE,
    });
    if (res?.status === "epoch") throw new UserError("The online profile was just replaced from the phone. Please try again.");
    // P7-05a (T23): applied and conflict answers are rows the server reads as themselves (hobbies_row_ok), so their id is
    // the key; a refused row (aside, invalid) keeps its data as it is (rowNumber is null for it) and is refused below.
    for (const r of res?.results ?? res?.result?.results ?? []) {
      if (r?.data && (r.kind === "item" || r.kind === "log")) r.data = withRowId(r.kind, String(r.id), r.data);
      // Closeout review: a duplicate answer is the operation's OLD result: it is not the title as it is now.
      if (res?.status !== "duplicate" && r?.rev != null && r.data) this.seen.set(`${r.kind}:${r.id}`, { data: structuredClone(r.data), rev: r.rev });
    }
    return res;
  }
  async put(kind: string, list: { id: string | number; data: any; deleted?: boolean }[]) {
    if (!list.length) return;
    const writes = list.map((x) => {
      const id = String(x.id); const prev = this.seen.get(`${kind}:${id}`);
      if (x.deleted) return { kind, id, mode: "delete" };
      if (!prev) return { kind, id, mode: "create", data: x.data };
      return { ...mergeWrite(kind, prev.data, x.data), id };
    });
    for (let n = 0; n < writes.length; n += 200) {
      const res = await this.write(writes.slice(n, n + 200));
      const bad = (res.results ?? []).filter((r: any) => r.status !== "applied" && r.status !== "demoted");
      if (bad.some((r: any) => r.status === "deleted")) throw new UserError("That title was deleted on another device.");
      if (bad.length) throw new Error(`Some changes were refused (${[...new Set(bad.map((r: any) => r.status))].join(", ")}). Read the title again and retry.`);
    }
  }
  async putItems(items: Item[]) {
    await this.put("item", items.map((i) => ({ id: i.id, data: i })));
  }
  /**
   * P4-06 (D127): saves a NEW title and the changes it brings in one step. make() builds the list (new title first) with a
   * fresh number each time; if that number is taken online nothing is written and it is made again (at most 3 tries).
   */
  async createItem(make: () => Item[]): Promise<Item[]> {
    const res = await withFreshIds(async () => {
      const list = make();
      const writes = list.map((x, n) => {
        const id = String(x.id); const prev = this.seen.get(`item:${id}`);
        return n === 0 || !prev ? { kind: "item", id, mode: "create", data: x } : { ...mergeWrite("item", prev.data, x), id };
      });
      const r = await this.write(writes, { atomic: true });
      if (createClash(r, writes)) return { status: "clash" };
      const bad = (r.results ?? []).filter((x: any) => x.status !== "applied" && x.status !== "demoted");
      if (bad.length) throw new Error(`Some changes were refused (${[...new Set(bad.map((x: any) => x.status))].join(", ")}). Read the titles again and retry.`);
      return { status: "applied", list };
    });
    if (res.status !== "applied") throw new Error("Couldn't find a free number for the new title. Nothing was changed; try again.");
    return res.list;
  }
  /** One progress operation (see syncwrite.ts). */
  // P4-06 (D127): makePlan() gives the plan with FRESH session numbers each time it is called. When a number is taken
  // online nothing is applied (and no operation recorded), so the same operation id is sent again with new numbers: the
  // request (intent) doesn't contain the numbers, so a later retry with the same operation_id is still recognised.
  async operation(opId: string, intent: Record<string, unknown>, itemId: number | string, makePlan: () => (cur: any) => any): Promise<any> {
    const res = await withFreshIds(() => {
      const cur = this.seen.get(`item:${itemId}`);
      return runOperation({
        call: (args: any) => this.write(args.p_writes, { atomic: true, opId: args.p_op_id, opHash: args.p_op_hash }),
        opId, intent, current: cur ? { data: cur.data, rev: cur.rev, deleted: false } : null, plan: makePlan(), source: SOURCE,
      });
    });
    return settled(res);
  }
}

/** The end of one operation: a refusal the user should hear about becomes a UserError; applied, duplicate and refused stay. */
function settled(res: any): any {
  if (res.status === "mismatch") throw new UserError("This operation_id was already used for a different request. Use a new one.");
  if (res.status === "deleted") throw new UserError("That title was deleted.");
  // B04b closeout: this operation_id was applied before the online profile was replaced, and its effect isn't part of
  // the profile now. Nothing was written; say so instead of reporting it as done.
  if (res.status === "stale") throw new UserError(res.message ?? "This change was made before the online profile was replaced and isn't part of it now. Nothing was changed.");
  if (res.status === "failed" || res.status === "invalid" || res.status === "conflict" || res.status === "clash") throw new Error(res.why ?? res.message ?? `Not saved (${res.status}). Try again.`);
  return res;
}

class UserError extends Error {}

// ---------------------------------------------------------------- P7-05e (D755): Undo of Claude's own +1

/**
 * The fields an Undo may put back: the +1's progress fields and the start time a first +1 sets, plus the title's id,
 * status and moment (planUndo compares those; they never change in an Undo).
 */
const UNDO_KEYS = new Set([...PROGRESS, "startedAt", "id", "status", "moment"]);
const b64u = (bytes: Uint8Array) => btoa(String.fromCharCode(...bytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
const unb64u = (t: string) => Uint8Array.from(atob(t.replace(/-/g, "+").replace(/_/g, "/")), (c) => c.charCodeAt(0));
let undoKey: Promise<CryptoKey> | null = null;
/** The signing key of Undo codes: derived from the server's own key (never sent anywhere), so only this connector makes them. */
function undoSigner(): Promise<CryptoKey> {
  if (!SERVICE_KEY) throw new Error("The connector has no server key.");
  undoKey ??= crypto.subtle.importKey("raw", new TextEncoder().encode(`hobbies-undo-v1:${SERVICE_KEY}`), { name: "HMAC", hash: "SHA-256" }, false, ["sign", "verify"]);
  return undoKey;
}

/**
 * An Undo code for a +1 this connector just applied: which session, when, and the fields that +1 changed (before and after,
 * as the database stored them). Signed, so a changed or made-up code is refused; it names the user it was made for.
 */
async function undoCode(user: string, log: { id: string; at: number; minutes: number; units: number; opId: string }, before: any, after: any): Promise<string | null> {
  const keys = [...new Set([...Object.keys(before), ...Object.keys(after)])].filter((k) => UNDO_KEYS.has(k) && canon(before[k]) !== canon(after[k]));
  if (!keys.length) return null;
  const pick = (o: any) => Object.fromEntries([...keys, "id", "status", "moment"].filter((k) => o[k] !== undefined).map((k) => [k, o[k]]));
  // Review F3: the user is bound through the signature only (never readable in the code); review A3: the session's minutes
  // and units too, so a session changed elsewhere after Claude logged it is not removed by this code.
  // ChatGPT closeout F03: the session's exact operation id is bound too, as its SHA-256 (the caller's text never shows).
  const body = { v: 1, item: String(after.id), log: log.id, at: log.at, minutes: log.minutes, units: log.units, op: await sha256(log.opId), before: pick(before), after: pick(after) };
  const text = new TextEncoder().encode(JSON.stringify(body));
  const sig = new Uint8Array(await crypto.subtle.sign("HMAC", await undoSigner(), signed(user, text)));
  return `${b64u(text)}.${b64u(sig)}`;
}

/** What is signed: the user's id, then the code's text (so a code made for one user is refused for every other). */
function signed(user: string, text: Uint8Array): Uint8Array {
  const u = new TextEncoder().encode(`${user}\n`);
  const out = new Uint8Array(u.length + text.length); out.set(u); out.set(text, u.length);
  return out;
}

/** The checked content of an Undo code, or null when it isn't one this connector made for [user] (fail closed). */
async function readUndoCode(user: string, code: unknown): Promise<any | null> {
  if (typeof code !== "string" || code.length > 4000) return null;
  const parts = code.split(".");
  if (parts.length !== 2) return null;
  try {
    const text = unb64u(parts[0]), sig = unb64u(parts[1]);
    if (!(await crypto.subtle.verify("HMAC", await undoSigner(), sig, signed(user, text)))) return null;
    const t = JSON.parse(new TextDecoder().decode(text));
    if (t?.v !== 1 || typeof t.op !== "string" || typeof t.minutes !== "number" || typeof t.units !== "number" || typeof t.item !== "string" || typeof t.log !== "string" || typeof t.at !== "number") return null;
    if (!t.before || !t.after || typeof t.before !== "object" || typeof t.after !== "object") return null;
    if ([...Object.keys(t.before), ...Object.keys(t.after)].some((k) => !UNDO_KEYS.has(k))) return null;
    if (String(t.before.id) !== t.item || String(t.after.id) !== t.item) return null;
    return t;
  } catch { return null; }
}

// ---------------------------------------------------------------- helpers

function momentOf(v: unknown): string {
  const s = String(v ?? "").toUpperCase().replace(/[\s-]+/g, "_");
  const aliases: Record<string, string> = {
    BIGSCREEN: "BIG_SCREEN", BIG: "BIG_SCREEN", TV: "BIG_SCREEN", STEAM_DECK: "DECK", STEAMDECK: "DECK",
    QUICK_MOMENTS: "QUICK", MANGA: "QUICK", AUDIOBOOK: "CAR", IN_THE_CAR: "CAR", BED: "BEDTIME", KOBO_READING: "KOBO",
  };
  const m = aliases[s] ?? s;
  if (!MOMENTS[m]) throw new UserError(`Unknown moment "${v}". Use one of: ${Object.keys(MOMENTS).join(", ")}.`);
  return m;
}
function check(name: string, v: unknown, list: string[]): string {
  const s = String(v ?? "").toUpperCase().replace(/[\s-]+/g, "_");
  if (!list.includes(s)) throw new UserError(`Unknown ${name} "${v}". Use one of: ${list.join(", ")}.`);
  return s;
}

function coerce(fields: Record<string, string>, key: string, v: unknown): any {
  const kind = fields[key];
  if (!kind) throw new UserError(`"${key}" can't be changed. Allowed: ${Object.keys(fields).join(", ")}.`);
  const optional = kind.endsWith("?");
  const base = kind.replace("?", "");
  if (v === null || v === undefined || v === "") {
    if (optional) return null;
    if (base === "string" || base === "enum:shelf") return "";
    throw new UserError(`"${key}" needs a value.`);
  }
  switch (base) {
    case "string": return String(v);
    case "int": {
      const n = Math.round(Number(v)); if (!Number.isFinite(n)) throw new UserError(`"${key}" must be a number.`);
      // D522: a season is 1 to 1000 (a season of 0 or less used to stop the phone's reward round, D520; 1000 = its bound).
      if (key === "season" && fields === ITEM_FIELDS && (n < 1 || n > 1000)) throw new UserError(`"season" must be between 1 and 1000.`);
      return n;
    }
    case "number": { const n = Number(v); if (!Number.isFinite(n)) throw new UserError(`"${key}" must be a number.`); return n; }
    // P7-05c review: only a clear yes or no (anything else, e.g. "on" for the Shorts blocker, used to mean false).
    case "bool": {
      if (v === true || v === "true" || v === 1) return true;
      if (v === false || v === "false" || v === 0) return false;
      throw new UserError(`"${key}" must be true or false.`);
    }
    case "enum:type": return check("type", v, TYPES);
    case "enum:moment": return momentOf(v);
    case "enum:status": return check("status", v, STATUSES);
    case "enum:shelf": return check("shelf", String(v).toUpperCase(), SHELVES);
  }
  return v;
}

function seasonCounts(i: Item): number[] {
  return (i.seasonEpisodes ?? "").split(",").map((s: string) => parseInt(s.trim())).filter((n: number) => n > 0);
}

function progressText(i: Item): string {
  switch (i.type) {
    case "AUDIOBOOK": return `chapter ${i.chapter}${i.totalChapters ? `/${i.totalChapters}` : ""}${i.minutesLeft != null ? `, ${Math.round(i.minutesLeft / 6) / 10} h left` : ""}`;
    case "MANGA": return `chapter ${i.chapter}${i.totalChapters ? `/${i.totalChapters}` : ""}`;
    case "EBOOK": return `${i.percent}% read${i.minutesLeft != null ? `, ${Math.round(i.minutesLeft / 6) / 10} h left` : ""}`;
    case "GAME": return `${Math.round(i.hoursPlayed * 10) / 10} h played${i.percent ? `, ${i.percent}%` : ""}`;
    default: {
      const c = seasonCounts(i)[i.season - 1];
      return `season ${i.season}, episode ${i.episode}${c ? `/${c}` : ""}`;
    }
  }
}

function brief(i: Item) {
  return {
    id: i.id, title: i.title, type: i.type, moment: i.moment, status: i.status,
    progress: progressText(i), queueOrder: i.queueOrder, creator: i.creator ?? undefined,
    rating: i.rating ?? undefined,
    quote: i.quote ? i.quote : undefined,
    tags: parseTags(typeof i.tags === "string" ? i.tags : null).length ? parseTags(i.tags) : undefined,
    // B18: Someday / Paused / Abandoned for ON_HOLD titles; favourites.
    // P4-03 (D104): ARCHIVED = a switched-off moment's former pick / Up next (only the phone puts titles there).
    shelf: i.status === "ON_HOLD" ? (isArchived(i) ? "ARCHIVED" : i.shelf === "SOMEDAY" ? "SOMEDAY" : i.shelf === "ABANDONED" ? "ABANDONED" : i.shelf === "CAUGHT_UP" ? "CAUGHT_UP" : "PAUSED") : undefined,
    favorite: i.favorite === true ? true : undefined,
  };
}

/**
 * P7-05a (T7): tags asked for as a list of words or one comma text; null, "" or [] = none. Always stored as the phone's
 * one text by withTags ("" clears; a title that never had tags and gets none keeps no field).
 */
function tagList(v: unknown): string[] {
  if (v == null || v === "") return [];
  if (Array.isArray(v)) {
    if (!v.every((x) => typeof x === "string")) throw new UserError(`"tags" must be a list of words, e.g. ["cozy", "short"].`);
    return v;
  }
  if (typeof v === "string") return v.split(",");
  throw new UserError(`"tags" must be a list of words, e.g. ["cozy", "short"].`);
}

// B17: a quote is only written once set; clearing a set quote stores "" so the removal syncs (blank = no quote).
function memQuote(quote: unknown, cur: Item | null): Record<string, string> {
  if (quote == null) return {};
  const q = String(quote).trim().slice(0, 280);
  if (q) return { quote: q };
  return cur && cur.quote != null ? { quote: "" } : {};
}

function byQueue(a: Item, b: Item) {
  return (a.queueOrder - b.queueOrder) || (a.addedAt - b.addedAt);
}

/**
 * B18 closeout F03: the shelf only counts while a title is ON_HOLD (phone Item.place). A title that leaves ON_HOLD, or
 * comes into it without a shelf being asked for, gets shelf "" (when one was set, so the change syncs): plain On hold is
 * then Paused and an old Someday or Abandoned never comes back by itself. Asking only for a shelf moves the title there.
 */
function withShelf(item: Item, before: Item, changes: Record<string, unknown>): Item {
  const out = { ...item };
  const asked = Object.prototype.hasOwnProperty.call(changes, "shelf");
  const statusAsked = Object.prototype.hasOwnProperty.call(changes, "status");
  if (asked && out.shelf && !statusAsked) out.status = "ON_HOLD";
  const stale = out.shelf != null && out.shelf !== "";
  if (out.status !== "ON_HOLD") { if (stale) out.shelf = ""; }
  // Final closeout C01: an explicit status ON_HOLD without a shelf means Paused, also for a title that is already
  // Someday or Abandoned. Edits that don't name the status (title, note, favourite...) keep the shelf.
  else if (!asked && stale && (statusAsked || before.status !== "ON_HOLD")) out.shelf = "";
  return out;
}

/**
 * Final closeout C02: Someday and Abandoned titles are set aside (phone Item.setAside): no session is logged on them.
 * B21 closeout F04: so are Caught up titles (the phone's shelf for a title still running that waits for more).
 */
const setAside = (i: Item) => sharedSetAside(i); // P4-03: + the Archived shelf (eligibility.ts)

/** P7-05d: the time zone the phone reported (calendar days of Stats, like the web), or Europe/Brussels when it is missing or unknown. */
function phoneZone(status: any): string {
  const z = status?.data?.timeZone;
  if (typeof z === "string" && z) { try { new Intl.DateTimeFormat("en", { timeZone: z }); return z; } catch { /* not a zone */ } }
  return "Europe/Brussels";
}
/**
 * P4-03 (D100-D104): Kobo reading can be switched off on the phone (Settings › Home & moments; off by default, synced as
 * the settings field "ui.momentOn.KOBO"). While it is off its titles are never a current pick or in Up next: the phone
 * moves them to the Archived shelf and back. Claude only refuses: no pick, no Up next, no session on an archived title,
 * never a title moved TO Archived; a new Kobo title goes to Someday. The phone settles the rest ("the switch wins").
 */
function momentOff(prefs: any, moment: string) { return offIn(prefs?.data, moment); }
function offError(moment: string) { return new UserError(`${MOMENTS[moment].label} is switched off on the phone, so it has no current pick or Up next. The user can switch it on in the app: Settings › Home & moments.`); }

/** Strictly one active pick per moment: the old one goes to the front of Up next. */
function demoteOthers(all: Item[], keep: Item): Item[] {
  const queue = all.filter((x) => x.moment === keep.moment && x.status === "UP_NEXT");
  const front = Math.min(0, ...queue.map((x) => x.queueOrder)) - 1;
  return all
    .filter((x) => x.moment === keep.moment && x.status === "ACTIVE" && x.id !== keep.id)
    .map((x) => ({ ...x, status: "UP_NEXT", queueOrder: front }));
}


// ---------------------------------------------------------------- tools

type Tool = {
  description: string;
  inputSchema: any;
  annotations?: any;
  run: (s: Store, a: any) => Promise<any>;
};

/**
 * P7-06 C4 (D768): the hero's rows for Claude's hero tools, read separately (hero, the two display rows, the head) and
 * judged by the web's strict readers (herotools.ts heroState). Display only: never written back (rule 6).
 */
async function heroRead(s: Store): Promise<ReturnType<typeof HT.heroState> | null>;
async function heroRead(s: Store, withItems: true): Promise<{ st: ReturnType<typeof HT.heroState>; items: Item[] } | null>;
async function heroRead(s: Store, withItems = false): Promise<any> {
  // Review: the head and the display rows first, the hero row last. Revisions only rise, so a display row judged fresh
  // against the hero row read after it was fresh at that moment (never a mix of an older hero with newer rows).
  const [view, today, status, head, items] = await Promise.all([s.one("rpg", "hero_view"), s.one("rpg", "hero_today"), s.one("status", "phone"), s.head(), withItems ? s.items() : null]);
  const hero = await s.one("rpg", "hero");
  // ChatGPT closeout F04: after every read (the title pages too) the head is asked again, uncached. Another save history
  // or hero generation means the profile was replaced meanwhile: nothing read here is shown (null = HT.REPLACED).
  const again = await s.rpc("hobbies_head", {});
  if ((head?.epoch ?? null) !== (again?.epoch ?? null) || (head?.heroGen ?? null) !== (again?.heroGen ?? null)) return null;
  const st = HT.heroState({ hero, view, today, head }, Date.now(), phoneZone(status));
  return withItems ? { st, items } : st;
}
const byId = (items: Item[]) => new Map(items.map((i) => [String(i.id), i]));

const momentEnum = { type: "string", enum: Object.keys(MOMENTS) };
const idSchema = { type: "number", description: "The item's id (from list_items or get_overview)." };

const tools: Record<string, Tool> = {
  get_overview: {
    description:
      "Start here. Shows the user's current pick for every moment (car audiobook, quick-moment manga, Kobo e-book, Steam Deck game, big-screen game, bedtime show) with progress, the first few titles in each Up next queue, today's activity, the streak, and what the phone last reported.",
    inputSchema: { type: "object", properties: {} },
    annotations: { readOnlyHint: true },
    run: async (s) => {
      const [items, logs, status, prefs] = await Promise.all([s.items(), s.rows("log"), s.one("status", "phone"), s.one("prefs", "main")]);
      const moments = Object.entries(MOMENTS).map(([key, m]) => {
        const active = items.find((i) => i.moment === key && i.status === "ACTIVE");
        const next = items.filter((i) => i.moment === key && i.status === "UP_NEXT").sort(byQueue);
        return {
          moment: key, label: `${m.emoji} ${m.label}`,
          current: active ? brief(active) : null,
          upNext: next.slice(0, 5).map((i) => ({ id: i.id, title: i.title })),
          upNextCount: next.length,
          onHold: items.filter((i) => i.moment === key && i.status === "ON_HOLD").length,
          // P4-03: a switched-off moment (Kobo reading) is not on the user's Home; its titles wait in Archived.
          switchedOff: momentOff(prefs, key) ? true : undefined,
          archived: items.filter((i) => i.moment === key && isArchived(i)).length || undefined,
          finished: items.filter((i) => i.moment === key && i.status === "FINISHED").length,
        };
      });
      const reported = status?.data?.timeZone ?? "Europe/Brussels";
      // B03b: "today" is the game day (04:00 to 04:00) as on the phone (dayrules.ts). B04b: each session in the zone the
      // phone was in at that moment (the hero's zone history); without one, the zone the phone reported.
      const zones = (await s.one("rpg", "hero"))?.data?.stable?.zones ?? null;
      const zoneOf = (t: number) => zoneAt(zones, t, reported);
      const tz = zoneOf(Date.now());
      const today = gameDay(Date.now(), tz);
      const all = logs.map((l) => l.data);
      const todayLogs = all.filter((l) => l.kind !== "FINISH" && gameDay(l.at, zoneOf(l.at)) === today);
      return {
        moments,
        // B04a: the daily goal counts DIFFERENT moments, as the phone does (momentsDone); sessions is the number of logs.
        today: { gameDay: today, resetsAt: `${String(RESET_HOUR).padStart(2, "0")}:00 (${tz})`, momentsDone: momentsToday(all, zoneOf, Date.now()), dailyGoal: prefs?.data?.dailyGoal ?? 2, sessions: todayLogs.length, minutes: todayLogs.reduce((n, l) => n + (l.minutes ?? 0), 0) },
        streak: status?.data?.streak ?? null,
        phone: status ? { lastSeen: status.updated_at, appVersion: status.data?.appVersion } : "The phone hasn't reported yet (sign in on the phone first).",
      };
    },
  },

  get_hero: {
    description:
      "The user's RPG hero (synced from the phone): class, level, XP, gold, home, gear, title, sticker count, the hero's words, perks and freeze tokens, and today's HP, stats, missed days and streak. Everything is worked out on the phone; `state` says how fresh it is (\"updating\" = only the summary until the phone syncs).",
    inputSchema: { type: "object", properties: {} },
    annotations: { readOnlyHint: true },
    run: async (s) => { const st = await heroRead(s); return st ? HT.heroOut(st) : HT.REPLACED; },
  },

  get_quests: {
    description:
      "The hero's quests for today (with progress), this week's raid, the user's personal goals, the next reward and the game master's line, as the phone shows them. Read only; worked out on the phone.",
    inputSchema: { type: "object", properties: {} },
    annotations: { readOnlyHint: true },
    run: async (s) => {
      const got = await heroRead(s, true);
      if (!got) return HT.REPLACED;
      const { st, items } = got;
      return HT.questsOut(st, byId(items), (m) => MOMENTS[m]?.label);
    },
  },

  get_collection: {
    description:
      "The hero's collection: boss fights (open and won), companions (names, forms and life events), card counts and finished collection sets. Read only; worked out on the phone.",
    inputSchema: { type: "object", properties: {} },
    annotations: { readOnlyHint: true },
    run: async (s) => {
      const got = await heroRead(s, true);
      if (!got) return HT.REPLACED;
      const { st, items } = got;
      return HT.collectionOut(st, byId(items));
    },
  },

  get_title_history: {
    description: "Finished runs of the user's titles (first time and replays) with dates, progress, time and rating, newest first. Optionally for one title.",
    inputSchema: { type: "object", properties: { id: { ...idSchema, description: "Only this title (from list_items). Leave out for all titles." } } },
    annotations: { readOnlyHint: true },
    run: async (s, a) => {
      let id: number | null = null;
      if (a.id != null && a.id !== "") {
        id = typeof a.id === "string" || typeof a.id === "number" ? idNumber(typeof a.id === "string" ? a.id : a.id) : null;
        if (id == null) throw new UserError(`No item with id ${typeof a.id === "object" ? "(not a number)" : String(a.id)}. Use list_items to find the right id.`);
      }
      const got = await heroRead(s, true);
      if (!got) return HT.REPLACED;
      const { st, items } = got;
      return HT.historyOut(st, byId(items), id);
    },
  },

  list_items: {
    description: "Lists titles, optionally filtered by moment, status, type, shelf (Someday, Paused, Abandoned, Caught up, Archived), favourites, a tag or a search text. Up next lists come back in queue order.",
    inputSchema: {
      type: "object",
      properties: {
        moment: momentEnum,
        status: { type: "string", enum: STATUSES },
        type: { type: "string", enum: TYPES },
        search: { type: "string", description: "Part of a title (case-insensitive)." },
        shelf: { type: "string", enum: ["SOMEDAY", "PAUSED", "ABANDONED", "CAUGHT_UP", "ARCHIVED"], description: "Only ON_HOLD titles on this shelf." },
        favorite: { type: "boolean", description: "true = only favourites; false or nothing = all titles (also \"true\"/\"false\" or 1/0)." },
        tag: { type: "string", description: "Only titles with this tag (e.g. cozy)." },
      },
    },
    annotations: { readOnlyHint: true },
    run: async (s, a) => {
      let items = await s.items();
      // P7-05a (T2): the phone Library's shelf, favourite and tag filters.
      if (a.shelf) { const want = check("shelf", a.shelf, ["SOMEDAY", "PAUSED", "ABANDONED", "CAUGHT_UP", "ARCHIVED"]); items = items.filter((i) => brief(i).shelf === want); }
      // P7-05a3/c closeout (F07): the same yes/no values as every other yes/no field (true/"true"/1, false/"false"/0).
      if (a.favorite != null && a.favorite !== "" && coerce({ favorite: "bool" }, "favorite", a.favorite)) items = items.filter((i) => i.favorite === true);
      if (a.tag != null && a.tag !== "") {
        if (typeof a.tag !== "string" || a.tag.includes(",") || !normTag(a.tag)) throw new UserError(`"tag" must be one tag, e.g. "cozy".`);
        const t = normTag(a.tag); items = items.filter((i) => parseTags(typeof i.tags === "string" ? i.tags : null).includes(t)); }
      if (a.moment) items = items.filter((i) => i.moment === momentOf(a.moment));
      if (a.status) items = items.filter((i) => i.status === check("status", a.status, STATUSES));
      if (a.type) items = items.filter((i) => i.type === check("type", a.type, TYPES));
      if (a.search) items = items.filter((i) => i.title.toLowerCase().includes(String(a.search).toLowerCase()));
      const order = (i: Item) => Object.keys(MOMENTS).indexOf(i.moment) * 10 + STATUSES.indexOf(i.status);
      items.sort((x, y) => order(x) - order(y) || byQueue(x, y));
      return { count: items.length, items: items.map(brief) };
    },
  },

  get_item: {
    description: "Every detail of one title, including all progress fields and its recent sessions.",
    inputSchema: { type: "object", properties: { id: idSchema }, required: ["id"] },
    annotations: { readOnlyHint: true },
    run: async (s, a) => {
      const item = await s.item(a.id);
      const logs = (await s.rows("log")).map((r) => r.data).filter((l) => String(l.itemId) === String(item.id)).sort((x, y) => y.at - x.at).slice(0, 15);
      return { item, progress: progressText(item), recentSessions: logs.map((l) => ({ at: new Date(l.at).toISOString(), minutes: l.minutes, units: l.units, kind: l.kind })) };
    },
  },

  add_item: {
    description:
      "Adds a title. With no status it becomes the current pick if the moment has none, otherwise it goes to the end of Up next (or the front with position='top'). The phone fills in the cover and info by itself when it next opens.",
    inputSchema: {
      type: "object",
      properties: {
        title: { type: "string" },
        moment: momentEnum,
        type: { type: "string", enum: TYPES, description: "Only needed for Bedtime (ANIME or SERIES). Defaults to the moment's type." },
        status: { type: "string", enum: STATUSES },
        position: { type: "string", enum: ["top", "bottom"], description: "Where in Up next. Default bottom." },
        fields: { type: "object", description: "Optional extra fields, e.g. {\"chapter\": 12} or {\"season\": 2, \"episode\": 3} (season 1-1000) or {\"creator\": \"...\"} or {\"tags\": [\"cozy\", \"short\"]} (at most 8 tags of 24 letters)." },
      },
      required: ["title", "moment"],
    },
    run: async (s, a) => {
      const moment = momentOf(a.moment);
      const type = a.type ? check("type", a.type, TYPES) : MOMENTS[moment].types[0];
      const all = await s.items();
      const hasActive = all.some((i) => i.moment === moment && i.status === "ACTIVE");
      let status = a.status ? check("status", a.status, STATUSES) : hasActive ? "UP_NEXT" : "ACTIVE";
      const prefs = await s.one("prefs", "main");
      const queue = all.filter((i) => i.moment === moment && i.status === "UP_NEXT").map((i) => i.queueOrder);
      const queueOrder = a.position === "top" ? Math.min(0, ...queue) - 1 : Math.max(0, ...queue) + 1;
      // P4-07 closeout (D142, DEF-19): one clock reading, so a title added as finished is finished at its added time.
      const addedNow = Date.now();
      let item = newItem({ title: String(a.title).trim(), moment, type, status, queueOrder, addedAt: addedNow, startedAt: status === "ACTIVE" ? addedNow : null, finishedAt: status === "FINISHED" ? addedNow : null });
      for (const [k, v] of Object.entries(a.fields ?? {})) if (k === "tags") item = withTags(item, tagList(v)); else if (k !== "id") item = { ...item, [k]: coerce(ITEM_FIELDS, k, v) };
      // P4-03 closeout F06: the FINAL record decides (after any optional fields, which may set status, shelf or moment).
      // Only the phone puts titles on the Archived shelves.
      if (isArchived(item) || item.shelf === "ARCHIVED" || item.shelf === "ARCHIVED_PICK") throw new UserError("Only the phone moves titles to Archived (by switching a moment off).");
      // P4-03 (D102): a title for a switched-off moment waits in Someday (never the current pick or Up next).
      const off = refusesPlace(prefs?.data, item.moment, placeIn(item));
      if (off) item = { ...item, status: "ON_HOLD", shelf: "SOMEDAY", startedAt: a.fields?.startedAt != null ? item.startedAt : null };
      const changes = item.status === "ACTIVE" ? demoteOthers(all, item) : [];
      // P4-06 (D127): a fresh number on every try (a taken number writes nothing).
      await s.createItem(() => { item = { ...item, id: newId() }; return [item, ...changes]; });
      return { added: brief(item), movedToUpNext: changes.map((c) => c.title), note: off ? `${MOMENTS[item.moment].label} is switched off on the phone, so this title waits in Someday.` : undefined };
    },
  },

  update_item: {
    description:
      "Changes any fields of a title, e.g. progress ({\"chapter\": 720}, {\"season\": 2, \"episode\": 4} (season 1-1000), {\"hoursPlayed\": 12.5}, {\"percent\": 40}), title, moment, status, rating (1-5), note, favourite quote, cover, favorite (true/false), tags (a list of words such as [\"cozy\", \"short\"] or one comma text; [] clears them; at most 8 tags of 24 letters, lowercase). A Someday title (wishlist, not in Up next) is status ON_HOLD with shelf SOMEDAY; abandoned = ON_HOLD with shelf ABANDONED; caught up with a title still running (waiting for more) = ON_HOLD with shelf CAUGHT_UP; paused = ON_HOLD with shelf \"\". Giving only a shelf (SOMEDAY, ABANDONED or CAUGHT_UP) moves the title there; status ON_HOLD without a shelf always means paused (also for a Someday or abandoned title); changes that don't name the status keep the shelf; any other status clears the shelf by itself. A title that joins UP_NEXT goes to the end of that queue. Setting status ACTIVE moves the old pick of that moment to Up next. To mark a title finished use finish_item (status FINISHED is refused here). This does not count as a session for the streak; use log_progress for that. A progress change is a correction, as on the phone: all progress numbers of the title are set to what you give (with the others as they are), also over a +1 made elsewhere meanwhile. The user's own length (how long the whole title takes): ownLength in minutes (1 to 120000); ownLength null clears it and goes back to the looked-up length. Pass an operation_id so a retried correction is applied once.",
    inputSchema: {
      type: "object",
      properties: {
        id: idSchema,
        changes: { type: "object", description: `Fields to change. Allowed: ${Object.keys(ITEM_FIELDS).join(", ")}, ownLength.` },
        operation_id: { type: "string", description: "Optional unique id for a correction or length change; the same id twice applies once." },
      },
      required: ["id", "changes"],
    },
    run: async (s, a) => {
      const before = await s.item(a.id);
      // P7-05e (D757): your own length (LengthEstimate.manual / clearManual, web/opsb.js), never a raw `length` write.
      const asked = { ...(a.changes ?? {}) };
      let lengthAsk: { minutes?: number; clear?: boolean } | null = null;
      if (Object.prototype.hasOwnProperty.call(asked, "ownLength")) {
        const v = asked.ownLength; delete asked.ownLength;
        if (v === null) lengthAsk = { clear: true }; // ChatGPT closeout F05: only null clears
        else {
          // Review F5: a number (or whole-number text) only; never true, a list or other text read as a number.
          const n = typeof v === "number" ? v : typeof v === "string" && /^\d{1,6}$/.test(v.trim()) ? Number(v) : NaN;
          if (!Number.isInteger(n) || n < 1 || n > MAX_LENGTH_MINUTES) throw new UserError(`"ownLength" must be whole minutes from 1 to ${MAX_LENGTH_MINUTES}, or null to clear it.`);
          lengthAsk = { minutes: n };
        }
      }
      a = { ...a, changes: asked };
      // B17: one completion path: finishing goes through finish_item (FINISH log, next pick, finished once).
      if (a.changes?.status === "FINISHED" && before.status !== "FINISHED") throw new UserError(`Use finish_item to mark ${before.title} finished.`);
      let item: Item = { ...before };
      for (const [k, v] of Object.entries(a.changes ?? {})) {
        if (k === "quote") item = { ...item, ...memQuote(v, before) };
        else if (k === "tags") item = withTags(item, tagList(v));
        else if (k !== "id") item = { ...item, [k]: coerce(ITEM_FIELDS, k, v) };
      }
      if (!MOMENTS[item.moment].types.includes(item.type)) item.type = MOMENTS[item.moment].types[0];
      if (item.status === "ACTIVE" && before.status !== "ACTIVE") item.startedAt ??= Date.now();
      if (item.status === "FINISHED" && before.status !== "FINISHED") item.finishedAt ??= Date.now();
      if (item.status !== "FINISHED" && before.status === "FINISHED") item.finishedAt = null;
      item = withShelf(item, before, a.changes ?? {});
      // P4-03 (D104): a title that leaves its moment leaves the Archived shelf too (Paused there, as on the phone); no
      // current pick or Up next in a switched-off moment.
      if (isArchived(item) && item.moment !== before.moment) item.shelf = "";
      // P4-03 closeout F06: only the phone puts titles on (or moves them between) the Archived shelves.
      if ((isArchived(item) || item.shelf === "ARCHIVED" || item.shelf === "ARCHIVED_PICK") && item.shelf !== before.shelf) throw new UserError("Only the phone moves titles to Archived (by switching a moment off).");
      if ((item.status === "ACTIVE" || item.status === "UP_NEXT") && momentOff(await s.one("prefs", "main"), item.moment)) throw offError(item.moment);
      const all = await s.items();
      // B18 closeout F03: a title that joins Up next (from Someday, Paused, another moment...) goes to its end, as on the phone.
      const joins = item.status === "UP_NEXT" && (before.status !== "UP_NEXT" || before.moment !== item.moment);
      if (joins && !Object.prototype.hasOwnProperty.call(a.changes ?? {}, "queueOrder")) {
        item.queueOrder = Math.max(0, ...all.filter((x) => x.moment === item.moment && x.status === "UP_NEXT" && String(x.id) !== String(item.id)).map((x) => x.queueOrder)) + 1;
      }
      const changes = item.status === "ACTIVE" ? demoteOthers(all, item) : [];
      // P7-05e (D756): a progress change is a correction (the phone's OpReplay SET, web/opsb.js editOperation) and an own
      // length is worked out on the title as it is online; both go as ONE operation with an id, planned again on a newer
      // title (the latest correction wins; other fields changed elsewhere stay). A plain edit stays a merge (unchanged).
      const spec = editSpec(before, item, lengthAsk);
      // ChatGPT closeout F01: with an explicit operation_id the whole request is ONE operation (known by the request as
      // asked), also when the progress asked already equals the title's: a retry is then a duplicate, never a merge that
      // puts older values back over a newer edit. Progress named in such a request is a correction (SET) as asked.
      const explicit = a.operation_id != null;
      if (explicit && !spec.set && Object.keys(asked).some((k) => PROGRESS.includes(k))) spec.set = progressOf(item);
      if (!needsOp(spec) && !explicit) {
        await s.putItems([item, ...changes]);
        return { updated: brief(item), movedToUpNext: changes.map((c) => c.title) };
      }
      if (spec.set && !progressOk(spec.set)) throw new UserError(NOT_STORABLE);
      const opId = a.operation_id != null ? `claude:${String(a.operation_id).slice(0, 100)}` : newOpId("claude:set");
      // Review F1: the operation is known by the request as asked (the changes and the length ask), so a retry after a +1
      // elsewhere is still "the same request" (duplicate), never a different one.
      const intent = { kind: "EDIT", itemId: String(item.id), changes: canon(asked), length: lengthAsk ? canon(lengthAsk) : null };
      const res = settled(await editOperation({
        call: (args: any) => s.write(args.p_writes, { atomic: true, opId: args.p_op_id, opHash: args.p_op_hash }),
        id: item.id, spec, others: changes, seen: s.seen, opId, source: SOURCE, intent,
      }));
      if (res.status === "refused" && explicit) {
        // ChatGPT closeout F04: a request refused on the title as it is now (e.g. a clear whose own length is already
        // gone) may be the retry of one that was applied: the database's own operation check decides, with a write that
        // can only conflict (an unknown operation writes and records nothing; same probe as log_progress).
        const probe = await s.write([{ kind: "item", id: String(item.id), mode: "replace", base_rev: -1, data: before }], { atomic: true, opId, opHash: opHash(intent) });
        if (probe?.status === "duplicate") {
          const old = (probe.result?.results ?? []).find((r: any) => r.kind === "item" && String(r.id) === String(item.id))?.data;
          return { duplicate: true, ...(old ? { updated: brief(old) } : {}) };
        }
        if (probe?.status === "mismatch" || probe?.status === "stale") settled(probe); // explains and stops
      }
      if (res.status === "refused") {
        // Review nit (L3): "already cleared elsewhere" only when there was an own length to clear.
        if (res.reason === CLEARED_ELSEWHERE && before.length?.source !== "manual") throw new UserError(`${before.title} has no own length to clear, so nothing changed.`);
        throw new UserError(String(res.reason));
      }
      // A repeated call (same operation_id) answers with what the first call wrote.
      const wrote = (res.results ?? []).find((r: any) => r.kind === "item" && String(r.id) === String(item.id))?.data ?? item;
      return { ...(res.status === "duplicate" ? { duplicate: true } : {}), updated: brief(wrote), movedToUpNext: changes.map((c) => c.title), ...(lengthAsk ? { ownLength: wrote.length?.source === "manual" ? wrote.length.minutes : null } : {}) };
    },
  },

  set_current_pick: {
    description: "Makes a title the current pick for its moment. The previous pick goes to the front of Up next (or on hold / finished if you say so).",
    inputSchema: {
      type: "object",
      properties: { id: idSchema, previous: { type: "string", enum: ["UP_NEXT", "ON_HOLD", "FINISHED"], description: "What happens to the old pick. Default UP_NEXT." } },
      required: ["id"],
    },
    run: async (s, a) => {
      const all = await s.items();
      const target = all.find((i) => String(i.id) === String(a.id));
      if (!target) throw new UserError(`No item with id ${a.id}.`);
      if (momentOff(await s.one("prefs", "main"), target.moment)) throw offError(target.moment);
      // B18 closeout F03: from Someday, Paused or Abandoned the shelf is cleared ("" so it syncs).
      const item = withShelf({ ...target, status: "ACTIVE", startedAt: target.startedAt ?? Date.now(), finishedAt: null }, target, {});
      let old = demoteOthers(all, item);
      const prev = a.previous ? check("previous", a.previous, ["UP_NEXT", "ON_HOLD", "FINISHED"]) : "UP_NEXT";
      // B17: one completion path: finish the old pick with finish_item first.
      if (prev === "FINISHED" && old.length) throw new UserError(`Use finish_item for ${old.map((o) => o.title).join(", ")} first, then set_current_pick.`);
      // B18 closeout F03: an old pick put on hold here is Paused (never a stale Someday or Abandoned shelf).
      if (prev !== "UP_NEXT") old = old.map((o) => withShelf({ ...o, status: prev, finishedAt: prev === "FINISHED" ? Date.now() : o.finishedAt }, o, {}));
      await s.putItems([item, ...old]);
      return { current: brief(item), previous: old.map((o) => `${o.title} → ${o.status}`) };
    },
  },

  finish_item: {
    description: "Marks a title finished (optionally with a 1-5 star rating, a one-line note and a favourite quote). As on the phone and the web (D60), the first Up next title of that moment then becomes the new current pick, except for the Bedtime moment: there the next show waits first in Up next and becomes the pick the next day, on the phone. Nothing is ever started or opened. Finishing an already finished title changes nothing.",
    inputSchema: {
      type: "object",
      properties: {
        id: idSchema,
        rating: { type: "number", minimum: 1, maximum: 5 },
        note: { type: "string" },
        quote: { type: "string", description: "Optional favourite quote." },
      },
      required: ["id"],
    },
    run: async (s, a) => {
      const all = await s.items();
      const i = all.find((x) => String(x.id) === String(a.id));
      if (!i) throw new UserError(`No item with id ${a.id}.`);
      const now = Date.now();
      // B04a: shared rules; a repeated finish does nothing (no second FINISH log, no second promotion).
      const plan = planFinish(i, now);
      if (plan.refused) return { finished: i.title, alreadyFinished: true, newCurrentPick: null };
      const done = { ...plan.after, rating: a.rating ? Math.round(a.rating) : i.rating, note: a.note ?? i.note, ...memQuote(a.quote, i) };
      // B17 closeout F04 (D60): the same rule on every client; no option to skip it or to promote at Bedtime.
      const promote = promotesOnFinish(i.moment);
      // P4-03 closeout F06: a switched-off moment gets no new current pick when a title finishes (even a transient one).
      const next = momentOff(await s.one("prefs", "main"), i.moment) ? null : nextAfterFinish(i, all, promote === true, now);
      const promoted = next && promote === true ? next : null;
      const opId = newOpId("claude:finish");
      // B04b: one operation (title, new pick, FINISH log): all saved or none, planned again on the newest title if needed.
      const res = await s.operation(opId, { kind: "FINISH", itemId: i.id }, i.id, () => { const logId = newId(); return (cur: any) => {
        const p = planFinish(cur, now);
        if (p.refused) return { refused: p.refused };
        const prev = promoted ? s.seen.get(`item:${promoted.id}`) : null;
        return { writes: [
          { kind: "item", id: String(i.id), data: { ...p.after, rating: a.rating ? Math.round(a.rating) : cur.rating, note: a.note ?? cur.note, ...memQuote(a.quote, cur) } },
          ...(promoted && prev ? [{ ...mergeWrite("item", prev.data, promoted), id: String(promoted.id) }] : []),
          { kind: "log", id: String(logId), mode: "create", data: { id: logId, ...p.log, opId } },
        ] };
      }; });
      if (res.status === "refused") return { finished: i.title, alreadyFinished: true, newCurrentPick: null };
      return { finished: done.title, newCurrentPick: promoted?.title ?? null, upNext: !promoted && next ? next.title : undefined };
    },
  },

  reorder_up_next: {
    description: "Sets the order of a moment's Up next queue. Give the ids in the new order; titles you leave out keep their order after them.",
    inputSchema: { type: "object", properties: { moment: momentEnum, ids: { type: "array", items: { type: "number" } } }, required: ["moment", "ids"] },
    run: async (s, a) => {
      const moment = momentOf(a.moment);
      const queue = (await s.items()).filter((i) => i.moment === moment && i.status === "UP_NEXT").sort(byQueue);
      const wanted = (a.ids as any[]).map(String);
      const unknown = wanted.filter((id) => !queue.some((q) => String(q.id) === id));
      if (unknown.length) throw new UserError(`These ids are not in the ${moment} Up next queue: ${unknown.join(", ")}.`);
      const ordered = [...wanted.map((id) => queue.find((q) => String(q.id) === id)!), ...queue.filter((q) => !wanted.includes(String(q.id)))];
      const changed = ordered.map((q, n) => ({ ...q, queueOrder: n })).filter((q, n) => queue.find((x) => x.id === q.id)!.queueOrder !== n);
      await s.putItems(changed);
      return { order: ordered.map((q) => q.title) };
    },
  },

  log_progress: {
    description:
      "Logs a session like the +1 button on the phone: moves progress forward and counts for today's goal and the streak. amount is in the title's own unit (chapters, episodes, hours, or percent for e-books); default is the usual step (+1, or +5% for e-books). E-books stop at 100%. Pass a fresh operation_id (any unique text) so a retried call is not counted twice. Someday, abandoned and caught-up titles (status ON_HOLD with shelf SOMEDAY, ABANDONED or CAUGHT_UP) take no sessions: move them back first. Paused titles do. The answer has an undo code: undo_progress takes that session back within 5 minutes (as the phone's Undo).",
    inputSchema: {
      type: "object",
      properties: {
        id: idSchema,
        amount: { type: "number", description: "Positive. Default: the usual step." },
        minutes: { type: "number", description: "How long it took (1-1440). Estimated as on the phone if left out." },
        operation_id: { type: "string", description: "Optional unique id for this call; the same id twice logs once." },
      },
      required: ["id"],
    },
    run: async (s, a) => {
      const op = a.operation_id != null ? String(a.operation_id).slice(0, 100) : null;
      const i = await s.item(a.id);
      const now = Date.now();
      const first = planPlus(i, a.amount ?? null, now, a.minutes ?? null);
      if (first.refused === "INVALID") throw new UserError("amount must be a positive number (at most 10000) and minutes between 1 and 1440.");
      // B04b: an operation with an id: a retried call with the same operation_id is applied once (checked by the
      // database), the same id with a different request is refused, and a +1 made on the phone meanwhile still counts.
      const opId = op ? `claude:${op}` : newOpId("claude:log");
      let after: any = null; let logged: any = null; let planned: any = null; let usedLog = "";
      const intent = { kind: "PLUS", itemId: i.id, amount: a.amount ?? null, minutes: a.minutes ?? null };
      const res = await s.operation(opId, intent, i.id, () => { const logId = newId(); return (cur: any) => {
        // Final closeout C02: checked on the title as the server has it, so also on every conflict retry (the title may
        // have been set aside on the phone meanwhile). Nothing is written: no progress, no log, so no reward.
        if (setAside(cur)) return { refused: "SET_ASIDE" };
        const p = planPlus(cur, a.amount ?? null, now, a.minutes ?? null);
        if (p.refused) return { refused: p.refused };
        after = p.after; logged = p.log; planned = cur; usedLog = String(logId);
        return { writes: [{ kind: "item", id: String(i.id), data: p.after }, { kind: "log", id: String(logId), mode: "create", data: { id: logId, ...p.log, opId } }] };
      }; });
      if (res.status === "duplicate") return { duplicate: true, item: brief(await s.item(a.id)) };
      if (res.status === "refused") {
        if (res.reason === "SET_ASIDE") {
          // Final closeout C03: a retry of a session logged before the title was set aside stays "done once". Whether it
          // is that same request is decided by the database's own operation check (B04b: operation id + request hash +
          // save history), never by the id alone: a write that can only conflict is sent with this operation's id and
          // hash. A known operation answers duplicate / mismatch / stale before any write; an unknown one conflicts, and an
          // atomic call that conflicts writes nothing and records no operation. So nothing changes in any case.
          if (op) {
            const probe = await s.write([{ kind: "item", id: String(i.id), mode: "replace", base_rev: -1, data: res.item ?? i }], { atomic: true, opId, opHash: opHash(intent) });
            if (probe?.status === "duplicate") return { duplicate: true, item: brief(await s.item(a.id)) };
            if (probe?.status === "mismatch") throw new UserError("This operation_id was already used for a different request. Use a new one.");
            if (probe?.status === "stale") throw new UserError(probe.message ?? "This change was made before the online profile was replaced and isn't part of it now. Nothing was changed.");
          }
          if (isArchived(res.item ?? i)) throw new UserError(`${i.title} is archived because ${MOMENTS[i.moment].label} is switched off on the phone, so no session is logged. The user can switch it on in the app: Settings › Home & moments.`);
          throw new UserError(`${i.title} is ${res.item?.shelf === "SOMEDAY" ? "on Someday" : res.item?.shelf === "CAUGHT_UP" ? "caught up (waiting for more to come out)" : "abandoned"}, so no session is logged. Move it to Up next, make it the current pick or pause it first (update_item / set_current_pick).`);
        }
        if (res.reason === "AT_END") throw new UserError(`${i.title} is already at 100%. Use finish_item if it is done.`);
        throw new UserError("amount must be a positive number (at most 10000) and minutes between 1 and 1440.");
      }
      // P7-05e (D755): an Undo code for this +1 (5 minutes, Claude's own +1 only), made from the title as the database
      // stored it. A repeated call (duplicate) gets none: its +1 was made by the first call.
      const wrote = (res.results ?? []).find((r: any) => r.kind === "item" && String(r.id) === String(i.id) && r.status === "applied");
      const undo = wrote?.data && planned ? await undoCode(s.user, { id: usedLog, at: logged.at, minutes: logged.minutes, units: logged.units, opId }, planned, wrote.data) : null;
      return { item: brief(after), logged: { minutes: logged.minutes, units: logged.units }, ...(undo ? { undo, undoNote: "To take this session back within 5 minutes, call undo_progress with this undo code." } : {}) };
    },
  },

  undo_progress: {
    description:
      "Takes back a session Claude logged with log_progress, like the phone's Undo: within 5 minutes, with the undo code that log_progress answered. The progress goes back and the session is removed, in one step. If the title changed since (another +1 on the phone or the web, finished, moved), nothing is undone and it stays as it is. Only Claude's own sessions can be undone here; to fix a number, use update_item (a correction). Calling it twice undoes once.",
    inputSchema: { type: "object", properties: { undo: { type: "string", description: "The undo code from log_progress." } }, required: ["undo"] },
    run: async (s, a) => {
      // P7-05e (D755): the phone's and the web's Undo rule (ProgressRules.undo, web/opsb.js planUndo + undoOperation): the
      // +1's fields go back only if nothing changed them since, and the session is checked (compare-and-set) and deleted
      // in the SAME atomic request, with a fixed operation id per session (a retried Undo counts once).
      const t = await readUndoCode(s.user, a.undo);
      if (!t) throw new UserError("That undo code isn't valid. Use the code log_progress gave for the session.");
      const log = await s.one("log", t.log);
      if (!log || log.data?.kind !== "PLUS" || String(log.data.itemId) !== t.item || log.data.at !== t.at || log.data.minutes !== t.minutes || log.data.units !== t.units || !String(log.data.opId ?? "").startsWith("claude:") || (await sha256(String(log.data.opId))) !== t.op) {
        // Already undone here (same operation id: the database answers "duplicate") or removed elsewhere: say which.
        if (!log) {
          const again = await s.write([{ kind: "log", id: t.log, mode: "replace", base_rev: -1, data: {} }], { atomic: true, opId: `claude-undo:${t.log}`, opHash: opHash({ kind: "UNDO", itemId: t.item, logId: t.log }) });
          if (again?.status === "duplicate") return { undone: true, duplicate: true };
          throw new UserError("That session was already undone or removed, so nothing changed.");
        }
        throw new UserError("That session isn't the one this code was made for (it was changed on another device), so it stays.");
      }
      // Review nit: a server clock up to a minute behind the session's own time counts as "just now", never as "too old".
      const now = Date.now();
      if (!undoOpen(log.data.at, now < log.data.at && log.data.at - now <= 60_000 ? log.data.at : now)) throw new UserError("That session is more than 5 minutes old, so it stays. To fix the progress, use update_item.");
      const cur = await s.item(t.item);
      const seen = { get: (k: string) => { const v = s.seen.get(k); return v ? { ...v, deleted: false, exact: true } : undefined; } };
      const res = await undoOperation({
        call: (args: any) => s.write(args.p_writes, { atomic: true, opId: args.p_op_id, opHash: args.p_op_hash }),
        note: { key: t.item, id: t.item, logId: t.log, before: t.before, after: t.after }, seen, opId: `claude-undo:${t.log}`, source: SOURCE,
      });
      if (res.status === "applied" || res.status === "duplicate") {
        const back = (res.results ?? []).find((r: any) => r.kind === "item" && String(r.id) === t.item)?.data;
        return { undone: true, ...(res.status === "duplicate" ? { duplicate: true } : {}), ...(back ? { item: brief(back) } : {}) };
      }
      if (res.status === "refused") {
        if (res.reason === "STALE") throw new UserError(`${cur.title} changed since that session (a newer +1, a correction, finished or moved), so it stays.`);
        if (res.reason === "UNSURE") throw new UserError("That session couldn't be checked safely, so nothing was undone. Use update_item to correct the progress.");
        throw new UserError("That session was already undone or removed, so nothing changed.");
      }
      if (res.status === "logchanged") throw new UserError("That session was undone or changed on another device meanwhile, so nothing changed.");
      settled(res);
      throw new Error(`Not undone (${res.status}). Try again.`);
    },
  },

  delete_item: {
    description: "Removes a title and its sessions for good. Prefer finish_item or status ON_HOLD unless the user really wants it gone.",
    inputSchema: { type: "object", properties: { id: idSchema }, required: ["id"] },
    annotations: { destructiveHint: true },
    run: async (s, a) => {
      const i = await s.item(a.id);
      const logs = (await s.rows("log")).filter((l) => String(l.data.itemId) === String(i.id));
      await s.put("item", [{ id: i.id, data: i, deleted: true }]); // B04b: its sessions are deleted with it, in the same step
      return { deleted: i.title, sessionsRemoved: logs.length };
    },
  },

  list_sessions: {
    description: "Recent logged sessions (newest first), with title and minutes.",
    inputSchema: { type: "object", properties: { days: { type: "number", description: "How far back. Default 7." } } },
    annotations: { readOnlyHint: true },
    run: async (s, a) => {
      const since = Date.now() - (a.days ?? 7) * 86400000;
      const [logs, items] = await Promise.all([s.rows("log"), s.items()]);
      const title = new Map(items.map((i) => [String(i.id), i.title]));
      const list = logs.map((l) => l.data).filter((l) => l.at >= since).sort((x, y) => y.at - x.at);
      return { count: list.length, sessions: list.map((l) => ({ at: new Date(l.at).toISOString(), title: title.get(String(l.itemId)) ?? "(deleted)", moment: l.moment, minutes: l.minutes, units: l.units, kind: l.kind })) };
    },
  },

  // P7-05d (T8; D731): the phone's What now on Claude, read only. Same rules and order as the phone and the web.
  what_now: {
    description:
      "What to do right now: the user's current picks ranked for this moment, with the reasons, the way the phone's What now does it (time of day, habits, bedtime, almost done, mood). Optional: how much time they have and their mood. Read only; to start one, use log_progress or set_current_pick.",
    inputSchema: {
      type: "object",
      properties: {
        time: { type: "string", enum: Object.keys(WN.TIMES), description: "How much time: M5 (5 min), M15, M30, H1 (an hour or more)." },
        mood: { type: "string", enum: Object.keys(WN.MOODS), description: "COZY, INTENSE, LIGHT, TIRED or NEW (something new)." },
      },
    },
    annotations: { readOnlyHint: true },
    run: async (s, a) => {
      const ask: any = {};
      if (a.time != null && a.time !== "") ask.time = check("time", a.time, Object.keys(WN.TIMES));
      if (a.mood != null && a.mood !== "") ask.mood = check("mood", a.mood, Object.keys(WN.MOODS));
      const [items, logs, status, prefs] = await Promise.all([s.items(), s.rows("log"), s.one("status", "phone"), s.one("prefs", "main")]);
      const tz = phoneZone(status);
      const ui = uiFromPrefs(prefs?.data ?? null);
      const all = logs.map((l) => l.data);
      const now = Date.now();
      let ranked;
      if (ui.smartWhatNow) ranked = WN.rank(items, all, ask, now, tz, outMoments(ui), WN.bedtimeOf(prefs?.data ?? null));
      else {
        // Smart What now switched off on the phone: its simple pick, like the web.
        const p = WN.quickPick(items, all, false, outMoments(ui), WN.bedtimeOf(prefs?.data ?? null), now, tz);
        const i = p && items.filter((x) => x.moment === p.moment && x.status === "ACTIVE").sort(byQueue)[0];
        ranked = i ? [{ item: i, moment: p.moment, reasons: [p.reason] }] : [];
      }
      return {
        smart: ui.smartWhatNow,
        picks: ranked.slice(0, 6).map((x) => ({ id: x.item.id, title: x.item.title, moment: x.moment, next: WN.story(x.item), reasons: x.reasons })),
        note: ranked.length ? undefined : "Nothing to suggest: no current picks in the moments that are shown.",
      };
    },
  },

  // P7-05d (T16 hobby time, T27, F14; D731): the phone's Stats page, achievements and Hall of fame, read only. Scrolling
  // time and pop-up counts are measured on the phone and are not online, so they are not here.
  get_stats: {
    description:
      "The user's hobby stats like the phone's Stats page: hobby time this week/month/year/all time (timed vs estimated), time per moment, top titles, highlights; every achievement with its progress; and the Hall of fame (finished titles with ratings). Read only. Scrolling time stays on the phone.",
    inputSchema: {
      type: "object",
      properties: {
        period: { type: "string", enum: ["WEEK", "MONTH", "YEAR", "ALL"], description: "Default WEEK." },
        moment: { ...momentEnum, description: "Only this moment's finished titles in the Hall of fame." },
      },
    },
    annotations: { readOnlyHint: true },
    run: async (s, a) => {
      const period = a.period == null || a.period === "" ? "WEEK" : check("period", a.period, ["WEEK", "MONTH", "YEAR", "ALL"]);
      const moment = a.moment == null || a.moment === "" ? null : momentOf(a.moment);
      const [items, logs, status] = await Promise.all([s.items(), s.rows("log"), s.one("status", "phone")]);
      const tz = phoneZone(status);
      const now = Date.now();
      const all = logs.map((l) => l.data);
      const sm = Stats.summary(period, items, all, calendarDay(now, tz), tz, now);
      const ach = Fame.achievements(items, all, tz, status?.data ?? null);
      const fame = Fame.hallOfFame(items, moment);
      return {
        period, from: sm.range[0], to: sm.range[1], hobbyTime: { ...sm.time, line: Stats.timeLine(sm.time) },
        activeDays: sm.activeDays, daysSoFar: sm.daysSoFar, finished: sm.finished, minutesPerMoment: sm.perMoment,
        topTitles: sm.topTitles.map((t) => ({ title: t.title, moment: t.moment, minutes: t.minutes })), mostTime: sm.bestMoment, highlights: sm.highlights,
        achievements: {
          unlocked: ach.filter((x) => x.unlocked).length, of: ach.length,
          list: ach.map((x) => ({ title: `${x.emoji} ${x.title}`, goal: x.description, unlocked: x.unlocked,
            progressPercent: x.unlocked ? 100 : x.progress == null ? undefined : Math.floor(x.progress * 100), countedOnPhone: x.progress == null && !x.unlocked ? true : undefined })),
        },
        hallOfFame: { line: fame.line, titles: fame.titles.slice(0, 50).map((i) => ({ id: i.id, title: i.title, moment: i.moment, rating: typeof i.rating === "number" ? i.rating : undefined, finishedAt: Number.isSafeInteger(i.finishedAt) && Math.abs(i.finishedAt) <= 8.64e15 ? new Date(i.finishedAt).toISOString() : undefined })), more: Math.max(0, fame.titles.length - 50) || undefined },
        note: "Scrolling time and pop-up counts are measured on the phone only and are not online.",
      };
    },
  },

  get_settings: {
    description: "The app's settings (daily goal, bedtime reminder and wind-down, streak freeze, Listen/Mihon apps, AniList user, Steam id, the YouTube Shorts and Reddit video blocker) and the phone's status: which app links are connected (Steam, PlayStation, Trakt, AniList, Listen), the last sync results, the car Bluetooth device, achievements and milestones.",
    inputSchema: { type: "object", properties: {} },
    annotations: { readOnlyHint: true },
    run: async (s) => {
      const [prefs, status] = await Promise.all([s.one("prefs", "main"), s.one("status", "phone")]);
      return {
        settings: prefs?.data ?? "Not uploaded yet (sign in on the phone first).",
        phoneStatus: status ? { ...status.data, reportedAt: status.updated_at } : "The phone hasn't reported yet.",
        note: "Passwords and keys (Steam key, PlayStation, Trakt) stay on the phone and can only be entered there.",
      };
    },
  },

  update_settings: {
    description: `Changes app settings. Allowed: ${Object.keys(SETTINGS_FIELDS).join(", ")}. bedtimeHour/bedtimeMinute are the bedtime reminder time (24h).`,
    inputSchema: { type: "object", properties: { changes: { type: "object" } }, required: ["changes"] },
    run: async (s, a) => {
      const cur = (await s.one("prefs", "main"))?.data ?? {};
      const next = { ...cur };
      for (const [k, v] of Object.entries(a.changes ?? {})) next[k] = coerce(SETTINGS_FIELDS, k, v);
      await s.put("prefs", [{ id: "main", data: next }]);
      return { settings: next };
    },
  },
};

// ---------------------------------------------------------------- MCP over HTTP (JSON-RPC)

const SERVER_INFO = { name: "hobbies", title: "Hobbies", version: "1.0.0" };
const INSTRUCTIONS =
  "This is the user's Hobbies app (an Android hobby tracker with a web version). Changes you make appear on their phone within seconds. " +
  "Moments: CAR (audiobook in the car), QUICK (manga in quick moments), KOBO (e-book on the Kobo), DECK (Steam Deck RPG at home), BIG_SCREEN (unplayed shelf game), BEDTIME (1-2 anime or series episodes before sleep). " +
  "Each moment has strictly one current pick (status ACTIVE) and an ordered Up next queue. Kobo reading can be switched off on the phone (get_overview shows switchedOff): then it has no pick or Up next and its titles wait on the ARCHIVED shelf. Call get_overview first, and use ids from it.";

const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, content-type, mcp-session-id, mcp-protocol-version, x-client-info, apikey",
  "Access-Control-Allow-Methods": "POST, GET, OPTIONS, DELETE",
  "Access-Control-Expose-Headers": "mcp-session-id",
};

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { ...CORS, "Content-Type": "application/json" } });
}

async function handle(store: Store, msg: any): Promise<any | null> {
  const { id, method, params } = msg ?? {};
  const isNotification = id === undefined || id === null;
  const ok = (result: any) => ({ jsonrpc: "2.0", id, result });
  const fail = (code: number, message: string) => ({ jsonrpc: "2.0", id, error: { code, message } });
  try {
    switch (method) {
      case "initialize":
        return ok({
          protocolVersion: params?.protocolVersion ?? "2025-06-18",
          capabilities: { tools: { listChanged: false } },
          serverInfo: SERVER_INFO,
          instructions: INSTRUCTIONS,
        });
      case "ping":
        return ok({});
      case "tools/list":
        return ok({
          tools: Object.entries(tools).map(([name, t]) => ({ name, description: t.description, inputSchema: t.inputSchema, annotations: t.annotations })),
        });
      case "tools/call": {
        const tool = tools[params?.name];
        if (!tool) return fail(-32602, `Unknown tool ${params?.name}`);
        try {
          const out = await tool.run(store, params?.arguments ?? {});
          return ok({ content: [{ type: "text", text: JSON.stringify(out, null, 1) }], structuredContent: out });
        } catch (e) {
          const text = e instanceof UserError ? e.message : `Something went wrong: ${(e as Error).message}`;
          return ok({ content: [{ type: "text", text }], isError: true });
        }
      }
      case "resources/list": return ok({ resources: [] });
      case "prompts/list": return ok({ prompts: [] });
      default:
        if (isNotification) return null;
        return fail(-32601, `Method not found: ${method}`);
    }
  } catch (e) {
    return isNotification ? null : fail(-32603, (e as Error).message);
  }
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response(null, { headers: CORS });

  // The secret is the last part of the path, or a Bearer token.
  const parts = new URL(req.url).pathname.split("/").filter(Boolean);
  const fromPath = parts.length >= 2 ? parts[parts.length - 1] : "";
  const auth = req.headers.get("authorization") ?? "";
  const secret = fromPath || (auth.startsWith("Bearer ") ? auth.slice(7) : "");
  const user = await userForSecret(secret).catch(() => null);
  if (!user) return json({ error: "This Hobbies link is not valid. Make a new one in the Hobbies web version under Settings › Connect Claude." }, 401);

  if (req.method === "GET") return new Response("Use POST for MCP messages.", { status: 405, headers: { ...CORS, Allow: "POST" } });
  if (req.method === "DELETE") return new Response(null, { status: 204, headers: CORS });
  if (req.method !== "POST") return json({ error: "Method not allowed" }, 405);

  let body: any;
  try { body = await req.json(); } catch { return json({ jsonrpc: "2.0", id: null, error: { code: -32700, message: "Parse error" } }, 400); }

  if (Array.isArray(body)) {
    // P7-05a3/c closeout (F01): each call of a batch reads and writes with its own Store (its own first reads and history).
    const out = (await Promise.all(body.map((m) => handle(new Store(user), m)))).filter(Boolean);
    return out.length ? json(out) : new Response(null, { status: 202, headers: CORS });
  }
  const out = await handle(new Store(user), body);
  return out ? json(out) : new Response(null, { status: 202, headers: CORS });
});
