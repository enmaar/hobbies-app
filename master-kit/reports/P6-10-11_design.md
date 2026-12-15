# P6-10, P6-11 design: yearly review and lifetime prestige (early, paper only)

**Status:** EARLY DESIGN (paper only), written 2026-12-15 by the roadmap planning thread; picks marked (D198) were made
by Claude under the owner's standing D198 rule and can be changed by the owner before the build. Build needs the
dependencies integrated and its own GO (D198: approval of this plan = build GO after the batch before it merged).
**Gates:** P6-10: G09 (privacy of shared/exported stats; habit data), G14 (fictional monthly recap uses story canon).
P6-11: G05 (reward economy; numbers only after simulations), G11 (prestige / ascension and its looks). All OPEN.
**Contracts:** C01, C06, C11 (P6-10); C01, C05, C11 (P6-11); AM-02. **I-rows:** I13 (P6-10); none (P6-11).
**Inherited cases:** B42-T01, B42-T02 (P6-10); B44-T01, B44-T02, B44-T03 (P6-11).
**Kit files read** (Drive, sha256 equal to `v1.1/MANIFEST.tsv`): `prompts/P6-10.md`, `prompts/P6-11.md`,
`specs/NARRATIVE_AND_WORLD.md`, `specs/PROGRESSION_AND_FEATURES.md`. Not read here (the build reads them):
`specs/AUDIT_CORRECTIVE_CONTRACTS.md`, `registers/ORIGINAL_ACCEPTANCE_CASES.md`, `registers/INTEGRATION_ACTIVATION.md`.
**D-numbers used:** D04, D09, D30, D81, D128, D157, D177, D187, D188, D198, D199; new D266–D269.

**Honest answer on combining:** these two should stay **separate builds**. They share no screens and no data;
P6-10 is LOW-RISK presentation, P6-11 changes the hero save (RISKY) and needs simulations and an owner numbers card
first. Only the paper design is shared.

## 1. Goal
**P6-10:** a calm **year in review**: editable yearly goals with a progress ring, a year selector, an honest annual
summary (time, titles, chapters, favourites, rewards, top moment) that can be shared privately, the existing monthly
recap card, a separate **fictional** monthly adventure recap, and an optional gentle "welcome back" summary.
**P6-11:** an **endgame** that never takes anything away: permanent ascension ranks at lifetime milestones, cosmetic
looks and a village monument, opt-in only, with level, XP, gold, gear, cards and home all kept.

## 2. What exists today
- Stats: `data/Stats.kt` (`Snapshot`, `minutesBy`, `finished`, game-day clock), `ui/screens/Stats.kt` (heatmap,
  shortcuts to Hall of Fame, Recap, Week). Monthly share card `Recap.draw` in `ui/screens/Fame.kt`.
- Week summary `data/Weekly.kt`, `ui/screens/Week.kt`: measured minutes only, pop-up outcomes over the whole history
  first (B24-F02), never "time saved" (D81).
- Personal goals: designed in P5-02 (D177, minted `goal_<32 hex>` in `stable.goals`, optional date or period).
- XP curve `Rpg.xpFor(level) = 50·(level−1)·level` in `rpg/RpgEngine.kt`: **no maximum level** exists. Level floor:
  `peakLevel` in `StableRewards` (D30), `fairXp` floor. Looks kept in `stable.looks` (D157); identity versions P5-04.
- Simulation tool: `scripts/progression-check.mjs` (P4-14).

## 3. Design: P6-10 yearly review
- **Year:** calendar year in the phone's zone, days by game day (`DayClock`); leap years by `java.time`. Logs dated in
  the future are excluded. Imported history counts with an "imported" mark; replays are shown apart from first finishes.
- **Measured vs estimated:** minutes from timers/integrations are "measured"; minutes from length estimates are
  "estimated" and shown separately; no causal or "saved" claims.
