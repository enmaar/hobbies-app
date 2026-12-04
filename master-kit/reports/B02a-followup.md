# B02a follow-up report — corrections after the independent review

**Status: READY FOR INDEPENDENT REVIEW AND OWNER TESTING.** Not accepted, not merged, nothing released. B02b not started.

- Branch `claude/project-thread-6tcmja`, PR #24 (open). Fix commit `730bd06`; verification commit `b93bb3a`.
- Test candidate for the owner: **Hobbies Test build 86** (details in section 6).

## 1. Assessment of the review findings
| # | Finding | My assessment |
|---|---|---|
| 1 | Test APK signing may change per CI run | **Agree, and it was worse than suspected.** My first report said Hobbies Test used the standard debug key. That was wrong. `app/build.gradle.kts` (pre-existing line `signingConfig = signingConfigs.getByName("personal")` in `debug`) signed Hobbies Test with the **production key**. Updates between test builds therefore worked, but the test app shared the real app's signing identity (it could use signature-level permissions of the real app, and a production-signed test APK was public on a pre-release). Fixed: Hobbies Test now has its own test-only key. Build 83 (the old `hobbies-test` pre-release) was deleted by CI. |
| 2 | Production signing security | Agree. Changes and plan in section 4. |
| 3 | Stronger isolation | Agree. I found and fixed four real gaps: Android Google backup was on for test data, the suggested backup file name was the same as the real app's, the "Daily backup file" set-up wrote once to the chosen file even though the daily job is off, and the cloud login redirect was hard-coded to the real app's `hobbies://login`. Section 3. |
| 4 | Release protection | Agree. Tests are enforced by CI; owner approval before merging is a procedural rule (GitHub Free has no branch protection for private repos). No auto-merge is enabled. The updater downloads only `releases/download/latest/Hobbies.apk` (`SettingsScreen.kt`, `UPDATE_URL`), so test pre-releases (other tags) can never reach it. |
| 5 | Traceability | Agree. Every test build is now its own pre-release `hobbies-test-<build>` (never overwritten), pinned to its exact commit, with batch, version, build, commit, SHA-256 and certificate in the release text. |
| 6 | Final verification | Done, results in section 5. |

No disagreements.

## 2. Changes (commit `730bd06`)
| File | Change |
|---|---|
| `app/hobbies-test.keystore` (new) | Test-only key (alias `hobbies-test`, 100-year validity). Its password is deliberately not a secret: it only protects test builds and is written in `build.gradle.kts`. Public certificate SHA-256 `6abcf068…bd0e9e7c`. |
| `app/build.gradle.kts` | `debug` (Hobbies Test) now signs with `testOnly`, never `personal`. New `LOGIN_SCHEME` build field; `allowBackup` placeholder (`false` for Hobbies Test, `true` for the real app). New safety switch: when `HOBBIES_REQUIRE_SIGNING_SECRET=true`, a release build without the secrets stops with an error instead of signing with the fallback (switched on in B05a). |
| `AndroidManifest.xml` | `android:allowBackup="${allowBackup}"`. |
| `cloud/CloudAuth.kt` | Login redirect comes from `LOGIN_SCHEME` (`hobbies-test://login` in Hobbies Test). |
| `system/Services.kt`, `SettingsScreen.kt` | Hobbies Test suggests `hobbies-TEST-backup.json`; its "Daily backup file" row is off with an explanation. |
| `safety/TestBuildIsolationTest.kt` | Two new tests: login scheme/redirect and backup file name. |
| `.github/workflows/build.yml` | Concurrency group per branch; test certificate pinned and must differ from the production certificate; new "Check what Hobbies Test declares" step reading the built APK's manifest; real production-signed APK uploaded only on main; optional keystore secret support; per-build traceable pre-release; one-time removal of the old production-signed `hobbies-test` pre-release. |
| `.github/workflows/smoke.yml`, `scripts/smoke.sh` | New emulator update test: install the previous Hobbies Test build from another commit, add data, install the new build over it, check the data is still there. |
| `.github/test-batch` | Batch ID shown on each test release (`B02a`). |
| Root `CLAUDE.md` | Rules 3 and 9: own test key, never sign Hobbies Test with the production key; "never create a new **production** key". |

