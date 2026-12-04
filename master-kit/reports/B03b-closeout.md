# B03b closeout — targeted checks after the independent review (9.6/10)

Branch `claude/project-thread-3mbg5c`, final commit `35ab943`, Hobbies Test **build 114**. Not merged, nothing deployed.

## Targeted checks
| Check | Result | Evidence |
|---|---|---|
| Switch to ISO RPG weeks cannot give an extra free weekly freeze in an already-started week (New Year) | **Defect found and fixed.** If the switch-over fell inside the New Year week, days before it kept the old split numbering (e.g. 202753 for 1–3 Jan) and days after it used the ISO number (202653), so a second free freeze was possible in that one RPG week. Fix: in the walk, a day after the switch-over may use the free freeze only if none was used in that whole ISO week; settled days before it are unchanged (`Stable.walk(newRulesFrom)`) | `DayRuleTest.x01` (fails without the fix) |
| Repeated time-zone changes and backward/forward clock changes | No defect. Brussels → Tokyo → New York → Brussels with the clock moved back up to 5 days and forward again: settled game days of every log, missed days, freezes left, freeze tokens, fixed quests and surprise records unchanged; no reward paid twice; zone marks only grow in time order | `DayRuleTest.x02` |
| Switch-over at the boundary with after-midnight streaks | **Defect found and fixed.** A switch-over between 00:00 and 04:00 (or at 04:00) right after an after-midnight episode lost that episode's calendar credit, so the visible streak could drop by one (old 6, new 5 from 04:00). Fix: every log made before the switch-over also counts for its calendar day (`Snapshot.activeDays`). Checked at 00:30, 03:59, 04:00 and 04:30 | `DayRuleTest.x03` (fails without the fix) |
| Saves without a hero | **Small fix.** The switch-over moment is stored once in the settings (`Settings.dayRuleAt`, set at the first start of the B03b app) and used for saves without a hero, so their streak is protected the same way. Limitation: this setting is not in backups; a hero-less save restored onto a fresh install starts the rule at that install (it can only count a day more, never less) | `DayRuleTest.x04` |
| Downgrade documentation | Corrected (report §5): Android does not install an older APK over a newer one; going back to build 110 means uninstalling Hobbies Test (its data is deleted) and restoring a format-4 backup made before B03b | `reports/B03b.md` §5 |

The 60-minute cross-day redo window is unchanged; all Undo/Redo stability tests are kept and pass.

## Tests
- Unit tests: **173** (169 + 4 new), all pass in CI — [build run 114](https://github.com/enmaar/Hobby-Tracker/actions/runs/46622154945).
- App code changed, so a targeted emulator check ran on the final code (amended D32):
  - [Run 65](https://github.com/enmaar/Hobby-Tracker/actions/runs/46619319382) (build 113): 1 failure, caused by the test set-up, not the app. The B02b save comparisons had always run without a hero, because the old Monk tap never made one. The new reliable hero hook made one, the v2 fixture has no hero part (so the restore keeps the current hero), and its normal reward round at the next start paid for the restored history, which changed the save after recovery. The B02b step now starts without a hero again.
  - [Run 66](https://github.com/enmaar/Hobby-Tracker/actions/runs/46622154854) (build 114, final): **PASS, 0 failures** (51 OK lines). Core set: install, update over build 113 with data kept, startup, **+1 (exactly one log added)**, backup/restore round trip exact. Plus all B02b, B03a and B03b checks, including the time-zone change.
- Emulator script: the flaky Monk-card tap and the shop scroll-and-tap were replaced by Hobbies Test-only hooks that call the same code (`test_create_hero`, `test_buy_freeze`); `test_plus_one` was added for the core +1 check.

## Test APK
Hobbies Test 1.0.114-test, build 114, commit `35ab943d91b480cb86032cb5d1cc7e1f31454d26`, pre-release `hobbies-test-114`,
SHA-256 `a0afa2ba27cfffa229be19eaa2d4d252aea41ae1b57ef330285318dfc51b66b8`, test-key certificate
`6abcf06883f9f6433393e785afb1665b7fe55a89888d6cbfb18cff44bd0e9e7c`.

## Policy and carry-forwards
- D32 amended (owner, 2026-12-01) and recorded in CLAUDE.md, TESTING.md, DECISIONS.md, ROADMAP.md and the future batch prompts.
- Ultimate Bug Check: `master-kit/RELEASE_GATE.md`, with a cumulative checklist (B02a, B02b, B03a, B03b).
- Carried forward in ROADMAP.md:
  - B04a: logs-vs-moments count; progression and session-attribution parity.
  - B04b: sync of stable records and time-zone history; new-device recovery; conflicts; post-restore reconciliation.
  - B05a: signing and sensitive-data security.
- All production release blockers stay. Connector not deployed.

## Remaining limitations
- Zone history starts at B03b (R1); a zone change is recorded at the next reward round (R2).
- The hero-less switch-over moment is not in backups (see above).
- Web/Claude "today" counts logs (B04a).

## Recommendation
Accept B03b. Build 114 contains only the closeout fixes on top of the build 112 that the owner tested; a short optional phone check of build 114 is offered.
