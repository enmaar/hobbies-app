# B11 closeout — review fixes (accepted with fixes, no second review)

| | |
|---|---|
| Review | Independent review 9.2/10, LOW-RISK, ACCEPTED WITH FIXES under D46; D50–D52 approved (owner, 2026-12-01) |
| Fix commit | `318a488` on `claude/project-thread-4h6wkv` |
| Test APK | Hobbies Test build 145, pre-release [`hobbies-test-145`](https://github.com/enmaar/Hobby-Tracker/releases/tag/hobbies-test-145) |
| Tests | 287 unit tests PASS (282 + 5 new), CI run 46757266390 |
| Emulator | Not re-run: LOW-RISK (D32 grouping); the core set passed on build 144 (run 46746050363) and the fixes touch no save, backup or sync code |

## Fixes
1. **Encoded-URL redaction with percent-escaped values** (`system/Redact.kt`). The encoded rule now also takes double encoding (`%2523…%253D`) and a value that holds percent escapes (`%2B`, `%2F`, `%3D`, `%252B` …). It stops at an encoded `&`, `#` or `;` (`%26`, `%23`, `%3B` and their double-encoded forms), so the text after the credential stays readable. New tests: `encodedValuesWithPercentEscapes` (base64-like token in an encoded redirect, an encoded code with escapes, a double-encoded refresh token, and a raw fragment value with escapes) and `encodedTextAfterTheCredentialStaysReadable` (exact output: `error_description` stays, the type after a double-encoded code stays, and an encoded SPA route with `#/library` and `error=` is unchanged).
2. **The Design system route is blocked in the real app.** It's no longer only hidden from the menu. New `ui/screens/SettingsRoutes.kt` decides which `settings/<key>` routes exist. `design` is allowed only when `BuildConfig.IS_TEST`. `SettingsPage.of()` and the `open_route` deep-link check both use it, and the page body draws nothing outside Hobbies Test (a second guard). Tests: `SettingsRoutesTest` (Design only in Hobbies Test, every user page in both apps, unknown/odd routes refused).
3. **Secret fields** (`ui/components/Ds.kt` `Field(secret = true)`) use the password keyboard (`KeyboardType.Password`), autocorrect is off, and the action is Done, so a key never goes into suggestions or learned words. This covers RAWG, the Steam key, the Trakt Client ID and Secret, and npsso. Plain fields get the Done action and can turn suggestions off with `suggestions = false`.
4. **Large text and the status bar.** Category summaries on the overview now wrap fully instead of being cut after 2 lines. The overview list starts below the status bar and is clipped there, so nothing scrolls behind the clock. The pages were already below their own header.

## Carry-forwards (recorded in ROADMAP, CHATGPT_HANDOVER, RELEASE_GATE)
- Connected apps: better organization of each service and its setup instructions.
- B14: the Continue bar overlaps Home and Hero content and is too transparent.
- B15: navigation accessibility at very large font sizes.
- An actual TalkBack check by a person before any production release.
- From now on, UI batches get their visual review screenshots from the owner's phone in Hobbies Test. Claude provides a short screenshot checklist.
