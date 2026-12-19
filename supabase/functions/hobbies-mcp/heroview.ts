// @ts-nocheck: exact copy of web/heroview.js (checked by scripts/web-parity-check.mjs), for the Claude connector (P7-06 C4, D768).
// P7-06 C2 (plan §3.4, D605/D606): the web's strict readers for the hero's two display rows, `rpg/hero_view` (version 2)
// and `rpg/hero_today`, and their freshness rules. A port of the phone's readers (app/.../cloud/HeroView.kt read/shown/
// fallback, HeroToday.kt read/shown, RowSpec.kt, the section shapes in HeroViewSections.kt and HeroToday.kt); both run the
// golden cases in test-fixtures/p7-06/ (scripts/hero-view-check.mjs, run from web-parity-check.mjs in CI).
// Display only (D605): nothing here computes a reward, XP, level or progress, and nothing is ever written back.
// Pure: no network, no page.

/** 2^53 - 1: the largest whole number JavaScript holds exactly (HeroView.SAFE). */
export const SAFE = Number.MAX_SAFE_INTEGER;
export const VIEW_V = 2;
export const TODAY_V = 1;
export const OWN_LOOK = "own look";
export const VIEW_ID = "hero_view";
export const TODAY_ID = "hero_today";

export const VIEW_KEYS = ["v", "heroGen", "epoch", "heroRev", "heroFormat", "heroClass", "name", "summary", "look", "bosses", "zones", "story", "assets", "sec"];
export const TODAY_KEYS = ["v", "heroGen", "epoch", "heroRev", "day", "sec"];
export const SUMMARY_KEYS = ["class", "level", "xp", "xpToNextLevel", "gold", "home", "weapon", "armor", "title", "stickersOwned",
  "stickersTotal", "houseTier", "wornWeapon", "wornArmor", "wornHome"];
const SUMMARY_NUMBERS = new Set(["level", "xp", "xpToNextLevel", "gold", "stickersOwned", "stickersTotal"]);
const SUMMARY_REQUIRED = ["class", "level", "xp", "gold"];

// The phone's fixed texts (enums and constants), as the phone writes them.
export const MOMENTS = ["CAR", "QUICK", "KOBO", "DECK", "BIG_SCREEN", "BEDTIME"];
const QUEST_TIERS = ["busy", "easy", "adventure", "epic"];
const QUEST_STATES = ["open", "replaced", "skipped"];
const GOAL_KINDS = ["finish", "amount", "time", "custom"];
const GOAL_PERIODS = ["once", "week"];
const GOAL_STATES = ["active", "paused", "done"];
const FIGHT_SCOPES = ["WHOLE", "SEGMENT"];
const FIGHT_CAUSES = ["", "FINISH", "CATCH_UP"];
const LIFE_KINDS = ["fell", "revived"];
export const STREAK_TIERS = ["NONE", "BRONZE", "SILVER", "GOLD"];
const CONFIDENCES = ["EXACT", "ABOUT", "UNKNOWN", "REACHED", "AFFORD"];
// Caps (HeroViewSections: QUEST_DAYS, RAID_WEEKS, *_MAX).
const QUEST_DAYS = 2, RAID_WEEKS = 2, LIST_MAX = 50;

// ------------------------------------------------------------------ shapes (RowSpec.kt)

const isObj = (e) => e !== null && typeof e === "object" && !Array.isArray(e);
const isNum = (e) => typeof e === "number";
/** A whole number (no fraction, no text), at least [min]. */
export const int = (min = 0) => (e) => isNum(e) && Number.isInteger(e) && e >= min;
/** Any finite number (not text). */
export const num = (e) => isNum(e) && Number.isFinite(e);
export const text = (e) => typeof e === "string";
export const bool = (e) => typeof e === "boolean";
/** An ISO day "2026-12-19" that is a real date. */
export const day = (e) => {
  if (!text(e) || !/^[0-9]{4}-[0-9]{2}-[0-9]{2}$/.test(e)) return false;
  const [y, m, d] = e.split("-").map(Number);
  // setUTCFullYear, not Date.UTC: Date.UTC reads years 0-99 as 1900-1999 (P7-06C2-7; the phone's LocalDate.parse takes them).
  const t = new Date(0); t.setUTCFullYear(y, m - 1, d);
  return t.getUTCFullYear() === y && t.getUTCMonth() === m - 1 && t.getUTCDate() === d;
};
export const oneOf = (...values) => (e) => text(e) && values.includes(e);
export const intOf = (...values) => (e) => int(Number.MIN_SAFE_INTEGER)(e) && values.includes(e);
export const numMin = (min) => (e) => num(e) && e >= min;
export const nullable = (s) => (e) => e === null || s(e);
export const arr = (s, max = 10_000) => (e) => Array.isArray(e) && e.length <= max && e.every(s);
/** An object with string keys and values of [s] (perk levels, owned cards). */
export const map = (s) => (e) => isObj(e) && Object.values(e).every(s);
/** Exactly these keys, each of its spec. */
export const obj = (fields) => {
  const keys = Object.keys(fields).sort();
  return (e) => isObj(e) && sameKeys(e, keys) && keys.every((k) => fields[k](e[k]));
};
const sameKeys = (o, sortedKeys) => { const k = Object.keys(o).sort(); return k.length === sortedKeys.length && k.every((x, i) => x === sortedKeys[i]); };

