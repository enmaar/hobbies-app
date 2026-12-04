# B03a — owner-approved execution prompt (2026-11-30)

Source: ChatGPT final independent review of B02b, relayed by the owner in the project chat on 2026-11-30 (20:24 UTC). Sections 2–13 below are the B03a instructions, copied word for word. Section 1 (closing B02b) is done: see `reports/B02b-closeout.md` and DEVELOPMENT_LOG.md.
Read this together with `prompts/B03a.md` (the kit's original B03a prompt). Where they differ, this owner-approved version wins.
Start only in a new thread, after B02b is recorded as accepted.
Carried forward from B02b: include a real Google Drive folder check (Backup & recovery › backup folder on Drive: new copies appear, older checked copies are pruned, the real app's files are untouched) in the B03a owner phone-testing instructions (ROADMAP.md, carry-forward).

---


The remaining historical reward consistency concerns are transferred to B03a.
Safe post-restore cloud reconciliation remains mandatory in B04b. Do not release the current development branch into production before that functionality is verified.
Do not merge into main or publish a production release.
Once these acceptance conditions are satisfied, execute ONLY B03a.

## 2. B03a — Stable RPG rewards and historical progression
Read the updated Master Development Kit, permanent CLAUDE.md, current roadmap, decision register and B03a implementation prompt.
Review the existing RPG engine, reward derivation, persistent hero state, daily quests, streak calculations, surprise mechanics, backup system and progress logging.
Inspect the actual implementation before making changes.
The objective is to make the existing RPG economy fair, stable, predictable and resistant to unintended duplicate rewards.
Do not redesign the RPG economy, introduce new currencies or implement unrelated RPG features.
Preserve the existing dark, cozy aesthetic and all current functionality.

## 3. Migration and existing progression protection
Before changing reward calculations:

* Create representative synthetic fixtures of existing heroes with substantial activity history, equipment, houses, stickers, purchased freezes, perks and claimed rewards.
* Record their existing XP, level, gold, inventory, equipment, progression and claimed reward identifiers.
* Define an explicit migration policy.
* Preserve existing earned progression and legitimately acquired rewards.
* Never reset the hero or silently remove owned equipment, houses or stickers.
* Preserve existing stable reward IDs wherever possible.
* Ensure migration is idempotent and can safely run more than once.
* Use explicit migration boundaries for prospective reward calculations.
* Do not reconstruct historical information that was never recorded as though it were known.

Avoid a comprehensive reward-ledger rewrite. Retain the derived-reward architecture, while persisting the stable inputs and outcomes necessary to guarantee correctness.
Use the smallest maintainable architecture that satisfies these requirements.

## 4. Purchased streak freezes
Correct the identified bug where purchased freezes can be consumed by old missed days.
Requirements:

* A purchased freeze can only protect an eligible missed day occurring after its purchase.
* Buying a freeze must not immediately spend it on unrelated historical missed days.
* Purchased freezes must genuinely protect the visible streak.
* Home, Hero, Stats and widgets must use consistent streak-protection results.
* Existing free weekly protection and relevant perks must remain compatible.
* Consuming a freeze must be deterministic and must not happen repeatedly after restarts, synchronization or restoration.

Investigate whether previously incorrectly consumed freezes can be reliably identified.
Restore them where sufficient historical evidence exists, using a one-time migration that cannot grant duplicate compensation.
If the information required to calculate historical compensation does not exist, do not invent purchase dates or automatically grant arbitrary compensation. Explain the limitation and propose a fair owner-approved resolution.
Do not spend or modify the owner's real gold while testing.

## 5. Historical XP stability
Implement the previously approved prospective XP policy.
Requirements:

* Changing hero class must not retroactively recalculate bonuses earned under a previous class.
* Changing or upgrading perks must affect future eligible activity rather than rewriting the entire history.
* Preserve existing earned levels and milestones during migration.
* Protect previously unlocked rewards and equipment.
* Record sufficient stable information to reproduce XP calculations for future events.
* Define explicit behavior for edits, corrections, deleted titles, undo and replayed hobbies.
* Legitimate corrections must remain possible without generating duplicate progression rewards.
* Do not allow trivial progress edits to become a repeatable reward exploit.

The existing policy permits legitimate corrections to lower XP where appropriate, but must protect previously achieved milestones and levels.
If this policy creates inconsistencies between displayed XP, level thresholds and future progression, propose and document a coherent solution rather than silently changing the product decision.
Test long-term progression and behavior immediately around level thresholds.

## 6. Stable daily quests and golden days
Historical quests currently depend on present-day active moments.
Correct this behavior.
Requirements:

* A day's generated quest set becomes stable once assigned.
* Changing active hobbies must not regenerate historical quests.
* Completing or removing a hobby must not create unintended historical quest rewards.
* Quest completion and claimed-reward identifiers must remain stable.
* Relevant golden-day and surprise-boost inputs must be frozen for the appropriate day.
* Existing earned quest rewards must remain intact.
* Migration must not replay old quests or reward past activity again.
* Preserve existing quest variety and cozy, forgiving gameplay.

Keep the current game-day boundary for this batch unless a minimal change is essential for correctness.
The broader calendar-day, game-day, quiet-hours and bedtime consistency work belongs to B03b.

## 7. Stable surprise rewards
Ensure that historical activities cannot change their surprise outcomes simply because current application state has changed.
Requirements:

* The same activity event must have a stable reward outcome.
* Changing active moments must not make old activities generate new surprises.
* Editing title estimates must not retroactively create additional rewards.
* Deleting a title or activity must not shift later historical outcomes into new payable rewards.
* Pity counters and daily surprise counts must remain consistent.
* Persist the minimum necessary information to reproduce stable outcomes.
* Preserve existing reward probabilities and rarity distributions unless a correction is required to eliminate a verified bug.
* Existing claimed rewards must not be paid again after restart, restore, migration or synchronization.

Define how undo interacts with already awarded surprise rewards.
Use stable event identifiers so repeating or correcting a progress action cannot generate unintended extra loot.

## 8. Pity rewards and daily limits
Implement the approved rule that guaranteed pity rewards do not exceed the daily surprise cap.
Requirements:

* Respect the existing maximum of three daily surprises.
* If a guaranteed pity reward becomes due after the cap is reached, preserve it for the next eligible day.
* Never silently discard an earned guarantee.
* Prevent pending guarantees from duplicating after repeated processing, backup restoration or restart.
* Clearly define how deferred guarantees interact with subsequent ordinary surprise rolls.
* Respect existing quiet-hours and driving-safety behavior.

Do not rebalance the overall reward economy during this batch.

## 9. Stable boss rewards
Prevent historical boss rewards from changing when a title's estimated duration or difficulty tier is edited.
Requirements:

* Preserve previously earned boss loot.
* Freeze relevant reward-tier inputs at an appropriate point, such as when a boss first awards loot.
* Maintain stable completion and milestone reward identifiers.
* Correcting estimated duration must remain possible.
* Do not punish legitimate corrections or take away legitimately earned rewards.
* Prevent repeated changes to estimates or progress from generating duplicate milestone and completion rewards.
* Preserve existing boss presentation, tier system and ordinary progression behavior.

## 10. Backup, recovery and reward consistency
The B02b backup guarantees must remain valid.
Review how the new persisted reward information interacts with backup format v3 and future format extensions.
Requirements:

* Include all newly introduced persistent RPG progression data in portable backups.
* Preserve exact restoration of stored data.
* Maintain compatibility with supported legacy backups.
* Use an appropriate format extension or version migration where necessary.
* Do not silently drop newly introduced fields when loading or restoring a backup.
* Preserve stable reward outcomes after restoration and restart.
* Ensure a backup taken between a progress update and its reward processing cannot lose a legitimately earned reward or cause it to be paid twice.
* Extend the B02b snapshot regression tests to cover quests, surprises, freezes and undo or deletion scenarios where relevant.
* Ensure an older backup restores its own reward history without incorrectly inheriting newer claims.
* Preserve the post-restore synchronization hold.

Do not contact production Supabase or modify the owner's actual save.

## 11. Automated testing
Retain all existing successful regression tests.
Add targeted tests for at least:

1. Buying a freeze after historical missed days.
2. A future missed day consuming the correct freeze.
3. Purchased freezes protecting the visible streak.
4. Freeze migration running twice without duplicate compensation.
5. Existing hero progression remaining intact after migration.
6. Class changes not modifying historical XP.
7. Perk changes affecting future eligible activity only.
8. Progress corrections, undo and deletion.
9. Historical quests remaining unchanged after active moments change.
10. No unintended historical quest rewards.
11. Stable surprise outcomes across restarts.
12. Stable surprise outcomes after title deletion or estimate changes.
13. Golden-day input stability.
14. Daily surprise cap enforcement.
15. Deferred pity rewards being paid once on the next eligible day.
16. Boss milestone and completion reward idempotency.
17. Boss estimate changes not duplicating rewards.
18. Complete backup and restore of the new RPG state.
19. Backups created between progress logging and reward processing.
20. No duplicate payouts after restoration or repeated reward processing.
21. Migration of representative older hero saves.
22. Upgrade from Hobbies Test build 101 preserving test data.
23. All existing B02a and B02b safety regression tests.

Include boundary cases and combinations of operations, not only isolated happy paths.
Because this batch modifies high-risk RPG progression logic, run the relevant automated tests and emulator smoke checks, including on the final implementation commit.
Clearly report actual executed tests and any remaining limitations.

## 12. Scope restrictions
Do not implement:

* The premium Hero screen redesign.
* New quests, pets, seasons, prestige or crafting features.
* A new reward currency.
* Global migration of existing IDs.
* The complete synchronization rewrite.
* The broader B03b day-boundary changes.
* Unrelated navigation or appearance improvements.

Do not merge into main, publish a production release or change production data.

## 13. Required deliverables
Provide:

* Complete B03a implementation report.
* Before-and-after explanation of the corrected RPG behavior.
* Migration policy and evidence that existing progression is preserved.
* Any proposed compensation policy requiring owner approval.
* All changed files and relevant source references.
* Actual automated test results and GitHub Actions links.
* A test matrix covering the requested scenarios.
* A separately numbered Hobbies Test APK, with version, build, commit, SHA-256 and signing certificate.
* Synthetic fixtures containing representative historical RPG progression.
* Simple owner phone-testing instructions.
* Screenshots where existing RPG interface behavior changes.
* Updated roadmap, requirements register, decision register and development log.
* Remaining risks and unresolved decisions.

Critically evaluate these instructions against the actual code. If a smaller, safer or more maintainable implementation is possible, explain it and preserve the functional requirements.
Stop when B03a is ready for independent review and owner testing.
Do not begin B03b without explicit owner approval.
