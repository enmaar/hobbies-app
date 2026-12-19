// P7-06 C4 (plan §3.4 "Claude connector", §3.5; D607 = A, D768, D769): what Claude's hero tools return, worked out
// from the hero's two display rows (`rpg/hero_view`, `rpg/hero_today`) through the SAME strict readers the web uses
// (heroview.ts = web/heroview.js) and the phone's wording (herotext.ts = web/herotext.js). Pure: no network.
// - The phone computes everything (D605): nothing here works out a reward, XP, level, HP or progress.
// - Never to Claude (D609, any card option): look ids, the time-zone history (`zones`, used for the day rule only),
//   custom goal names, the event lines, the seed, claims. Each tool's output has a written allow-list (OUT, below);
//   scripts/hero-tools-check.mjs walks every output against it.
// - States like the web (plan §3.4): fresh; the view fresh but today's row of another day ("asOf"); no usable today
//   row ("today": "updating"); the view not fresh: the hero row's allow-listed summary and name only ("updating" or
//   "olderApp"); no hero.
import { readHero, questsOfDay, fallback, OWN_LOOK } from "./heroview.ts";
import { PERKS, TIERS, CLASS_LABEL, questText, replayWord, goalText, goalUnit } from "./herotext.ts";
import { gameDay, calendarDay, zoneAt } from "./dayrules.ts";
import { isNewKindId } from "./ids.ts";

const own = (o: any, k: any) => (typeof k === "string" && o && Object.hasOwn(o, k) ? o[k] : undefined);
/** A moment as an ISO time, or null when it is out of a date's range (the readers allow up to 2^53 - 1; never throws). */
const iso = (ms: number) => { const d = new Date(ms); return Number.isFinite(d.getTime()) ? d.toISOString() : null; };

/** ChatGPT closeout F04: the profile was replaced (new history or hero generation) while a tool read it: nothing mixed is shown. */
export const REPLACED = { state: "updating", note: "The online profile was just replaced from the phone while this was read. Ask again in a moment." };
export const NO_HERO = { state: "noHero", note: "No hero yet: the user hasn't picked a class in the app (Hero tab)." };
const NEWER = "Written by a newer Hobbies app on the phone; this connector can't read this part yet.";
const NOTES = {
  updating: "The phone hasn't synced this hero yet. Only the hero's summary is shown; the rest comes when the phone syncs (open Hobbies on the phone).",
  olderApp: "There is no readable hero summary for Claude from the phone yet (an older Hobbies app, or it hasn't written one). Only the hero's summary is shown; updating Hobbies on the phone and opening it fixes this.",
  todayUpdating: "Today's numbers come when the phone syncs (open Hobbies on the phone).",
  fresh: "Worked out on the phone; it updates when the phone syncs.",
  summary: "The top-level level, XP and gold are as of the last hero save; `today` holds the current numbers.",
};

/**
 * Reads the rows a tool needs (the one seam, plan §3.4 "One read"; DEFERRED P7-04a-7): the hero row, the two display
 * rows and the head, as read separately now ({ data, rev, updated_at } each, null when absent or deleted). Once the
 * P7-04b server read (hobbies_hero_read) is deployed at P7-13 this is where the connector switches to it.
 * [reportedZone] = the zone the phone last reported (used only before the hero has a zone history).
 */
export function heroState(rows: { hero: any; view: any; today: any; head: any }, now: number, reportedZone: string) {
  // The zone the phone was in at a moment (the hero's zone history, strictly read; never returned); the reported zone
  // only when it is a real zone (review: a bad one must never make a tool fail).
  const zones = rows.hero?.data ? fallback(rows.hero.data).zones : [];
  const reported = validZone(reportedZone) ? reportedZone : "Europe/Brussels";
  const zoneOf = (ms: number) => zoneAt(zones, ms, reported);
  const day = gameDay(now, zoneOf(now));
  const r = readHero({ hero: rows.hero, view: rows.view, today: rows.today, head: rows.head }, day);
  /** The phone's local calendar day of a moment (finish dates on the phone's screens), or null out of range. */
  const localDay = (ms: number) => (iso(ms) == null ? null : calendarDay(ms, zoneOf(ms)));
  return { r, hero: rows.hero, gameDay: day, localDay, priv: privateValues(rows, zones) };
}
/**
 * ChatGPT closeout F02: the values of these rows that never go to Claude (D609), as lower-case text: custom goal words
 * and goal ids, the event lines, the zones, a look id, the seed, claims. Read from the raw rows (also from parts the
 * readers hide), only to keep them out of the text fields Claude does get. Values under 3 characters aren't matched.
 */
