# Deferred register (D73)

The one place for **non-blocking** findings and carry-forwards, kept for the post-Phase-3 roadmap rethink. Under the review policy (D73), a review finding that is not a data-loss, corruption, update, restore or signing risk is added here instead of starting another review round.

What is **not** here: production release blockers and release checks (those stay in [RELEASE_GATE.md](RELEASE_GATE.md), e.g. the B04b hero read-back blocker, the D71 first-release reinstall, the B04b/B05a server deploys, the pending Claude connector deploys). This file points to them only where a deferred item depends on one.

Columns: **Source** (batch / review that raised it) · **Item** · **Proposed home** (a planned batch, or "rethink" when the roadmap rethink should decide) · **Status**.

## Architecture deferred from Phase 1
| Source | Item | Proposed home | Status |
|---|---|---|---|
| Revised Phase 1 (Q2) | B03: globally unique item / log IDs | rethink (before multi-device editing grows) | Open |
| Revised Phase 1 (Q2) | B04: operation-level hero merge | before B45 | Open |
| Revised Phase 1 (Q2) | B06: full reward ledger | before B32 / B34 / B36 | Done (P4-07, D139–D141: audit ledger in the hero file) |

## Web and Claude connector parity
| Source | Item | Proposed home | Status |
|---|---|---|---|
| B12–B14 | The web keeps and syncs the look and Home order but doesn't apply them | B45 | Open |
| B17 | Web has no Boss defeated screen | B45 | Open |
| B17 | A brand-new title put at the top of Up next on the web in the same seconds isn't CAS-detected (result stays D60-consistent) | B45 | Open |
| B18 | Web Library view and full web parity | B45 | Open |
| B19 | Web share target | B45 | Open |
| B20 | Web and Claude show no lengths (field kept untouched) | B45 | Open |
| B22 | Web and Claude don't show or edit tags, and have no adaptive What now (the field is kept untouched) | B45 | Open |
| B21 | Web shows Caught up only as a set-aside place (no "New chapters out", no history); Claude shows no history | B45 (history: B38) | Open |
| B25 | Web and Claude have no release view or switches (release state is phone-only, D90) | B45 | Open |
| B12–B14 | Hosted-staging check of cross-device look / Home-order sync | B45 / staging | Open |
| P4-06 review round 1 (2026-12-09) | Server: answer an unsafe or disagreeing title/session number per row (`invalid` in the `hobbies_write` per-row verdicts) instead of an error that refuses the whole call; the phone then sets such an outbox entry aside with a note instead of retrying it. Today no client makes such numbers (phone band, `newWebId`), so the error path is a backstop | first real release server work (D85) or P7-04 | Open |
| P4-06 review round 1 (2026-12-09) | Web: re-read `wireMin` on realtime reconnect and treat a failing head read as "unknown" instead of keeping the last answer (today only `loadAll` reads it) | next web batch | Done (P4-06 closeout, `3099b6a`: the web asks the head right before every write; a failed head blocks) |
| P4-06 extra check (2026-12-09) | Two phones that are both active can still hand out the same new number (each follows the highest number it has pulled); D44 then pauses for your choice. Same as before P4-06 (AUTOINCREMENT); revisit with the D130 two-phone trigger (P7-04) | P7-04 | Open |
| P4-06 extra check (2026-12-09) | A backup restored on a fresh install that never syncs numbers above the backup's highest only (the floor is not in the backup), so a reward id of a number used after that backup could be met again (never paid twice; at most not paid). Same as before P4-06; option: raise the floors from the numbers in `RpgState.claimed` after a restore | next backup/restore batch | Open |
| P4-06 review round 1 (2026-12-09) | The head's `items`/`logs` counts (preview before replace/recover) still include rows that readers set aside | next sync batch | Open |
| P4-06 closeout (2026-12-09) | The strict step (`supabase/deploy-later/20261201130000_b04b_strict.sql`, constraint `records_one_pick`) does not exempt set-aside rows; a set-aside ACTIVE row is never demoted, so once that step is deployed a new pick in its moment would fail loudly. **Precondition for deploying the strict step:** add `public.hobbies_row_ok(kind, id, data, deleted)` to the constraint and its pre-check | before the strict step is deployed (release prep) | Open |
| P4-06 closeout (2026-12-09) | A +1 whose session number is taken online by a set-aside session pauses correctly (D44), but "Replace my online profile" is refused for it (the save holds that key) and only Recover goes on (dropping the +1, a safety copy is kept). Practically unreachable with the number floors | P7-04 | Open |
| P4-06 closeout (2026-12-09) | Performance: every session of a set-aside title is re-read on each sync (one request each), and a removed session is checked online while any title is set aside (also for old-spelling keys); batch the re-reads and limit the check to safe-number titles | next sync batch | Open |
| P4-06 closeout (2026-12-09) | A set-aside count note says nothing was skipped although a change of that title may be waiting on the phone (sent once the row reads again); say "waiting" in Settings | next sync batch | Open |
| P4-06 closeout (2026-12-09) | Phone: a session-number clash that appears between reading and sending (the server answers `conflict` for the session while the title is fine) is planned again up to 6 times and then reported as an error; the next sync pauses (D44) from its pull. Pause at once instead (same as B04b today) | next sync batch | Open |
| P4-06 closeout (2026-12-09) | Web: after a refused +1, `app.js` plusOne puts back a title that was just re-read as set aside (shown again under its key until the next load). Unreachable once the P4-06 migration is live (no row can become set aside); nothing is written | next web batch | Open |
| P4-06 closeout (2026-12-09) | Web and Claude show and act on old or hand-made rows without an `id` field (or with `id` null/text) by `data.id` instead of the row key; writes then fail closed with a misleading note. Set the id from the validated key when reading | next web batch | Open |
| P4-06 closeout (2026-12-09) | Server: a `create` with exactly the same data onto a valid session of a set-aside title counts as done (its change number moves, the data stays). Keep the create exemption only for readable rows | first real release server work (D85) | Open |
| P4-06 closeout (2026-12-09) | Server: after a replacement answered `aside` (or `changed`) the staged rows stay in `restore_stage` (as in B04b); a non-atomic `hobbies_write` with an operation id records `aside` answers (no client does that). Clean up both | first real release server work (D85) | Open |
| P4-06 closeout (2026-12-09) | Since P4-06 a replacement no longer tombstones, and deleting an old-spelling title (`007`) no longer cascades to, rows that are not readable (old spellings, sessions with an unsafe title number): set aside means untouched. Note it in D126 at the next decisions update | next decisions update | Open |
| P4-06 closeout (2026-12-09) | The phone counts a valid session whose title is gone online (an orphan) as set aside and fetches it again on every sync, while the server's replacement accepts such a save; one rule for both | next sync batch | Open |
| P4-06 closeout (2026-12-09) | A title made here whose create was applied but its answer lost, then deleted on another device before the next pull, pauses (D44) instead of being deleted here: safe direction | P7-04 | Open |

