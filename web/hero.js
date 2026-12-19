// P7-06 C2 (plan §3.4, D765 look "character sheet"): the web's Hero tab and the title sheet's finished runs. Read only:
// it shows what the phone wrote into the hero's display rows (web/heroview.js reads them strictly); it computes no
// reward, XP, level or progress (D605), has no hero action and no generate button (AM-02), and fetches no picture
// (C6 brings pictures; until then a drawn placeholder). Pure: returns HTML text from the reader's result.
import { questsOfDay } from "./heroview.js";

const own = (o, k) => (typeof k === "string" && Object.hasOwn(o, k) ? o[k] : undefined);
const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));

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
const MOMENT_EMOJI = { CAR: "🎧", QUICK: "📖", KOBO: "📚", DECK: "🎮", BIG_SCREEN: "📺", BEDTIME: "🌙" };
const MOMENT_COLOR = { CAR: "var(--amber)", QUICK: "var(--rose)", KOBO: "#9BE38B", DECK: "var(--violet)", BIG_SCREEN: "var(--mint)", BEDTIME: "#8EA2FF" };

const fmt = (x) => (Number.isInteger(x) ? String(x) : (Math.round(x * 10) / 10).toFixed(1));
function time(min) {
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
const questEmoji = (slot) => own(MOMENT_EMOJI, slot.moment) ?? own(POOL, slot.key)?.[0] ?? "🎯";
const pct = (p, t) => (t > 0 ? Math.round(Math.max(0, Math.min(1, p / t)) * 100) : 0);
const bar = (p, t, color, label) => `<div class="bar" role="progressbar" aria-valuemin="0" aria-valuemax="100" aria-valuenow="${pct(p, t)}" aria-label="${esc(label)}"><i style="width:${pct(p, t)}%;background:${color}"></i></div>`;
const dayText = (d) => new Date(d + "T12:00:00Z").toLocaleDateString(undefined, { weekday: "long", day: "numeric", month: "short", timeZone: "UTC" });
const shortDay = (d) => new Date(d + "T12:00:00Z").toLocaleDateString(undefined, { day: "numeric", month: "short", year: "numeric", timeZone: "UTC" });
// The phone's replay word by type (ui/AppState.kt replayWord), capitalised.
const REPLAY_WORD = (type) => (type === "GAME" ? "Replay" : type === "ANIME" || type === "SERIES" ? "Rewatch" : type === "AUDIOBOOK" ? "Relisten" : "Reread");
const newer = `<p class="faint small hv-newer">Newer on your phone. Reload this page to see it.</p>`;

/** The title a section names by id, from the title rows this page holds; "a title" when unknown or deleted (R5). */
const titleOf = (items, id) => { const i = id == null ? null : items.get(String(id)); return i && typeof i.title === "string" ? i.title : "a title"; };

/** A personal goal's wording (ui/screens/GoalsUi.kt label/status), with the today row's progress when it has one. */
function goalLine(g, prog, items, moments) {
  const item = g.item == null ? null : items.get(String(g.item));
  const what = item?.title ?? (g.moment ? own(moments, g.moment)?.label : null) ?? "a title";
  const unit = own({ MANGA: "chapters", AUDIOBOOK: "chapters", ANIME: "episodes", SERIES: "episodes", EBOOK: "%" }, item?.type) ?? "units";
  const weekly = g.period === "week";
  const hours = (m) => fmt(m / 60);
  const label = g.kind === "finish" ? `Finish ${what}` : g.kind === "amount" ? `Log ${fmt(g.amount)} ${unit} of ${what}`
    : g.kind === "time" ? `${hours(g.amount)} h on ${what}${weekly ? " every week" : ""}` : (g.name ?? "Your own goal");
  const due = g.due ? ` · by ${shortDay(g.due)}` : "";
  let status, show = null;
  if (g.state === "done") status = "Done ✅";
  else if (g.state === "paused") status = "Paused";
  else if (!prog) status = "Open";
  else if (g.kind === "time") { status = `${hours(Math.min(prog.progress, prog.target))} of ${hours(prog.target)} h${weekly ? " this week" : ""}`; show = prog; }
  else if (g.kind === "amount") { status = `${fmt(Math.min(prog.progress, prog.target))} of ${fmt(prog.target)} ${unit}`; show = prog; }
  else status = "Open";
  return `<div class="hv-row"><div class="hv-t"><div>${esc(label)}<span class="faint small">${esc(due)}</span></div>${show ? bar(show.progress, show.target, "var(--rose)", label) : ""}</div><span class="small muted">${esc(status)}</span></div>`;
}

/**
 * The Hero tab. [r] = heroview.readHero(...); [items] = the title rows (Map id -> title); [moments] = the app's moment
 * names; [ui] = { allEvents }: the page's own toggles; [loaded] = whether the profile was read.
 */
export function heroPage(r, { items, moments, ui = {}, loaded = true }) {
  if (!loaded) return `<div class="center muted">Reading your online profile…</div>`;
  const v = r.view;
  if (v.kind === "none") return `<section class="card hv-empty"><h2>🧭 No hero yet</h2><p class="muted">Make your hero in Hobbies on your phone. It shows up here once your phone syncs.</p></section>`;
  const t = r.today;
  const fresh = v.kind === "fresh";
  const sec = fresh ? v.sections : {};
  const hidden = new Set(fresh ? v.hidden : []);
  const core = fresh ? v.view : v.fallback;
  const sum = core.summary ?? {};
  // Today's numbers only beside a fresh view (plan §3.3/§3.4: while the view isn't fresh, the summary alone).
  const tRow = fresh && (t.kind === "fresh" || t.kind === "otherDay") ? t.row : null;
  const ts = tRow?.sections ?? {};
  const tHidden = new Set(tRow?.hidden ?? []);
  const old = tRow != null && t.kind === "otherDay";
  const dim = old ? " hv-old" : "";

  // What the page is showing, said plainly (plan §3.4 states).
  const stateLine = !fresh
    ? (v.kind === "updating" ? "Updating from your phone. Only your hero's summary is shown until your phone syncs."
      : "From an older Hobbies app on your phone. Update Hobbies on your phone to see more here.")
    : t.kind === "fresh" ? "Today's numbers from your phone · Your hero updates when your phone syncs"
      : old ? `From ${dayText(tRow.day)}. Open Hobbies on your phone to refresh.`
        : "As of the last hero save · Today's numbers come when your phone syncs";
  const live = fresh && t.kind === "fresh";

  // ---------------------------------------------------------------- left: the hero card
  const n = ts.numbers;
  const level = n?.level ?? sum.level;
  // The today row holds total XP and what is left to the next level; the phone's within-level bar needs values the row
  // doesn't carry (DEFERRED P7-06C2-4), so the web says only what is left.
  const xp = n ? `${n.xpToNextLevel} XP to Level ${n.level + 1}` : "";
  // The class: the view names it; the fallback summary only by its label (the same table as the phone).
  const cls = fresh ? v.view.heroClass : Object.keys(CLASS_LABEL).find((k) => CLASS_LABEL[k] === sum.class) ?? null;
  const words = sec.words;
  const st = ts.streak;
  const tokens = sec.perks?.tokens;
  const nums = [
    n ? `<span class="${dim}"><b>${n.hp}/${n.maxHp}</b>HP</span>` : "",
    sum.gold != null ? `<span><b>${esc(sum.gold)}</b>gold</span>` : "",
    st ? `<span class="${dim}"><b>🔥 ${st.days}</b>day streak</span>` : "",
    st ? `<span class="${dim}"><b>❄ ${st.freezesLeft}</b>freezes left</span>` : "",
  ].join("");
  // Gear and home as the phone's Hero screen names them (summary texts; B27-T05): what was earned, not what is worn.
  const gear = [sum.weapon && `🗡️ ${sum.weapon}`, sum.armor && `🛡️ ${sum.armor}`, sum.home && `🏠 ${sum.home}`].filter((x) => typeof x === "string" && x).join("   ");
  const heroCard = `<section class="card hv-hero" aria-label="Your hero">
    <div class="hv-portrait" aria-hidden="true">${own(CLASS_EMOJI, cls) ?? "🧭"}</div>
    <h2 class="hv-name">${esc(core.name || "Your hero")}</h2>
    <p class="hv-sub">${esc(sum.class ?? "")}${level != null ? `<span class="${n ? dim : ""}">${sum.class ? " · " : ""}Level ${esc(level)}${xp ? ` · ${esc(xp)}` : ""}</span>` : ""}</p>
    <div class="hv-nums">${nums}</div>
    ${words ? `<p class="hv-words">“${esc([words.description, words.personality, words.relationship].filter(Boolean).join(". "))}”</p>` : hidden.has("words") ? newer : ""}
    ${gear ? `<p class="small muted hv-gear">${esc(gear)}</p>` : ""}
    ${sum.title ? `<p class="small muted">Title: ${esc(sum.title)}</p>` : ""}
    ${fresh && v.view.look === "own look" ? `<p class="small faint">Wearing your own look</p>` : ""}
  </section>`;

  // Streak, perks and the five stats.
  const perkChips = sec.perks ? Object.entries(sec.perks.perks).filter(([, lv]) => lv > 0).map(([k, lv]) => {
    const [e, l] = own(PERKS, k) ?? ["✨", k];
    return `<span class="hv-chip" title="${esc(l)} rank ${lv}">${e} ${esc(l)} ${"★".repeat(Math.min(lv, 5))}</span>`;
  }).join("") : "";
  const streakBits = st ? [`${st.days} day${st.days === 1 ? "" : "s"}`, own(TIERS, st.tier) || "", st.firstWin === true ? "first win today ✓" : st.firstWin === false ? "first win still to come" : "",
    st.combo ? `combo ×${st.combo}` : ""].filter(Boolean).join(" · ") : "";
  const stats = n ? Object.entries(n.stats).map(([k, x]) => `<span><b>${esc(x)}</b>${esc(k.charAt(0).toUpperCase() + k.slice(1))}</span>`).join("") : "";
  const streakCard = (st || sec.perks || n || tHidden.has("streak") || hidden.has("perks")) ? `<section class="card hv-sec">
    <h2>🔥 Streak and perks</h2>
    ${st ? `<p class="${dim}" style="margin:0">${esc(streakBits)}</p>` : tHidden.has("streak") ? newer : ""}
    ${perkChips || tokens != null ? `<div class="hv-chips">${perkChips}${tokens != null ? `<span class="hv-chip">${tokens} freeze token${tokens === 1 ? "" : "s"}</span>` : ""}</div>` : hidden.has("perks") ? newer : ""}
    ${stats ? `<div class="hv-stats${dim}">${stats}</div>` : tHidden.has("numbers") ? newer : ""}
  </section>` : "";

  // ---------------------------------------------------------------- right: next reward, quests, raid, goals, recent
  const next = ts.next, gm = ts.gm;
  const nextCard = (next || gm || tHidden.has("next")) ? `<section class="card hv-sec${dim}">
    <h2>${esc(next?.emoji || "⭐")} Next reward</h2>
    ${next ? `<p class="hv-next">${esc(next.line)}</p>` : tHidden.has("next") ? newer : ""}
    ${gm ? `<p class="hv-gm">${esc(gm.line)}</p>` : ""}
  </section>` : "";

  let questBody;
  if (!fresh) questBody = `<p class="muted small">Your quests show here when your phone syncs.</p>`;
  else if (hidden.has("quests") || tHidden.has("progress")) questBody = newer;
  else if (!sec.quests) questBody = `<p class="muted small">Your quests are in Hobbies on your phone.</p>`;
  else if (!tRow) questBody = `<p class="muted small">Today's quest progress comes when your phone syncs.</p>`;
  else {
    const q = questsOfDay(sec, tRow);
    // A new game day whose quests the phone has not picked yet (plan §3.3): nothing is guessed.
    if (!q) questBody = `<p class="muted small">Today's quests are picked when your phone next syncs.</p>`;
    else if (!q.list.length) questBody = `<p class="muted small">No quests for this day.</p>`;
    else questBody = q.list.map(({ slot, progress }) => {
      const txt = questText(slot);
      const done = progress?.done === true && slot.state !== "skipped";
      if (slot.state === "skipped") return `<div class="hv-row faint"><div class="hv-ic" aria-hidden="true">${questEmoji(slot)}</div><div class="hv-t"><div>${esc(txt)}</div><div class="small">Skipped · no penalty</div></div></div>`;
      return `<div class="hv-row"><div class="hv-ic" aria-hidden="true">${questEmoji(slot)}</div><div class="hv-t"><div>${esc(txt)}</div>
        ${progress ? bar(progress.progress, progress.target, own(MOMENT_COLOR, slot.moment) ?? "var(--violet)", txt) : ""}</div>
        <span class="small ${done ? "hv-done" : "muted"}">${done ? "✓ done" : progress ? `${fmt(Math.min(progress.progress, progress.target))}/${fmt(progress.target)}` : ""}</span></div>`;
    }).join("") + (q.closed ? `<p class="faint small">This day is closed.</p>` : "");
  }
  const questCard = `<section class="card hv-sec${dim}"><h2>🎯 ${old ? "Quests" : "Today's quests"}</h2>${questBody}</section>`;

  const raid = ts.progress?.raid;
  const raidCard = raid ? `<section class="card hv-sec${dim}"><h2>⚔️ This week's raid</h2>
    <p class="muted small" style="margin:0">${raid.done ? "Raid done ✓" : raid.closed ? "Closed" : `Ends ${esc(dayText(raid.endsOn))}`}</p>
    <div class="hv-row"><div class="hv-t"><div>Time together: ${raid.minutes} of ${raid.targetMinutes} min</div>${bar(raid.minutes, raid.targetMinutes, "var(--amber)", "Raid time")}</div></div>
    <div class="hv-row"><div class="hv-t"><div>Moments used: ${raid.moments} of ${raid.targetMoments}</div>${bar(raid.moments, raid.targetMoments, "var(--mint)", "Raid moments")}</div></div>
  </section>` : "";

  const goals = sec.goals;
  const gprog = ts.progress?.goals ?? [];
  const goalCard = goals || hidden.has("goals") ? `<section class="card hv-sec${dim}"><h2>🏁 Goals</h2>
    ${goals ? (goals.list.length ? goals.list.map((g) => goalLine(g, gprog.find((p) => p.id === g.id) ?? null, items, moments)).join("")
      + (goals.more ? `<p class="faint small">and ${goals.more} more on your phone</p>` : "") : `<p class="muted small">No goals yet. Add one in Hobbies on your phone.</p>`) : newer}
  </section>` : "";

  // Ready-made lines from the phone: shown as text only (escaped), never parsed.
  const ev = sec.events;
  const lines = ev ? (ui.allEvents ? ev.lines : ev.lines.slice(0, 5)) : [];
  const eventCard = ev || hidden.has("events") ? `<section class="card hv-sec"><h2>📜 Recent</h2>
    ${ev ? (lines.length ? lines.map((l) => `<div class="hv-ev">${esc(l)}</div>`).join("")
      + (ev.lines.length > 5 ? `<button class="btn small" data-heroevents style="margin-top:8px">${ui.allEvents ? "Show fewer" : `Show all ${ev.lines.length}`}</button>` : "")
      + (ui.allEvents && ev.more ? `<p class="faint small">${ev.more} older on your phone</p>` : "") : `<p class="muted small">Nothing yet.</p>`) : newer}
  </section>` : "";

  return `<p class="hv-state${live ? " on" : ""}" role="status">${esc(stateLine)}</p>
    <div class="hv-sheet">
      <div class="hv-side">${heroCard}${streakCard}</div>
      <div class="hv-col">${nextCard}<div class="hv-two">${questCard}${raidCard}</div><div class="hv-two">${goalCard}${eventCard}</div></div>
    </div>
    <p class="faint small hv-foot">Your story stays in Hobbies on your phone · Pictures come later</p>`;
}

/** The hero's words for the Now tab card (P5-04a, D194): only from a fresh view's `words` section, else null. */
export function heroWords(r) {
  if (r.view.kind !== "fresh") return null;
  const w = r.view.sections.words;
  return w && w.description ? { name: r.view.view.name ?? "", description: w.description, personality: w.personality, relationship: w.relationship } : null;
}

/** T5: the title sheet's finished runs (a fresh view's `runs` section), newest first; "" when there are none to show. */
export function runsBlock(r, itemId, type) {
  if (r.view.kind !== "fresh") return "";
  const runs = r.view.sections.runs;
  if (!runs) return r.view.hidden.includes("runs") ? `<label>Finished runs</label>${newer}` : "";
  const list = runs.list.filter((x) => String(x.item) === String(itemId)).sort((a, b) => b.finishedAt - a.finishedAt);
  const more = runs.more ? `<p class="faint small">Older runs of your titles are on your phone.</p>` : "";
  if (!list.length) return runs.more ? `<label>Finished runs</label>${more}` : "";
  const when = (ms) => new Date(ms).toLocaleDateString(undefined, { day: "numeric", month: "short", year: "numeric" });
  return `<label>Finished runs · ${list.length}</label><div class="history"><table>${list.map((x) => `<tr>
    <td class="small faint">${x.run > 1 ? `${REPLAY_WORD(type)} #${x.run}` : "First time"}</td>
    <td class="small">${esc(when(x.finishedAt))}${x.progress ? ` · ${esc(x.progress)}` : ""}${x.minutes ? ` · ${esc(time(x.minutes))}` : ""}${x.rating ? ` · ${"★".repeat(Math.min(5, x.rating))}` : ""}${x.withdrawn ? " · taken back" : ""}</td></tr>`).join("")}</table>${more}</div>`;
}