function privateValues(rows: any, zones: any[]) {
  const v = rows.view?.data, h = rows.hero?.data, out: string[] = [];
  const add = (x: any) => { if ((typeof x === "string" || typeof x === "number") && String(x).trim().length >= 3) out.push(String(x).trim().toLowerCase()); };
  const list = (x: any) => (Array.isArray(x) ? x : []);
  for (const g of list(v?.sec?.goals?.list)) { add(g?.name); add(g?.id); }
  for (const l of list(v?.sec?.events?.lines)) add(l);
  for (const z of [...zones, ...list(v?.zones)]) add(z?.zone);
  if (v?.look !== OWN_LOOK) add(v?.look);
  add(h?.seed);
  for (const c of Array.isArray(h?.claimed) ? h.claimed : h?.claimed && typeof h.claimed === "object" ? Object.keys(h.claimed) : []) add(c);
  return out;
}
/** Text that names an id of the app's own kinds (minted `<kind>_<32 hex>` or derived `<kind>:<part>`), as ids.ts reads them. */
function hasId(t: string) {
  for (const m of t.toLowerCase().matchAll(/(?<![a-z0-9_])[a-z]{2,6}(?:_[0-9a-f]{32}|(?::[a-z0-9-]+)+)/g)) if (isNewKindId(m[0])) return true;
  return false;
}
export const HIDDEN_TEXT = "(Hidden: this line holds something that stays on the phone.)";
/**
 * F02: a text field Claude may get, unless it holds a private value of these rows (as a whole word or phrase, anywhere
 * outside a real name) or an app id. Real titles and names ([keep]: hobby titles, the hero's and the companions' names)
 * never count as a match by themselves; a private value that only appears inside one of them is not a leak.
 */
const WORD = /[\p{L}\p{N}]/u;
function safeText(st: St, t: any, keep: string[]): string | null {
  if (typeof t !== "string") return null;
  const low = t.toLowerCase();
  const spans: [number, number][] = [];
  for (const k of keep) if (typeof k === "string" && k) for (let i = low.indexOf(k.toLowerCase()); i >= 0; i = low.indexOf(k.toLowerCase(), i + 1)) spans.push([i, i + k.length]);
  let masked = low;
  for (const [a, b] of spans) masked = masked.slice(0, a) + "\u0000".repeat(b - a) + masked.slice(b);
  if (hasId(masked)) return null;
  for (const p of st.priv) {
    for (let i = low.indexOf(p); i >= 0; i = low.indexOf(p, i + 1)) {
      const j = i + p.length;
      const whole = !(WORD.test(low[i - 1] ?? "") && WORD.test(p[0])) && !(WORD.test(low[j] ?? "") && WORD.test(p[p.length - 1]));
      if (whole && !spans.some(([a, b]) => a <= i && j <= b)) return null;
    }
  }
  return t;
}
/** The names a line may legitimately hold: the titles, the hero's name, the companions' names (longest first). */
function keepOf(st: St, items?: Map<string, any>) {
  const v = st.r.view, k: string[] = [];
  for (const i of items?.values() ?? []) if (typeof i?.title === "string") k.push(i.title);
  if (v.kind === "fresh") { k.push(v.view.name); for (const c of v.sections.companions?.list ?? []) k.push(c.name); }
  return k.filter((x) => typeof x === "string" && x).sort((a, b) => b.length - a.length);
}
const STATS = ["strength", "dexterity", "intelligence", "wisdom", "luck"]; // HeroToday.kt: Stat.entries' labels, lower case
const SUM_NUM = ["level", "xp", "xpToNextLevel", "gold", "stickersOwned", "stickersTotal", "houseTier", "wornWeapon", "wornArmor"];
const SUM_TEXT = ["home", "weapon", "armor", "title", "wornHome"];
/** F01/F02: the summary keys Claude gets: whole numbers (or their digits), a phone class, text without ids or private values. */
function summaryOut(st: St, s: any) {
  const o: any = {};
  for (const [k, x] of Object.entries(s ?? {})) {
    if (SUM_NUM.includes(k)) { if ((Number.isSafeInteger(x) && (x as number) >= 0) || (typeof x === "string" && /^[0-9]{1,30}$/.test(x))) o[k] = x; }
    else if (k === "class") { if (Object.values(CLASS_LABEL).includes(x as string)) o[k] = x; }
    else if (SUM_TEXT.includes(k)) { const t = safeText(st, x, keepOf(st)); if (t != null) o[k] = t; }
  }
  return o;
}
function validZone(z: any) { if (typeof z !== "string" || !z) return false; try { new Intl.DateTimeFormat("en", { timeZone: z }); return true; } catch { return false; } }

