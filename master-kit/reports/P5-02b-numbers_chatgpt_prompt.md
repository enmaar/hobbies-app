# ChatGPT review prompt: P5-02b numbers (D291)

Please review this Hobbies change as an independent reviewer. It touches reward claim IDs (goal rewards), so rule 19 asks for one external review.

- Repository: public `enmaar/hobbies-app`, PR from `claude/project-thread-bls999` into `integration`.
- Read: `master-kit/reports/P5-02b-numbers.md` (what and why), the D291 row in `master-kit/DECISIONS.md`, design `master-kit/reports/P5-02_design.md` §3.3–3.5.
- Code: `app/src/main/java/com/hobbies/tracker/rpg/QuestSizes.kt` (new), `QuestBook.kt`, `GoalBook.kt`, `RpgEngine.kt`, `RpgStore.kt`; tests `rpg/P502NumbersTest.kt`, `rpg/sim/QuestNumbersSimTest.kt`.

Check: (1) old saved days and weeks keep their size and pay (only days planned from the update on change); (2) every reward is paid once by a stable id and can't be farmed (busy day, swap, goal edits, weekly goals, week cap of 2); (3) no new saved fields and no backup format change; (4) the numbers match D291.

Give a score out of 10 and numbered findings (severity, file, fix). A score of 9.0 or more is accepted unless a finding is a data-loss, corruption, update, restore or signing risk.