/** The version of a section object ("v"), or null when it has none (text, fraction or missing). */
const version = (e) => (isObj(e) && isNum(e.v) && Number.isInteger(e.v) ? e.v : null);

/**
 * A reader's view of [sec]: [known] = name -> [version, shape]. Unknown names are left out (never shown generically); a
 * known one with another version or a failing shape is in `hidden`. Null when [sec] is not an object or a section is not an
 * object with a version (refused whole).
 */
export function sections(sec, known) {
  if (!isObj(sec)) return null;
  const shown = {}, hidden = [];
  for (const [name, body] of Object.entries(sec)) {
    if (!isObj(body) || version(body) == null) return null;
    const k = known[name];
    if (!k) continue;
    if (version(body) === k[0] && k[1](body)) shown[name] = body; else hidden.push(name);
  }
  return { shown, hidden };
}

/**
 * The 2^53 check over a whole row (HeroView.numbersSafe): a whole number beyond 2^53 - 1, or any other number at or
 * beyond it, refuses the row. JavaScript has already rounded such a number while reading JSON, so it shows up here as a
 * whole number that is not a safe integer (2^53 itself included).
 */
export function numbersSafe(e) {
  if (Array.isArray(e)) return e.every(numbersSafe);
  if (isObj(e)) return Object.values(e).every(numbersSafe);
  if (isNum(e)) return Number.isInteger(e) ? Math.abs(e) <= SAFE : Number.isFinite(e) && Math.abs(e) < SAFE;
  return e === null || typeof e === "string" || typeof e === "boolean";
}

// ------------------------------------------------------------------ section shapes (HeroViewSections.SPECS, HeroToday.SPECS)

const v1 = int(1);
const more = int(0);
const moment = oneOf(...MOMENTS);

export const VIEW_SECTIONS = {
  words: [1, obj({ v: v1, description: text, personality: text, relationship: text })],
  perks: [1, obj({ v: v1, perks: map(int(0)), tokens: int(0) })],
  quests: [1, obj({ v: v1,
    days: arr(obj({ day, closed: bool, slots: arr(obj({ key: text, tier: oneOf(...QUEST_TIERS), target: numMin(0), moment: oneOf("", ...MOMENTS), state: oneOf(...QUEST_STATES), swap: bool })) }), QUEST_DAYS),
    weeks: arr(obj({ week: day, minutes: int(0), moments: int(0), closed: bool }), RAID_WEEKS) })],
  goals: [1, obj({ v: v1, list: arr(obj({ id: text, kind: oneOf(...GOAL_KINDS), name: nullable(text), item: nullable(int(0)), moment: nullable(moment),
    amount: numMin(0), period: oneOf(...GOAL_PERIODS), due: nullable(day), state: oneOf(...GOAL_STATES), pinned: bool }), LIST_MAX), more })],
  fights: [1, obj({ v: v1,
    open: arr(obj({ item: int(0), run: int(1), ord: int(1), scope: oneOf(...FIGHT_SCOPES), stagePct: intOf(0, 10, 15) })),
    won: arr(obj({ item: int(0), run: int(1), ord: int(1), wonAt: int(0), cause: oneOf(...FIGHT_CAUSES), family: text, tier: int(0), boss: text, legacy: bool }), LIST_MAX), more })],
  runs: [1, obj({ v: v1, list: arr(obj({ item: int(0), run: int(1), startedAt: nullable(int(0)), finishedAt: int(0), progress: text, minutes: int(0),
    rating: nullable(int(0)), withdrawn: bool }), LIST_MAX), more })],
  companions: [1, obj({ v: v1, list: arr(obj({ item: int(0), name: text, plan: text, form: int(0), forms: int(1), born: int(0), legacy: bool,
    life: arr(obj({ kind: oneOf(...LIFE_KINDS), at: int(0), undone: bool })) }), LIST_MAX), more })],
  cards: [1, obj({ v: v1, owned: map(int(1)), fav: arr(text), hidden: int(0), locked: nullable(int(0)) })],
  events: [1, obj({ v: v1, lines: arr(text, LIST_MAX), more })],
  sets: [1, obj({ v: v1, done: arr(obj({ slug: text, at: int(0) })) })],
};