type St = ReturnType<typeof heroState>;

/** The view's state for a tool: "fresh", "updating", "olderApp" or "none". */
const viewState = (st: St) => (st.r.view.kind === "older" ? "olderApp" : st.r.view.kind);
/** Today's row beside a fresh view (never beside a fallback, as on the web): the row, its state and its day. */
function todayOf(st: St) {
  const t = st.r.today;
  if (st.r.view.kind !== "fresh" || (t.kind !== "fresh" && t.kind !== "otherDay")) return { row: null, state: "updating" };
  return { row: t.row, state: t.kind, asOf: t.kind === "otherDay" ? t.row.day : undefined };
}
const notFresh = (st: St) => ({ state: viewState(st), note: own(NOTES, viewState(st)) });
const titleOf = (items: Map<string, any>, id: any) => { const i = id == null ? null : items.get(String(id)); return i && typeof i.title === "string" ? i.title : "a title"; };

// ------------------------------------------------------------------ get_hero

/** get_hero: the hero card (what the tool returned before P7-06, from the display rows, without the worn look's id). */
/** No hero row, or one without a class (nothing to show): the tools' old "no hero yet" answer. */
const noHero = (st: St) => st.r.view.kind === "none" || (st.r.view.kind !== "fresh" && !Object.keys(st.r.view.fallback.summary).length);

export function heroOut(st: St): any {
  const v = st.r.view;
  if (noHero(st)) return NO_HERO;
  const lastUpdated = st.hero?.updated_at ?? null;
  if (v.kind !== "fresh") {
    const fb = v.fallback; // summary (allow-listed keys) and name; its zones are never returned
    return { ...notFresh(st), ...summaryOut(st, fb.summary), name: fb.name, lastUpdated };
  }
  const sec = v.sections, hidden = new Set(v.hidden);
  const out: any = { state: "fresh", note: `${NOTES.fresh} ${NOTES.summary}`, ...summaryOut(st, v.view.summary), name: v.view.name, heroClass: v.view.heroClass, bosses: v.view.bosses };
  if (v.view.look === OWN_LOOK) out.look = OWN_LOOK;
  const said = (t: any) => safeText(st, t, keepOf(st)) ?? HIDDEN_TEXT;
  if (sec.words) out.words = { description: said(sec.words.description), personality: said(sec.words.personality), relationship: said(sec.words.relationship) };
  else if (hidden.has("words")) out.words = NEWER;
  if (sec.perks) {
    out.perks = Object.fromEntries(Object.entries(sec.perks.perks).filter(([k, lv]: any) => lv > 0 && own(PERKS, k)).map(([k, lv]) => [own(PERKS, k)[1], lv]));
    out.freezeTokens = sec.perks.tokens;
  } else if (hidden.has("perks")) out.perks = NEWER;
  const t = todayOf(st);
  if (!t.row) out.today = { state: "updating", note: NOTES.todayUpdating };
  else {
    const ts = t.row.sections, th = new Set(t.row.hidden);
    const today: any = { state: t.state, gameDay: t.row.day };
    if (t.asOf) today.asOf = t.asOf;
    const n = ts.numbers;
    if (n) Object.assign(today, { level: n.level, xp: n.xp, xpToNextLevel: n.xpToNextLevel, hp: n.hp, maxHp: n.maxHp, missedDays: n.missedDays, stats: Object.fromEntries(STATS.filter((k) => Object.hasOwn(n.stats, k)).map((k) => [k, n.stats[k]])) });
    else if (th.has("numbers")) today.numbers = NEWER;
    const s = ts.streak;
    if (s) {
      today.streak = { days: s.days, tier: own(TIERS, s.tier) || "none", freezesLeft: s.freezesLeft };
      if (s.firstWin != null) today.streak.firstWinToday = s.firstWin;
      if (s.combo != null) today.streak.combo = s.combo;
    } else if (th.has("streak")) today.streak = NEWER;
    out.today = today;
  }
  out.lastUpdated = lastUpdated;
  return out;
}

