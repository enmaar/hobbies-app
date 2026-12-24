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
- Night (quiet hours or a Bedtime title): slower calm card, lantern glow, no burst or flight, only **Good night**;
  a surprise kept for the morning shows as "1 surprise waits". Night + Reduced keeps the night words, still.
  No sound or buzz anywhere.
- Presentation only: nothing is paid, marked shown or taken back by the card; closing or never seeing it changes nothing.
  Big moments and the surprise banner from the same save wait from the save until the card closes and play after it;
  loot/streak banners are dropped (the card shows the same). Vault rules unchanged. The hero numbers are read off the main thread; One more runs on the app's scope and says "Timer started".
- The card's state is a plain StateFlow (D437/D580 lesson), never a Compose state in an object.

## Blender later
The hero moment is chosen by name (`chest`, `victory`, `prize`, `lantern` = hero0/hero1 actions in the Blender
package). When the Blender build lands (plan `P8-BLENDER-BUILD_plan.md`), the still figure is replaced by that action;
the rules and the card stay. The design previews were made with the real 2O hero frames (private, project files only).

## Not in this batch
Notification-shade Stop and widgets keep the toast (no app screen). Big moments folded into the card (DEFERRED).
Companion pet on the card (comes with the Blender layer).

## Evidence
- Unit: `DoneCardRulesTest` (9 tests), local and CI `Build APK` on the branch head.
- Emulator: targeted `[smoke][smoke-only:MYTHIC-DONE]` (animation scales on for the section; full card, Skip, night,
  One more starts a timer, real Save opens the card, in all three skins).

## Review
Two fresh reviewers (8.2 / 8.4, one round, LOW-RISK); fix check 9.2 / 9.3 (accept). Short fix list applied: a banner on
screen hides when the card takes over; a morning surprise is never named (vault decides at the save); D992 wording. Fixes applied: Skip check with animations on, One more on the
app scope with feedback, Bedtime = night and night words kept under Reduced, big moments and banners held from the
save, hero numbers off the main thread and none in the car, waiting surprises not named at night, Skip touch target
48 dp, pane title, resting card redraws without recomposing. Deferred: card restarts after a screen rotation.
