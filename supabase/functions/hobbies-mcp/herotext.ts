// @ts-nocheck: exact copy of web/herotext.js (checked by scripts/web-parity-check.mjs), for the Claude connector (P7-06 C4, D768).
// P7-06 C4 (D768): the phone's wording for the hero's display rows, shared by the web's Hero tab (web/hero.js) and the
// Claude connector (supabase/functions/hobbies-mcp/herotext.ts is an exact copy, checked by scripts/web-parity-check.mjs).
// Plain text only (no HTML); the tables are checked against the phone's source in scripts/hero-view-check.mjs (D766).
// Display only (D605): nothing here computes a reward, XP, level or progress.

const own = (o, k) => (typeof k === "string" && Object.hasOwn(o, k) ? o[k] : undefined);

// The phone's names for its fixed values (rpg/RpgModel.kt HeroClass and Perk, DayWins.Tier).
export const CLASS_EMOJI = { KNIGHT: "🛡️", MAGE: "🔮", THIEF: "🗡️", PALADIN: "⚜️", MONK: "🥋" };
export const CLASS_LABEL = { KNIGHT: "Knight", MAGE: "Mage", THIEF: "Thief", PALADIN: "Paladin", MONK: "Monk" };
export const PERKS = { SCHOLAR: ["📜", "Scholar"], FLAME: ["🔥", "Flame Keeper"], TREASURE: ["💰", "Treasure Hunter"], LUCKY: ["⭐", "Lucky Star"],
  LOOT: ["🎯", "Keen Eye"], IRON: ["🛡️", "Iron Will"], FROST: ["❄️", "Frost Ward"] };
export const TIERS = { NONE: "", BRONZE: "🥉 Bronze", SILVER: "🥈 Silver", GOLD: "🥇 Gold" };
// The quest pool's wording for quests without a hobby of their own (rpg/RpgEngine.kt questPool, the keys never change).
export const POOL = { manga: ["📖", "Read 3 manga chapters"], listen: ["🎧", "Listen to 30 minutes of your audiobook"], episode: ["🌙", "Watch an episode"],
  deck: ["🎮", "Play an hour on the Steam Deck"], big: ["📺", "Play an hour on the big screen"], kobo: ["📚", "Read 10% of your Kobo book"],
  two: ["🌈", "Enjoy two different hobbies"], hour: ["⏳", "Spend an hour on hobbies"], manga5: ["🥊", "Read 5 manga chapters"] };

export const fmt = (x) => (Number.isInteger(x) ? String(x) : (Math.round(x * 10) / 10).toFixed(1));
export function time(min) {
  const m = Math.trunc(min);
  return m < 60 ? `${m} minutes` : m % 60 === 0 ? `${m / 60} hour${m === 60 ? "" : "s"}` : `${Math.trunc(m / 60)} h ${m % 60} min`;
}
/** A quest slot's wording (QuestBook.sizedText without the title name; the pool's text for a quest without a hobby). */
export function questText(slot) {
  const n = slot.target, one = n === 1;
  switch (slot.moment) {
    case "QUICK": return `Read ${fmt(n)} chapter${one ? "" : "s"} of manga`;
    case "CAR": return `Listen to ${time(n)} of your audiobook`;
    case "BEDTIME": return `Watch ${fmt(n)} episode${one ? "" : "s"}`;
    case "DECK": return `Play ${time(n)} on the Steam Deck`;
    case "BIG_SCREEN": return `Play ${time(n)} on the big screen`;
    case "KOBO": return `Read ${fmt(n)}% of your Kobo book`;
    default: return own(POOL, slot.key)?.[1] ?? "A quest";
  }
}
// The phone's replay word by type (ui/AppState.kt replayWord), capitalised.
export const replayWord = (type) => (type === "GAME" ? "Replay" : type === "ANIME" || type === "SERIES" ? "Rewatch" : type === "AUDIOBOOK" ? "Relisten" : "Reread");

/** The unit a goal of a title counts in (ui/screens/GoalsUi.kt). */
export const goalUnit = (type) => own({ MANGA: "chapters", AUDIOBOOK: "chapters", ANIME: "episodes", SERIES: "episodes", EBOOK: "%" }, type) ?? "units";
/**
 * A personal goal's label (ui/screens/GoalsUi.kt label): [what] = the title's or moment's name ("a title" when unknown).
 * A custom goal's own words are its label only when [g].name is given (the web; the connector never passes them).
 */
export function goalText(g, what, type) {
  const weekly = g.period === "week";
  return g.kind === "finish" ? `Finish ${what}` : g.kind === "amount" ? `Log ${fmt(g.amount)} ${goalUnit(type)} of ${what}`
    : g.kind === "time" ? `${fmt(g.amount / 60)} h on ${what}${weekly ? " every week" : ""}` : (g.name ?? "Your own goal");
}