// ------------------------------------------------------------------ get_quests

/** get_quests: today's quests, the week's raid, personal goals (never a custom goal's own words), next reward, game master line. */
export function questsOut(st: St, items: Map<string, any>, momentLabel: (m: string) => string | undefined): any {
  const v = st.r.view;
  if (noHero(st)) return NO_HERO;
  if (v.kind !== "fresh") return notFresh(st);
  const sec = v.sections, hidden = new Set(v.hidden);
  const t = todayOf(st);
  const ts = t.row?.sections ?? {}, th = new Set(t.row?.hidden ?? []);
  const out: any = { state: "fresh", gameDay: st.gameDay, today: t.state };
  if (t.asOf) out.asOf = t.asOf;
  if (!t.row) out.note = NOTES.todayUpdating;

  // Quests: the view's saved quests of the today row's day, with that row's progress (plan §3.3; as the web).
  if (hidden.has("quests") || th.has("progress")) out.quests = NEWER;
  else if (!sec.quests) out.quests = "Saved quests are switched off on the phone.";
  else if (t.row) {
    const q = questsOfDay(sec, t.row);
    if (!q) out.quests = "Today's quests are picked when the phone next syncs.";
    else {
      out.quests = q.list.map(({ slot, progress }: any) => {
        const e: any = { text: questText(slot), tier: slot.tier, state: slot.state };
        if (slot.moment) e.moment = slot.moment;
        if (progress && slot.state !== "skipped") Object.assign(e, { progress: progress.progress, target: progress.target, done: progress.done === true });
        return e;
      });
      out.questsClosed = q.closed;
    }
  }
  const raid = ts.progress?.raid;
  if (raid) out.raid = { minutes: raid.minutes, targetMinutes: raid.targetMinutes, moments: raid.moments, targetMoments: raid.targetMoments, endsOn: raid.endsOn, closed: raid.closed, done: raid.done };

  // Goals: the label as the phone words it; a custom goal is "Your own goal" (its own words never leave for Claude).
  if (sec.goals) {
    const prog = ts.progress?.goals ?? [];
    out.goals = sec.goals.list.map((g: any) => {
      const item = g.item == null ? null : items.get(String(g.item));
      const what = (typeof item?.title === "string" ? item.title : null) ?? (g.moment ? momentLabel(g.moment) : null) ?? "a title";
      const e: any = { kind: g.kind, label: goalText({ ...g, name: null }, what, item?.type), period: g.period, state: g.state, pinned: g.pinned };
      if (g.item != null) e.itemId = g.item;
      if (g.moment) e.moment = g.moment;
      if (g.due) e.due = g.due;
      const p = prog.find((x: any) => x.id === g.id);
      if (p && (g.kind === "time" || g.kind === "amount")) Object.assign(e, { progress: p.progress, target: p.target, unit: g.kind === "time" ? "minutes" : goalUnit(item?.type) });
      return e;
    });
    if (sec.goals.more) out.moreGoals = sec.goals.more;
    if (th.has("progress")) out.goalProgress = NEWER;
  } else if (hidden.has("goals")) out.goals = NEWER;

  const said = (t: any) => safeText(st, t, keepOf(st, items)) ?? HIDDEN_TEXT;
  if (ts.next) out.nextReward = { emoji: said(ts.next.emoji), line: said(ts.next.line), confidence: ts.next.confidence };
  else if (th.has("next")) out.nextReward = NEWER;
  if (ts.gm) out.gameMaster = said(ts.gm.line);
  return out;
}

