# ChatGPT review prompt — B05a (Security and privacy, RISKY)

Please review B05a as the independent reviewer. Process (owner, D46): score it; at 9.5 or higher with no real defects and no missing required checks, accept directly and list small follow-ups as carry-forwards; ask for a closeout only for a real defect or a missing required check.

Read: `master-kit/reports/B05a.md` on branch `claude/project-thread-u0d7ni` (plus the diff from B04b final `0d2da92`), `master-kit/RELEASE_GATE.md` (new B05a section), `master-kit/DECISIONS.md` (D46–D49), root `CLAUDE.md`.

Status: all required checks done. Owner phone test on Hobbies Test build 134 PASSED (also the B04b build-133 check). The owner added the key secret; secret-signed runs 46706162626 and 46720559819 carry the pinned certificate; `app/hobbies.keystore` was removed in `0c1a2d2`.

Please check especially:
1. Signing: is the release build truly fail-closed (Gradle task check + CI secrets check + pinned `PROD_CERT`)? Any path where `main` could publish an APK not signed with the production certificate?
2. Development runs build the real app unsigned unless `[signing-check]`: acceptable, or should branch runs never touch the production key at all?
3. The key file was removed only after a verified secret-signed run. Agree with D48 (keep the repo private, no history rewrite now)?
4. Privacy fixes: RAWG key moved into the secrets store (one-time, crash-safe), redaction rules in `system/Redact.kt`, status without the car's Bluetooth name. Anything sensitive still in the phone status, logs or backups?
5. Database authorization: the four new sync-db "B05a" tests and the review in §5.3. Any B04b function or table path that could cross accounts?
6. Is anything that needs hosted Supabase (§5.4) missing from the RELEASE_GATE list?

Return: score, defects (if any), carry-forwards, and accept / closeout.