- **Yearly goals:** ordinary P5-02 goals (`stable.goals`) with a date of 31 Dec (category or time goals), shown as a
  ring in the year view. They pay **exactly as D180 already says** (measured once within P5-02's cap, custom nothing);
  P6-10 adds no reward rule and no "no-pay" flag (that would be a new hero field). Past years' goals stay (P5-02 never
  hard-deletes). If P5-02's schema cannot express a year window without a new field, the build stops and is relabelled
  (save format → ChatGPT; new backup format → RISKY).
- **Annual summary:** derived from history every time (no stored copy), so totals always equal the underlying records
  (B42-T02); an empty year shows a friendly empty state.
- **Sharing (G09, D268):** a share image and text built locally; a preview with toggles before anything leaves the
  phone; never raw scroll, prayer, fitness or location data; no ids or account data; accessible text alternative.
- **Monthly recaps:** the factual card (existing) and a fictional adventure recap built **locally** from unlocked story
  events (template text). AI wording is a later paid consumer through the one gateway with a G07 envelope (AM-02); if
  absent or out of budget the local text shows. No paid call in this build.
- **Return summary:** optional, off by default; after a long break shows what is waiting (vault, unlocked chapters),
  never what was "lost". Never in car or bedtime (D187/D188).
- **Sunday outcome ratio (B24):** reuse Week's honest denominator in the year view.
- Save/sync impact: none planned (derived; preferences in `UiPrefs`).

## 4. Design: P6-11 prestige and endgame
- **Lifetime XP is never reset.** Level, XP, gold, gear, cards, home, perks, claims stay exactly as they are (D04, D09, D30).
- **Ascension ranks:** thresholds on lifetime XP (numbers after simulations with high-level fixtures, D269). When a
  rank is reached the hero shows "Ascension available"; the owner opts in with a tap (never forced, never a pop-up in
  car/bedtime). Opt-in appends `stable.ascend` marks `AscMark(at, rank, defVersion)` (`at` through `markTime`, never
  trimmed, unlike `looks` `takeLast(MARKS_KEEP)` at `rpg/StableRewards.kt:421`); derived id `asc:<rank>` (D128, kind
  registered in `web/ids.js` + `ids-check.mjs`), one per rank. **Cancel** appends a cancel mark (append-only, nothing
  removed) and is offered only within the existing 10-minute Undo window (`rpg/Surprises.kt:160`) and before any bonus
  or reward has been paid under that rank; after that the rank stays (rule 5: nothing paid is taken back, nothing
  re-pays on a repeat opt-in). Restore keeps marks.
- **What a rank gives:** a title, a code-drawn aura in the HD-2D scene (free), a look variant through P5-05's wardrobe
  (paid art later via gateway + G07), a monument `bld:mon-asc-<rank>` in the P6-05 catalog. A bonus multiplier only if
  the owner approves it on D269 (capped, no stacking, applies only from the opt-in time, rule 5).
- **Display projection** (optional, only if approved): "rank ★2, level 7 of this ascent" shown beside the real level;
  switching it off restores the plain display; the stored data never changes.
- **Not ascending is equally valid:** no missed reward, no nag.
- **Save/sync:** new hero field → **new backup format number** (older apps refuse; no data migration; empty in older
  files). Online hero row carries the marks; web only reads (rule 6).

**Depends on unwritten designs:** P5-05 wardrobe (look slots for ascension variants); P6-09 monument catalog and its
format bump. Default: each RISKY batch has its own bump; sharing one is only possible when P6-11 stacks **after** P6-09
on one branch (never two persistence batches in parallel, AM-08 (4)). P6-10 needs P5-02b goals built (approved, D177).