// ------------------------------------------------------------------ get_collection

/** get_collection: fights (open and won), companions (names and life events, D607 = A), cards (counts), finished sets. */
export function collectionOut(st: St, items: Map<string, any>): any {
  const v = st.r.view;
  if (noHero(st)) return NO_HERO;
  if (v.kind !== "fresh") return notFresh(st);
  const sec = v.sections, hidden = new Set(v.hidden);
  const out: any = { state: "fresh", note: NOTES.fresh, bossesDefeated: v.view.bosses };
  const part = (name: string, make: () => any) => { if (own(sec, name)) out[name] = make(); else if (hidden.has(name)) out[name] = NEWER; };
  part("fights", () => {
    const f = sec.fights;
    const o: any = {
      // stagePct is the phone's stage plan (a boss stage every 10 or 15 %), 0 = no plan yet: never a percentage done.
      open: f.open.map((x: any) => ({ itemId: x.item, title: titleOf(items, x.item), run: x.run, scope: x.scope, stageEveryPct: x.stagePct || null })),
      won: f.won.map((x: any) => {
        const e: any = { itemId: x.item, title: titleOf(items, x.item), run: x.run, wonOn: st.localDay(x.wonAt), tier: x.tier };
        if (x.cause) e.how = x.cause === "CATCH_UP" ? "caught up" : "finished";
        if (x.boss) e.boss = safeText(st, x.boss, keepOf(st, items)) ?? HIDDEN_TEXT; // the phone names a boss only once won and spoiler-safe
        return e;
      }),
    };
    if (f.more) o.moreWon = f.more;
    return o;
  });
  part("companions", () => {
    const c = sec.companions;
    const o: any = {
      list: c.list.map((x: any) => ({ itemId: x.item, title: titleOf(items, x.item), name: x.name, bodyPlan: x.plan, form: x.form, forms: x.forms,
        born: iso(x.born), life: x.life.filter((e: any) => !e.undone).map((e: any) => ({ kind: e.kind, at: iso(e.at) })) })),
    };
    if (c.more) o.more = c.more;
    return o;
  });
  part("cards", () => {
    const c = sec.cards;
    const counts = Object.values(c.owned) as number[];
    const o: any = { different: counts.length, copies: counts.reduce((a, b) => a + b, 0), favourites: c.fav.length };
    if (c.hidden) o.hiddenUntilLater = c.hidden; // owned cards the phone still hides (spoilers): a count only
    if (c.locked != null) o.stillToFind = c.locked;
    return o;
  });
  part("sets", () => sec.sets.done.map((x: any) => ({ set: x.slug, finishedOn: st.localDay(x.at) })));
  return out;
}

// ------------------------------------------------------------------ get_title_history

/** get_title_history: finished runs (first time, replays), newest first; of one title when [itemId] is given. */
export function historyOut(st: St, items: Map<string, any>, itemId: number | null): any {
  const v = st.r.view;
  if (noHero(st)) return NO_HERO;
  if (v.kind !== "fresh") return notFresh(st);
  const runs = v.sections.runs;
  if (!runs) return { state: "fresh", runs: v.hidden.includes("runs") ? NEWER : [] };
  const list = runs.list.filter((x: any) => itemId == null || String(x.item) === String(itemId)).sort((a: any, b: any) => b.finishedAt - a.finishedAt);
  const out: any = {
    state: "fresh",
    runs: list.map((x: any) => {
      const item = items.get(String(x.item));
      const again = item ? replayWord(item.type) : "Run";
      const e: any = { itemId: x.item, title: titleOf(items, x.item), run: x.run, label: x.run > 1 ? `${again} #${x.run}` : "First time", finishedOn: st.localDay(x.finishedAt) };
      if (x.startedAt != null) e.startedOn = st.localDay(x.startedAt);
      if (x.progress) e.progress = x.progress;
      if (x.minutes) e.minutes = x.minutes;
      if (x.rating != null) e.rating = x.rating;
      if (x.withdrawn) e.takenBack = true;
      return e;
    }),
  };
  // The count is over all titles; for one title only "there may be older ones".
  if (runs.more) { if (itemId == null) out.olderRunsOnPhone = runs.more; else out.olderRunsMayBeOnPhone = true; }
  return out;
}

