# ChatGPT review prompt — B15 + B16 (last group of Phase 2, LOW-RISK)

Please review B15 and B16 as the independent reviewer, with a separate score and verdict for each. Both are LOW-RISK (D32): one review only, accept or accept with a short fix list that Claude applies without a second review.

Read: `master-kit/reports/B15-B16.md` on branch `claude/project-thread-fxeqad` (diff from B12–B14 final `0f18821`; code commits `05db801` … `722173d`, Hobbies Test build 161), the owner's phone screenshots (attached; owner result: all 10 steps PASS on build 161, steps in `reports/B15-B16_phone_steps.md`), `master-kit/DECISIONS.md` (D58 approved by the owner: keep the current tabs; D59 proposed).

Please check especially:
1. **B15 navigation:** `HeroSections.kt`, `Hero.kt` (`HeroTiles`, `BreakLink`, `BreakDialog`, saved part, Back to overview), `MainActivity.kt` (deep links `hero/<part>`, tab bar), `NavBarRules.kt`. All six Hero destinations kept? Nothing clipped at narrow widths / largest text? Break and freezes still easy to reach? TalkBack labels sensible?
2. **D58:** the comparison of the current bar vs Home/Hero/Library/Collection/Stats + gear, and the owner's choice to keep the current tabs until B33.
3. **B16 motion:** `Transitions.kt` (`NavMotion` ≤ 300 ms, CALM/OFF, `NavGuard`, `motionItem`, `HeroMotion`), `Hero.kt` (`WeaponFlight`, level glow), `HeroArt.kt` (`weaponPose`), `Celebrate.kt` (house crossfade, Back skip, sound/buzz rules), `Feedback.kt`. Night and driving still always win (D54)? Rewards never depend on an animation? Nothing replays after a restart?
4. **O05 gap:** card → detail is a grow-from-centre transition, not a shared-element container transform. Accept as is with a B33 carry-forward, or require it now?
5. **D59 (proposed):** celebration sound and buzz are phone-only switches (not in backups/sync), sound on by default, buzz on by default.
6. Tests: 353 unit tests (14 new) and the targeted emulator run (report §5, core set + B15–B16 checks).

Return per batch: score, defects (if any), short fix list / carry-forwards, and accept or closeout.