## 3. Isolation review (Hobbies Test vs the real app)
| Mechanism | Result | Evidence type |
|---|---|---|
| Cloud sync and login (automatic and manual) | No connection possible: URL and key are empty, the profile section shows "isn't set up", every sync/login entry point returns early on `CloudConfig.isSetUp`. | Unit test + code (`CloudSection.kt:69`, `CloudSync.kt:276,442,451,514`) |
| Login link / auth callback | Hobbies Test only answers `hobbies-test://login`; it never declares `hobbies`. Real app still declares `hobbies`. | Unit test + built-APK manifest check in CI |
| Other deep links (`hobbies://item`, `hobbies://open`, `hobbies://hero`) | Only used as data on explicit intents to the app's own classes (no intent filter), so they never cross apps. | Code (`WidgetUi.kt:58`, `AppLinks.kt:153`, `HeroWidget.kt:99`) |
| Automatic backups | Daily backup worker off; "Daily backup file" set-up hidden. | Code (`HobbiesApp.kt`, `SettingsScreen.kt`) |
| Manual backup | Suggests `hobbies-TEST-backup.json`. Android's file picker still lets a person pick any file by hand. | Unit test |
| Restore | Hobbies Test can *read* any backup file you pick, but only writes into its own storage. Restoring a TEST backup into the real app is not blocked yet (proposed for B02b, which owns the backup format). | Code |
| Android Google backup | Off for Hobbies Test, on for the real app. | Built-APK manifest check in CI |
| Content providers / FileProvider | All authorities are under `com.hobbies.tracker.test.` (`.files`, `.androidx-startup`). | Built-APK manifest check in CI |
| Widgets, tiles, task groups, intents | Android namespaces them per package; intercept task affinity is `${applicationId}.intercept`; app actions are sent as explicit intents. | Manifest check + code |
| Notification listener (media), accessibility (scroll catcher, blocker), usage access, overlay | Present for testing, **off until you switch them on by hand** in Android settings for "Hobbies Test"; their labels say Hobbies Test. | Manifest + `src/debug/res/values/strings.xml` |
| Signature-level trust | Different signing keys now, so Android treats them as unrelated apps. | CI certificate check |
| Linked services (Steam, etc.) | Need their own sign-in inside Hobbies Test; they are external read-only sources, not your Hobbies data. | Code |

These are configuration, code and built-APK checks plus the emulator run. They do not prove every runtime path; the owner checklist covers the rest.

