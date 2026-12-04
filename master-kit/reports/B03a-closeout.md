# B03a closeout — confirmation after the final review (9.7/10)

Risk class **RISKY** (D32). Not merged, no production release, no production data, B03b not started.

1. **Undo → changed inputs → redo.** New targeted regression tests found one real gap: a replay reused the dice but
   took today's inputs, so moving the title to the golden moment between undo and redo could turn a no-chest roll into a
   chest (test caught `chest:7` without the fix). Fix (`StableRewards.kt`, `FrozenRoll`): each first roll stores its tier,
   whether it was golden, and the gold each surprise paid; a replay uses those inputs and never pays more gold than the
   first roll. Tests:
   - `c10_undoThenChangedInputsThenRedoIsNeverBetter`: 40 rounds of undo, then the title moves to the golden moment, a gold
     perk is bought and another title is logged, then redo: no new surprise, no more gold, cap kept, no double guarantee.
   - `c10_aGuaranteeUsedByAnotherLogInBetweenIsNotPaidAgainOnRedo`: an undone guaranteed chest taken by another log is
     not paid again on the redo.
   - `c10_aFullDayInBetweenKeepsTheCapOnRedo`: a day filled to 3 in between pays nothing more on the redo.
2. **Cross-game-day undo/redo:** tracked for B03b (ROADMAP.md).
3. **Remote claim and reward-state consistency:** tracked for B04b (ROADMAP.md): a remote claimed ID must not suppress a
   reward missing locally; claims, gold, inventory, freeze tokens and stable records are reconciled together.
4. **Backup v4 safeguards and the post-restore sync hold:** unchanged.
5. **Continue-bar overlap and the flaky Monk onboarding step:** still tracked (ROADMAP UI/UX Phase 2, TESTING.md).

Owner phone test of Hobbies Test build 109: **100% passed** (2026-12-01).

## Tests and build (actual)
- Unit tests: **139** (136 + 3 new `c10` tests), CI [Build APK run 46542194071](https://github.com/enmaar/Hobby-Tracker/actions/runs/46542194071) on `8c7301c`: **PASS**. The `c10` golden-moment test fails without the fix (checked locally).
- Application logic changed, so a new **full emulator smoke check on the final code** ran: [smoke run 46542194086](https://github.com/enmaar/Hobby-Tracker/actions/runs/46542194086) on `8c7301c`: **PASS, 0 failures**, the same 33 OK lines as run 46536271239 (incl. D29 freezes given back once, migration, backup v4 round trip, restore, recovery and the sync hold). The known first-adventure tap misses (Monk, Begin the adventure, Stickers) are unchanged and not counted.
- Final test APK: **Hobbies Test build 110** (`1.0.110-test`, [pre-release hobbies-test-110](https://github.com/enmaar/Hobby-Tracker/releases/tag/hobbies-test-110)), SHA-256 `71a5cbdce377c686356df2cd4b3605afe643d1b2912fd0fb82fa6b155616177f`, test-key certificate `6abcf06883f9f6433393e785afb1665b7fe55a89888d6cbfb18cff44bd0e9e7c`. Build 109 (owner-tested) differs only by this replay fix.

## Status
**B03a ACCEPTED** (2026-12-01): final independent review 9.7/10, closeout checks passed, owner phone test of build 109 passed. Not merged, nothing released. Next batch: B03b, only when the owner starts it.
