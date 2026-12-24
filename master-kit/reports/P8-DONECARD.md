# P8 Done card after sessions (D990-D993)

**Risk:** LOW-RISK (presentation only; no save format, sync, IDs, migration, money or signing change).
**Owner gate:** pictures and moving previews shown first; owner card "Yes, build it" (2026-12-24 11:25 UTC).

## What it does
An in-app **Save** of a running session timer (Continue bar, Home card, title page, Mythic title page) now ends in one
card instead of the "Saved 45 min" toast (`ui/screens/DoneCard.kt`, rules in `DoneCardRules.kt`):
- the skin's stage (`*_encounter` plates) with its opener: Arena spotlight, Archipelago sun path, Orbit ring ignition;
- the hero's still cut-out (own painted figure when ready, else the still Knight), entering large and stepping back;
- the reward lines read from the hero before and after the save: XP with the level bar (counts up), gold, up to two
  finds from this save's vault lines ("+ N more"), the streak; a found card flies from the hero moment into its row;
- "Next time" (the title's next step) and **Done for now** / **One more** (starts the timer again on the same title).

## Calm and safety (D991, D992)
- Car: no card (toast as before). Motion Reduced/Off or "Remove animations": finished card, nothing moves.
- Night: slower calm card, lantern glow, no burst or flight, only **Good night**. No sound or buzz anywhere.
- Presentation only: nothing is paid, marked shown or taken back by the card; closing or never seeing it changes nothing.
  Big moments from the same save wait while the card is open and play after it (vault rules unchanged).
- The card's state is a plain StateFlow (D437/D580 lesson), never a Compose state in an object.

## Blender later
The hero moment is chosen by name (`chest`, `victory`, `prize`, `lantern` = hero0/hero1 actions in the Blender
package). When the Blender build lands (plan `P8-BLENDER-BUILD_plan.md`), the still figure is replaced by that action;
the rules and the card stay. The design previews were made with the real 2O hero frames (private, project files only).

## Not in this batch
Notification-shade Stop and widgets keep the toast (no app screen). Big moments folded into the card (DEFERRED).
Companion pet on the card (comes with the Blender layer).

## Evidence
- Unit: `DoneCardRulesTest` (7 tests). CI `Build APK` on the branch head (local Gradle could not reach the plugin
  repository in this session).
- Emulator: targeted `[smoke][smoke-only:MYTHIC-DONE]`.