export const TODAY_SECTIONS = {
  numbers: [1, obj({ v: v1, level: int(0), xp: int(0), xpToNextLevel: int(0), hp: int(0), maxHp: int(0), missedDays: int(0), stats: map(int(0)) })],
  streak: [1, obj({ v: v1, days: int(0), tier: oneOf(...STREAK_TIERS), freezesLeft: int(0), firstWin: nullable(bool), combo: nullable(intOf(0, 2, 3)) })],
  progress: [1, obj({ v: v1,
    quests: arr(obj({ id: text, key: text, progress: numMin(0), target: numMin(0), done: bool })),
    raid: obj({ id: text, minutes: int(0), targetMinutes: int(0), moments: int(0), targetMoments: int(0), endsOn: day, closed: bool, done: bool }),
    goals: arr(obj({ id: text, progress: numMin(0), target: numMin(0) })) })],
  next: [1, obj({ v: v1, key: text, emoji: text, line: text, confidence: oneOf(...CONFIDENCES) })],
  gm: [1, obj({ v: v1, line: text })],
};

// ------------------------------------------------------------------ readers

const whole = (e) => (isNum(e) && Number.isInteger(e) ? e : null);
const textOrNull = (e) => e === null || text(e);
const epochOf = (e) => (e === null ? { ok: true, epoch: null } : text(e) ? { ok: true, epoch: e } : { ok: false });
const heroRevOf = (e) => (e === null ? { ok: true, rev: null } : whole(e) != null && e >= 0 ? { ok: true, rev: e } : { ok: false });

/** Only allow-listed keys; whole numbers where numbers belong (or their digits as text beyond 2^53), text elsewhere. */
function summaryOk(summary, hasClass) {
  const keys = Object.keys(summary);
  if (!keys.every((k) => SUMMARY_KEYS.includes(k))) return false;
  if (hasClass !== SUMMARY_REQUIRED.every((k) => keys.includes(k)) || (!hasClass && keys.length)) return false;
  return keys.every((k) => {
    const p = summary[k];
    if (p === null || typeof p === "object") return false;
    if (SUMMARY_NUMBERS.has(k)) return text(p) ? /^-?[0-9]+$/.test(p) && BigInt(p) * (BigInt(p) < 0n ? -1n : 1n) > BigInt(SAFE) : whole(p) != null;
    return text(p);
  });
}

/**
 * The strict view reader (HeroView.read): null (refused whole) for another version, a missing or extra key, a wrong type
 * or a big number as a number. Otherwise { heroGen, epoch, heroRev, data, sections, hidden }.
 */
export function readView(o) {
  if (!isObj(o) || !sameKeys(o, [...VIEW_KEYS].sort())) return null;
  if (!numbersSafe(o)) return null;
  if (whole(o.v) !== VIEW_V) return null;
  const gen = whole(o.heroGen); if (gen == null || gen < 0) return null;
  const ep = epochOf(o.epoch); if (!ep.ok) return null;
  const hr = heroRevOf(o.heroRev); if (!hr.ok) return null;
  if (!textOrNull(o.name) || !textOrNull(o.heroClass)) return null;
  if (o.look !== null && o.look !== OWN_LOOK) return null;
  if (whole(o.heroFormat) == null || o.heroFormat < 1) return null;
  if (whole(o.bosses) == null || o.bosses < 0) return null;
  if (!isObj(o.summary) || !summaryOk(o.summary, o.heroClass !== null)) return null;
  if (!Array.isArray(o.zones) || !o.zones.every((z) => isObj(z) && sameKeys(z, ["from", "zone"]) && whole(z.from) != null && z.from >= 0 && text(z.zone) && z.zone.length > 0)) return null;
  if (!Array.isArray(o.story) || o.story.length || !Array.isArray(o.assets) || o.assets.length) return null;
  const sec = sections(o.sec, VIEW_SECTIONS);
  if (!sec) return null;
  return { heroGen: gen, epoch: ep.epoch, heroRev: hr.rev, data: o, sections: sec.shown, hidden: sec.hidden };
}

/** The strict today reader (HeroToday.read): null (refused whole) or { heroGen, epoch, heroRev, day, sections, hidden }. */
export function readToday(o) {
  if (!isObj(o) || !sameKeys(o, [...TODAY_KEYS].sort())) return null;
  if (!numbersSafe(o)) return null;
  if (whole(o.v) !== TODAY_V) return null;
  const gen = whole(o.heroGen); if (gen == null || gen < 0) return null;
  const ep = epochOf(o.epoch); if (!ep.ok) return null;
  const hr = heroRevOf(o.heroRev); if (!hr.ok) return null;
  if (!day(o.day)) return null;
  const sec = sections(o.sec, TODAY_SECTIONS);
  if (!sec) return null;
  return { heroGen: gen, epoch: ep.epoch, heroRev: hr.rev, day: o.day, sections: sec.shown, hidden: sec.hidden };
}

