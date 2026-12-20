# P8-W1-B1a — Home refinements (Phase 8 Wave 1, LOW-RISK, look only, D787)

**Authorization:** owner card "Approve B1a" 2026-12-20 15:49 UTC after look card `card_b1a.png` (Art Director follow-up brief to Hobbies Test 1278, section B1a only; B2a/B2b are separate batches). Stacked on Batch 1 (PR #276).
**Risk:** LOW-RISK (look and taps only). No saved data, preferences, IDs, migrations, backup, sync, money, rewards, eligibility, Undo or timing change.

## What changed
1. **One-tap Up next on every Home title** (Normal focus panel, flat rows, Compact, Large): its own ≥48 dp line "Up next · <real next title> ›" opens that moment's queue (existing `library(m)` route: Library, "Now & up next"; Back returns to Home with the default Home start tab). Empty queue: "Add next ›" opens the existing add screen for that moment (nothing saved). The row tap still opens the current title. Before: the Up next line was plain text and a tap on it opened the current title (1278 `S-upnext-tap`).
2. **Unambiguous +1**: rows and the idle Continue bar use the unit-aware short label (`dockPlus`: +1 ch / +1 ep / +1 h / +5%) on a quiet solid tinted pill (no glow); only the leading +1 is filled; while another title's session runs the focus +1 goes quiet so Save is the one filled control. Dock +1, Save and ⋮ get 8 dp gaps (1278: Save x730–943 touched both). Spoken labels unchanged ("Add 1 chapter to <title>").
3. **Reading order**: today's fraction is said once (the ring, "0/2 moments", one TalkBack label); the time/streak line opens a small details disclosure (chevron) also at zero streak; Home captions only add what the progress line doesn't say ("Completion unknown" once, no "3h played"/"Not started" twice); no dotted pseudo-track on Home (Detail unchanged); not-started games have no track; fallback cover gets a lighter plane, edge and spine; the ritual card shares the What now item (no empty gap) and Other moments sits closer.
4. **Boss**: one slim row after the moment rows: "Boss · <real title>   Stage n of m ›" ("(preview)" kept while the plan isn't locked); no red HP bar and no shake on Home. Name, HP, thresholds and fight effects stay in the boss view.
5. **Bottom area**: insets unchanged (D57 edge-to-edge kept); the targeted run checks the dock controls don't overlap.

## Evidence
- Unit tests: full `testDebugUnitTest` green locally and in CI (Build APK) on bcebd9c = Hobbies Test 1281 (new `W1HomeCaptionTest`). Before pictures: Hobbies Test 1279 (Batch 1 head).
- Emulator: targeted run `[smoke-only:W1-HOME,W1-B1A,P5-07a,B12-B14]` — see PR for the run id and result. New section `W1-B1A`; `P5-07a` now scrolls Home before reading the boss row (it moved below the moments).
- Before/after pictures: `scripts/p8-capture.sh` part H (Home-only set, same synthetic save for both builds; `home()` now verifies it is on Home). Workflow `[p8-home][p8-before:<tag>][p8-capture:<tag>]`.

## Reviews (D110, LOW-RISK = 1 round)
Two fresh-context reviewers: A 8.7 → fixes, B 8.6 → fixes (both: "≥ 9.2/9.3 once F1 fixed and the run is green"). Fixed: smoke tap needed a prefix match (F1 both), dead "+1" grep removed, queue check now looks for the queued title, ring count uses `grep -o`, dock +1/Save gap checked, ring word hidden above 1.3× text, boss "(preview)" marker on Home, no track for not-started games, `Role.Button` on the queue line, capture Home guard. R1–R8: not applicable / safe (no data paths touched).

## Deferred
- Back from the queue goes to the **start tab** when it isn't Home (existing `library(m)` behaviour). → DEFERRED.
- Flat rows don't say "length unknown" (the short line stays); B2a may revisit.
- Each row gains a 48 dp Up next line; "two secondary choices before scroll at 411 dp" is judged on the H pictures.

## Owner phone check (short, D165)
1. Home › tap "Up next · …" on a row → the queue of that moment opens; Back → Home. (10 sec)
2. Start a timer, look at the dock: +1, Save and ⋮ feel separate. (20 sec)