## Phone app polish and features
| Source | Item | Proposed home | Status |
|---|---|---|---|
| B11 review | Connected apps page: organize each service and its setup instructions better | later UI batch / rethink | Done (P4-04, D111; accepted 2026-12-08) |
| B12–B14 | Widgets and notifications still use the older progress texts and wording | B46 | Open |
| B15–B16 | Revisit the Collection tab (D58) | B33 | Open |
| B15–B16 | True shared-element card → detail transition (rest of O05) | B33 | Open |
| B17 | Sticker refund not included in the recap's gold | rethink | Done (P4-07, D142/DEF-18) |
| B17 | Backfilled Claude finishes may get a recap | rethink | Done (P4-07, D142/DEF-19: no recap when finished within 60 s of being added) |
| B17 | Restored untagged pending moments can still show after a restore (pre-existing) | rethink | Done (P4-07, D142/DEF-20: the first change after a restore drops them) |
| B18 | Mood filter (with moods / tags) | B22 | Done (B22, 33a588f) |
| B19 | Import / export | B47 | Open |
| B19 | Share look-ups by name can pick the wrong first match (the person sees it and can change it); some links (IMDb movies, store links without a name) need a manual title | rethink | Open (accepted behaviour) |
| B19 closeout | The normal Add search could move to `HttpFetch` | rethink | Open (optional) |
| B20 | IGDB lengths need the owner's free Twitch developer key; without it RAWG or your own length | owner choice | Open |
| B21 | No background release check: "New chapters out" needs a look-up or your own total | B25 (release tracking) | Done (B25, 90f62bf) |
| B21 | History lives in the hero: nothing is recorded before a hero exists; titles reopened with the pre-B21 "Start again" have no earlier record | B38 / rethink | Open (by design) |
| B21 | Audiobook replay goal counts real listening minutes: listening faster than 1× logs fewer minutes than the book's length, so the 90 % replay kill may be out of reach at high speed | rethink | Done (P4-07, D143/DEF-26: known book position counts, at most 2× the logged minutes, runs from the update on) |
| B22 review F01 | Smart recommendation fallback can bypass the hidden-moment / car exclusions when no eligible candidate exists | rethink | Fixed in P4-03 (DEF-27, D103): no fallback pick anywhere, honest empty state; READY FOR REVIEW |
| B22 review F02 | Time and almost-done ranking should better reuse B20 look-up-only metadata | rethink | Open |
| B22 review F03 | With Smart What now? off, the sheet's filtering should match the Continue bar | rethink | Fixed in P4-03 (DEF-29, D103): plain What now uses the same eligible moments as the Continue bar; READY FOR REVIEW |
| B23 review | The Stats scroll-catcher summary should refresh as time passes (a waiting pop-up becoming finished) and when log contents change, not only when the number of logs or the history changes | B24 | Done (B24: minute ticker + keys on the log list; confirmed in the B24 review) |
| B23 review | A re-created pop-up card (rotation, process restart) should keep the suggestion it first recorded instead of planning again | rethink | Open |
| B23 review | Monitor the outcome calculation's speed on large histories (2,000 pop-ups × many logs) | B48 (performance) | Open |
| B24 review | Period-to-date statistics should leave out activity dated in the future (a log with a wrong clock or a future timestamp) | rethink | Open |
| B24 review | Add the B23 pop-up outcome ratio to the Sunday notification in a later recap improvement | rethink (B42 recaps) | Open |
| B24 review | Verify the Stats and Weekly recap TalkBack descriptions on a physical phone | B47 (accessibility) / owner check | Open |
| Post-Phase-3 ideas (owner, 2026-12-05) | See the idea pack in the project files (`chatgpt-pack/`) | rethink | Open |
| P4-04 internal review round 2 (2026-12-08) | The Stats "TODAY" line and the Home "hobbies today" total still count a log dated later today (D117 covered Week/Month/Year/All, the week view and goal, the 14-day bars, the heatmap and both recaps). Left as it is because `Snapshot.today` also drives the streak and daily goal (rule 5: reward-adjacent history must not change silently); change only with a "from" timestamp | Stats / Home, a later stats batch | Open |
| P4-04 internal review round 3 (2026-12-08) | A name search with one Steam result and a single Wikipedia page "Title (… video game)" that carry no year or creator still counts as one work and uses the top match (two or more pages of one source always ask). Possible: read the year from the Wikipedia "(YYYY video game)" suffix | Quick add / metadata, later metadata batch | Open |
| P4-04 internal review round 3 (2026-12-08) | RAWG and Steam keys are sent as `?key=` in the address (pre-existing; both providers take the key there; `Redact.kt` scrubs `key=` from error texts). Revisit if either offers a header | metadata / sync | Open |
| P4-04 internal review round 3 (2026-12-08) | Add a test that a second IGDB call within the token lifetime reuses the cached token (one POST to the token address); the cached token is not tied to the key it was made with (short-lived instances, minimal impact) | test tooling | Open |
| P4-04 closeout review (2026-12-08) | Info lookups can't tell the owner's own numbers from ones a provider filled in earlier: attaching a different work keeps the old creator/year/chapter total/episodes (only empty values are filled). Track where each value came from | rethink / metadata | Open |
| P4-04 closeout review (2026-12-08) | Quick add: going back to the asked title re-asks only when typed the same (case-insensitive), not via `sameTitle`; only the latest asked title re-asks; editing away and back keeps "typed by you"; a source-changed type on a retry keeps the earlier choices | rethink / quick add | Open |
| P4-04 closeout review (2026-12-08) | A replayed best-fit scroll card accepts an Up next title, while a first plan only picks the current title; and the in-memory replay (learning off, driving) is lost if Android ends the app process | rethink / scroll card | Open |
| P4-04 closeout review (2026-12-08) | Device checks: show the best-fit reason text on a device; plan the Shorts calm case from a real first plan (not a prepared catch); restore rotation/learning to their old values and delete the P404 fixtures; drop the `totalMinutes` part of META_OWN_KEPT (merge never touches it); the monthly recap image is redrawn every minute | test tooling / performance | Open |

