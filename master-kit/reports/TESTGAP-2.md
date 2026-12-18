# Test-gap pass 2 (tests only), 2026-12-16

**Risk:** LOW-RISK (tests only, no production code, no save/sync/ID change). **Sync/IDs/save format:** no.
**Branch:** `claude/project-thread-9jas1f`. Coordinator brief: "Moto, dig deep" item 5 (owner "go", standing approval for ready work).

## Goal
Unit tests for code merged today with weak coverage: card packs (P5-14b), rituals (P7-02), discovery (P7-01), widget looks (P7-07), paid picture import. Crafting (P5-14, 100 % lines) and year in review (P6-10, 97 %) were already well covered and got no new tests.

## Coverage (local Jacoco, not committed; lines covered before → after)
| File | Before | After | Notes |
|---|---|---|---|
| `rpg/CardPacks.kt` | 358/372, branches 416/602 | 361/372, branches 503/602 | every manifest and registry refusal, update rules (D477), drop steps (D238) |
| `rituals/Rituals.kt` | 215/227, br 318/425 | 224/227, br 363/425 | texts, real steps, gaps |
| `rituals/RitualStore.kt` | 41/42, br 43/50 | 41/42, br 48/50 | strict per-row drop + `.bad` copy |
| `discovery/Discover.kt` | 26/140 | 46/140 | status line, time text, Someday add; the rest needs a `Context` |
| `widget/WidgetLooks.kt` | 8/91 | 33/91 | draw evidence, +1 rule; the rest is Glance state |
| `generation/PaidImport.kt` | 80/235 | 86/235 | damaged list set aside, rollback guard; import/refresh need a `Context` |

## Tests added (5 files, 62 tests)
`rpg/CardPacksRulesGapTest` (25), `rituals/RitualsGapTest` (17), `discovery/DiscoverGapTest` (7), `generation/PaidImportGapTest` (7), `widget/WidgetLooksGapTest` (6).
Local: full unit suite 2365 tests green before the review fixes (`createDebugUnitTestCoverageReport`); the five classes green again after the fixes (62/62). CI on the head commit is the evidence of record.

## Reviews (D110, LOW-RISK: one round)
Two fresh-context reviewers: **9.2 / 9.2**, ACCEPT WITH MINOR FOLLOW-UP. Fix list applied (no second round):
- Vacuous or weak checks tightened: rollback journal now names the real picture hash in hostile spellings, plus a positive case (unlisted picture removed, listed one kept); manifest "no cards"/"too many cards" cases match their own refusal; Minimal-payload line and `sampleUsed` echo removed; cap test renamed; Discover time text asserts the exact time; Someday moment checked against a fixed table and confirmed duplicates checked.
- Added: all 22 reserved names (any case), `endMin == 1440` kept, MAX_STEPS refusal, remove with the clock set back, `poolAt` order across packs, late-evening hours.
- `Locale.ROOT` for formatted pack names; `failAtForTest` reset before each test too.
- Production findings → `DEFERRED.md` "Test-gap pass 2": TG2-1 (holdText "null", unreachable), TG2-2 (`whenText` zone), TG2-3 (cap override can raise).

## R1–R6
R1 n/a (no restore/sync change). R2 n/a for code; tests pin `.part`/journal clean-up. R3 n/a (no reward/money path). R4 strengthened (manifest, registry, ZIP names, rituals codec, stash format). R5 ids pinned to their grammar, nothing re-keyed. R6 synthetic fixtures only.

## Emulator
None: no application code changed (testing policy: a closeout without app code keeps the last emulator evidence).
