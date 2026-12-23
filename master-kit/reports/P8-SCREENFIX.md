# P8 screen fixes: the top 5 (D890-D894)

**Owner card 2026-12-23 20:25 UTC:** "Fix the top 5, then launch". **Update 20:32 UTC:** launch waits until after the Blender work (D890).
**Risk: LOW-RISK** (look and layout only; no save, sync, ID, reward, Room or art change). **Sync/IDs/save format: no.**
Branch `claude/project-thread-337lfx`, stacked on `claude/project-thread-6plcq7` (PR 294). It does not need PR 295 (Boss Motion).

## What changed (new skins Arena / Archipelago / Orbit only, unless noted)
1. **Shared frame (D891).** `PageScaffold` (Settings pages, Discover, Releases, Year in review, Habits) wears `MythicPage`; `HCard` inside it draws as a Mythic panel. CLASSIC is unchanged.
2. **Title page (D892).** `MythicDetail.kt`: picture on top, then progress (both lines, "✎ correct it"), then the title's own boss. Details and About fold away. A fixed bottom bar holds the timer, the big +1 (or the next step, never "Mark as finished") and the app. The ⋮ menu has every status action, Move, Find cover, Link and Delete. Both looks share one action list (`detailStatusActs`). **Both looks:** "Stop reading/listening/watching/playing (abandon)" per kind, and "Link to <the kind's sources>".
3. **Scroll pop-up and Shorts blocker (D893).** `ScrollCardLook.MythicCatchCard`: the waiting title's picture on the top half, one big button with the real next step, and "This week you chose a hobby N times". No motion. It draws the skin canvas at once while the plan loads. Secondary buttons are 48 dp. Every button calls the same lambda and records the same `ScrollLearning` answer as before.
4. **What now (D894).** Opens fully with one suggestion, Start and "Show me another". Time, mood and moment are small optional menus.
5. **Hero tools (D890).** Quests / Bosses / Skills / Shop as four tabs. A quiet "Hero details" page (`herodetails`) with the red-scarf hero holds talk, break, habits and museum. Back goes straight to the new Hero page. The second copies of Wardrobe, Card book and Companions and the old monk scene options are gone from this path. Pages open at their top.
6. **Small fixes (D892).**
   - "Saved. Goodnight." only in quiet hours; a Bedtime title by day says "Saved."
   - Library Add starts on the newest title's moment.
   - **Both looks:** Regions buttons wrap instead of breaking words.
   - Add / Paste a list / Quick add buttons use the skin colour.
   - The Ippo author was not changed (owner data).

## Reviews (rule 19, two fresh-context reviewers, one LOW-RISK round)
- Both reviewers scored 8.7 on `adc53e8` and found no data, update, restore, signing, privacy or money risk.
- Fixed in `1cca084`:
  - The boss strip shows only this title's boss.
  - Hero tools no longer jumps to the old list index, and tabs reset to the top.
  - The pop-up no longer opens see-through.
  - The bottom padding includes the navigation bar.
  - 48 dp secondary buttons.
  - Both progress lines are shown.
  - "Mark as finished" is never the big button.
  - Surprise after one full round of ranked picks.
  - The blocker's "Back to … (long videos)" text is kept.
  - KDoc corrected.
- Both reviewers predicted 9.3 with these fixes.
- Deferred, cosmetic: dialogs opened inside a `PageScaffold` page also get the panel look.

## Evidence
- Unit tests on `1cca084`: **2966 run, 0 failed, 17 skipped** (local `testDebugUnitTest`; CI repeats them). New: `ScreenFixesTest` (8). Updated source checks: `HeroSectionsTest`, `P709eTest`, `P708SaveTest` (reader list), none weakened.
- `test_hooks.py` 97/97, `check-test-hooks.sh` ok, `check-private-boundary.sh` ok, `smoke-select.sh --self-test` 0 failures.
- Emulator: targeted run `MYTHIC-FIX,MYTHIC|P1-SKIN,F1-SKIN` plus the core set on the pushed head (see the PR checks).
- Private test build Hobbies Test 1421 (smallTest, private art, not in this repo).

## Owner phone steps (short, D165)
Pick one skin in Settings > Appearance, then screenshot:
1. A Settings page.
2. A title page, with the ⋮ menu open.
3. What now.
4. Hero ⋯ → Quests, then each tab, then Hero details.
5. The scroll pop-up (open YouTube or Reddit).

The emulator covers the rest: frame, actions, tabs, Back, pop-up buttons.