## Release tracking (B25 review, 2026-12-06)
| Source | Item | Proposed home | Status |
|---|---|---|---|
| B25 review | Reliable release-count high-water marks (a lower count after a provider correction, then a rise, relies on notified ids only; the closeout keeps the old count only when an answer has none) | rethink | Fixed in P4-05, pending acceptance (D118) |
| B25 review | Recheck queued releases against current progress before the digest (an episode watched after it was queued can still be announced) | rethink | Fixed in P4-05, pending acceptance (D119) |
| B25 review | Stale queue handling after New releases is turned off and on again (old queued items may come back) | rethink | Fixed in P4-05, pending acceptance (D120) |
| B25 review | Platform / region availability limits of RAWG and IGDB release dates (one global date, no platform or region) | rethink | Fixed in P4-05, pending acceptance (D121: disclosed, not guessed) |
| B25 review | More consistent stale / error grouping on the Releases screen (stale answers and failed checks shown under one rule) | rethink | Fixed in P4-05, pending acceptance (D122) |
| B25 review | Reconcile local release links after restoring a different save (releases.json is phone-only, keyed by title id; titles from another save may meet old links) | rethink | Fixed in P4-05, pending acceptance (D123) |
| B25 review | Real-device check of the background release check, the daily digest notification and the driving retry (Hobbies Test has no background run) | release gate / owner check | Open: kept for the final gate (P7-12 under C09; RELEASE_GATE B25 + P4-05) |
| P4-05 internal review A-F6 | One wrong count spike from a provider (e.g. 10 → 500 → 11) silences that title's alerts until the count passes the spike, or you unlink and link it again (picking the same entry again keeps its high since the closeout, correction 3) (high-water trade-off, D118: missed, never repeated). Possible later: forget a high that no later answer confirms within N checks | rethink | Open |
| P4-05 internal review A-F1 | "Use my online profile on this phone" replaces the save without an immediate release reconcile; covered by the digest's own fingerprint guard and the reconcile at the next check / alarm / app start (no wrong alert possible), a direct call would need a Context in the sync engine | rethink | Open (low) |
| P4-05 closeout review A-F4/L3 | Picking a match for a title that is switched off or not on a followed list shows "Linked. Checking…" although no answer is stored until it is followed (by design, correction 5); show "Linked" only in that case | UI polish, next release-screen batch | open (low) |
| P4-05 closeout review B-L2 | A restore does not take the release-store lock while turning its guard on: a digest claimed microseconds before can still post save A's notification as the restore begins (save B's release state is never lost; the post-restore reconcile corrects the file) | restore coordination, P4-06/P7 | open (info) |
| P4-05 closeout review B-L4 | RpgStore and CompletionInbox read "guard first, generation second", which leaves the old generation/guard window in those paths (pre-existing; the new RestoreEpoch write order does not make them worse) | rewards/restore, P4-07 | open (low) |
| P4-05 closeout docs | The comment above `ReleaseAlerts.epoch()` still says the generation goes up before the guard turns on; since the round-1 fix it is the reverse (`data/RestoreEpoch.kt` is right). Comment only, left unchanged so the tested app code stays 984b7ee | next code commit touching ReleaseAlerts | open (cosmetic) |
| P4-05 closeout review B-L1 | The device line LEGACY_LINES_HONEST only proves something when LEGACY_PENDING ≥ 1; assert that in smoke.sh | test tooling | Fixed in closeout round 2 (smoke asserts LEGACY_PENDING ≥ 1) |
| P4-05 round 2 review A-L2 | A title action checked "same title" against the library before the store lock only; "Use my online profile" replaces the library without a restore generation | restore coordination | Fixed in closeout round 2 (the memory's own title stamp is checked again at commit; test actionOnALibraryReplacedWithoutARestoreNeverOverwritesOtherMemory) |
| P4-05 round 2 review L3 | The library write hook marks a leaving title away before the row is written; if that Room transaction then rolls back, the title rebaselines once (one silent answer, its queued releases dropped) | rethink | open (low) |
| P4-05 round 2 review B-L4b | A release digest posted before this version carries no title fingerprint: its "Snooze 7 days" now does nothing (the notification just closes) | none (one-off after the update) | open (info) |
| P4-05 round 2 review L3/B-L3 | Every title update/upsert now reads the row once more for the write hook (one extra SELECT; bulk sync upserts slightly slower) | performance, if it ever shows | open (info) |

## Financial journal (P4-09a, 2026-12-09)
| Source | Item | Proposed home | Status |
|---|---|---|---|
| P4-09a final review | Mandatory: `lab` branch owner-only in practice (safety-lock push/refs block, block deployment-approval and environment/ruleset API writes, owner-merged PRs into `lab`, no bypass list) | P4-09b acceptance | Open |
| P4-09a final review | Mandatory: `INTENT` / `INTENT_STATUS` / `LATE_ANSWER` chained events so intents rebuild from the chain | P4-09b acceptance | Open |
| P4-09a final review | Gateway role writes `RELEASE`/`HOLD`/`SETTLE`; `REVOKE EXECUTE FROM PUBLIC`; head advances per row; `RECEIVED → RELEASED` for documented free refusals; billed "free" refusal freezes; envelope used includes `ADJUST`, no double margin; `UNMATCHED_CHARGE` account rule; freeze threshold per run and per line; CI export credential; order and hash by sequence not time | P4-09b | Open |

## Test tooling
| Source | Item | Proposed home | Status |
|---|---|---|---|
| B23 review | The B23 phone checklist named build 220 while 221 was the build to install; correct the build number in the phone steps | docs | Done (phone steps name the final build) |
| B04b | One emulator round-trip mismatch (run 78) that did not repeat; the check stays strict and prints which part changed | see B21 acceptance below | Probable cause found in B22: the isolated test server broke characters split across request chunks (fixed `542332e`; RELEASE_GATE B19 blocker note); explanation accepted by the independent reviewer 2026-12-06 |
| B24 review | Prevent the recurring test-hook compile slip (nested types named through a value alias in `TestHooks.kt`, B22/B23/B24): name nested types in full or add a hook compile check before pushing | test tooling | Fixed in P4-02 (DEF-43): `scripts/check-test-hooks.sh` runs first in both CI workflows and refuses all three historical slips (evidence E-P402-01, E-P402-14); **accepted with P4-02 2026-12-07** |
| B21 acceptance | The exact-restore checks (B19/B20/B21) read the hero while the screen may clean up its not-yet-shown moments queue after a restore (harmless, proven in reports/B21-acceptance.md); make every such check read before the clean-up or compare with the queue aside plus the settle check | test tooling | Fixed in P4-02 (DEF-44): exact save read inside the restore guard before the clean-up, then a separate strict settled check; the "queue aside" fallback was removed (E-P402-04, E-P402-08, E-P402-10…12); **accepted with P4-02 2026-12-07** |

| P4-02 final review (2026-12-07) | Verify the full-motion night-stash handover after a restore on a device (the emulator run had motion below Full; the branch is unit-tested in `P402ExpectTest`) | Ultimate Bug Check | Open (RELEASE_GATE v1.1) |
| P4-02 final review (2026-12-07) | Give future read-back tests their own dedicated disposable database (today the positive check runs on the shared CI throwaway server) | test tooling, next batch that adds read-back tests | Open |
| P4-02 final review (2026-12-07) | Clarify E-P402-05 (historical fixtures vs relabelled synthetic formats; refusal via configured version limits) | evidence register | Done: appended note in evidence/EVIDENCE.md |
| P4-03 (2026-12-07) | The hook guard catches a nested type named through an object alias, not an enum used as a value alias (`val St = Status`), which slipped once in P4-03 and was caught by the CI compile step | test tooling | Open |

## Release-gate items that are only verifications (kept in RELEASE_GATE.md)
Human TalkBack, predictive Back on a real phone, low-end rendering, real Google Drive folder backup on the phone, the owner phone retests of B19. Listed here only so the rethink sees them; they are tracked and ticked in RELEASE_GATE.md.

## How to use
- Add an item when a review finding is deferred (D73) or a report lists a carry-forward; give its source and a proposed home.
- When an item is done, mark it **Done (batch, commit)** instead of deleting it; the rethink can prune.
- Never put secrets, keys or personal data here.

## v1.1 tracking IDs (2026-12-07)
The v1.1 kit tracks the 44 open rows of this register as DEF-01 … DEF-44 with planned destinations, listed in [v1.1/CROSSWALK.csv](v1.1/CROSSWALK.csv) (kind `deferred`; source: the private kit's `registers/DEFERRED_RECONCILED.md`). This file stays the one authoritative deferred register; no row was deleted or renumbered.

## P4-07 (auditable reward ledger) internal reviews, 2026-12-09
| Source | Item | Proposed home | Status |
|---|---|---|---|
| P4-07 review A-F3 / C / D | After a fold, a second payment of an id whose first payment was folded is not caught by the audit (invariant 2); `claimed` still blocks it in practice. Possible fix: keep a hash set of folded reward ids in the checkpoint | rethink (before the ledger reaches 4,000 entries) | Open |
| P4-07 review C-3 | A correction whose linked payment is not among the kept entries (before the checkpoint or folded) is left out of invariant 2; its money still counts in invariant 1 | rethink | Open (accepted limit) |
| P4-07 review A-F5 | Heroes from before B03a get checkpoint peakLevel / XP book 0 (the checkpoint is made before that round's migration); records only, no money | rethink | Open |
| P4-07 review A-F6 | DEF-19 uses a 60-second grace ("finished within 60 s of being added" = added already finished), a refinement of the approved D142 wording | owner note at review | **Done (P4-07 closeout, `34cc41b`)**: strict D142 boundary `finishedAt <= addedAt` |
| P4-07 review A-F7 | D143 uses the absolute book position (a replay starts from 0 after the B21 reset); a run that starts mid-book can count up to 2× real time; no engine-level replay-kill test yet | rethink | Open |
| P4-07 review B-F9 | `stable.speedFrom` travels in the cloud hero row (web and server don't read `stable`) | B45 | Open (info) |
| P4-07 review C-5 / D-F6 | No fsync of the folder after the hero-file rename; the restore mark is written after the save, so dying between the two gives an `update` checkpoint and keeps old celebrations (no money) | rethink | **Done (P4-07 closeout, `34cc41b`)**: folder fsync after rename; mark written before the hero, bound to its hash |

## P4-07 closeout internal reviews, 2026-12-09
| Source | Item | Proposed home | Status |
|---|---|---|---|
| P4-07 closeout A-F4 | The restore mark acts only while the hero hash matches; a sticker clean-up of the restored hero before its first change makes the mark stop applying, so old untagged celebrations may show once more (no money) | rethink | Open |
| P4-07 closeout B-F4 | `normalize` is clock-dependent in the debug hook's `differsFromFile` (can falsely report "hero differs" for legacy stickers); app unaffected | rethink | Open (debug only) |
| P4-07 closeout B-F6 | `goldEarned` undercounts in some correction paths (statistic only, not a balance) | P4-14 | Open (info) |
| P4-07 closeout B-F7 | Restore marks written by Hobbies Test 277 (old format) are ignored (same harmless outcome as A-F4); the connector `add_item` single-timestamp change needs an owner deploy OK (D85) | first release deploy (D85) | Open |
| P4-07 closeout r2 A-N2 / B-N1 | A recap closed in read-only mode leaves its tagged reward queued; when this phone becomes the writer again, the boss reward or a folded level-up can show once more as a standalone moment (no money) | rethink | Open |
| P4-07 closeout r2 A-N4 / B-N2 | A damaged current-version ledger without a checkpoint is never folded; each write may add a drift entry (grows without limit; nothing paid; "nocheckpoint" issue visible) | rethink | Open |
| P4-07 closeout r2 B-N3 | The stale-round guard uses the wall clock; a clock step backwards between rounds could let a stale round take back a surprise (the next round pays it again from the same frozen roll). A per-process sequence would remove it | rethink | Open |
| P4-07 closeout r2 A-N3 / B-N4 | `SETTLED_CP_MARK_SEEN` is printed but not asserted by smoke.sh where a mark is expected | next emulator-touching batch | Open |
| P4-07 final review B-F3 / A-F5 | If both the restore-mark delete and its void overwrite fail and the app restarts before the next save, the mark can act once on a byte-identical hero (old celebrations may go; logged; no money) | rethink | Open (accepted) |
| P4-07 final review B-F4 | The Undo window (`now - gift.at`, 10 min) still uses the wall clock; after an Undo racing a paying round, the surprise is only taken back if another round runs inside the window (pre-existing) | rethink | Open |
| P4-07 final review B-F2 / A-F3 | Profile recovery is not one atomic step (hero file and settings store are outside the database transaction); a failure after the hero swap now pauses syncing for a recovery with the backup kept | rethink | Open |
| P4-07 final review B-F6 | The emulator's "no new celebration delivered" count goes by title (the full-JSON comparison covers the rest) | next emulator-touching batch | Open (info) |
| P4-07 final runs 48393266207 / 48401588088 | The emulator script's 33-minute limit was hit twice on a slow emulator (the last ~24 checks didn't run; they passed in run 48385081613 on the same app code); raise `timeout 33m` / job `timeout-minutes` or trim waits | next emulator-touching batch | Open |
| P4-10m review round 1 (B-F4 / A-F5) | While the landed weapon is held in place after the fly-in (under a second) it does not follow the living scene's breathing (the overlay only redraws when the flight value changes) | the batch that switches the living scene on in the real app | Open |
| P4-10m review round 1 (B-F5) | Several quick taps on the test picker can start overlapping scene builds (cancelled builds keep using CPU until done); only the Hobbies Test picker can do this | the batch that switches the living scene on | Open |
| P4-10m review round 1 (B-F6) | Living-scene layers are capped at 1080 px wide, so slightly soft on 1440p screens | P4-10 / P7-09 | Open (info) |
| P4-10m | Night/driving (CALM) and the weapon fly-in on the living scene are covered by unit tests and source only, not on a device | the batch that switches the living scene on | Open |

## P4-09b (financial journal) internal reviews, 2026-12-10
| Source | Item | Proposed home | Status |
|---|---|---|---|
| P4-09b r1 / V3 / V4 | `fin.release` doesn't check the lease owner: any gateway session can release another worker's in-flight attempt by claiming a documented free refusal | P4-13 (before any real adapter) | Resolved in the P4-09b closeout (send, release and vouching cancel need the reserving worker's secret lease; the journal keeps only its hash) |
| P4-09b r1 / A2 / B2 | A standing approval's per-month amount is not its own cap (only the OPERATIONAL month cap applies) | P4-13 (before any standing approval) | Resolved in the P4-09b closeout (standing amount is a per-month cap) |
| P4-09b B2-F3 / V4-5 | No owner correction entry for an account a credit drove below zero (it freezes and stays frozen); a lone credit line on a usage-settled attempt makes spent negative instead of 0 (only that account freezes) | P4-13 (before real reconciliation) | Resolved in the P4-09b closeout (a credit reduces the charged amount; a credit above it goes to the owner, frozen, nothing booked) |
| P4-09b V4-4 | Split lines of one correct invoice are judged per running partial sum, so a correct split can freeze for nothing (fails closed); judge each attempt's run total once at close | P4-13 | Resolved in the P4-09b closeout (judged per attempt at close) |
| P4-09b V4-7 | `export_rows` emits amounts as JSON numbers: above 2^53 cents the independent JS check fails (fails closed, export refused); emit text + BigInt | P4-13 | Resolved in P4-13a (`export_rows` gives text; `verify.mjs` `cents()` reads BigInt, refuses fractions; test "V4-7") |
| P4-09b V4-8 | A documented free refusal arriving after an invoice already settled the attempt makes the gateway throw (no money moves) but is not explicitly frozen | P4-13 | Resolved in P4-13a (a contradiction freezes the journal; test "V4-8") |
| P4-09b r1 | The gateway role can read `owner_words` of approvals (private Neon only, never logged) | rethink | Resolved in the P4-09b closeout (gateway reads only `v_approval_limits`) |
| P4-09b r1 | The total of approvals may exceed what is left on the account (reserve still enforces every cap) | rethink | Open (info) |
| P4-09b r1 | Views scan the whole ledger (tiny journal; performance only) | when the journal grows | Open (info) |
| P4-09b B2-F5 | `recon_line` accepts a run id that `recon_open` never recorded (recon_open writes nothing) | P4-13 | Resolved in the P4-09b closeout (`RECON_OPEN` is chained; lines need an open run) |
| P4-09b V4-1/2/3 | Safety-lock and static workflow-check forms that need deliberate evasion (`bash -c`, `eval`, duplicate `branch=`, `?branch=` in a URL, YAML anchors/inline maps, `gh api -f default_branch`); the real gate is the owner's per-run environment approval + branch policy | next tooling step | YAML anchors/aliases/merge keys and inline maps resolved in the P4-09b closeout; shell forms stay open (see `reports/P4-09b_closeout.md` §5: Claude's token acts as the owner) |
| P4-09b r1 | `gh run rerun` is not blocked (a re-run of an environment job needs the owner's approval again) | — | Open (info) |
| P4-09b closeout | Claude's GitHub token acts as the owner's own account, so GitHub cannot tell Claude's approval of a lab environment from the owner's; today the session proxy and the safety lock stop it, which is not a GitHub-side guarantee. Before G07's paid stage the owner sets a provider-side hard monthly budget and a separate GitHub reviewer or a token without admin rights | G07 paid stage (P4-10) | Open |
| P4-09b closeout | The run's total check still freezes the whole journal when one reconciliation run books a large unmatched charge (correct, but the owner must unfreeze the account AND the journal) | rethink | Open (info) |
| P4-09b closeout r1 (A-F5) | A 0-cent or partial charge line replaces a usage-settled amount without a freeze when the difference is under the per-attempt tolerance (invoice is authoritative; a later split line restores it) | always-on gateway card / first real reconciliation (re-dated in P4-13a: no real invoice or usage-export format exists yet; the lab sends nothing paid through the product runner) | Open (info) |
| P4-09b closeout r1 (A-F6b) | Charges booked by a recovery reconciliation (UNMATCHED_CHARGE) carry no approval, so only the account caps see them, not the approval envelope; attribute via key -> intent -> approval when known | always-on gateway card / first real reconciliation (re-dated in P4-13a: no real invoice or usage-export format exists yet; the lab sends nothing paid through the product runner) | Open |
| P4-09b closeout r1 (A-F3 / B-F5) | The recovery gate trusts the reconciler's `covers_until` (now a real, non-future time); an empty run can satisfy it. The owner's unfreeze is still required and the run's line count is in its totals | always-on gateway card / first real reconciliation (re-dated in P4-13a: no real invoice or usage-export format exists yet; the lab sends nothing paid through the product runner) | Open |
| P4-09b closeout r1 (B-F7) | `record_answer` is not bound to the worker's lease | P4-13 | Resolved in closeout r2: only an answer recorded with the lease settles from usage; others (callbacks included) hold at worst case until reconciliation |
| P4-09b closeout r1 (B-F2) | The workflow checker is line-based | next tooling step | Resolved in closeout r2: decoded YAML (PyYAML, preinstalled on runners) is checked too; residual: PyYAML (YAML 1.1) and GitHub's parser can differ on exotic input |
| P4-09b closeout r2 | Callback answers no longer settle by themselves (the database can't verify a signature the gateway asserts); they hold until reconciliation. A manual console attempt can't be released (its lease secret is thrown away): only held or disposed by the owner. Recovery dedupe needs the provider's usage lines to carry the idempotency key | always-on gateway card / first real reconciliation (re-dated in P4-13a: no real invoice or usage-export format exists yet; the lab sends nothing paid through the product runner) | Open (info) |
| P4-09b closeout r2 | The reconciler needs a direct (session) database connection: a transaction-mode pooler would lose the run token and every run fails closed | owner lab setup | Open (info) |
| P4-09b closeout final verification | Deferrable: an imported pre-closeout approval with more than 10 attempts is scanned only to 10 (none exists); a worker's own answer after another session's lease-less answer raises instead of being kept as LATE_ANSWER (held, fails closed); upper-case `.YML` files and duplicate keys not checked; an expression `}}` inside a quoted literal ends the checker's expression early | always-on gateway card / first real reconciliation (re-dated in P4-13a: no real invoice or usage-export format exists yet; the lab sends nothing paid through the product runner) | Open |
| P4-09b closeout final verification | Top-level `env:`/`defaults:` in lab.yml (e.g. BASH_ENV, default shell) could neutralize the branch guard | owner decision (closeout §6) | Resolved in e4f6e76 (owner-approved bounded fix, verified 9.4) |
| P4-09b closeout bounded-fix verification | Pin the branch guard's `runs-on` to ubuntu-latest; `permissions: write-all` is only checked as text; list-form `needs: [branch-guard]` is refused (fails closed); capitalized keys / a doubled `on` key pass the checker but GitHub itself refuses them | next tooling step | Open (info) |
| P4-09b plan | Neon may refuse a pre-computed SCRAM verifier: the runner probes first and stops before installing anything; confirm in the owner's first lab run | owner lab run 1 | Closed 2026-12-10: confirmed (lab run 1 stopped safely, nothing installed); fixed by D147 (throwaway first login + Console reset) |
| P4-09b lab | `lab.yml` accepts only a classic X25519 `age1…` recipient (58 characters); age 1.4's default post-quantum recipients are refused, so the owner uses a classic key (made with age 1.2.1). Widen the pattern only with a matching export test | when the export key is rotated | Open |
| P4-09b lab (D147) | If `install` fails after the schema is created (first login or genesis step), a re-run stops with "already exists"; recovery = a fresh Neon project (new `FIN_NEON_OWNER_URL` / `FIN_DB_HOST`). The probe makes this unlikely; no automatic cleanup (never drop a journal by script) | info | Open (info) |
| P4-09b lab (D147) | A throwaway first login stays valid until the owner presses Reset (the owner's Neon query history shows it); `selfcheck` fails cleanly with the old GitHub value until both resets are done | info | Open (info) |
| P4-09b verification 2 | A post-export charge on an OPERATIONAL standing approval is placed in the reconciliation month, not the send month (also its RESOLVE window) | always-on gateway card / first real reconciliation (re-dated in P4-13a: no real invoice or usage-export format exists yet; the lab sends nothing paid through the product runner) | Open |
| P4-09b verification 2 | The same line reference sent first as non-final and later as final is a REF_CONFLICT (freeze for the owner): finality can't be added to an existing line | always-on gateway card / first real reconciliation (re-dated in P4-13a: no real invoice or usage-export format exists yet; the lab sends nothing paid through the product runner) | Open (fails closed) |
| P4-09b verification 2 | A final 0¢ line followed by a free refusal still records a contradiction and freezes, though the two agree | always-on gateway card / first real reconciliation (re-dated in P4-13a: no real invoice or usage-export format exists yet; the lab sends nothing paid through the product runner) | Open (fails closed) |
| P4-09b verification 2 | An unrecorded console line (no idempotency key, unknown job) blocks every send to that provider until `fin.resolve_charge`, also outside a recovery; owner steps must say so | owner lab steps | Open (info) |
| P4-09b verification 2 | Pending lines raise the run-wide recon_close tolerance (2 % of the run's line gross); a final 0 line after usage 5 lowers spent within the 10¢ tolerance without a freeze (final = authoritative) | always-on gateway card / first real reconciliation (re-dated in P4-13a: no real invoice or usage-export format exists yet; the lab sends nothing paid through the product runner) | Open |
| P4-09b verification 3 | The app-key check (`idem_` + 32 lowercase hex) is case-sensitive in matching and in refusing "unrelated"; a provider that changes a key's case would need the owner to name the job | always-on gateway card / first real reconciliation (re-dated in P4-13a: no real invoice or usage-export format exists yet; the lab sends nothing paid through the product runner) | Open |
| P4-09b verification 3 | `reserve` counts each RESOLVE as one more request even when the named job already had an attempt; a job with its own HELD attempt and a resolved charge both count until the owner disposes the hold (conservative) | always-on gateway card / first real reconciliation (re-dated in P4-13a: no real invoice or usage-export format exists yet; the lab sends nothing paid through the product runner) | Open |
| P4-09b verification 3 | Resolving to an approval on another root (e.g. INITIAL to an OPERATIONAL month) moves the money between roots: the owner's explicit choice; SEND_REFUSED goes to the event log, not the chain | owner docs | Open (info) |
| P4-09b verification 4 | `mark_sending` also re-checks the account caps (ceiling minus margin), not only the approval (conservative; same arithmetic as reserve); a provider/model mismatch at send time now releases the reservation at once | info | Open (info) |

## P4-10 (real AI art test) internal reviews, 2026-12-11
| Source | Item | Proposed home | Status |
|---|---|---|---|
| P4-10 scores | Manga panel style: both models paint instead of ink (66 / 62, conditional); needs its own prompt work before use | manga / sticker art batch | Open |
| P4-10 scores | AI sprite strips: idle barely moves, walk loop not clean (58 / 56, conditional); motion stays code-driven puppet pieces (D146) | not used | Open (info) |
| P4-10 D148 | Settlement uses one price table ($5/$8/$30) for every model; reconciliation matched within €0.10 here, but a per-model price table is needed before regular use | before the first paid product run (re-dated in P4-13a) | Partly resolved in P4-13a: `finance/routes.json` prices each route and model; the P4-10 lab adapter still settles from one table |
| P4-10 review A8 | Art lab parallax ignores the app's motion setting (Hobbies Test-only viewer) | when the art is used in the real app | Open (info) |


## P4-11 (permanent picture library) internal reviews, 2026-12-11
| From | Finding | Goes to | Status |
|---|---|---|---|
| P4-11 review A-L3 | Restore does not yet take the library's lock; harmless while `library.db` is outside every restore, but a restore that includes the library must quiesce it first (or check the restore generation inside the READY transaction) | P4-12 entry condition | **Resolved in P4-12a** (restore and start-up recovery hold the library paused; D153) |
| P4-11 review A-L5 / B-F6 | A JPEG with more than 64 KB of metadata before its frame header is refused as "not a picture" (generation outputs are PNG/WebP) | when JPEG sources appear | Open (info) |
| P4-11 review A-L6 | `register` on a conflict (same ID + version, other bytes) keeps no owner refs: callers must issue a new version, otherwise an entitlement has no asset | P4-13 | Resolved in P4-13a (the queue registers the next version with its owner refs; unit + emulator "A-L6") |
| P4-11 review B-F7 | No foreign key from `asset_refs` to `asset_versions`; refs and row read in two queries; `attempts` also counts the successful attempt; `DownloadState.valueOf` would throw on a state from a newer build (start-up is protected) | first batch where generation fills the real-app library (P4-13b / Phase 5; re-dated in P4-13a: only Hobbies Test lab pictures exist) | `DownloadState` part **resolved in P4-12a** (unknown state reads as QUEUED); rest open (info) |
| P4-11 review A-L4 / B-F7d | Quarantine and `library_events` grow without a bound (each file capped at its declared size; counted on the page); cleanup is an owner decision under G08 | G08 / P4-12 | Open |
| P4-11 review A-E5 | The page's low-space notice is checked by reading only (the emulator checks the WAITING_SPACE state) | P4-17 / first real-app library UI | Open (info) |
| P4-11 verification N1 | A source that always sends more bytes than declared is treated as a network error (staging deleted, stays QUEUED, retried each drain) instead of bad bytes (quarantine, FAILED after 3) | next change to `PictureLibrary` (P4-12) | **Resolved in P4-12a** (counts as wrong bytes: quarantined, FAILED) |
| P4-11 verification N2 | On coroutine cancellation the row may stay DOWNLOADING until the next start (cleanup's database calls run in a cancelled coroutine; `recover()` fixes it at start); use `NonCancellable` | next change to `PictureLibrary` (P4-12) | **Resolved in P4-12a** (clean-up runs in `NonCancellable`) |
| P4-11 verification N3–N5 | Non-integer `formatVersion` throws in the Hobbies Test parser; unregistered source prefixes pass the grammar (they never fetch); network failures also raise `attempts` | first batch where generation fills the real-app library (P4-13b / Phase 5; re-dated in P4-13a: only Hobbies Test lab pictures exist) | Open (info) |

- P4-11 closeout (verifier 9.2, minor): `recover()` on start only checks file length, not the declared type/size (Check all, every fetch and `openReady` do); the manifest reader does not detect duplicate JSON keys (last wins). Low; revisit with the real provider (re-dated in P4-13a to P4-13b / Phase 5).

## P4-12a (pictures in backups, exact restore) internal reviews, 2026-12-11
| From | Finding | Goes to | Status |
|---|---|---|---|
| P4-12a review B-L2a | Rollback is exact for picture rows' identity and ownership, but a row that was FAILED / BROKEN / WAITING_SPACE before comes back QUEUED (attempts, last error and check time reset), so a FAILED (wrong bytes) picture is tried again once | first batch where generation fills the real-app library (P4-13b / Phase 5; re-dated in P4-13a: only Hobbies Test lab pictures exist) | Open (low) |
| P4-12a review B-L2b | Two `hobbies-pictures` folders in one Drive backup folder: the first listed is used (a restore may look in the wrong one and is then refused, never wrong) | first real use / P7-08 | Open (low) |
| P4-12a review B-L2c | A provider that renames a created copy (adds an extension) makes `shaOf` miss it: backups re-copy, a restore can't find it (refused). Check on the owner's Drive test | owner phone test | Open (check) |
| P4-12a review B-L3 | The secrets test scans the test stores' backup, not the phone's own stores (the real snapshot reads no secret store); the pause check is a source-text test; the device "killed before commit" check can't see mixed items (the unit R01 test does) | P4-17 / Ultimate Bug Check | Open (info) |
| P4-12a review A-F5 | The real Drive (SAF) folder code is not run on the emulator (a file folder stands in); R03 (late delivery during a real restore) is proved by unit tests only | owner phone test (Drive) / P4-17 | Open |
| P4-12a verification N2a–N2c | (N2a superseded by the closeout: every backup now checks every copy; see below) A copy whose weekly re-check read fails for a passing reason adds another `sha.N` copy each week (never pruned while needed; creation stops after 999); two phones backing up into the same Drive folder are not covered by the in-app lock (the re-list guard and "still on this phone" narrow it) | G08 cleanup decision / P7 sync | Open (low) |

## P4-12a closeout (after ChatGPT 7.9) internal verification, 2026-12-12
| From | Finding | Goes to | Status |
|---|---|---|---|
| closeout A-N1 / B-2 | Every folder backup reads every needed copy twice (check + guard) and hashes every phone file; a temporary read failure counts as damage and writes another `sha.N` copy (never pruned while needed; after 999 a raw error). Treat a read error as "folder unavailable, backup not made", plain message at the limit, and a cheaper check (provider checksum / hash index) before the library grows | first batch where generation fills the real-app library (P4-13b / Phase 5; re-dated in P4-13a: only Hobbies Test lab pictures exist) | Open (low) |
| closeout A-N2 | The backup's picture check waits for the library lock, which a running download holds; a restore queued behind it holds the cloud/sync/progress holds meanwhile (+1s wait). Confirm download timeouts | first batch where generation fills the real-app library (P4-13b / Phase 5; re-dated in P4-13a: only Hobbies Test lab pictures exist) | Open (low) |
| closeout A-N3 / B-3 | A damaged phone file is set aside and recorded pending even when a good copy is in the backup folder; it could be repaired from that copy | first batch where generation fills the real-app library (P4-13b / Phase 5; re-dated in P4-13a: only Hobbies Test lab pictures exist) | Open (low) |
| closeout A-N4 / B-4 | Picture clean-up in the folder stops (safely, silently) while any `.json` there is unreadable or not a Hobbies backup (a Hobbies Test or newer-version file too); backups in subfolders or without `.json` are not in the inventory (their copies go only while the phone still has the file) | G08 cleanup decision | Open (low) |
| closeout A-N5 | A `reveal` queued during a restore runs on the restored rows afterwards (no restore-generation check); reveal has no caller yet | first reveal UI (P5) | Open (info) |
| closeout A-N6 | Real SAF `EXTRA_LOADING` / `EXTRA_ERROR`, a null cursor and a failed local listing are read-only proven (the emulator uses a file folder) | owner Drive test / P4-17 | Open (info) |
| closeout B-1 | If the library's check itself throws (an I/O error while hashing or setting a file aside), every backup snapshot fails, and the button/daily path records no backup error text for it | next backup change | Open (low) |
| closeout B-5 / B-6 | Smoke "killed after the commit" asserts "not the old save" (plus manifest), not equality with the backup's fingerprint; the "missing on this phone" error path of `ensure` has no direct test any more (the check before the snapshot catches it first) | P4-17 | Open (info) |
| closeout B-7 | Sync's whole-profile replace (`exclusive`) is not on the save gate (predates P4-12), so a backup during it could in theory mix states | P7 sync | Open (low) |


- P4-12a Drive fix (2026-12-12): a second backup made while Google Drive still hides the first picture copies may write extra `<sha>.N` copies (space only; pruning removes unneeded ones later). Low.

## P4-13a (generation queue + money core, D154)
| Source | Item | Proposed home | Status |
|---|---|---|---|
| P4-13a review A-F4 | "Test mode can't charge" trusts the `app` the job batch declares. Before an always-on gateway or any approved paid product route, bind the app identity to the authenticated channel (its own credential for Hobbies Test) | always-on gateway card (precondition) | Open |
| P4-13a review A-F8 | A cancel of a job that booked nothing writes nothing to the journal: the same request re-planned on another phone or after a restore runs (paid once, never twice) | P4-13b (owner controls) | Open (info) |
| P4-13a review A-F10 | `upgrade.mjs` keeps no copy of its own: the owner steps run `export` before `upgrade`; the Neon lab upgrade is an owner run | owner lab step | Open |
| P4-13a review B-F4 / A-F7 | No JVM Room `MigrationTestHelper` test of library.db v1 -> v2 (no Robolectric/instrumented tests in this project); proved by the targeted emulator update from Hobbies Test 346 (every row kept) and the schema JSON matching the migration SQL | next batch that adds instrumented tests | Open |
| P4-13a review B-F5 | Smoke does not assert the provider of the fallback picture or a spoiler-free label on the device (unit tests cover both) | P4-13b (real screen) | Open (low) |
| P4-13a verification B (new, low) | A queue run started by hand during a restore of ANOTHER save can, once the library's pause ends, store the old history's picture into the restored save's library (one extra owned row; nothing sent or paid; Hobbies Test only, no background caller). Run the queue inside the restore gate or re-check the history and the library's restore generation after `register` | P4-13b / always-on gateway | Resolved in the P4-13a external closeout (F04: registration and download are bound to the pass's restore generation and save history under the library lock; tests F04 x2, B-3, B-4) |
| P4-13a verification A (N4, info) | `GenQueue.cancel` reports `sent` also when an earlier try was charged ("something was booked"); P4-13b's screen text must read it that way; likewise `charged=true` with "this try failed (billed)" for a held try the owner disposed at 0 | P4-13b | Open (info) |
| P4-13a fix verification A (low) | Runner hardening, not reachable from the phone (it asks try 2 only after FAILED_OUTPUT): a try 2 asked directly while try 1 declared a picture whose bytes are missing pays a second call (within the two approved tries); `cancelJob` says "already delivered" when a paid try declared a picture even if its bytes are damaged or missing. Decide both from what `deliverFrom` answers | before the first paid product run | Partly resolved in the P4-13a external closeout (F03: try 2 waits while try 1's bytes are recovered). Still open: a cancel is refused once a picture hash has arrived even when its bytes later prove damaged or missing (the journal can't see bytes) |
| P4-13a external closeout, verification (L-01 / B-6) | `fin.job_bound` scans the INTENT rows for the job id without an index (twice per job, partly under the journal lock); fine at lab volume. Add an expression index on `payload->'job'->>'job_id'` (an index changes no ledger row) | always-on gateway card | Open (performance) |
| P4-13a external closeout, verification (L-02) | A READY job whose library row later turns BROKEN goes back through download; if the provider's copy keeps failing the check, the job counts it as a failed try and may start its paid try 2 (within the two approved tries). Decide whether a once-READY picture lost later needs the owner instead | P4-13b | Open (low) |
| P4-13a external closeout, verification (L-03) | "Try 2 waits while try 1's declared picture is being recovered" lives in the runner (and the phone's mock); the journal can't see bytes. Any future caller of `create_job_intent` must keep the same check | always-on gateway card | Open (info) |
| P4-13a external closeout, verification (L-04) | A try 2 asked between the owner's disposal of a held try 1 (no picture yet) and try 1's late picture still pays (inherent to a disposal without a picture); the late picture is then kept on try 1 | P4-13b (owner controls) | Open (info) |
| P4-13a external closeout, verification (B-4) | A result kept aside during a restore that then becomes STALE in the other save comes back only when its request is planned again in its own save (nothing lost or paid twice). P4-13b's planner must re-plan its open requests on start-up | P4-13b | Open |
| P4-13a external closeout, final verification A (N-1) | The journal's try-2 guard counts any attempt of try 1 as "ended", also one released without being sent; a try 2 asked directly after such a release could then run beside a later try 1 (two paid calls within the two approved tries). The phone and runner never ask in that order. Use the same "was it sent" rule as `fin.reserve` | always-on gateway card | Open (low) |
| P4-13a external closeout, final verification A (N-2) | The upgrade's contract check does not cover a changed function `search_path`, replaced views, disabled ledger triggers or grants to roles outside the five journal roles (all need owner-level database rights) | always-on gateway card | Open (low) |
| P4-13a external closeout, final verification A (N-4) | Attempts released without being sent still count toward the approval's attempt maximum: repeated worker crashes end the job REFUSED (owner re-queue), never paid | P4-13b | Open (info) |
| P4-13a external closeout, final verification B (F-3) | After a phone cancel the job is final (CANCELLED_UNRELEASED); the runner's "a cancelled try that later got its paid picture delivers it" helps only a re-ask under the same key. P4-13b's screen must not promise that picture to the phone | P4-13b | Open (info) |