## 4. Production signing
- **Identity preserved:** the real app's certificate is unchanged (`791948e7…ba1bc3c4`) and CI fails any build whose real APK differs from the published one.
- **Development branches:** they still build a production-signed real APK, because that is the only way to check before merging that the key is unchanged. That APK is now **discarded** on development branches (uploaded only on main). Note: right now the key file and password are in the repository itself, so anyone with repository access has them; this is the real risk, and it stays until B05a.
- **Restricting to authorised workflows:** GitHub "environments" with protected secrets are not available for private repos on GitHub Free. The practical limit is: only the owner (and this assistant) can push, and the `latest` publication runs only on main.
- **Keystore file in CI:** supported now through an optional secret `HOBBIES_KEYSTORE_BASE64` (decoded into the runner's temporary folder, deleted after the build). Planned for B05a.
- **Fail safely:** B05a sets `HOBBIES_REQUIRE_SIGNING_SECRET=true` for main; then a missing secret stops the release build before anything is signed or published. Only after a verified secret-signed build are the key file and password removed from the repository (history keeps them, so the repository must stay private, or the key is treated as exposed).
- **Secret status:** `HOBBIES_SIGNING_PASSWORD` was added by the owner on 2026-11-30 and is **verified**: [run 46440244089](https://github.com/enmaar/Hobby-Tracker/actions/runs/46440244089) (build 87) printed "Signing password: from the repository secret", and the real APK still has the published certificate `791948e7…ba1bc3c4`. The key *file* still comes from the repository (secret `HOBBIES_KEYSTORE_BASE64` is B05a). The plain-text fallback stays until B05a, as agreed.

## 5. Test results
| Check | Result | Evidence |
|---|---|---|
| Unit tests (incl. 4 isolation + fixture tests) | PASS | [run 46430321357](https://github.com/enmaar/Hobby-Tracker/actions/runs/46430321357) (build 85), [run 46432671801](https://github.com/enmaar/Hobby-Tracker/actions/runs/46432671801) (build 86) |
| Real app keeps production certificate | PASS: `791948e7…ba1bc3c4` = published app | both runs |
| Hobbies Test has its own fixed test certificate, different from production | PASS: `6abcf068…bd0e9e7c` in two independent CI builds (85 and 86) | both runs |
| Built Hobbies Test manifest: providers, links, task group, Android backup | PASS | both runs |
| Emulator smoke on Hobbies Test (hero, first start, stickers) | PASS | [run 46430321302](https://github.com/enmaar/Hobby-Tracker/actions/runs/46430321302), [run 46432671816](https://github.com/enmaar/Hobby-Tracker/actions/runs/46432671816) |
| Emulator update: build 85 → new build, data kept | PASS: build 85 installed, data and a marker file added, a separately built test APK installed over it ("Success"); database files and marker identical before and after | [run 46432671816](https://github.com/enmaar/Hobby-Tracker/actions/runs/46432671816) |
| Failing test blocks publication | PASS (earlier, unchanged logic) | [run 46415151206](https://github.com/enmaar/Hobby-Tracker/actions/runs/46415151206) |
| `latest` release untouched | PASS: last changed 2026-11-29; all B02a runs skipped "Publish to latest" | release page + run steps |
| Signing from the repository secret | PASS: password from the secret, same production certificate | [run 46440244089](https://github.com/enmaar/Hobby-Tracker/actions/runs/46440244089) |
| Install on the phone next to the real app | NOT RUN (owner) | — |

## 6. Hobbies Test candidate
| | |
|---|---|
| Download | https://github.com/enmaar/Hobby-Tracker/releases/tag/hobbies-test-86 |
| Batch | B02a |
| Version / build | 1.0.86-test / 86 |
| Commit | `b93bb3a` |
| SHA-256 (Hobbies-Test.apk) | `5bff1ca5e1babbb04cd5b6eef10b2d2f88d4134b6e561247cf1efc14b62dc20f` |
| Signing certificate (test key) | `6abcf06883f9f6433393e785afb1665b7fe55a89888d6cbfb18cff44bd0e9e7c` |

Later builds create new numbered pre-releases; they never replace this one. (Build 87, made only to verify the secret, contains the same app code as 86.)

## 7. Owner instructions
**A. Add the signing password secret (5 minutes, on a computer)**
1. Open the repository on github.com › **Settings** › **Secrets and variables** › **Actions**.
2. Click **New repository secret**. Name: `HOBBIES_SIGNING_PASSWORD`. Secret: the current signing password (you can see it in `app/build.gradle.kts`). Click **Add secret**. Don't paste it in any chat.
3. Tell Claude it's done. The next build must say "Signing password: from the repository secret" and still pass the certificate check.
(The key-file secret comes later, in B05a, with its own steps.)

**B. Install and check Hobbies Test (phone)**
1. Open the download link above on the phone, tap `Hobbies-Test.apk`, open it, allow installing if asked.
2. You now have two apps: "Hobbies" and "Hobbies Test" (amber icon, red TEST band). Open the real Hobbies first and check your lists are all there.
3. In Hobbies Test: Settings shows "TEST VERSION" instead of the update button, and the online profile says it isn't set up.
4. Optional test data: download `synthetic-save-v2.json` from the same page. **Only in Hobbies Test**: Settings › "Restore from a backup" › pick that file. You should see 10 items whose names start with "Test".
5. Open the real Hobbies again: your own lists, hero and progress must be unchanged.
6. If you installed the earlier test build 83: uninstall **Hobbies Test** only (long-press its icon › Uninstall) before installing this one, because it had the other key.

## 8. Risks and remaining owner actions
- Medium: production key file and password are still in the repository (and its history) until B05a. Keep the repository private.
- Medium: no technical merge block (GitHub Free); merging stays the owner's explicit decision.
- Low: a person can still pick the real backup file by hand in the Android file picker from Hobbies Test (the default name differs).
- Low: restoring a TEST backup into the real app is not blocked yet (proposed for B02b).
- Owner: secret added and verified (7A done); install and check Hobbies Test (7B).

## 9. Recommendation
B02a is ready for independent review and owner testing. I recommend accepting it once the owner has installed Hobbies Test and the checks in 7B pass. The secret verification (7A) can be confirmed then or in B05a. Next batch after acceptance: B02b (exact backup and restore).