## 5. Build split and risk
| Part | What | Risk (D144) | Review | Owner stop |
|---|---|---|---|---|
| P6-10 | Year view, yearly goals (P5-02 goals), share image, monthly recaps (local), return summary | LOW-RISK | 2 internal | privacy card D268, group phone test |
| P6-11s | Endgame simulations (no app code) | LOW-RISK | 2 internal | numbers/display card D269 |
| P6-11 | Ascension marks, opt-in/Undo, aura, monument, display | RISKY (new backup format) | 2 internal + ChatGPT | phone test, owner merge |
P6-10 could join a LOW-RISK group with P6-08's museum screens (Stats entry points) under D199 if built in the same
window; P6-11 stays alone.

## 6. Acceptance criteria and evidence
1. B42-T01: leap year, year boundary in two zones, replay and imported history counted as designed; future logs excluded.
2. B42-T02: empty year; editable year goals (a measured year goal pays once per D180, editing pays nothing); totals equal underlying records; share image has no ids/secrets, preview
   with consent; TalkBack text alternative.
3. Measured and estimated minutes shown apart; no "saved"/causal wording (string check).
4. Offline factual recap; fictional recap falls back to local text; no gateway call (unit test with gateway mock).
5. No raw scroll/prayer/fitness/location in any export (fixture with private-box data).
6. B44-T01: high-level fixtures (level 50, 100, 200), opt-in, cancel, repeat ascension; no level/XP/gold/gear/card
   change (equality test before/after).
7. B44-T02: bonus only if approved and capped; backup/restore and cloud row keep ranks; older app refuses the file.
8. B44-T03: owner approves thresholds and display policy (D269) before activation; simulation report shows unlock times.
9. Undo/restore never duplicates a rank or a monument; cancel after the Undo window or after a paid bonus is refused; previous looks selectable.
10. Unit tests green; smoke sections `review` (P6-10) and `ascend` (P6-11) plus the core set.

## 7. Decisions
| D | Question | Pick | Type |
|---|---|---|---|
| D266 | Split and recap | Separate builds P6-10, P6-11s, P6-11; fictional recap local-first, no paid call in P6-10 | small (picked under D198) |
| D267 | Yearly goals | Reuse P5-02 goals with a year window, paying per D180 (no new rule or field); return summary off by default | small (picked under D198) |
| D268 | What a shared annual summary may contain (G09) | A: preview with per-section toggles; habits and notes off by default (recommended). B: totals only, no titles. C: totals + titles, no toggles | OWNER CARD: privacy |
| D269 | Ascension thresholds, bonus and display (G05/G11, after simulations) | A: cosmetic ranks only, no bonus, no display projection (recommended). B: A + optional reversible display projection. C: B + capped modest XP bonus | OWNER CARD: numbers / taste |

## 8. Traceability
| Clause / case / row | Section |
|---|---|
| Yearly goals, ring, year selector, past records | 3, AC 2 |
| Measured vs estimated, no time saved; B24 ratio; I13 | 3, AC 3 |
| Privacy-safe share, consent preview; G09; B42-T02 | 3, AC 2, 5, D268 |
| Leap/timezone/imported/replay; B42-T01 | 3, AC 1 |
| Fictional recap separate, AI fallback; AM-02 | 3, AC 4 |
| Lifetime XP never reset, opt-in, no forced prestige; B44-T01..T03 | 4, AC 6–9 |
| Max level check | 2 (none exists) |
| Simulations before numbers (G05) | 5 P6-11s, D269 |

## 9. Design check
One independent reviewer (fresh context, code + kit checked) 2026-12-15: 4 findings (1 H / 1 M / 2 L); all taken:
F1 (H) "yearly goals pay nothing" contradicted D180 (measured P5-02 goals pay once) and would need a new field: follow D180 (§3, D267).
F2 (M) ascension Undo removed marks, could take back or re-pay a bonus; marks pattern trims: append-only cancel mark,
only within the Undo window and before any pay, never trimmed (§4).
F3 (L) shared format bump with P6-09 only when stacked sequentially (AM-08 (4)) (§4).
F4 (L) P6-10 dependency on P5-02b goals and `asc` kind registration named (§4).