// ------------------------------------------------------------------ the written output allow-lists (plan §3.5)

/**
 * Every key path a tool may return ("a.b", "[]" = any list entry; perks and stats by each of the phone's own names, F01).
 * Nothing else; checked by scripts/hero-tools-check.mjs on every state.
 */
const SUMMARY = ["class", "level", "xp", "xpToNextLevel", "gold", "home", "weapon", "armor", "title", "stickersOwned", "stickersTotal", "houseTier", "wornWeapon", "wornArmor", "wornHome"];
export const OUT: Record<string, string[]> = {
  get_hero: ["state", "note", ...SUMMARY, "name", "heroClass", "bosses", "look", "words", "words.description", "words.personality", "words.relationship",
    "perks", ...Object.values(PERKS).map(([, name]) => `perks.${name}`), "freezeTokens", "today", "today.state", "today.note", "today.gameDay", "today.asOf", "today.level", "today.xp", "today.xpToNextLevel",
    "today.hp", "today.maxHp", "today.missedDays", "today.stats", ...STATS.map((k) => `today.stats.${k}`), "today.numbers", "today.streak", "today.streak.days",
    "today.streak.tier", "today.streak.freezesLeft", "today.streak.firstWinToday", "today.streak.combo", "lastUpdated"],
  get_quests: ["state", "note", "gameDay", "today", "asOf", "quests", "quests[]", "quests[].text", "quests[].tier", "quests[].state", "quests[].moment",
    "quests[].progress", "quests[].target", "quests[].done", "questsClosed", "raid", "raid.minutes", "raid.targetMinutes", "raid.moments",
    "raid.targetMoments", "raid.endsOn", "raid.closed", "raid.done", "goals", "goals[]", "goals[].kind", "goals[].label", "goals[].period",
    "goals[].state", "goals[].pinned", "goals[].itemId", "goals[].moment", "goals[].due", "goals[].progress", "goals[].target", "goals[].unit",
    "moreGoals", "goalProgress", "nextReward", "nextReward.emoji", "nextReward.line", "nextReward.confidence", "gameMaster"],
  get_collection: ["state", "note", "bossesDefeated", "fights", "fights.open", "fights.open[]", "fights.open[].itemId", "fights.open[].title",
    "fights.open[].run", "fights.open[].scope", "fights.open[].stageEveryPct", "fights.won", "fights.won[]", "fights.won[].itemId", "fights.won[].title",
    "fights.won[].run", "fights.won[].wonOn", "fights.won[].tier", "fights.won[].how", "fights.won[].boss", "fights.moreWon", "companions",
    "companions.list", "companions.list[]", "companions.list[].itemId", "companions.list[].title", "companions.list[].name",
    "companions.list[].bodyPlan", "companions.list[].form", "companions.list[].forms", "companions.list[].born", "companions.list[].life",
    "companions.list[].life[]", "companions.list[].life[].kind", "companions.list[].life[].at", "companions.more", "cards", "cards.different",
    "cards.copies", "cards.favourites", "cards.hiddenUntilLater", "cards.stillToFind", "sets", "sets[]", "sets[].set", "sets[].finishedOn"],
  get_title_history: ["state", "note", "runs", "runs[]", "runs[].itemId", "runs[].title", "runs[].run", "runs[].label", "runs[].finishedOn",
    "runs[].startedOn", "runs[].progress", "runs[].minutes", "runs[].rating", "runs[].takenBack", "olderRunsOnPhone", "olderRunsMayBeOnPhone"],
};
/** Every key path of [o] in the OUT spelling. */
export function pathsOf(o: any, at = ""): string[] {
  if (Array.isArray(o)) return [at + "[]", ...o.flatMap((x) => pathsOf(x, at + "[]")).filter((p) => p !== at + "[]")];
  if (o === null || typeof o !== "object") return [];
  const out: string[] = [];
  for (const [k, x] of Object.entries(o)) {
    const p = at ? `${at}.${k}` : k;
    out.push(p, ...pathsOf(x, p));
  }
  return out;
}