/**
 * What a reader may take from the hero row while the view isn't fresh (HeroView.fallback): the allow-listed summary,
 * the name and the time-zone history. Nothing else (no words, perks, claims, seed or look ids). A summary number
 * JavaScript could not hold exactly is left out (the phone would show its digits as text).
 */
export function fallback(hero) {
  const s = isObj(hero?.summary) ? hero.summary : {};
  const summary = {};
  for (const k of SUMMARY_KEYS) {
    const p = s[k];
    if (text(p)) summary[k] = p;
    else if (isNum(p) && (Number.isInteger(p) ? Number.isSafeInteger(p) : Number.isFinite(p) && Math.abs(p) < SAFE)) summary[k] = p;
  }
  const zones = [];
  const z = hero?.stable?.zones;
  if (Array.isArray(z)) for (const e of z) if (isObj(e) && Number.isSafeInteger(e.from) && e.from >= 0 && text(e.zone) && e.zone) zones.push({ from: e.from, zone: e.zone });
  return { summary, name: text(hero?.name) ? hero.name : null, zones };
}

/**
 * The view's freshness (HeroView.shown): "none" (no hero online), "older" (no readable view: from an older app; the
 * fallback), "updating" (a view of another hero row, generation or history; the fallback), or "fresh" (the view's
 * values may be shown). [heroRev]/[viewRev] are the rows' online `rev`s, [headGen]/[headEpoch] the head's.
 */
export function shownView(heroRev, hero, viewRev, view, headGen, headEpoch) {
  if (heroRev == null || !isObj(hero)) return { kind: "none" };
  const r = readView(view);
  if (r == null || viewRev == null) return { kind: "older", fallback: fallback(hero) };
  if (r.heroGen === headGen && r.epoch === headEpoch && (r.heroRev != null ? r.heroRev === heroRev : viewRev > heroRev))
    return { kind: "fresh", view: r.data, sections: r.sections, hidden: r.hidden };
  return { kind: "updating", fallback: fallback(hero) };
}

/**
 * Today's row (HeroToday.shown): exactly the view's rule plus the day. "fresh" (of today's game day), "otherDay" (fresh
 * for this hero but of another day: greyed), or "no" (not usable).
 */
export function shownToday(heroRev, todayRev, today, headGen, headEpoch, gameDay) {
  if (heroRev == null || todayRev == null) return { kind: "no" };
  const r = readToday(today);
  if (r == null) return { kind: "no" };
  const fresh = r.heroGen === headGen && r.epoch === headEpoch && (r.heroRev != null ? r.heroRev === heroRev : todayRev > heroRev);
  if (!fresh) return { kind: "no" };
  return { kind: r.day === gameDay ? "fresh" : "otherDay", row: r };
}

/**
 * The one seam the pages read the hero through (plan §3.4 "One read", DEFERRED P7-04a-7). Today: the three rows and the
 * head as this page last read them separately ({ data, rev, deleted } each; a missing or deleted row counts as absent).
 * Once the P7-04b server read (hobbies_hero_read) is deployed at P7-13 this is the place that switches to it.
 * Returns { view: shownView(...), today: shownToday(...), gameDay }.
 */
export function readHero({ hero, view, today, head }, gameDay) {
  const live = (r) => (r && !r.deleted && r.data != null ? r : null);
  const h = live(hero), v = live(view), t = live(today);
  // The head not read (no answer yet): generation -1 matches no row, so nothing counts as fresh (only the fallback).
  const gen = head ? whole(head.heroGen) ?? -1 : -1, epoch = head?.epoch ?? null;
  return {
    view: shownView(h?.rev ?? null, h?.data ?? null, v?.rev ?? null, v?.data ?? null, gen, epoch),
    today: h ? shownToday(h.rev, t?.rev ?? null, t?.data ?? null, gen, epoch, gameDay) : { kind: "no" },
    gameDay,
  };
}

/** Quests of today's row matched to the view's saved quests of the same day (plan §3.3: progress only for listed quests). */
export function questsOfDay(viewSections, todayRow) {
  const days = viewSections?.quests?.days ?? [];
  const d = days.find((x) => x.day === todayRow?.day);
  if (!d) return null;
  const prog = todayRow?.sections?.progress?.quests ?? [];
  return {
    closed: d.closed,
    // As the phone lists them (QuestBook.quests): every slot but a replaced one; a skipped one says so.
    list: d.slots.filter((s) => s.state !== "replaced").map((s) => ({ slot: s, progress: prog.find((p) => p.id === `quest:${d.day}:${s.key}` && p.key === s.key) ?? null })),
  };
}
