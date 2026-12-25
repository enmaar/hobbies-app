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
| B17 | A brand-new title put at the top of Up next on the web in the same seconds isn't CAS-detected (result stays D60-consistent) | B45 | Partly done (P7-05b, D467): web against web is detected (witness on the front title). Open for the Claude connector (`position: "top"`) and the phone, which write no witness; an old front row without its own `id` is never a witness (no protection then) |
| P7-05b reviews (2026-12-16) | ~~Web Undo: a session deleted elsewhere in the same instant still lets Undo apply~~ (done in the ChatGPT closeout, D469: the session is compare-and-set in the Undo request). Still open: Undo after a lost answer says "Couldn't undo" although it may have landed (same wording as the +1). The Undo button shows 8 s although Undo stays valid for 5 minutes (ChatGPT F06, non-blocking). | P7-05 connector wave / web polish | Partly done |
| P7-05b closeout (2026-12-16, ChatGPT F05) | Queue serialization limits left: an add at the END of Up next has no witness (two at once can share a place; D60 order by `addedAt`, nothing lost); phone and connector top adds write no witness; an old front row the page can't write back unchanged is never a witness. Full fix: server-side queue serialization (the database picks the top place under its per-profile lock, same `min - 1` rule as its demotion step, D60 kept). Server change = owner approval (rule 8). Also: the +1's failure path still restores its own copy when the title is gone (`?? i`, screen only), and `save()`'s catch can replace `write()`'s clearer message (both pre-existing, kept unchanged by the "fix only F01-F05" closeout). Verification (B): plain number fields of the editor (totals, minutes per episode) are not range-checked for the phone's Int (pre-existing, `web/edit.js`); a stale "Clear mine" still removes a NEWER own length typed elsewhere (look-ups are kept); a live row whose read never answers holds later live rows until a reload; the stale-queue signal is missed when the witness row was also really edited first. | P7-05 connector wave / P7-13 | Open |
| P7-05b (2026-12-16) | ~~Undo, correction (SET) and own-length editing for the Claude connector (`supabase/functions/hobbies-mcp`, owner-merged)~~ | P7-05 connector wave | **Done (P7-05e, D755-D757)** |
| B18 | Web Library view and full web parity | B45 | Open |
| B19 | Web share target | B45 | Open |
| B20 | Web and Claude show no lengths (field kept untouched) | B45 | Open |
| B22 | Web and Claude don't show or edit tags, and have no adaptive What now (the field is kept untouched) | B45 | Open |
| B21 | Web shows Caught up only as a set-aside place (no "New chapters out", no history); Claude shows no history | B45 (history: B38) | Open |
| B25 | Web and Claude have no release view or switches (release state is phone-only, D90) | B45 | Open |
| B12–B14 | Hosted-staging check of cross-device look / Home-order sync | B45 / staging | Open |
| P4-06 review round 1 (2026-12-09) | Server: answer an unsafe or disagreeing title/session number per row (`invalid` in the `hobbies_write` per-row verdicts) instead of an error that refuses the whole call; the phone then sets such an outbox entry aside with a note instead of retrying it. Today no client makes such numbers (phone band, `newWebId`), so the error path is a backstop | first real release server work (D85) or P7-04 | Server part drafted (P7-04b, D601: per-row `invalid`, nothing of that row written; non-atomic calls now write the good rows). Phone part **Open**: the +1 outbox drops an `invalid` entry with a note, but `pushEdits`/`settle` ignores a per-row `invalid` (resent every sync). Deploy precondition: adapt `p406-ids-db` (3 checks expect an error, 1 follows from them, and "one bad number writes nothing, atomic or not" becomes atomic-only; the harness must also apply the guards after its "run P4-06" steps, and its D129 check reads wire 2 once `wire2` runs). Also adapt `hero-readback` (P7-04a AC7 stages `hero_view` in a restore; staging now refuses display rows, so write the view through `hobbies_write` after the commit) → **Phone part done (P7-04c, D746):** a per-row `invalid` write is remembered by what was refused and not resent until it changes; an accepted write clears it. Deploy precondition unchanged. |
| P4-06 review round 1 (2026-12-09) | Web: re-read `wireMin` on realtime reconnect and treat a failing head read as "unknown" instead of keeping the last answer (today only `loadAll` reads it) | next web batch | Done (P4-06 closeout, `3099b6a`: the web asks the head right before every write; a failed head blocks) |
| P4-06 extra check (2026-12-09) | Two phones that are both active can still hand out the same new number (each follows the highest number it has pulled); D44 then pauses for your choice. Same as before P4-06 (AUTOINCREMENT); revisit with the D130 two-phone trigger (P7-04) | P7-04 | Open |
| P4-06 extra check (2026-12-09) | A backup restored on a fresh install that never syncs numbers above the backup's highest only (the floor is not in the backup), so a reward id of a number used after that backup could be met again (never paid twice; at most not paid). Same as before P4-06; option: raise the floors from the numbers in `RpgState.claimed` after a restore | next backup/restore batch | Done in the P4 safety closeout (2026-12-14): after a restore the phone floors are raised past every title/session number in `RpgState.claimed` (`Ids.claimedFloors`, `Backups.raiseFloorsFromClaims`; IdsTest + smoke P4-SAFE) |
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
| P4-04 internal review round 3 (2026-12-08) | Add a test that a second IGDB call within the token lifetime reuses the cached token (one POST to the token address); the cached token is not tied to the key it was made with (short-lived instances, minimal impact) | test tooling | Done (leftovers group 1): `LengthsLookupTest.igdbTokenIsReusedUntilItExpires` (one token request within its lifetime, a new one after expiry) |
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
| P4-05 closeout review A-F4/L3 | Picking a match for a title that is switched off or not on a followed list shows "Linked. Checking…" although no answer is stored until it is followed (by design, correction 5); show "Linked" only in that case | UI polish, next release-screen batch | Done (leftovers group 1): `Releases.linkedToast` says "Linked" only for a switched-off or not-followed title (`LinkedToastTest`) |
| P4-05 closeout review B-L2 | A restore does not take the release-store lock while turning its guard on: a digest claimed microseconds before can still post save A's notification as the restore begins (save B's release state is never lost; the post-restore reconcile corrects the file) | restore coordination, P4-06/P7 | open (info) |
| P4-05 closeout review B-L4 | RpgStore and CompletionInbox read "guard first, generation second", which leaves the old generation/guard window in those paths (pre-existing; the new RestoreEpoch write order does not make them worse) | rewards/restore, P4-07 | open (low) |
| P4-05 closeout docs | The comment above `ReleaseAlerts.epoch()` still says the generation goes up before the guard turns on; since the round-1 fix it is the reverse (`data/RestoreEpoch.kt` is right). Comment only, left unchanged so the tested app code stays 984b7ee | next code commit touching ReleaseAlerts | Done (leftovers group 1): checked; the comment already says the guard turns on before the generation goes up, matching `data/RestoreEpoch.kt` |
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
| P4-07 review A-F3 / C / D | After a fold, a second payment of an id whose first payment was folded is not caught by the audit (invariant 2); `claimed` still blocks it in practice. Possible fix: keep a hash set of folded reward ids in the checkpoint | rethink (before the ledger reaches 4,000 entries) | Done in P5-02b (D183, Phase 4 audit item 7): `foldedIds`; folds made before P5-02b stay uncovered (their entries are gone) |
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
| P4-07 closeout B-F6 | `goldEarned` undercounts in some correction paths (statistic only, not a balance) | P4-14b (D155: P4-14a changes no app code); P4-14b found no path undercounting today (only historical values and the clamp at 0), owner moved it out of P4-14b 2026-12-13 09:12 UTC (D158 amendment): post-Phase-4 rethink | Open (info) |
| P4-07 closeout B-F7 | Restore marks written by Hobbies Test 277 (old format) are ignored (same harmless outcome as A-F4); the connector `add_item` single-timestamp change needs an owner deploy OK (D85) | first release deploy (D85) | Open |
| P4-07 closeout r2 A-N2 / B-N1 | A recap closed in read-only mode leaves its tagged reward queued; when this phone becomes the writer again, the boss reward or a folded level-up can show once more as a standalone moment (no money) | rethink | Open |
| P4-07 closeout r2 A-N4 / B-N2 | A damaged current-version ledger without a checkpoint is never folded; each write may add a drift entry (grows without limit; nothing paid; "nocheckpoint" issue visible) | rethink | Open |
| P4-07 closeout r2 B-N3 | The stale-round guard uses the wall clock; a clock step backwards between rounds could let a stale round take back a surprise (the next round pays it again from the same frozen roll). A per-process sequence would remove it | rethink | Open |
| P4-07 closeout r2 A-N3 / B-N4 | `SETTLED_CP_MARK_SEEN` is printed but not asserted by smoke.sh where a mark is expected | next emulator-touching batch | Done in P4-17a (the restore mark is captured inside the restore guard; smoke asserts `SETTLED_CP_FROM_RESTORE_MARK=true`: the checkpoint carries exactly that mark) |
| P4-07 final review B-F3 / A-F5 | If both the restore-mark delete and its void overwrite fail and the app restarts before the next save, the mark can act once on a byte-identical hero (old celebrations may go; logged; no money) | rethink | Open (accepted) |
| P4-07 final review B-F4 | The Undo window (`now - gift.at`, 10 min) still uses the wall clock; after an Undo racing a paying round, the surprise is only taken back if another round runs inside the window (pre-existing) | rethink | Open |
| P4-07 final review B-F2 / A-F3 | Profile recovery is not one atomic step (hero file and settings store are outside the database transaction); a failure after the hero swap now pauses syncing for a recovery with the backup kept | rethink | Open (the backup half is done in the P4 safety closeout (2026-12-14): a backup can no longer run between its steps; the steps themselves are still not one transaction) |
| P4-07 final review B-F6 | The emulator's "no new celebration delivered" count goes by title (the full-JSON comparison covers the rest) | next emulator-touching batch | Done in P4-17a (hand-overs kept as whole moments; the count compares moments, allowing only what the older hero was already waiting to show) |
| P4-07 final runs 48393266207 / 48401588088 | The emulator script's 33-minute limit was hit twice on a slow emulator (the last ~24 checks didn't run; they passed in run 48385081613 on the same app code); raise `timeout 33m` / job `timeout-minutes` or trim waits | next emulator-touching batch | Done (P4-17a tooling, D164: the full run is three parallel shards of about 21 minutes each, inside the 33-minute limit) |
| P4-17a review B-F1 | In a sharded full run, shards 2 and 3 start their update test from the newest Hobbies Test of *another commit*, which may be another branch's build (run 49161869445: 408 from P4-15a). Shard 1's fixed 228 start is unaffected. Pin to the newest `integration` build, or log the source branch | P4-17b → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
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
| P4-09b closeout | Claude's GitHub token acts as the owner's own account, so GitHub cannot tell Claude's approval of a lab environment from the owner's; today the session proxy and the safety lock stop it, which is not a GitHub-side guarantee. Before G07's paid stage the owner sets a provider-side hard monthly budget and a separate GitHub reviewer or a token without admin rights | G07 paid stage (P4-10) | Provider half DONE 2026-12-14 (owner): OpenAI hard monthly limit $100 with "Enforce a hard limit" on, email alerts at 80 % and 100 %. Open: a separate GitHub reviewer or a token without admin rights |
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
| P4-10 review A8 | Art lab parallax ignores the app's motion setting (Hobbies Test-only viewer) | when the art is used in the real app | Done (leftovers group 1): the art lab drift follows the motion setting (Calm 40 %, Off still) |


## P4-11 (permanent picture library) internal reviews, 2026-12-11
| From | Finding | Goes to | Status |
|---|---|---|---|
| P4-11 review A-L3 | Restore does not yet take the library's lock; harmless while `library.db` is outside every restore, but a restore that includes the library must quiesce it first (or check the restore generation inside the READY transaction) | P4-12 entry condition | **Resolved in P4-12a** (restore and start-up recovery hold the library paused; D153) |
| P4-11 review A-L5 / B-F6 | A JPEG with more than 64 KB of metadata before its frame header is refused as "not a picture" (generation outputs are PNG/WebP) | when JPEG sources appear | Open (info) |
| P4-11 review A-L6 | `register` on a conflict (same ID + version, other bytes) keeps no owner refs: callers must issue a new version, otherwise an entitlement has no asset | P4-13 | Resolved in P4-13a (the queue registers the next version with its owner refs; unit + emulator "A-L6") |
| P4-11 review B-F7 | No foreign key from `asset_refs` to `asset_versions`; refs and row read in two queries; `attempts` also counts the successful attempt; `DownloadState.valueOf` would throw on a state from a newer build (start-up is protected) | first batch where generation fills the real-app library (Phase 5 / always-on gateway card; re-dated in P4-13a: only Hobbies Test lab pictures exist; re-dated again in P4-13b: the real app still has no queue, D160 (c)) | `DownloadState` part **resolved in P4-12a** (unknown state reads as QUEUED); rest open (info) |
| P4-11 review A-L4 / B-F7d | Quarantine and `library_events` grow without a bound (each file capped at its declared size; counted on the page); cleanup is an owner decision under G08 | G08 / P4-12 | Open |
| P4-11 review A-E5 | The page's low-space notice is checked by reading only (the emulator checks the WAITING_SPACE state) | P4-17 / first real-app library UI → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open (info) |
| P4-11 verification N1 | A source that always sends more bytes than declared is treated as a network error (staging deleted, stays QUEUED, retried each drain) instead of bad bytes (quarantine, FAILED after 3) | next change to `PictureLibrary` (P4-12) | **Resolved in P4-12a** (counts as wrong bytes: quarantined, FAILED) |
| P4-11 verification N2 | On coroutine cancellation the row may stay DOWNLOADING until the next start (cleanup's database calls run in a cancelled coroutine; `recover()` fixes it at start); use `NonCancellable` | next change to `PictureLibrary` (P4-12) | **Resolved in P4-12a** (clean-up runs in `NonCancellable`) |
| P4-11 verification N3–N5 | Non-integer `formatVersion` throws in the Hobbies Test parser; unregistered source prefixes pass the grammar (they never fetch); network failures also raise `attempts` | first batch where generation fills the real-app library (Phase 5 / always-on gateway card; re-dated in P4-13a: only Hobbies Test lab pictures exist; re-dated again in P4-13b: the real app still has no queue, D160 (c)) | Open (info) |

- P4-11 closeout (verifier 9.2, minor): `recover()` on start only checks file length, not the declared type/size (Check all, every fetch and `openReady` do); the manifest reader does not detect duplicate JSON keys (last wins). Low; revisit with the real provider (re-dated in P4-13a to P4-13b / Phase 5; re-dated in P4-13b to the always-on gateway card: P4-13b connects no real provider, D160).

## P4-12a (pictures in backups, exact restore) internal reviews, 2026-12-11
| From | Finding | Goes to | Status |
|---|---|---|---|
| P4-12a review B-L2a | Rollback is exact for picture rows' identity and ownership, but a row that was FAILED / BROKEN / WAITING_SPACE before comes back QUEUED (attempts, last error and check time reset), so a FAILED (wrong bytes) picture is tried again once | first batch where generation fills the real-app library (Phase 5 / always-on gateway card; re-dated in P4-13a: only Hobbies Test lab pictures exist; re-dated again in P4-13b: the real app still has no queue, D160 (c)) | Open (low) |
| P4-12a review B-L2b | Two `hobbies-pictures` folders in one Drive backup folder: the first listed is used (a restore may look in the wrong one and is then refused, never wrong) | first real use / P7-08 | Open (low); designed in `reports/P7-08_design.md` §3.7 (folder picked by hashes, refuse if ambiguous) |
| P4-12a review B-L2c | A provider that renames a created copy (adds an extension) makes `shaOf` miss it: backups re-copy, a restore can't find it (refused). Check on the owner's Drive test | owner phone test | Open (check) |
| P4-12a review B-L3 | The secrets test scans the test stores' backup, not the phone's own stores (the real snapshot reads no secret store); the pause check is a source-text test; the device "killed before commit" check can't see mixed items (the unit R01 test does) | P4-17 / Ultimate Bug Check → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open (info) |
| P4-12a review A-F5 | The real Drive (SAF) folder code is not run on the emulator (a file folder stands in); R03 (late delivery during a real restore) is proved by unit tests only | owner phone test (Drive) / P4-17 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| P4-12a verification N2a–N2c | (N2a superseded by the closeout: every backup now checks every copy; see below) A copy whose weekly re-check read fails for a passing reason adds another `sha.N` copy each week (never pruned while needed; creation stops after 999); two phones backing up into the same Drive folder are not covered by the in-app lock (the re-list guard and "still on this phone" narrow it) | G08 cleanup decision / P7 sync | Open (low) |

## P4-12a closeout (after ChatGPT 7.9) internal verification, 2026-12-12
| From | Finding | Goes to | Status |
|---|---|---|---|
| closeout A-N1 / B-2 | Every folder backup reads every needed copy twice (check + guard) and hashes every phone file; a temporary read failure counts as damage and writes another `sha.N` copy (never pruned while needed; after 999 a raw error). Treat a read error as "folder unavailable, backup not made", plain message at the limit, and a cheaper check (provider checksum / hash index) before the library grows | first batch where generation fills the real-app library (Phase 5 / always-on gateway card; re-dated in P4-13a: only Hobbies Test lab pictures exist; re-dated again in P4-13b: the real app still has no queue, D160 (c)) | Open (low) |
| closeout A-N2 | The backup's picture check waits for the library lock, which a running download holds; a restore queued behind it holds the cloud/sync/progress holds meanwhile (+1s wait). Confirm download timeouts | first batch where generation fills the real-app library (Phase 5 / always-on gateway card; re-dated in P4-13a: only Hobbies Test lab pictures exist; re-dated again in P4-13b: the real app still has no queue, D160 (c)) | Open (low) |
| closeout A-N3 / B-3 | A damaged phone file is set aside and recorded pending even when a good copy is in the backup folder; it could be repaired from that copy | first batch where generation fills the real-app library (Phase 5 / always-on gateway card; re-dated in P4-13a: only Hobbies Test lab pictures exist; re-dated again in P4-13b: the real app still has no queue, D160 (c)) | Open (low) |
| closeout A-N4 / B-4 | Picture clean-up in the folder stops (safely, silently) while any `.json` there is unreadable or not a Hobbies backup (a Hobbies Test or newer-version file too); backups in subfolders or without `.json` are not in the inventory (their copies go only while the phone still has the file) | G08 cleanup decision | Open (low) |
| closeout A-N5 | A `reveal` queued during a restore runs on the restored rows afterwards (no restore-generation check); reveal has no caller yet | first reveal UI (P5) | Open (info) |
| closeout A-N6 | Real SAF `EXTRA_LOADING` / `EXTRA_ERROR`, a null cursor and a failed local listing are read-only proven (the emulator uses a file folder) | owner Drive test / P4-17 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open (info) |
| closeout B-1 | If the library's check itself throws (an I/O error while hashing or setting a file aside), every backup snapshot fails, and the button/daily path records no backup error text for it | next backup change | Open (low) |
| closeout B-5 / B-6 | Smoke "killed after the commit" asserts "not the old save" (plus manifest), not equality with the backup's fingerprint; the "missing on this phone" error path of `ensure` has no direct test any more (the check before the snapshot catches it first) | P4-17 | Done in P4-17a (B-5: smoke asserts `SAVE_IS_BACKUP=true` after "killed after the commit"; B-6: unit test `ensure_refuses_a_missing_or_damaged_phone_picture_and_reuses_a_good_copy`) |
| closeout B-7 | Sync's whole-profile replace (`exclusive`) is not on the save gate (predates P4-12), so a backup during it could in theory mix states | P7 sync | Done in the P4 safety closeout (2026-12-14): every sync write (`AndroidLocalSave.exclusive`, the whole-profile replace and recovery included) runs inside the save gate that every backup snapshot and restore takes |


- P4-12a Drive fix (2026-12-12): a second backup made while Google Drive still hides the first picture copies may write extra `<sha>.N` copies (space only; pruning removes unneeded ones later). Low.

## P4-13a (generation queue + money core, D154)
| Source | Item | Proposed home | Status |
|---|---|---|---|
| P4-13a review A-F4 | "Test mode can't charge" trusts the `app` the job batch declares. Before an always-on gateway or any approved paid product route, bind the app identity to the authenticated channel (its own credential for Hobbies Test) | always-on gateway card (precondition) | Open |
| P4-13a review A-F8 | A cancel of a job that booked nothing writes nothing to the journal: the same request re-planned on another phone or after a restore runs (paid once, never twice) | P4-13b (owner controls) | **Closed (P4-13b, D160)**: accepted as designed; the Workshop's cancel never claims more ("You won't get this picture"), and a re-plan elsewhere still pays at most once |
| P4-13a review A-F10 | `upgrade.mjs` keeps no copy of its own: the owner steps run `export` before `upgrade`; the Neon lab upgrade is an owner run | owner lab step | Open |
| P4-13a review B-F4 / A-F7 | No JVM Room `MigrationTestHelper` test of library.db v1 -> v2 (no Robolectric/instrumented tests in this project); proved by the targeted emulator update from Hobbies Test 346 (every row kept) and the schema JSON matching the migration SQL | next batch that adds instrumented tests | Open |
| P4-13a review B-F5 | Smoke does not assert the provider of the fallback picture or a spoiler-free label on the device (unit tests cover both) | P4-13b (real screen) → always-on gateway card | Spoiler-free labels **closed in P4-13b** (smoke section P4-13b: fixed texts only, `WS_LEAK=false`, the real page composed). The fallback picture's provider on the device: re-dated to the always-on gateway card (only the mock exists until then). Open (low) |
| P4-13a verification B (new, low) | A queue run started by hand during a restore of ANOTHER save can, once the library's pause ends, store the old history's picture into the restored save's library (one extra owned row; nothing sent or paid; Hobbies Test only, no background caller). Run the queue inside the restore gate or re-check the history and the library's restore generation after `register` | P4-13b / always-on gateway | Resolved in the P4-13a external closeout (F04: registration and download are bound to the pass's restore generation and save history under the library lock; tests F04 x2, B-3, B-4) |
| P4-13a verification A (N4, info) | `GenQueue.cancel` reports `sent` also when an earlier try was charged ("something was booked"); P4-13b's screen text must read it that way; likewise `charged=true` with "this try failed (billed)" for a held try the owner disposed at 0 | P4-13b | **Closed (P4-13b, D160)**: the Workshop never shows `sent`, `charged` or reason texts; after a cancel it says "Cancelled." and the sheet says anything already paid for stays counted |
| P4-13a fix verification A (low) | Runner hardening, not reachable from the phone (it asks try 2 only after FAILED_OUTPUT): a try 2 asked directly while try 1 declared a picture whose bytes are missing pays a second call (within the two approved tries); `cancelJob` says "already delivered" when a paid try declared a picture even if its bytes are damaged or missing. Decide both from what `deliverFrom` answers | before the first paid product run | Partly resolved in the P4-13a external closeout (F03: try 2 waits while try 1's bytes are recovered). Still open: a cancel is refused once a picture hash has arrived even when its bytes later prove damaged or missing (the journal can't see bytes) |
| P4-13a external closeout, verification (L-01 / B-6) | `fin.job_bound` scans the INTENT rows for the job id without an index (twice per job, partly under the journal lock); fine at lab volume. Add an expression index on `payload->'job'->>'job_id'` (an index changes no ledger row) | always-on gateway card | Resolved in the P4-13a final closeout (index `ledger_intent_job_id`; bindings use the unique index `ledger_one_job_bind`) |
| P4-13a external closeout, verification (L-02) | A READY job whose library row later turns BROKEN goes back through download; if the provider's copy keeps failing the check, the job counts it as a failed try and may start its paid try 2 (within the two approved tries). Decide whether a once-READY picture lost later needs the owner instead | always-on gateway card (re-dated in P4-13b) | Open (low): an owner choice about paid behaviour; nothing real is paid before the gateway card, and P4-13b changes no queue logic |
| P4-13a external closeout, verification (L-03) | "Try 2 waits while try 1's declared picture is being recovered" lives in the runner (and the phone's mock); the journal can't see bytes. Any future caller of `create_job_intent` must keep the same check | always-on gateway card | Open (info) |
| P4-13a external closeout, verification (L-04) | A try 2 asked between the owner's disposal of a held try 1 (no picture yet) and try 1's late picture still pays (inherent to a disposal without a picture); the late picture is then kept on try 1 | always-on gateway card (re-dated in P4-13b) | Narrowed in the P4-13a final closeout (F03): only when try 2 was already SENT before the picture arrived; an undispatched or reserved try 2 now never sends. Open (info) for that inherent case |
| P4-13a external closeout, verification (B-4) | A result kept aside during a restore that then becomes STALE in the other save comes back only when its request is planned again in its own save (nothing lost or paid twice). P4-13b's planner must re-plan its open requests on start-up | Phase 5 planner (re-dated in P4-13b) | Open: P4-13b builds no planner (D160: no free-form requests, horizon 0); the first planner that plans from earned entitlements must re-plan its open requests on start-up |
| P4-13a external closeout, final verification A (N-1) | The journal's try-2 guard counts any attempt of try 1 as "ended", also one released without being sent; a try 2 asked directly after such a release could then run beside a later try 1 (two paid calls within the two approved tries). The phone and runner never ask in that order. Use the same "was it sent" rule as `fin.reserve` | always-on gateway card | Open (low) |
| P4-13a external closeout, final verification A (N-2) | The upgrade's contract check does not cover a changed function `search_path`, replaced views, disabled ledger triggers or grants to roles outside the five journal roles (all need owner-level database rights) | always-on gateway card | Partly resolved in the P4-13a final closeout (every function attribute incl. settings, owner, and rights held by PUBLIC or other roles are now checked, before and after the upgrade); views, triggers, table constraints and role memberships stay Open (low) |
| P4-13a external closeout, final verification A (N-4) | Attempts released without being sent still count toward the approval's attempt maximum: repeated worker crashes end the job REFUSED (owner re-queue), never paid | P4-13b | **Closed (P4-13b, D160)**: the Workshop shows such a job as "Couldn't be made" with Try again (the owner's re-queue); no "two tries" claim |
| P4-13a external closeout, final verification B (F-3) | After a phone cancel the job is final (CANCELLED_UNRELEASED); the runner's "a cancelled try that later got its paid picture delivers it" helps only a re-ask under the same key. P4-13b's screen must not promise that picture to the phone | P4-13b | **Closed (P4-13b, D160)**: the cancel sheet says "You won't get this picture"; a cancelled job is final and sits in a quiet Cancelled group |
| P4-13a final closeout F04 (ChatGPT 8.4, MANDATORY activation requirement) | The picture library reads a picture's source while it holds the library lock (`PictureLibrary.fetchIf`, `fetch`, `drain` → `fetchLocked`). With local or mock bytes this is bounded; with a network source a slow download would make a restore wait for it. **Before ANY remote download is switched on** (generation results from a real provider, `HttpsSource` in `drain`/`fetch`): read the bytes into staging OUTSIDE the lock, then verify and commit under the lock with the restore-generation check (`registerIf`/`fetchIf` rule) | first remote-download activation (real provider results, any `HttpsSource` use; re-dated in P4-13b: it switches on no remote download, D160) | Open: **MANDATORY PRECONDITION** before enabling any remote picture download (confirmed by the final external review, 9.5, 2026-12-12) |
| P4-13a final closeout, verification B (NULL rights) | The contract's "no stranger rights" check reads `aclexplode(proacl)`; a function whose rights list was reset to NULL (Postgres default: PUBLIC may execute) is not flagged. Needs owner rights to do; PUBLIC has no USAGE on schema `fin`. Fix: `aclexplode(coalesce(p.proacl, acldefault('f', p.proowner)))` | always-on gateway card | Open (low) |
| P4-13a final closeout, verification A/B (JOB_BIND growth) | Every new job id writes one JOB_BIND ledger entry (no money) before its intent, also for jobs that then wait (DEFERRED/OFFLINE); bounded by one entry per job id. `bind_job` checks only the key's pattern; a job `create_job_intent` later refuses keeps its binding (harmless: the runner parses jobs strictly) | always-on gateway card | Open (info) |
| P4-13a final closeout, verification A (trusted view) | `fin.reserve_try` trusts the runner's try-1 view (`seen_seq`, now bounded by the journal head); only `fin_gateway` can call it and the journal can't see picture bytes | always-on gateway card | Open (info) |
| P4-13a final closeout, verification A/B (upgrade role grant) | `upgrade()` grants fin_owner (SET, no INHERIT) to the installer persistently, also when it then refuses (install does the same; a no-op on a journal `install()` made) | owner lab step | Open (info) |
| P4-13a final closeout, verification A (test runs) | The finance suites share the cluster-wide fin_* roles: don't run two suites at once on one Postgres cluster (CI runs them one after another) | always | Open (info) |
| P4-14a | Sticker sets completed stay 0 in a simulated year: packs hold only common-very rare stickers, every set needs epic+ ones (bosses, raids, lucky surprises only) | P5 sticker work (owner taste) | Open (info) |
| P4-14a | Simulation is slow (every round reads the whole history); runs were cut to 4 per profile | next simulation | Open (info) |
| P4-14a review round 1 (A4/B4) | Not simulated: Challenge variant, replay profile, synthetic legacy high-level fixture, near-set-completion profile, "saves for next home" and freeze-buying spending styles | next simulation change (P4-14b re-check ran only favourite + Cozy, 2 seeds) | Open |
| P4-14a review round 1 (A1/B3) | Runs per profile 4 (design: 200); spread is rough | next simulation change (P4-14b re-check had 2 seeds per row, local run) | Open |
| P4-14a review round 2 (B5/b, c) | §5 "XP Adventure is behind Cozy" is mostly the Flame streak difference (missed-day XP is returned by day 365); "missed days" is the total, not days still owed; XP lost and won back over the year is not measured | next simulation change (not covered by the P4-14b re-check) | Open (info) |
| P4-14a review round 2 (B8/e) | The tamper test proves the balance, sticker and perk checks; not yet duplicatePaid, overPaid/unclaimed, home/level/gear | next simulation change | Open (info) |
| P4-14a review round 2 (A) | "Favourite" = most XP before the class bonus (≈ most played); the ÷1.2 assumes no class change inside a run; §4 "refund" column = reward-sticker refunds (label) | next simulation change | Open (info) |
| P4-13b design check (Phase 5 reveal) | Today every job is for an already earned entitlement (preparation horizon 0), so the Workshop's category label is no spoiler. Once jobs are planned ahead of earning (horizon > 0), a job whose reward is not yet earned or revealed must show only as "New picture" (or only be counted) | Phase 5 (first horizon > 0) | Open (mandatory when the horizon is raised) |
| P4-13b round 2 A-N3 | The P4-13b smoke check waits a fixed 7 s after opening `settings/workshop` instead of polling `WS_PAGE_SHOWN` (passed in CI; would only matter on a slow emulator) | next change to the P4-13b smoke section | Open (low) |
| P4-13b round 2 A-N4 | `WorkshopState.shown` is never reset (harmless: the smoke step reads it false before opening the page) | next change to the P4-13b smoke section | Open (info) |

## P4-14b (favourite hobby + Cozy switch, D157/D158) internal reviews, 2026-12-13
| Source | Finding | Target | Status |
|---|---|---|---|
| P4-14b review round 2 (A F-a) | Re-check simulation: 2 seeds per row (design: about 4), local run (~1 h), no CI log of record | next simulation change | Open (info) |
| P4-14b review round 2 (A F-b, B N4) | Not executed: Kobo favourite while Kobo is switched off; controls blocked during a running restore; device asserts of Cozy effects and the FavouriteCard (unit tests cover the rules) | P4-17b combined owner phone test (re-targeted by P4-17a: device asserts need UI-level hooks, outside the C06 slice) → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open (info) |
| P4-14b review round 2 (A F-c) | A reward or freeze recorded while the clock was set forward moves the mark floor forward (safe direction: withholds protection, never forgives a settled day) | none (residual risk in report) | Open (info) |
| P4-14b review round 2 (A F-d, B N3) | `markTime` turns the newest quest day into a time with the system zone; after a move west the floor can lie hours in the future (safe direction); the zone test builds the mark by hand | next day-rule change | Open (info) |
| P4-14b review round 2 (A F-e) | `changeClass` has no UI caller (pre-existing); `mergeRemote` can keep a remote `heroClass` that differs from the newest `looks` mark (no production caller today); `failNextCopyForTest` is a test flag in main code (debug hooks only) | next hero-look batch | Open (info) |
| P4-14b review round 2 (A F-e, B N2) | Favourite and Cozy controls follow `RestoreGuard.flow` (restore running), the store checks `active` (restore unfinished): after an interrupted restore the controls look usable and answer BLOCKED with a note | next UI polish | Open (info) |
| P4-14b review round 2 (B N5) | Simulation report doesn't explain why "freezes owned" ends equal in Adventure and Cozy (freeze switch is on in the simulator) | next simulation change | Open (info) |

## P4-14b ChatGPT closeout (F01–F05) internal verification, 2026-12-13
| Source | Finding | Target | Status |
|---|---|---|---|
| P4-14b closeout verification (A2, B2) — FIXED in 3e1dbbb (ChatGPT F03-R) | `SyncEngine.adopt()` after "Replace my online profile" or "Recover from online" records the hero fingerprint after the network round trip, so a mark made during that action counts as sent until the hero next changes (older than P4-14b; nothing is lost on the phone). Fix: take the fingerprint inside the same `local.exclusive` as the staged rows / the replace | next sync change | Done (already fixed in 3e1dbbb: `adopt` takes the hero fingerprint read under the same lock, `SyncEngine.kt` `heroFp`; status corrected by leftovers group 1) |
| P4-14b closeout verification (A3) — FIXED in 3e1dbbb (ChatGPT F01-R) | Recovering from the online profile does not raise the restore generation, so a mark already in flight can land on the recovered hero (serialised by the progress lock; a recover safety copy exists) | next sync change | Done (already fixed in 3e1dbbb: recovery swaps the hero through `MarkGuard.replacing`, `RpgStore.kt`; status corrected by leftovers group 1) |
| P4-14b closeout verification (A4) | `ProgressOps.kt` lock-order comment says rewards are updated after the lock is released; a mark's round now runs inside it (order progress → hero file, as restore) | next change to ProgressOps | Done (leftovers group 1): lock-order comment names the mark round exception (progress lock → hero file) |
| P4-14b closeout verification (B3, A5) | `MarkFlowTest` drives a model of `RpgStore.process` (the real wiring is read, not run); F02 tests compare with the values before the zone change, not fixed numbers | none (accepted) | Open (info) |
| P4-14b closeout verification (B4) | The `restorefile:` device hook reads the hero after the restore guard is released; a reward round started in that gap could make `RESTORED_HERO_EXACT` flaky (read inside `beforeRelease` if it ever does) | if it flakes | Open (info) |
| P4-14b closeout verification (B a) | The new zone-mark floor uses the marks, not the ledger, freeze or quest-day moments that `markTime` uses (B03b behaviour, not needed for Cozy days) | next day-rule change | Open (info) |

## P4-14b ChatGPT re-review (F01-R, F03-R) internal verification, 2026-12-13
| Source | Finding | Target | Status |
|---|---|---|---|
| P4-14b re-review verification (A2, B2) | After `recoverOnline` no hero fingerprint is recorded until the next sync sends the hero; if another phone takes the hero in that gap, `heroLost` keeps an unneeded "hero-not-sent" copy and a misleading note (nothing lost); each recovery is followed by one identical hero rewrite. Fix: `replaceHero` returns the fingerprint of the exact hero written (under HeroBook's lock) and `adopt` records it | next sync change | Open |
| P4-14b re-review verification (A1) — FIXED in 3acedc8 (ChatGPT final check) | `heroLost` and the read-only replace call `MarkGuard.heroReplaced()` before HeroBook's lock: a mark already inside its locked save can land on the old hero just before it is overwritten (user sees DONE for a gone mark; the recovered hero is unaffected). Fix: bump inside `HeroBook.replaceFromCloud`'s lock | next sync change | Done (already fixed in 3acedc8: `MarkGuard.replacing` wraps the swap; status corrected by leftovers group 1) |
| P4-14b re-review verification (A3) — FIXED in 3acedc8 (AtomicLong) | `MarkGuard` counter is a volatile `++` (not atomic); syncs run one at a time. Fix: `AtomicLong` | next change to MarkGuard | Done (already fixed in 3acedc8: `AtomicLong`; status corrected by leftovers group 1) |
| P4-14b re-review verification (B3) | F01-R tests drive a model of `RpgStore.process`, not `RpgStore` (real wiring read in code) | none (accepted) | Open (info) |

## P4-14b ChatGPT final check (token vs hero swap) internal verification, 2026-12-13
| Source | Finding | Target | Status |
|---|---|---|---|
| P4-14b final verification (A1) | The committed regression test is single-threaded; cross-thread safety rests on reasoning plus a scratch stress test (0 violations). Optional: commit a small multi-thread stress test | next change to MarkGuard | Done (leftovers group 1): `MarkGuardStressTest` (4 readers, 20,000 replacements, 0 violations) |
| P4-14b final verification (A2/B1) | A tap from a screen not yet refreshed after a swap applies to the new hero (as any action); `apply` re-checks `Stable.canMark` | none | Open (info) |
| P4-14b final verification (A3/B3) | `MarkFlowTest` KDoc names `[Recovering.recoverVia]`, which doesn't exist | next touch of MarkFlowTest | Done (leftovers group 1): KDoc now names `[Recovering.recover]` |
| P4-14b final verification (A4) | `MarkGuard.replacing`: the order running++ before gen++ is load-bearing; add a comment | next change to MarkGuard | Done (leftovers group 1): comment added in `MarkGuard.replacing` |

| P4-12b design check (L6) | Tombstones of deleted private records stay in every encrypted box copy; no purge option yet. A readable private export (with explicit owner controls) is not in P4-12b | P7-08 (export) / later privacy hardening (P7-09) | Open; D355 = A (2026-12-16): no readable private export; tombstone purge stays for P7-09 |
| P4-12b internal review (A L6 / B L5) | Two "is the box on?" checks (`PrivateBox.isOn` files vs `BoxEngine` meta) can disagree after a crash at restore-keys on a new phone (UI shows Switch on, copies say BOX-OFF; safe) | P4-17 (re-targeted by P4-15a; not reachable by P4-15a features beyond what P4-12b reviewed) → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| P4-12b internal review (B L4 / A N3) | Copies never registered (a crash at a copy step, a failed rotation check) are never pruned; they are valid copies of the box | P4-17 (re-targeted by P4-15a; not reachable by P4-15a features beyond what P4-12b reviewed) → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| P4-12b internal review (B L1) | Start-up recovery runs in the start-up coroutine and relies on the one Room transaction (no roll back from the safety copy); P4-15 must keep it before any private feature runs | Done in P4-15a (`Habits.onStart` runs after `PrivateBox.recoverOnStart` in `HobbiesApp`) |
| P4-12b internal review (A L4) | Safety copies have no owner "put back" path; "Restore private box" and "Empty the box" have no confirmation; no "Delete private box" (clear box id and keys) yet; restore shows the run only after it is done | P4-17 (owner controls; restore confirmation done in P4-15a) → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| P4-12b internal review (A L7) | `BoxRestore.offer` needs `visible()`: in the real app on a new phone (no box yet) the combined restore choice is hidden until a private feature exists | P4-17 (re-targeted by P4-15a; not reachable by P4-15a features beyond what P4-12b reviewed) → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| P4-12b internal review (B N4 / A N2) | `candidates` reads every copy into memory before trying one (each 64 KiB to 32 MiB); `find` lists the folder once per pointer; restore uses `list()`, not `listComplete()` (a lagging Drive listing may give an older copy; the result names the run) | candidates one at a time: done in P4-15a; the rest P4-17 (re-targeted by P4-15a; not reachable by P4-15a features beyond what P4-12b reviewed) / performance pass → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| P4-12b final check (B N2 / A L2) | The "newer copy skipped" note can be about another box; with only newer-format copies of this box and another box's copies present, the code gets E36 instead of E31 (no format 2 exists yet) | when container format 2 is made | Done in the P4 safety closeout (2026-12-14): a wrong code with newer-format copies present still answers BOX-E36, and the message now also says to update the app |
| P4-12b final check (B L2) | Typing an old box's code when the backups point to another box restores the old box without a warning | P4-17 (re-targeted by P4-15a; not reachable by P4-15a features beyond what P4-12b reviewed) | Done in the P4 safety closeout (2026-12-14): a box other than this phone's own and the one the newest game backup points to gives BOX-E47 and nothing changes; "Restore the older copy" is the owner's explicit choice (PrivateBoxTest) |
| P4-12b final check (A L3/L4) | A failure can say "damaged" (E30) where "another box" (E33) fits; `preferBoxes` orders two boxes by run (only reachable with two boxes' keys on one phone) | P4-17 (re-targeted by P4-15a; not reachable by P4-15a features beyond what P4-12b reviewed) | L3 done in the P4 safety closeout (2026-12-14) (E30/E31/E33 texts now name the other possible causes); L4 (`preferBoxes` ordering with two boxes' keys on one phone) Open (info) |
| P4-12b closeout F05 (MANDATORY before P4-15 activation) | The real recovery-code screen must be full-screen and protected (FLAG_SECURE, no screenshots or recents preview); candidate copies must be processed with bounded memory (read one copy at a time, not all into memory) | P4-15 (activation precondition) | Done in P4-15a (`reports/P4-15.md` §1–2) |
| P4-12b closeout (MANDATORY before P4-15 activation) | Start-up recovery results and the rotation-rollback notice are only shown on the Hobbies Test page; the real app ignores the result. Real UI must show them and the BOX-E40 pause | P4-15 (activation precondition) | Done in P4-15a (`reports/P4-15.md` §1–2) |
| P4-12b closeout verifier A L4 (settle before P4-15 activation) | After restoring the older copy (old code) and later the newest copy (new code), the phone keeps the old key as current: later backups use the old code, so another new phone with the new code gets E44 and Check my code says no for the new code. Nothing is lost | P4-15 (activation precondition) | Done in P4-15a (`reports/P4-15.md` §1–2) |
| P4-12b closeout (MANDATORY before P4-15 activation) | No total size limit for the box (records are capped one by one, not in total) | P4-15 (activation precondition) | Done in P4-15a (`reports/P4-15.md` §1–2) |
| P4-12b closeout verifiers A L1 / B 1 | Pruning asks Drive twice (`subfolder()` ignores a still-loading listing, then `listComplete()`): if the first misses the box folder and the second is complete, an old key can go while an old-key copy stays in the folder, never pruned again (privacy hygiene, not data loss). Fix: decide from one complete listing | P4-17 (re-targeted by P4-15a; not reachable by P4-15a features beyond what P4-12b reviewed) → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| P4-12b closeout verifiers A L2 / B 2 | The rotation-rollback notice is cleared only by a later successful rotation | P4-17 (re-targeted by P4-15a; not reachable by P4-15a features beyond what P4-12b reviewed) → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| P4-12b closeout verifiers A L3 / B 3 | On the same phone right after a rolled-back rotation, a restore with no code answers E44 ("Your code opens an older copy") until the next backup prunes the orphan copy; wording wrong when no code was typed; `restoreLatest` docs don't mention E44 | P4-15 | Done in P4-15a for the real UI (no code typed: asks for the newest code); docs wording → P4-17 |
| P4-12b closeout verifier B (N3 leftover) | A folder that was used and then removed keeps the old key forever (fails closed); a new folder releases it, the old folder's copies stay | P4-17 (re-targeted by P4-15a; not reachable by P4-15a features beyond what P4-12b reviewed) → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| P4-12b closeout verifier B 4 | Boxes made before `25446f2` have no FOLDER_USED mark until their next folder copy (Hobbies Test installs only) | none (test builds only) | Closed (no action: test builds only; small-leftovers pass 2026-12-16) |
| P4-12b closeout | No emulator step for E44 / "Restore the older copy" (unit tests only) | P4-15 smoke | Done in P4-15a (smoke P4-15 E44 / older copy / L4 steps) |
| P4-12b final check (A info) | A corrupted stored recovery-wrap hash gives E21 on renew, and a new code then needs a working phone key (E20): needs a damaged key.json | later privacy hardening (P7-09) | Open (info) |
| P4-12b build | Dormancy of the real app and "an older app ignores the pointer" are shown by code reading and the existing restore suite, not by a dedicated executed test | Ultimate Bug Check | Open |

## P4-15a (habits + private prayer, D161) internal reviews, 2026-12-13
| Source | Finding | Target | Status |
|---|---|---|---|
| P4-15a review A F2 / B F2 | Non-interference row 7 is runtime-proven only for the reward round, hero walk and the real SyncEngine + DbRemote path (`P415SyncNonInterferenceTest`); CloudSync, AI requests, widget, status row and recap texts are covered structurally by `scripts/check-private-boundary.sh`; no negative control (a box write wired to sync). The game backup differs only by the P4-12b `extras.privateBox` pointer | P4-16 / phase-end audit | Done in the P4 safety closeout (2026-12-14): runtime check on the device (smoke P4-SAFE): the sync's outgoing rows, the status row, the widget data and the queued AI jobs are identical before and after prayer marks, and a planted needle (negative control) is seen in the sync rows, status row and widget. Still open: the AI channel is checked only to stay empty and needle-free (Hobbies Test has no queued AI jobs), with no runtime negative control; its separation stays structural (`check-private-boundary.sh`) → P4 safety closeout follow-ups |
| P4-15a review A F8 | Close times are not enforced: a late mark stays allowed until the date rolls (deliberate, pinned by `HabitTest`) | owner taste at phone test | Open |
| P4-15a review A F9 | Concurrent `Habits.refresh()` can publish an older snapshot after a newer one (display only; claims decided under the lock) | P4-17 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Done (small-leftovers pass 2026-12-16: `Habits.refresh` runs one at a time behind a lock, so an older read can no longer be published after a newer one) |
| P4-15a review A F12 | Tapping Track prayer creates `noBackupFilesDir/private/` before the code is confirmed (isOn stays false, no key or pointer) | P4-17 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| P4-15a review A F12 / B F10 | Total size limit 8 MiB (about 25,000 marks, ~14 years of 5 a day, sooner with P4-16): writes are refused (E45, nothing lost) and "Delete prayer data" frees little (tombstones + claims stay); restore is not size-limited, so a restored box above 8 MiB refuses later writes. Needs compaction or a higher limit | P5 / P7 | Open |
| P4-15a review A F12 | L4 key rule holds only when no backup runs between the older-copy restore and the newest-copy restore (a backup in between keeps the old key current; nothing lost) | P4-17 | Done in the P4-15a closeout (ChatGPT F03: pending key, `aBackupBetweenRestoresNeverKeepsTheOldKey`) |
| P4-15a review B F11 | In UTC+13/+14 zones the prayer date follows the solar date of the saved place (one day behind the civil date); ids stay consistent | P4-17 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| P4-15a round 2 B N2 | A combined Maghrib+Isha group closes at Isha's start when Isha is at or after midnight | P4-17 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| P4-15a round 2 A new 2 | Near 65° with extreme opt-in offsets the "open + 1 h" fallback can leave Today on yesterday for up to an hour after Fajr | P4-17 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| P4-15a round 2 A new 3 | `Habits.refuse()` checks earlier dates against today's prayer setup, not the setup history (same as the screen) | P4-17 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| P4-15a review B Info | Prayer time reference is the PrayTimes 2.3.2 algorithm (Makkah Isha patched), not institution timetables; southern latitudes in the table only to −34°; duplicate KDoc in `system/CrashLog.kt`; redundant Json warning in two tests | P4-17 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Partly done (small-leftovers pass 2026-12-16: duplicate KDoc in `CrashLog.kt` merged, the two tests reuse their `json`); the PrayTimes reference and −34° table notes stay Open (info) |
| P4-15a review A F3 / B F5 | No device evidence for "Use my location once" on API 26–30 (code: network provider only, exceptions = no location) | owner phone test | Open |

## P4-15a closeout (ChatGPT F01–F04 internal verification), 2026-12-13
| Source | Finding | Target | Status |
|---|---|---|---|
| ChatGPT F05 (non-blocking) | Reconcile milestone claims missed while a write was refused or the box was off | P4-16 | Done in P4-16 (`Habits.onStart` records prayer milestones; fitness claims reconcile in every write and at the day change; `reports/P4-16.md` §1) |
| ChatGPT F06 (non-blocking) | Write down the habit id grammar (`habit:<habit>:<date>:<slot>`, milestone and level ids) as a checked contract | P4-16 | Done in P4-16 (`HabitIds.GRAMMAR`, checked by `HabitIdGrammarTest` against every id the code writes) |
| Closeout final check B M1 / A S2 (KNOWN LIMIT, owner decision 2026-12-13 20:27 UTC) | A phone on the new recovery code that is given the OLD code while another phone keeps making newer backups under that old code can take the old code back (through the "newer run" rule). Nothing is lost; the next backup opens with the code then in use; "Make a new recovery code" settles it. Pinned by `knownLimitAnOldCodeWithNewerRunsLosesNothing`. Real fix: key age (key creation order) in the container header, a format change | P4-17 (owner 2026-12-13 21:28 UTC: clear message now, real fix later) | Done in P4-17c (D168): key age in every copy label; a code with a known age is never replaced by an older one (`KeyAgeTest.gap1…`, with an age-less control). Codes made before P4-17c keep age 0 and the old rule (see P4-17c rows) |
| Closeout final check A S1 / B S10–S11 | Pruning hides a key's first copy, so the "which code is newer" checks (pending key, typed-code adoption) can only use the copies still left; after pruning a typed new code may not become current on a phone still on the old code (B S11), or an old key can look newer (S10). Nothing lost; a rotation recovers. Same fix: key age in the header. Add a message when a typed code is not made current | P4-17 | Done in P4-17c (D168): with known ages, a typed newer code becomes current whatever the runs (`KeyAgeTest.gap2…`, via a chosen copy; see P4-17c row B F4 for the "Restore private box" route) |
| Closeout verification A R2 / P3 | A phone whose current key is unknown to the newest copies (three keys over time) needs "Make a new recovery code" to settle (fails closed with E44, nothing restored) | P4-17 (key age) | Done in P4-17c (D168): the highest generation wins without "Make a new recovery code" (`KeyAgeTest.gap3…`) |
| P4-15a owner phone test (2026-12-13) | The "Track prayer" switch silently stays off until a place is set; the reason ("Set your place first.") shows only far below the switch. Show it next to the switch (or open the place fields) | P4-16 | Done in P4-16 (note under the switch while it is off) |

## P4-16 (gym visits + weekly fitness rules, D162) internal reviews, 2026-12-13
| Finding | What | Target | Status |
|---|---|---|---|
| Review B F7 (minor) | Write down the rest-week cap order: the 6-a-year cap is applied in date order while the weeks are evaluated, the year is the Monday's year, and a rest record on a week that was met uses no slot. Never more than 6 rest weeks count, nothing is paid twice | P4-17 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Done (small-leftovers pass 2026-12-16: written on `FitnessRules.REST_CAP`) |
| Round 2 B N1 / A F7 | After a box restore the restored spots get alerts at once, but alerts of spots that existed only in the replaced box stay registered until they first fire; they then remove themselves ("nospot"), no visit is counted | P4-17 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open (harmless leftover registration) |
| Round 2 B N2 | Delete reads the spot ids for alert removal from the screen snapshot, not a fresh box read (ids are stable; a missed alert removes itself on its first event) | P4-17 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| Round 2 A N2 | `runCatching` around the restore follow-up also swallows a coroutine cancellation (harmless there) | P4-17 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Done (small-leftovers pass 2026-12-16: `afterPrivateBoxChange` passes a cancellation on, other errors still ignored) |
| Design V6 / G09 | Automatic stay detection in Hobbies Test only runs while the owner's 14-day test switch is on; real-world reliability (Doze, OEM battery savers, indoor GPS) is proven only by the owner phone test, not by the emulator | Release (owner 2026-12-13 23:14 UTC: at-the-gym steps 4-7 on Hobbies Test deferred until the app is finished; remind the owner then; not a P4-17 blocker) → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |

## P4-16 ChatGPT closeout (F01–F04 internal verification), 2026-12-13
| Finding | What | Target | Status |
|---|---|---|---|
| ChatGPT F05 (non-blocking) | Mixed-habit XP visibility: the Hero bar shows one private XP number for prayer and gym together | P4-17 / P5-04 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| ChatGPT F06 (non-blocking) | Enforce the generic id grammar at write time (not only by test) and protect spot ids against collisions (random 12-hex ids today) | P4-17 | Done in the P4 safety closeout (2026-12-14): the habit and gym stores pass `HabitIds.isValid` to every box change (a claim outside the grammar = BOX-E43, nothing written); a new spot id is drawn against the saved spots (HabitIdGrammarTest). Record keys (settings, rest, presence, mark keys) are hashed by `recordId` without a write-time check: they come only from the typed builders in `HabitIds`/`FitnessIds` → P4 safety closeout follow-ups |
| Closeout B L1 | A Close write that keeps failing (box paused, BOX-E40, or a lasting write error) retries every 10 minutes with a location reading until the box unblocks (battery only, no data risk); cap the retries | P4-17 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Done in P7-09a (D357: no reading for a stale stay; growing waits, stop after 24 h; `P709GymBatteryTest`) |
| P7-09a (D357 pick 4) | PERF-2: a +1 still waits for the widget refresh, achievements and the reward round before it returns; making that one debounced background job needs the test hooks and the restore wait (`awaitEditsDone`) changed with it, and measured +1 timings | P7-09 | Open |
| P7-09a (D357 pick 4) | BAT-6 rest: the accessibility service still receives content/scroll events from every app (narrowing them with `setServiceInfo` while no target app is in front needs a real-phone check of the blocker and the Mihon helper) | P7-09 | Open |
| P7-09a (rule 19 split) | PRIV-3 rest: redact the sync problem notification text (`sync/Sync.kt` friendly), redact old `lastLinkSync` lines on upload (`cloud/CloudSync.kt`), redact `Backups.friendly`; built and reviewed in P7-09a, taken out because sync/backup paths need the ChatGPT review | P7-09 (sync group with BAT-7/BAT-8, one ChatGPT review) | Done (P7-09c, D471: `Sync.friendly` redacted, old status lines redacted on upload; `Backups.friendly` was already redacted on `integration`) |
| Closeout B L2 | A failed write on an "enter" plans a retry that finds no stay: that stay is missed (safe direction) | P4-17 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| Closeout A N3 / B L3 | Cleanup with the box off or unreadable removes no alerts; the next event removes them itself ("off") | P4-17 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| Closeout B L4 | A Hobbies Test wipe doesn't compare spot lists: a spot added in the same session in the commit window loses its record; its alert removes itself on its next event | P4-17 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| Closeout B L5 | "count:OK" is reported when only the stay ended (a visit was already live or the day is no longer editable) | P4-17 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| Closeout test gap | Permission loss during the reading and FitnessApp's alarm/alert calls are covered by code review and the emulator hooks, not by unit tests | P4-17 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |

## P4-16 owner real-world check (deferred by the owner), 2026-12-13
| Finding | What | Target | Status |
|---|---|---|---|
| P4-16 owner phone steps 4–7 (Hobbies Test 415) | The real-world automatic-visit check was not done; the owner deferred it (2026-12-13) until the app is finished. Not passed; it no longer blocks P4-17b | when the app is finished (remind the owner) / Ultimate Bug Check | Open (deferred by owner) |

## P4-17a (C06 vertical slice) internal reviews, 2026-12-13
| Finding | What | Target | Status |
|---|---|---|---|
| Review A 3 / B info | "Offline display" in the slice is a local decode of the verified picture file (the same decode the picture page uses), not a screen render; the mock gateway runs inside the app, so turning the network off proves only that no network is needed to show it | first reveal / collection UI (Phase 5) | Open (info) |
| Review B 6 | The reveal marker is per save: restoring a save from before the reveal re-registers the picture unrevealed, so it would be revealed again (it pays nothing). The rule (`SliceReveal`) lives in the debug source set; the Phase 5 reveal UI must reuse or move it and decide whether a re-reveal after such a restore is wanted | P5 reveal UI design | Open |

### P5-02 early design (2026-12-13)

| Source | Finding | Target | Status |
|---|---|---|---|
| P5-02 design check M8 | "Finish N titles of a series" personal goal needs a series field that items don't have (Room migration); left out of P5-02 | later batch with a series field (P6/P7 or owner ask) | Open |

## P4-15b (optional prayer reminders, D166) internal reviews, 2026-12-13
| Source | Finding | Target | Status |
|--------|---------|--------|--------|
| Review A F2 / B F2 (rest) | "Already shown" and "armed" are kept in memory only: after a process death a clock set back inside an open time can show a reminder again, and a late alarm replaced by a cold-start re-arm skips its reminder (no guilt either way) | P7-02 | Open |
| Review A F10 | A restore from the Hobbies Test-only private box lab page doesn't call `afterPrivateBoxChange` (reminders and gym alerts re-arm at the next app start) | P4-17 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| Review A F5 / B F6 | Re-arm at app start, reboot / app update, time or zone change and the midnight safety net, the exact-alarm fallback branch and Doze are code review + owner phone test, not emulator-executed | P4-17 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| Review B F9 | Two quick reminder taps before the screen refreshes can lose the first one (the existing PrayerCard stale-copy pattern) | P4-17 → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
## P5-02a (next reward bar, D178) internal reviews, 2026-12-14
| Finding | What | Target | Status |
|---|---|---|---|
| Review A F2 / B round 2 F2 | Replay bosses (run 2+) are shown without a number ("no reliable number right now"): a number needs the B21 replay caps that count only logged progress in the run (design §3.1). | P5-02b or later | Open |
| Round 2 A 1 | A replay of a title with an unknown length says "no reliable number right now" instead of "length not known" (the replay check comes first). Wording only. | P5-02b | Done (small-leftovers pass 2026-12-16: the unknown length is checked first, so a replay says "length not known"; `NextRewardTest`) |
| Round 2 A 3 | After an undo, an unpaid drop at or below the current drop count is not hinted on the bar (the next reward round pays it; nothing is promised wrongly). | later polish | Open |
| Review A F6 | The new item below the hero card moves Hero's tiles one row down; full-suite Hero checks that read the tiles should be watched at the phase-end full run. | P4-17b / phase-end run → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| Review B F6 | Calm mode is read when the bar is drawn (quiet hours are not reactive): it changes at the next redraw or the minute tick. Colour only; wording is always neutral. | none (accepted) | Closed (accepted, no action; small-leftovers pass 2026-12-16) |


## P4-17c (key age in private box copies, D168) internal reviews
| Finding | What | Target | Status |
|--------|---------|--------|--------|
| Review A F1 / B F5 | Ages in copy labels are read before decryption; a planted label with an absurd age could overflow the counter | P4-17c | Done (ages outside 1..2^31 ignored, counter never lowered; `KeyAgeTest.absurdAgesInLabelsAreIgnored`) |
| Review B F3 | A recovery code made BEFORE P4-17c keeps age 0 for good, so between it and a newer code the old rules still apply (the old known limit) until no phone uses it; "Make a new recovery code" once after updating gives every phone a code with an age. Hobbies Test only (the real app has no private box yet) | Owner note at the P4-17c phone test → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| Review B F4 | "Restore private box" on a phone whose own newest copies open with its own key never uses a typed newer code; a chosen copy (game backup pointer) does. Optional: carry a typed newer code as an adopt in `prepareBest` | P4-17b triage → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| Review B F6 | After a downgrade drops `keyGen` from key.json, a new phone learns age 0 from that key's later copies (safe direction: old rules) | Ultimate Bug Check note | Open |
| Review B F7 | No mixed test of two phones that each made their first aged code from an age-0 key (both generation 1, a tie) | P4-17b triage → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| Review A F2 | When this phone holds the higher code, the P4-16 restore note still suggests "Make a new recovery code here"; wording is the owner's | P4-17b (owner wording) → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| Review A F3 | The pending-key marker compares label ages, not the learnt one (Adopt re-checks with the learnt age) | P4-17b triage → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| ChatGPT closeout F03 | A key's age could also be learnt from another verified copy of the same key (now only from the restored/adopted copy) | P4-17b triage → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| Closeout verifier A 3 | A rejected older pending code keeps its pending marker; a later copy of it WITHOUT an age falls back to the earlier `keyId == pending` rule | P4-17b triage → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |
| Closeout verifier B 3 | When both an adoption and a switch to a newer key qualify, the adoption wins (adopt is checked against the current age only); self-corrects at the next restore of the newer key's copy. Same before the closeout | P4-17b triage → not done at the Phase 4 end; carried forward to P7-09 (hardening) unless an earlier Phase 5–7 batch takes it (P4 safety closeout, 2026-12-14) | Open |

## P4 safety closeout follow-ups (2026-12-14; internal reviewers A 8.8 / B 8.8, fix list applied)

| Source | Finding | Target | Status |
|---|---|---|---|
| Review A 2 / B 2 | The AI-request channel has no runtime negative control (the Hobbies Test queue is empty); covered structurally only | when the AI Workshop queues real jobs (G07 paid stage) | Open |
| Review A 6 | Habit/gym record keys are not checked against the grammar at write time (claims are) | P7-09 | Open (low) |
| Review B 4 | One "Restore the older copy" choice covers both E44 (older key) and E47 (another box); the dialog always says "older copy" | P7-09 / next private box UI pass | Open (low) |
| Review B 5 | E47 needs a game backup on this phone that points to a box; a brand-new phone with only the folder gets no "other box" warning (it restores the newest box the code opens) | when the folder's game backups are read for pointers | Open (info) |
| Review A 7 / B 6 | No unit test proves that `AndroidLocalSave.exclusive` takes the save gate (the B04b device run exercises it); while a backup checks picture files under the gate, a sync waits holding the progress lock, so a +1 can wait that long (delay only, no deadlock) | P7-09 performance pass | Open (info) |
| Review A 5 | E47 relies on the pointer order by run (`PrivateBox.prepareBest`); see "P4-12b final check (A L3/L4)" L4 | with L4 | Open (info) |
| Review B 7 | A new gym spot id is checked against current spots only, not old stay records (2^48 ids) | none | Closed (no action: 2^48 ids; small-leftovers pass 2026-12-16) |
| ChatGPT closeout verifier A 1 / B 1 | The device fixture's +1 goes to the lowest active title from earlier sections (could find none), and its "new numbers above" lines can pass without the fix when the table counter is already higher (the "floors set at restore" line is the discriminating one) | next smoke tidy-up | Open (low) |
| ChatGPT closeout verifier A 4 | Saves restored by an older app version are not reconciled at start-up (floors raised only by restores from now on) | P7-12 rehearsal check | Open (low) |
| ChatGPT closeout verifier A 5 / B F03 | `newestBackupBox` counts "before-restore" safety copies too, so right after a game restore from another box E47 may warn about the right code (a warning only, the owner can choose); its file scan has no own test | P7-09 | Open (low) |


## P5-01 (story rails) build, 2026-12-14
- Branch change: cancelling the queued generation jobs of cancelled nodes through the P4-13 queue (no story jobs exist while the horizon is 0; `StoryRules.choose` returns the ids). Wire with P6-01.
- Restore screen: show the story counts (`BackupPreview.storyUnlocked/storyOwed`) and, for an older-format backup, how many chapters go back to owed. With the first story UI.
- More triggers (encounter victory, checkpoints, boss stages, big achievements D173) arrive with their producing batches; private habit milestones never (G09).
- Frontier sampled on hero/title changes, not per log entry (safe side).
- Wall script is a text fence (aliases or `with(Story)` could pass); Kotlin `internal` can't fence packages in one module. Revisit if story UI grows.
- P5-01 closeout lows: `unlockIdOf` on a crafted negative id part fails closed with a generic code; `ent-bound-node` / trigger-mismatch refusals have no dedicated test.

## P5-02b (saved quests, raid, goals) deferred, 2026-12-14

| Source | Finding | When | Status |
|---|---|---|---|
| D182 | Adaptive quest sizes, easy tier, busy day, goal reward / minimum work / weekly cap: simulator + owner numbers card | P5-02b follow-up | Open |
| D183 (4) | Quest eligibility is the picks going when a day is first assigned, not a reconstructed start-of-day state (no pick history exists); harmless while sizes are fixed, revisit with adaptive sizes | numbers follow-up | Open |
| design 3.5 | "Series" goals need a series field the items don't have | rethink | Open |
| design 3.1 | The next reward bar shows no personal goals while goals pay nothing | numbers follow-up | Open |
| P5-02b review A-F5 | After the switch-over the week before the switch-over week is never judged again: a late or offline log for it arriving after the update's first round can no longer clear that raid (design §3.2) | rethink | Open (accepted by design) |
| P5-02b review A-F8 | The ledger checkpoint's `foldedIds` grows by about 19 bytes per folded reward id (same order as `claimed`) | rethink | Open |
| P5-02b review B-F4 note | After an in-app restore of a pre-switch backup in the same app run, the switch-over is stamped again without a new safety copy (the restore made its own) | rethink | Done in the ChatGPT closeout (F04): the copy is bound to the save it was made of |
| P5-02b review r2 B-N1 | A quest paid and then undone still shows Skip; tapping it only says "Couldn't skip" (nothing changes) | numbers follow-up | Done (small-leftovers pass 2026-12-16: `QuestBook.canAct` hides Swap/Skip on a paid quest; `QuestCanActTest`) |
| P5-02b review r2 A-N4 | A +1 landing in the same instant as a Swap tap can make a just-finished quest look unlocked; at worst that one quest's pay is lost, never paid twice | rethink | Open |
| P5-02b review r2 A-N3 | The device check builds today's saved day through the test hook; the reward round's own first assignment is proved by unit tests only (the emulator can't wait for 04:00) | rethink | Open (accepted) |
| P5-02b closeout final B | A clock set more than 35 days forward for one round, then corrected, closes today and the current raid week (their records were dropped); the app can't tell a mistaken jump from real time passing | rethink | Open |
| P5-02b closeout A-2 / B | Old-rule days (before `questsFrom`) still pay their 3 fixed keys even if claims for other keys of that day were joined; unchanged legacy path, reaches back 35 days only | rethink | Open |
| P5-02b closeout A-3 | `addGoal` builds the goal from lists the screen read earlier; a restore in that gap can add a goal for a title that is gone (it is then skipped; goals pay nothing) | numbers follow-up | Open |
| P5-02b closeout A-4/A-5 | A second correction of a folded id already at net 0 is ignored (never written today); a `hash:n` entry is read as a plain hash by the never-released f7350c8 Hobbies Test build | rethink | Open |
| P5-02b closeout final note | A day never recorded during a real gap of more than 35 days can still be planned if the clock is later set back into that gap | rethink | Open |

## P5-02c (local game master), review lows
- The visible story is re-read when the hero changes, not on every story change: a choice picked in the story may still read "waiting" until the next hero refresh. Key it on a story-change signal when the story UI lands.
- The story rows appear one frame after the line (Room read); reserve space if it shows on the phone.
- The AI game master (P6-04) must pass the same `GameMaster.validate`, banned words included.

## P5-03a (first win, combo, tiers), 2026-12-15
- ~~Activation step~~: built in P5-03a after the owner's numbers card D291 (`DayWins.activate`).
- ChatGPT closeout (8.2) deferred findings: F03 future-dated logs around the activation stamp; F04 combo eligibility uses
  the moment switch at processing time (not at the log's time); F05 widen the emulator backup fingerprint (`test_p503a backup`)
  to include `moms` and the gift `log`/`need` (unit tests already round-trip them exactly).
- **Quiet routing proof:** the night/car stash routing of win lines is store code without a unit or device test (reviewer B F6); P5-03b's vault replaces the stash and must prove it.
- **Banner cap:** more than 3 surprises+wins in one round show 3 banners (all paid) (reviewer B F9).

## P5-03b (reward vault), 2026-12-15
- Story clamp: vault lines of story classes must never show above P5-01 `visibleStory()` (no story producer yet; default Secret). Do with the first story producer.
- Preview level shows the same text as Full until reward art exists (blurred art at Preview: P6-03 / art batches).
- C08: no static golden v19 file (vault is phone only; v19 round trip, v18 matrix row and the real format-18 fixture `test-fixtures/p5-03b/` exist). Add before the next format bump.
- Quests, raid and goals earned in the car or at bedtime get no vault line (paid; own screens; nothing pops up).
- Fold uses the earned time (`at`), not the reveal time.
- (Fixed by the ChatGPT closeout F02: a vault moment is marked only after it played; the old `pending` list keeps its old rule.)
- ChatGPT closeout F02 limit: a line whose "shown" save fails after it played can play once more later (never lost; the safer side).
- Closeout reviews (LOW): day surprises are saved as shown when paid (their banner can be dropped in Calm or a full banner queue; the vault card lists them); a banner dropped by FxHost waits until the next app start (not retried in-session); the big-moment effect is keyed on a count; P402 cleanUp no longer marks vault big moments (a lively screen could mark one mid-check in the phase-end full run); peekBig relies on takePending's save to apply afterRestore first; a restored over-cap vault is capped at the next round; one possible double banner if the one-time move runs between banner read and mark; banner can still show up to ~60 s after quiet hours start (motion level refresh), then counted as shown.
- ChatGPT closeout F04: legacy lines from the old queues stay unlinked history (the old queues never kept reward ids).
- A failing vault safety copy is retried every round (same as P5-02b's switch copy).
- Phase-end full run: watch fingerprint checks on restored v<=18 heroes (first round writes vault version 1).

## P5-02b numbers (D291) final reviews, 2026-12-15
- Goal week cap: a goal claim whose goal is missing from this copy (only possible after restoring an older copy that holds claims without their goals) uses room in every week, so goal pay can only be lower, never higher; two such claims stop goal pay for that copy. Safe; revisit if it ever shows up.
- P5-02b numbers closeout verification (A 9.3 / B 9.2, 2026-12-15), all LOW, none blocking: (1) tests: restore a copy taken after a goal was done but before its claim (same week pays once, later week never), a once-goal cap-blocked in week N stays unpaid in N+1, check the new weekly claim id, edits through the reward round; (2) `QuestSizes.target` / `raidMinutes` hold the cap only because today's numbers fit whole steps (a cap below one step would round above it): add a guard or a floor/cap sweep if the numbers change; (3) `GoalBook.resume` uses the phone's zone, not the hero's DayClock (at most a zone-offset shift, `maxOf` keeps it safe); Goals text "a paused goal earns nothing" could add "resuming counts this week's time"; (4) D292 drops the late-log grace for weekly goals (a Sunday-night log reaching the phone on Monday is lost); (5) a lost goal claim recovered by `Ledger.reclaimFolded` after `GoalBook.events` worked out the week's room could let a third goal pay that week (rare).
## P5-08p (companion rig proof), review lows, 2026-12-15 (for the product renderer P5-08a)
- Per-frame allocations in the proof painter (glow RadialGradient per call, cache-key strings, String.format for the hook): cache or pre-build in the product renderer.
- `CompanionRig.REACH` is an estimate (true final reach incl. snout, tail, sleep marks and squash is ~1.6 units vs 1.45) and `place()` ignores the camera zoom: measure real extents per plan when the clamp matters.
- Calm hours, driving (clips wait in the vault, D187) and bedtime (sleep pose, clips wait, D188) for companions are product-renderer rules, not in the proof; in calm hours the clip runs on motion time (~6 s).
- One global proof state: two scenes drawing at once with different clocks would restart a clip each frame (proof only).

## P5-08p painted pieces (D313), review lows, 2026-12-15 (for P5-08a/b)
- Painted pieces pivot at their own `rig.tsv` points, not `CompanionPainter.joint()`; no test ties the two (by design for the proof; the product renderer needs one joint table per painting).
- Painted light is fixed; it does not follow the scene light or facing. No blink, no ear piece.
- PAINTED_SHOWN reports the switch, not that bitmaps were drawn; the smoke check does not prove the clip cross-fade uses painted pieces (a crash would still be caught).
- 5 forms reuse painting 3 twice (that step only changes size); 3 forms skip painting 2.
- A failed art load is retried on every Hero visit (harmless); no Robolectric test of `paintedBody`.
- Small grey joint caps remain on two quad bodies and the bird wing roots: ask the image prompt for no visible cut faces.

## P5-04a (hero creator), 2026-12-15
- P5-03b C08 item (golden v19 file before the next bump): DONE in P5-04a (`test-fixtures/p5-04a/v19-before-identity.json`).
- Classless hero: rules support it; the Hero tab still asks for a class first (creator reached after a class is picked).
- Draft content is not anchored (numbers are: version + rounds reserved, closeout F01, so no key repeats). **P5-04b entry condition** (review A-F2): a paid draft lost by a restore is re-asked in a NEW round (paid again, bounded by MAX_ROUNDS); decide in P5-04b whether lab journal dedup by `hid` + version + slot should reuse it instead. **DECIDED in P5-04b (D317):** the paid pictures live in the hero pack; a lost draft is re-imported, never re-asked or paid again.
- Closeout reviews (2026-12-15), deferred: **(a) DONE in P5-04b** (the online copy's higher rounds are reserved in the anchor ahead of the replace); (a, original) online replacement keeps the local copy but not the online copy's higher per-version rounds (only matters after a writer-phone handover; P5-04b, before paid rounds); (b) `continues` rejects a writer phone's draft whose words were edited before pictures (local kept; writer phone's anchor still holds it); (c) `replaceFromCloud` doesn't write the anchor ahead (next change or opening the hero card does; two phones only); (d) an unreadable anchor is set aside (kept on disk, never read back) and rebuilt from the save, without a message: log + offer it in P5-04b. **(d) DONE in P5-04b** (salvaged: readable heroes whole, others as reserved numbers; logged).
- "Bring back your hero" offers only the last hero worked on; other heroes are kept in the anchor (closeout F03) but need a picker (P5-04b earlier-heroes UI).
- Living scene moves the figure as one piece; limbs, weapon tiers and evolution art are P5-05.
- **DONE 2026-12-19 (P7-06 C4, D768):** web (`web/ids.js`) and connector (`ids.ts`) recognise `hid` and the other phone-only kinds (`PHONE_KINDS`), never minting them.
- TalkBack / large-text check of the creator on a real phone: P5-04b taste session.

## P5-04b (paid hero pictures), 2026-12-15
- Review B-L2: a failed import can leave library rows that no save names yet (owned, backed up, harmless); a first hero gets a new id per retry, so these can add up. Clean-up view later (P5-PIC / library page).
- Review B-L6: the rig-pieces picture is in the library but not in the save or the anchor's pictures, so "Bring back" doesn't register it again (re-import the pack). P5-05 decides where pieces live.
- Review B-L7: `reservedFrom` writes the kept identity's approved versions to the anchor ahead of the replace; if the replace then fails, "Bring back newer versions" could offer a version whose pictures aren't on this phone (two phones only).
- Review A-F7: a hero reduced to numbers by `IdentityAnchor.salvage` keeps no versions/pictures in the rebuilt anchor; the set-aside file keeps them (logged, not offered in the UI).
- Review A-F8: library rows of a pack name the D196 model fixed; pack manifests carry no provider/model field yet. AC 5c log scan for description text not implemented (the words are the public Monk text).
- **B-C1 (closeout F02, low):** an import stopped after its reservation keeps the reserved hero id/version in the anchor,
  and one stopped after registering keeps those library rows and `hero-packs/` files (unused, never shown, never paid).
  Harmless; a later library clean-up may remove rows no save names.
- **B-C2 (closeout review N6, low):** D196's "once ever" rule lives in the lab code (`approveEnvelope`), not as a database
  constraint; a direct `fin.approve(..., ['lab_hero'])` by the owner's admin role would bypass it. A journal-level unique
  decision id needs a money-server change (owner-only, one shared contract at a time).
- **B-C3 (closeout review B-N9, pre-existing, low):** an anchor damaged so badly it is no longer JSON salvages nothing when no
  set-aside copy exists (its reservations are then lost; the save still holds its own versions).
- **B-C4 (closeout review, low):** a Start/Continue tapped in the same instant an import begins can still be handed a number
  the import reserves a moment later; the import then stops ("meanwhile"), nothing is corrupted.

## P5-PICa dispositions (design §6b), 2026-12-15
- **Done in P5-PICa:** P4-13a final closeout F04 (download outside the library lock, late bytes quarantined); P4-13a
  review A-F4 (install key binds the app identity to the channel); closeout A-N2 (the backup's picture check no longer
  waits for a download); P4-13a L-02 (a READY job whose server copy is gone is repaired from the backup folder or ends
  "Lost"; never a paid try from missing bytes).
- **Partly:** closeout A-N3 / B-3: generated pictures are repaired from the backup folder; other damaged library files
  are still set aside (unchanged).
- **Re-dated to P5-PICb (route approval):** L-03, N-1 and "trusted view": the app route uses the same runner core as the
  lab (`runBatch`), unchanged here; re-check when the paid adapter and route approval land. P4-13a JOB_BIND growth,
  L-01 index, N-2 / NULL-rights checks stay with P5-PICb as designed.
- **New (P5-PICa, low):** a `DEFERRED_BUDGET` job resuming next month is proved by the existing queue tests, not at
  database-clock level; the 8 EUR / pop-up flags follow the journal's notices (cap minus margin), so they can show a
  little before the exact amount.
- **Not touched by P5-PICa, stay Open as recorded:** P4-11 B-F7, N3-N5, A-N1 and P4-12a B-L2a (library schema,
  rollback and quarantine details; G08 / rethink).
- **P5-PICa review round 1, deferred (low):** nonce replay within the 5-minute window (all actions idempotent; add a
  nonce store at P5-PICb); CI installs Deno 2.9.9 from npm without a checksum (P5-PICb: lockfile or checksum);
  `HttpGenGateway.open` uses `runBlocking` (IO dispatcher only); no overall download deadline (per-read timeouts
  only); `recover()` during an unlocked download only requeues (untested); a restored DISPATCHED job after its ack goes
  to NEEDS_REVIEW instead of being repaired from the backup folder. | P5-PICb1 (D525): Deno pinned by lockfile with integrity hashes (`finance/deno-tool`); L-03 / N-1 / trusted view re-checked against the route-driven adapter (report). Re-dated: nonce store (all actions idempotent) and the phone items (`runBlocking`, download deadline, recover() during step 2, B-11) → P5-PICb2; JOB_BIND growth (info) and N-2 views/triggers → P7-11 audit; monthly reconciliation run → first real app spending (release) | Open (partly) |
## P5-05a (wardrobe), 2026-12-15 (for P5-05b and later)
- P5-05b: real evolution pictures through the lab route after the D204 envelope card; the request text = identity spec + sheet + body-shape words for strength looks (D202), never gym, visits, weeks or dates; the starting look's build follows the strength stage reached at activation.
- P5-05b / VDES-03: stances (pose variants of the rig) and the auras' final look are taste choices; P5-05a draws two still glows only.
- Big-achievement triggers (D173 list) are added by the batch that defines that list (P6-01 / G14), as `wardrobe` triggers of their own.
- The Wardrobe page shows tier names and states only; owned-tier pictures per strip tile (house thumbnails, weapon art) come with P5-05b's pictures.
- I07 consumers (P6-05 residences, P6-08 museum) read `wardrobe.v`, the worn `home` pointer and `home`.
- Review r1 (residual, owner card): the backup's picture list (P4-12) shows when each evolution picture was made, also a stronger look's; no stage, kind or week is readable. A turned-off-and-reset private box gets a new secret, so its strength looks would be asked again (P5-05b: dedup by the box backup).
- Review r2: the online hero row lists the gear looks' jobs, so with the job list too a private look's job can be told apart by elimination and dated (stage unreadable); fitness look records carry no hero id (a later different hero's same version number would find them); `buyHome(expectHome)` is checked on device only. Consider for P5-05b, where jobs reach the gateway.
- ChatGPT F05 (NORMAL), MUST before P5-05b's gateway: gear-look triggers are reproducible from the hero id alone (it is in every job name), so with the job list a strength look's job can be picked out by elimination (its stage stays unreadable). P5-05b changes the key to a non-reproducible one for all looks (e.g. kept in the box, recovery via the box backup). Owner accepted picture dates (D320). **Done in the paid picture import (D385 (1), `reports/P5-PAID_import.md`):** a random per-wardrobe key, never online, write-ahead outside the save; old looks keep their ids.
- D318 applies to P5-05b: real evolution looks are AI figure pictures, so they must arrive as clean cut-outs (transparent, soft edges).
- ChatGPT F02 limit: a lost wardrobe gets its looks and the weapon/armour peaks they prove back, but not the home peak, pins or re-buy counts (the restore itself stays exact; the next Hero-page pump may then add back looks and peaks this hero's jobs prove, also after an older format-21 restore). Hobbies Test only: the closeout re-keyed look ids and job triggers (seed -> hero id) and strength-look records (now with the hero id), so looks made before it get new mock jobs; nothing released.
- Review r1: no Compose UI test for the Wardrobe page's car/bedtime gate (AC 12) or the busy Buy button; covered by code review and `HeroCreator.calm`.
- **P5-PICa ChatGPT closeout (7.4), known limits:** (1) **MUST before the P5-PICb deployment or any operational /
  paid run:** a budget wait longer than the journal's 4-day exchange-rate
  limit stays waiting under its key ("exchange rate too old"); needs an "unsent intent rate refresh" journal entry
  (P5-PICb, Neon upgrade). (2) If the phone's queue table is lost (not a save restore), a re-ask whose server copy is
  gone answers "held"; P5-PICb: return the delivered metadata with a gone flag so the backup repair can run. | P5-PICb | Resolved in P5-PICb1 (D525): (1) `fin.refresh_intent_fx` / INTENT_FX (tests `p5-picb` FX ×3); (2) `status` answers a gone copy with `gone` + its `sha256` (the journal keeps only the hash; the phone checks the backup copy by hash) |
- **P5-PICa closeout verification lows:** `PictureLibrary.remote()` is a deny-list (gen/http/https), better: sources
  declare themselves; the ack pass lists and reads the backup folder per picture (list once per pass or read by id);
  lab/debug pages show all-time mock totals; a LOST picture is not repaired again when the owner later chooses the folder
  that holds it (retry LOST repairs on a folder change, or say "choose the folder with your pictures first"). | P5-PICb2 (phone side; re-dated by D525) | Open
- **P5-PICb1 review round 1 (A 9.1 / B 8.6), accepted as known:** (B-7) the gateway's D318 alpha check reads the
  route's request as it is now, not as it was when the job's intent was written; harmless while a route's request never
  changes under the same id (a new look = a new route id), recheck when P5-PICb2 adds recipes. (A-5) the once-per-intent
  freeze guard recognises its own earlier FREEZE by its reason text; a structured payload field would be sturdier (and a
  broken rate source with N waiting jobs freezes at most N times). Round 2 (9.3 / 9.3) lows: a local model/maxima
  mismatch is released with the reason "documented free refusal" though nothing was sent (own reason text would read
  better); `rehearse()` keeps bytes in memory only, so the lab wiring PR must save each picture (log/artifact) as it
  arrives. | P5-PICb2 (rehearsal bytes: the lab PR) | Open
- **P5-PICb1 rehearsal fix (reviews 9.1 / 9.1), lows:** (1) pre-existing (D318): the cut-out check looks at the corners,
  the one-pixel border and "some solid pixel"; an opaque box inside a one-pixel transparent frame would pass
  (`clearPixels` is unused): add a minimum clear share or a wider clear margin before P5-PICb2's real routes. (2) The
  rehearsal skips a picture whose try 1 booked a picture and has no try 2 (conservative: at worst one try 2 unused); no
  test builds that exact state. (3) No test for a rerun after a crash with an expired RESERVED attempt (`rehearse()` now
  sweeps first, the same call `runBatch` makes). | P5-PICb2 | Open
- **P5-PICb1 ChatGPT closeout (7.6, F01-F06 fixed; internal verify 9.2 / 9.2), known limits:** (1) a non-zero
  `output_tokens_details.text_tokens` (text output, reported for some image models) has no price on these routes, so such
  an answer is HELD for reconciliation: before the paid rehearsal, check a real answer's usage shape; a text-output price
  needs an owner price card. **Checked 2026-12-16 (rehearsal run #64): the real answer reports `text_tokens: 0` and
  `image_tokens` = `output_tokens`, so limit (1) does not occur on this route.** (2) The independent replay does not re-check an INTENT_FX entry's account/approval against
  its intent, nor recompute the INTENT row's own worst case (the head anchor and `compareWithLive` catch both against
  the live journal). (3) The replay judges freshness by the entry's write time: a refresh at exactly Brussels midnight
  could be a false alarm. (4) The replay refuses prices printed in exponent form or with more than 12 decimals (all
  routes use plain strings). (5) A journal upgraded with the pre-closeout P5-PICb1 functions would be refused by
  `upgrade()` (none exists: the lab upgrade runs after merge). (6) The P4-10 lab adapter's own `costFromUsage`
  (`openai-provider.mjs`) still coerces with `Number()` (predates this batch; harden when that tool is next used).
  | P5-PICb2 (1: before the rehearsal) | Open

## Bug Check dry run (2026-12-16, D380; integration 9e089fe; report `reports/BUGCHECK_dryrun_2026-12-16.md`)
Severity in brackets. Security items are only in the owner's private notes (rule 16); two of them are already fixed by open PRs #111 and #123.
- [Medium] A token refresh answered 408 or 429 signs the phone out of the online profile (`CloudAuth` treats every 4xx as "session gone"); sync stops until an email sign-in. Treat 408/429 as "can't reach right now". After PR #111 (same file); cloud code = ChatGPT review. | P7-09 | Done (P7-09 part 2, D773)
- [Low] Server rows are read loosely (`HttpRemote.rows`: missing `rev` = 0, missing `deleted` = false, missing `kind`/`id` = NPE) and the pull cursor takes the page maximum, so a malformed answer could move it back. Refuse such a page whole; cursor `max(state.rev, page max)`. Sync = ChatGPT review. | P7-09 / P7-04 | Done (P7-04c, D747)
- [Low] `RewardRound.mergeRemote` takes gold, shards, stickers and freezes from the online copy while claims are united: an older online hero would lower gold without repaying. Only test hooks call it today. Never wire it into sync as it is. | P7-04 | Open
- [Low] A stale widget or notification +1 can still log progress on a switched-off moment (only the shortcut checks `offMoments`, P4-03 F04). Owner taste: same rule everywhere? | P7-07 / P7-10 | Open
- [Low] The Claude connector runs JSON-RPC batch calls in parallel on one shared store; two edits to the same title in one batch can fail with a spurious "refused" (server compare-and-set keeps data safe). Run them one by one. supabase/* = owner merge + deploy. | P7-06 | Open
- [Low] The hero file and stickers are read on the main thread at app start (`RpgStore(this)` in `HobbiesApp`), and `MainActivity` reads settings with `runBlocking`. Slow start on slow storage. | P7-09 PERF | Open
- [Low] `Repository.seedOnce` checks the restore guard once and is not inside `edits.run`, so a restore started in that window (first start after a seed bump only) could race it. Wrap in `edits.run`. (`Repository.kt` is changed by open PRs.) | P7-09 | Open
- [Low] Backup reading: `opsOf` and `privateBoxOf` ignore a damaged section instead of refusing the file (only reachable with a hand-made seal). R4: refuse whole. Backup = ChatGPT review. | P7-08 (StrictRead, D352) | Open
- [Low] An unreadable hero file is now kept aside and reported (D380); a next step could block hero writes and show the owner a notice until it is looked at (needs a UI line and an owner choice). `completions.json` unreadable still starts empty (recaps only). | P7-09 | Open
- [Low] Web: a cover link inside CSS `url('...')` can break out of the CSS (CSS only, no script; no more reach than a cover link already has). Encode for CSS or set it via `style.backgroundImage`. | P7-05 | **Done** (leftovers pass 3, D500: `cssUrl` percent-encodes quotes, brackets, backslashes, spaces and control characters before the HTML escape)
- [Info] The sign-in link scheme is hard-coded `hobbies` (`MainActivity`, `CloudAuth`); Hobbies Test registers `hobbies-test`, so link sign-in can't work there (it has no online profile, so nothing breaks today). | P7-04 | Open
- [Low] Fix-review lows (PR B): the new no-delete fallback in `LocalFiles.replace` has no test that makes the first rename fail (needs a test switch); the bedtime clamp on read (`Prefs`) and the damaged-box-pointer branch in `Backups.localBoxNames` are verified by reading only (need an Android context). | P7-09 | Open
- [Low] PR #133 closeout verification: (a) box pruning is skipped silently while backups keep failing or while one phone backup stays unreadable (fails safe; log a repeated `SKIPPED_*` once a day or show it on the box status line; consider pruning when only the folder copy failed); (b) `BoxRoots.inFolder` treats a malformed folder backup or damaged pointer as naming nothing while the phone side now treats it as uncertain (align when next touched); (c) start-up restore recovery inspects its own safety copy, so a safety copy written by a build before the sync clamp with a raw out-of-range bedtime would end in "needs recovery" (negligible); (d) `localBoxNames(dir.listFiles())` is evaluated outside `maintainBox`'s try (a listing SecurityException on internal storage would surface after a successful backup); (e) `BoxUpkeep.FAILED` can't happen today (`PrivateBox.prune` is guarded). | P7-09 | Open
- [Process] Database tests (`supabase/tests/*-db*`, `hero-readback`) need a disposable Postgres and were not run in this dry run; P7-12 step 1 must run them. | P7-12 | Open

## P5-06a (encounters), 2026-12-15 (for P5-06b)
- **Activation must** (done in P5-06b) stamp `stable.encountersFrom` only after a checked safety copy (fail closed), like P5-05a's start; a hero that is still on stable version 0 is migrated first (the migration builds a fresh stable record).
- **Cap-exhausted day (AC 6)** and the encounter bundle / final bundle sizes: D209 numbers card; pay the `enc:<id>:win` claim only for wins at or after the numbers' own from-stamp (rule 5).
- **Stage threshold** (15 % / 10 %) is provisional (D321 pick 3); D209 decides it for fights created after the card.
- Next reward bar: a replay's new-season fight shows no number (as replays today).
- Review lows (P5-06a round 1): the HP bar is still drawn when the length is unknown (text hidden; cosmetic); no web/connector golden hero fixture carrying `encounters` (they ignore the field; add with P5-07 when the web shows fights) (the import checks were added in the ChatGPT closeout, F03).
- Review lows (P5-06a round 2): (a) a short season can't pay its last drops when its fight was sized above what finally aired (re-size at a season-end catch-up; D209); (b) segment 1's reached drops use the current denominator if the owner edits their own season counts while the title waits on the shelf (count via the anchored run first); (c) `segLoot` KDoc says "episodes out now" and the `planned` comment overstates what it holds; (d) no round-trip test with a non-zero `size` outside the closeout tests.
- ChatGPT closeout (7.6): segment 1's freeze uses its paid floor and live reach (no catch-up `to` reach as fights 2+ have, since its run is in the title's own units); a clock set back after activation keeps encounters on but a win then gets an earlier `wonAt` (no story trigger before `encountersFrom`; conservative).
- Closeout verification lows (9.2 / 9.3): catch-up win after a clock rollback could use `wonAt = max(now, encountersFrom)` so its story chapter isn't skipped; `forMerge` takes the earlier `encountersFrom` (widens story/legacy classification; since P5-06b it also decides which wins pay, still never twice: claims are unioned on merge and every non-legacy win is dated at or after its own phone's stamp, review B F4); `problem` doesn't check `to >= from`, `wonAt >= 0`, `family` shape or a fight 2+'s boss run (missing run falls back to the frozen cap); a replay's new-season cap counts logged episodes from 0 against the absolute `e.from`, so typed or timer-only season-1 replays underpay (never overpay); base it on logs since the fight opened.

## P5-08a (real companions), 2026-12-15 (for P5-08b / P5-09 / P7-09)
- P5-08b: `HeroBook` recovery replace takes the online companions as they are; add a `forReplace` for paid picture ids (like Identity / Wardrobe) before any `asset` is written, and relax `Companions.problem`'s `asset` refusal in the same format bump.
- P5-09: relax the `life` refusal in `Companions.problem` (with its own format bump or an explicit decision).
- P7-09: legacy companions cost about 0.4 KB each in the hero file and online row; compact if a library with hundreds of finished titles makes rounds slow.
- While driving the scene's rotation stops at the first group of three (minor).
- Review r2: `forMerge` could switch companions on before this phone's own `p508a` copy: fixed by the ChatGPT closeout (F05).
- Review r2: `changeCompanions` does not run `Companions.problem` on its result; today's callers (rename, clip seen) keep it valid. Add it when a new caller appears.
- Review r2: smoke `oldrestore` does not compare `COPY_TAG_FILES` before the second rollout (safe by construction: token bound to the restore generation).
- Review r2: restoring an older v23 backup can replay an already-seen clip (display only, nothing paid). No upper bound on times in `problem` (nit).
- ChatGPT closeout: after restoring a save from before the rollout, the online companions are not taken (F05); the next rollout rebuilds them with the same seeds, so renames and form dates are lost (display only).
- ChatGPT closeout: `forReplace`'s last fallback (phone's own record invalid) drops the rollout time; evolution times may be out of order (display only); a skip tapped before the clip-start callback leaves the clip waiting.
## P5-09+10 (companion lifecycle, expeditions), 2026-12-15
- (Verification 2's five-minute stale-round line is closed by ChatGPT F03: tick order replaced the clock window.)
- Closeout verification r1 (lows): `Repository.putOnHold` and `backToQueue` write titles without the progress lock, so they can slip between `whileAbandoned`'s check and the fall (a later round undoes or revives; nothing pays); the nested edit gate in `LifeConfirm.abandon` can make a sync pause wait its 3 s timeout; the widget update in `changeCompanions` runs inside the progress lock / Room transaction (Glance only queues it); the F03 tick link is covered by `lifeChanged` + the emulator `confirm` step, not a unit test through `RpgStore`.
- Closeout r2 (low): a replacing hero with an empty identity counts as the same hero (P5-04a/P5-05a convention, shared with the wardrobe), so it keeps the phone's gift stamp; the `sameHero` wiring is tested at the `Companions` level only; on REFUSED the confirm message still says "waiting".
- ChatGPT F05 (deferred under D73, inside the approved D219/D224 contract): the replay record keeps the dice, not the gift's actual disposition. A winning root blocked by the 2-a-day cap can get its gift on a later redo after an earlier gift of that day was undone; the day still pays at most 2 and nothing pays twice. Record the cap-blocked disposition if the contract is ever tightened.
- When the clock was set back, gifts open at the rollout time instead of 04:00 of the next game day (only logs after the rollout; rule 5 holds).
- Keepsake names and gift kinds are re-derived with the current `Expeditions.RULE`; a future rule change must keep rule 1's roll for old claims.
- The Undo window is judged at the next round's time, not the resume time (a resume by sync more than 10 minutes later is a revival); the sync-arrived Abandon is asked through the Waiting list's button, not a prompt.
- No upper bound on the number of life events in `problem()` (nit). The vault line class of an `exp` gift is "surprise" while its ledger class is "companion" (cosmetic).
- Pair interactions near the hero (design §3 relationships) are a text line only; the scene animation of friends goes to P6-07 presentation.
## P5-07a (boss on Home, overview, gallery), 2026-12-15
- AC 7: Home +1 latency with the boss card was not measured on the emulator (code only: hero + pick off the main thread, draw-phase motion). Measure on compact, normal and large in the P5-15 phase-end benchmark.
- The hit effect is one generic shake, not "damage by media category" (design §3); a +1 recomputes the hero twice off the main thread (snapshot, then hero state); gallery has no reach dates (P5-07b keeps them). Mock lab boss pictures are full card art, not cut-outs (rule 30 applies to the real P5-07b figures).
## P6-08p (museum proof, Hobbies Test only), 2026-12-15 (for the real P6-08+09 build)
- The journal groups by calendar day in the phone's zone, not by game day (`DayClock`, design §3.1); the real build uses the game day.
- The hall's three pedestals use titles that are FINISHED now (a title being replayed can't stand there); the trophy room counts it.
- Trophy tier is a proof mapping from the stars; D263/D264 decide the real one. Codex, looks/house and companion galleries, export and `colDone`/claims are not in the proof.
- Smoke hero-hash check can turn red (fail safe) if a background reward round rewrites `rpg_state.json` while browsing.
- P6-08p (emulator): the proof's card gallery shows plain card pictures in the D232 frames; the real P6-08 gallery should decide whether a screen full of HoloSticker shines (one offscreen layer each) stays smooth on the phone, and keep the hand-drawn gold edges (gradient `border()` + `clip` on many items lost the CI emulator).

## P6-05p (village look proof, Hobbies Test only), 2026-12-16 (for P6-05)
- ~~Memory: the baked layers are about 22 MB at a 1080 px wide picture; the product build should size them to the view and free them off screen.~~ P6-05: sized to the view (≤ 1080 px, the phone's width); the layers are dropped when the page leaves (Compose state), not recycled by hand (a recycled bitmap still in a crossfade would crash).
- Layer builds are not cancellable: a fast run of chip changes builds each one (only the last is shown).
- Frame-time numbers skew during the crossfade after a rebuild (two pictures drawn); the numbers are draw-call record time, not GPU time (gfxinfo printed as info).
- A gate plate can show the old locked/open state for one crossfade.
- ~~The derived ids `bld:`, `dec:`, `rgn:` are not registered in `web/ids.js` yet (static, never saved in the proof); P6-05 registers them.~~ P6-05 (D410): they are static place ids, never record ids, so they stay out of the D128 record registry; `WorldTest.worldKindsNeverCollideWithRecordKinds` pins that no record kind takes those names.
## Sign-in link check (D340), 2026-12-15 (for P7-09)
- Settings › Online profile › "Send again" calls the email request without catching errors; a network failure there can close the app (pre-existing; `ui/screens/CloudSection.kt`, the Send again button). Wrap it like the first Send link. **Done** (leftovers pass 3, D500: a failure shows a message, a cancellation passes on).
- Closeout re-check (2026-12-16): (a) no Android-side test fails if `storeLink` drops its `LoginLink.mayStore` call (the rule itself is unit-tested; the read after the exchange still guards); (b) after the app process is gone, reopening it from recents can hand the old sign-in link over again: only an "already signed in" / "not asked for" text, nothing stored; skip links on a restored screen; (c) the 6-digit code and token refresh still parse the server answer loosely (no expiry bound) - reuse `LoginLink.session` there.
## P6-10p (year in review proof), review lows, 2026-12-16 (for the real P6-10 build)
- ~~Smoke section name~~ the build keeps `P6-10` (matches the hook `test_p610`).
- ~~Yearly goals are read only~~ P6-10: this year's goals can be added, changed and skipped on the page (D267).
- Tales are built from counts only; the design wants unlocked story events (G14, P5-01 canon) with the template text as fallback. **Still open for P6-01:** the story is off by default and its spoiler wall (`Story.visibleStory`) gives no unlock dates per month yet; when P6-01 makes the story live, feed that month's unlocked chapters into `YearReview.adventure` and keep the template as fallback. The Welcome back card can then also name unlocked chapters.
- ~~Locale~~ P6-10: English month names on the page, tales and share card (`YearReview.monthName`).
- ~~The year path allocates Paths every frame~~ P6-10: paths reused (rewound) per frame; gradients were already cached.
- Still open (low): replaying a typed-in title moves `finishedAt`, so without run records (pre-B21 saves) the "typed in" label is lost; the records path keeps it.
- ~~Months use game days, the Monthly recap calendar days~~ P6-10: the Monthly recap counts by game day too.
- ~~No fixture with private-box data~~ P6-10: `HabitDaysTest` (private-box fixture) + `YearReviewTest.theHabitsPartIsOneCountOffByDefault`.

## P5-11 (card migration), 2026-12-15 (for the milestone numbers card, P5-12/13, P5-14)
- ~~**Before `msFrom` is ever stamped:** frozen denominator, vault line/calm handling + celebration, fixed start~~ done with D338 (B20 anchor proven by `d338_aShorterLengthGrantsNoMilestoneCard…`; `Cards.round` vault lines; `MS_FROM`). Still open: milestone cards have no picture yet (local template until P5-12/13 art).
- **D338 review lows:** milestone entitlements are keyed by item id, so a title deleted and added again (new id) can earn its 25/50/75/finish cards again for the same work (boss drops behave the same way today); a failing safety copy is retried every round until it works (same as the P5-11 rollout); a hero with no stable runs (`run == null`) judges the raw fraction. ~~After an online copy brings back a card, its vault line stays "taken back"~~ fixed by the ChatGPT D338 closeout (F02).
- **P5-13:** record `ref`s are not unique (an Undo + redo, a milestone redo, two reconciles at one seq); use the list position or (ref, at) as the key, never `ref` alone. (Review A-F7.)
- ~~**R4 small gaps:** use reasons, folded sources, `msBase`, sizes~~ closed by the ChatGPT closeout (D337): now validated in `Cards.problem`. Still open: card-id shape of `acq`/`used` lines is not checked beyond non-blank.
- **Closeout review lows:** Hobbies Test backups made by the earlier P5-11 test builds in the not-yet-noted window are refused at restore (test app only); `Cards.note` in `replaceFromCloud` sits outside the `try` (pure, no data risk) and its log line comes before the write; an online replace with a sticker the album migration trades away leaves a paired album use + import gain (provenance noise); reconcile refs `reconcile:<seq>#n` repeat (P5-13: never key on them); a hero with odd counts never rolls out (Ultimate Bug Check: confirm none in the isolated real-save copy).
- Back-filled `kill` records carry no tier (`pull` null): the ledger doesn't keep it; shown as "odds unknown". (Review B-F2.)

## P6-02p (cinematic proof), review lows, 2026-12-15 (for the real P6-02b/P6-03 build)
- The confetti decision reads the burst animation during composition (whole reveal recomposes for 1.4 s); read it in a layer.
- The picture load on IO can't be cancelled and may refill the cache after the page closed; check `isActive` or clear on finish.
- The reveal's `drawWithCache` captures changing values, so it rebuilds on recomposition (rare now).
- Product build: host full-screen views at screen level (never inside a lazy list item), as the proof's fix did.
## P6-03 (celebration reveal), review lows, 2026-12-16 (for P6-02b / P6-01a)
- The encounter chapter offer ("Watch the scene" / "chapter on its way") waits for P6-02b chapters; today a boss/encounter win plays the local win build-up only.
- `ProvideMotion` re-reads the situation once a minute: right after 04:00 (or a drive ending) the first big moment can still show as the still card for up to a minute (existing behaviour, not new).
- `CelebrationStats`, `VaultReveal` counters and the test knobs (`QuietHours.clockForTest`, `slowForTest`, `command`) live in main code like the earlier `…ForTest` flags; only debug hooks set them.
## P6-02b (story readers), review lows, 2026-12-16
- Hook `test_p602b world` does not forget the pictures it stored under the made-up chapter's ids; a second run on the same emulator data starts with them present (CI always starts fresh). Make it idempotent if the section is ever run twice on one device.
- A text-only panel has no "Story text n of m" announcement for TalkBack (its words are read). Add one if the owner's TalkBack check asks for it.
- The nested `ProvideMotion` starts from default settings for its first frame, so while driving one "picture on its way" shimmer frame can move before the level turns calm (Watch is refused while driving).
- The encounter "Watch the scene" offer (P6-03 lows) still waits: the chapter link per encounter comes with P6-01a's scene binding.
- ~~D251 (manga style and pages vs scroll) is still the owner's pick after the style samples; only `Reader.mangaRows` changes.~~ Closed 2026-12-16: owner picked vertical manhwa read as a vertical scroll, which is what the readers already do (no code change).

## P7-03 research (Mihon), 2026-12-15
- Read Mihon's own automatic backup (`.tachibk`, gzip protobuf; owner-picked folder, read-only, local) to learn library membership and last chapter read offline, without AniList. New data source + parser for a format Mihon does not promise to keep; not in P7-03 (`reports/P7-03_research.md` §3.6). Proposed home: rethink / after P7-05.
- Mihon has no intent that opens the library filtered to one title (`SHOW_LIBRARY` carries no query). Without a source link (a resolvable link does reach the owner's library entry), `MihonOpener` (accessibility) stays the only way to land on the owner's own copy. If Mihon ever adds such an intent, replace the helper with it. Also re-check link resolution after Mihon's tachiyomix 1.7 source API change (`f8d0357`, 2026-12-11) ships in a release. Proposed home: P7-09 hardening (re-check the Mihon release then).

## P7-05a1 (web look and Library), 2026-12-16
- The Kobo switch stored as the text "true": the web reads `=== true` (look.js and places.js momentOff), the phone `booleanOrNull`. The phone writes a real boolean, so no effect today; change both web readers together (never only one).
- Smart Home order on the web shows your own order: the "fits right now" moment first needs the What now port (P7-05a2).
- A title shared to the web app is lost when you first have to sign in by email link (the link opens a new page); the pairing-code sign-in keeps it.
- JavaScript trim() and Kotlin trim() differ on a few control characters (U+001C-U+001F, U+FEFF) in tag and search folding; no practical effect.
- Gradle does not list `test-fixtures/` as an input of `testDebugUnitTest`: a fixture-only change can leave the shared-case tests up to date (not re-run) locally or from a build cache. Declare the folder as a test input in `app/build.gradle.kts` (owner-merged file).

## P7-05a2 (web What now, lengths, stats; LOW, D342)
- Moment order and `setAside` are copied in `web/library.js`, `look.js`, `whatnow.js`, `stats.js` instead of one shared
  import; equivalent today, could drift.
- `web/lengths.js lengthOf` reads a badly shaped `length` leniently (truncates non-integer minutes, drops a bad episode
  list) where the phone's strict decode drops the whole estimate. Display only, rows the phone never writes.
- Phone: `WhatNow.almostDone` and `Progress.fraction` call `take(season - 1)`, which throws when `season <= 0`. The web
  clamps. Check whether a season of 0 can reach the phone (web/Claude edits) and clamp there too. **Done for the display rules** (leftovers pass 3, D500): it can (the web's edit box and the connector store any whole number); `Progress.fraction`, `WhatNow.almostDone` and `NextReward` (`limitOf`, `advance`) read season 0 or less like season 1 (`SeasonZeroTest`). **Still open [Medium] (reward path, not changed in a leftovers pass):** `RpgEngine` `parts` (`ep:` line, `RpgEngine.kt:241`) and `progressIn` still call `take(i.season - 1)` and throw for such a title. One ACTIVE series with season 0 or less and known episode counts makes the whole hero calculation and every reward round fail (`Rpg.hero`, `advanceRuns`; `RpgStore.process` only logs it): no XP, loot or quests for any title until it is fixed. The `NextReward` clamp only takes effect once `parts` is clamped (`bossLoot` calls `parts` first). Also `ui/screens/Detail.kt:464` writes `counts[i.season - 1]` and throws when episodes this season are typed on such a title. Clamp them with a reward-path review (rule 5) and decide whether the web/connector should refuse a season below 1.
  **DONE 2026-12-16 (D520-D522, `reports/SEASON0_fix.md`):** the phone counts season <= 0 as season 1 everywhere (engine,
  next reward, Progress, What now, Detail editor), the web editor refuses it, the connector refusal is its own owner-merged PR.
- Season-0 fix review (L2/F3, Low): `Item.episodesThisSeason` still reads nothing for season <= 0, so a +1 on such an
  (old web/Claude) row never rolls into the next season and Detail's "Episodes this season" box is empty until the
  season is fixed. Reading season 1 there would roll season 0 -> season 1 at episode 1 (progress backwards); fix only
  together with a one-time season 0 -> 1 repair of such rows.
## P7-01p (discovery proof), 2026-12-16 (for the P7-01 build)
- L2: only "Not my genre" lowers tags (design §3 says every dislike); confirm in the build.
- L5: one key per Open Library work; with Kobo on a book in both lists shows once and feedback hides it in both.
- F5/L6: the device TRACE check is partly circular; the build should record one trimmed live answer per source as a fixture (public catalogue data).
- L6: the hook prints a HERO hash but the smoke section doesn't compare it (start-up work may touch the hero).
- F7: taste look-ups send the owner's linked public ids (AniList up to 50 in one request, 12 TVmaze, 12 Steam) on every Refresh; say so on the D272 card.
- M2 has no unit test (needs a Context); the fix is the standard NonCancellable finally.
- Steam review numbers: on the CI emulator `appreviews?json=1` came back over the 1 MB cap ("answer too big", run 49678389492 NOTES), so every game shows "No rating on Steam" (honest) and games rank on taste only. The build should use the app's RAWG/IGDB key route (P4-04) or find why Steam answers so big (likely an HTML page).
- Fix-round lows (9.3 / 9.2 re-check): TVmaze `country=US` leaves out global streaming channels (build: merge US + global); merged taste tags never drop an entry of an unlinked/relinked title; Steam games need a working `appdetails` (429 = shorter Games list); AniList "(0 ratings)" wording; Open Library sorted search can be slow (timeout = honest error).

## P7-05e (Claude Undo/corrections/own length, web Log time; LOW + sync, D755-D759)
- ~~A retried `update_item` correction whose progress already equals the ask goes the plain-merge way~~ **Done (ChatGPT
  closeout F01, D760):** an explicit `operation_id` always makes one operation. Without an id a repeated plain edit is
  still a merge (by design: no id, no retry identity).
- No browser test for a profile replaced while the web "Log time" dialog is open (same `editBase` path as Finish).
- Duplicate answers (`update_item`, `undo_progress` race) show the first call's title summary (marked `duplicate`).
- Undo of a title corrected back to exactly the +1's values proceeds (value rule, same as the phone's `threeWay`).
- Clock more than 60 s behind the session's time: the Undo fails closed with "more than 5 minutes old" wording.

## P7-05d (achievements, Hall of fame, Claude What now/stats; LOW, D730/D731)
- The phone's Hall of fame writes the average with the phone's language ("4,0★" on a Dutch phone); the web and Claude
  always write "4.0★". Cosmetic; align only if the phone switches to one format.
- Web Hall of fame tiles open the title by mouse/touch only (like the other title links on the page); keyboard focus for
  tiles belongs to a later web accessibility pass.

## P7-05a3 (web tag editing, row-number fallback; LOW + sync/IDs, D342)
- **P7-05a3 F06 review leftovers (D455, Low, not regressions; ChatGPT 9.3: keep deferred, A-F2 BEFORE the final D44
  release verification):** (A-F1) `collisionIn` compares `CloudRows.item(cur)` with
  the RAW online JSON, so a never-sent local title whose online twin differs only by a missing or `null` `id` pauses
  syncing (D44) instead of matching; compare decoded values instead (check what else that would match). (A-F2) a session
  without a title on the number of a never-sent session made here is set aside without a D44 note; the local session
  stays unsent silently; add a note or pause when `sessionWithoutTitle` and a local log without a hash exist. (Info) a
  normal sync sets a titleless session aside without a user note (only "Use my online profile" mentions it).
- **DONE 2026-12-16 (D455, `reports/P7-05a3_F06_report.md`; ChatGPT 9.3 ACCEPT; `"itemId": null` sessions are SET
  ASIDE instead of decoded, see D455): RELEASE PRECONDITION (ChatGPT closeout F06):** Phone: `CloudRows.itemOf` / `logOf` can't decode a title with
  `"id": null` or a session with `"itemId": null` (non-null Long, no coercion); the server, web and Claude read such a
  title by its key. Drop a JSON-null `id` before decoding. A +1/Finish heals a title (full replace writes `id`); an edit
  (merge) keeps `null` on purpose (stored ids are never rewritten). Must be fixed and checked with the shared row cases
  (`web-cases-3.json` rows, `P705a3FixtureTest` phoneNull exception removed) BEFORE the web and connector changes are
  activated in production (P7-13 deploy). Listed in `RELEASE_GATE.md`.
- Claude connector (`supabase/functions/hobbies-mcp`): same row-number fallback for rows without `id` (done in P7-05c).
- Closeout: the connector now reads the save history (`hobbies_head`) before any record, also for read-only tools: when
  that call fails, a read fails too (fail closed; before, reads worked without it). One extra small call per request.
- Closeout review: after a refusal for a replaced profile, `save()`'s catch adds "Couldn't save; check your connection."
  after the right message (nothing is written). After a refused +1 the screen may briefly show the old title until the
  reload (writes on it are refused as deleted).
- Closeout: `webPlus()` in `supabase/tests/p705a3-closeout-db.test.mjs` is a line-for-line copy of `app.js plusOne()`'s
  operation (app.js needs a browser); a later tidy-up could move that operation into a module both use.
- Edit window: a 9th tag is dropped silently (as on the phone's toggle); a short hint would help. **Done** (leftovers pass 3, D500: the web edit window says which tags won't be kept, and a starter chip past 8 asks to take one out first; the phone's toggle is unchanged).

## Test-gap pass (tests only), 2026-12-16
- T-1 (LOW, cosmetic): `Progress.hours` rounds the minutes after cutting off the hours, so 1.999 h reads "1h 60m played" (and 0.9999 h "60m played") instead of "2h played". Pinned as it is today in `ProgressTextGapTest`; a fix changes that line on purpose. No data effect. **Done** (small-leftovers pass 2026-12-16, PR #118: total minutes rounded first; `ProgressTextGapTest` line flipped, `ProgressHoursTest`).
- Coverage (local Jacoco run, not committed; 32.6 % of lines): pure rules are mostly 90 %+. The untested parts are Android-bound glue that JVM unit tests can't reach without Robolectric or a fake `Context`: `Backups` restore/backup orchestration (13 %), `RpgStore` (0.2 %), `Prefs.applyPortable`/`toSettings` (20 %), `SyncEngine`/`CloudSync`, widget drawing, `HeroCreator.importLocked`. Their logic is covered through the engines they call (`RestoreEngine`, `BackupFormat`, `Ledger`, `SyncMerge`) and the emulator smoke run. No new ledger/rewards tests in this pass: `Ledger` (99.5 %) and the reward rules were already covered (`LedgerTest`, the P50x tests). Proposed home: P7-09/P7-11 (decide whether a test-only Robolectric dependency is worth it).
- `scripts/syncwrite-check.mjs` runs inside the unit tests (`SyncwriteCheckTest`, fails on CI without Node.js). It needs Node.js 22.18+ (imports the connector's `.ts`). A direct step in `build.yml` would be cleaner (owner-merged file). Like `test-fixtures/`, the files it reads (`scripts/`, `web/`, the connector) are not Gradle inputs of `testDebugUnitTest`, so locally a change only there can leave it "up to date"; CI has no build cache and always runs it.

## Test-gap pass 2 (tests only), 2026-12-16
- TG2-1 (LOW, unreachable today): `Rituals.holdText(BEFORE_WINDOW | AFTER_WINDOW, null)` reads "…opens at null." / "…closed at null." `Rituals.decide` always passes the ritual for these two, so no screen shows it; a later caller could. Fix: fall back to "later today" / "earlier" without a ritual. Not pinned by `RitualsGapTest`.
- TG2-2 (LOW, cosmetic): `Discover.whenText` decides "today" in the zone it is given but formats with `DateFormat` in the JVM's default zone. Production always passes the default zone, so nothing shows wrong; pass the zone to the formatter if another caller appears.
- TG2-3 (LOW, Hobbies Test only): `WidgetLooks.capOverride` replaces the payload cap and can also raise it (only the test hook sets it, to lower it). Clamp to `min(override, CAP_BYTES)` if the hook is ever reused.
- Coverage still out of reach of JVM tests (needs a fake `Context` / Robolectric, see the first test-gap pass): `CardPackFiles` (0 %), `WardrobeJobs.pump`, `RitualEngine` alarm/lock paths, the `Discover` controller's file and network parts, `WidgetLooks` Glance state, `PaidImport.import/refresh`. Their rules are covered through the pure functions they call and the emulator sections P5-14b, P7-02, P7-01, P7-07 and the paid-import section.

## Paid picture import (D385–D387), 2026-12-16
- Companion piece boxes and the wardrobe stash are outside the save: after a restore on a new phone the pack must be imported again to show paid art (attached looks stay).
- ~~Hobbies Test only: a pending mock look job made with the old key may be planned again with the new key.~~ Fixed in review r1 (`Wardrobe.keyFor`: a pending look keeps its key).
- Boss stage-2 library rows carry no spoiler flag (the gallery already hides stage 2 until reached).
- ~~The in-memory companion pieces cache is not cleared by a restore (display only).~~ Fixed in the ChatGPT closeout (F04: picture hash, body plan and generation).
- Review r1 (A, MEDIUM, MUST before the P5-05b paid gateway): the online hero copy still lists each ready gear look's trigger, job target and job id (a phone replaced from the online copy needs them). Someone holding both the gateway's job list and the online hero row could still tell a private look's job apart by elimination. Before the gateway goes live: the gateway never reads `rpg/hero`, or `Wardrobe.forCloud` strips `job`/`asset` (and the replace path rebuilds them from the job list).
- Review r1 (B): a format-25 save's key reaches `wardrobe-keys.json` at the next look pass after a restore; restoring an even older save before opening the Hero page in between gets the kept key from before (looks made with the newer key are then found only after that key is kept again). Write the save's key to the file right after a restore when RestoreEngine next changes.
- Closeout final review (A, B; LOW): MUST before P5-05b's paid route: `WardrobeJobs.pump` and `PaidImport.refresh` don't exclude each other; a pump that read `importedTriggers` just before an import wrote a look name could plan a (today free, mock) job beside the paid look. Make them share a lock or recheck the stash inside the plan.
- Closeout final review (B, LOW): `attachLooks` lacks pump's "the save names the key ensureKey returned" guard; in a restore race a look name could be written ahead under the legacy key (stable id, no data lost).
- Closeout final review (A, B, LOW): the device `racerestore` step doesn't force the import and the restore to overlap (unit tests cover each commit step); the import side re-imports a committed pack.
- Closeout (LOW): smoke P5-PAIDIMP still labels the `dropkey` simulation "format-24 restore" (a save without its key).
- ChatGPT closeout (2026-12-16): F01–F05 all fixed, none deferred. A look whose name can't be found now gets no job or picture (fail closed) until its key is kept again; the cloud job-name item above stays a MUST before P5-05b's gateway.
## P6-01p + P6-04p (story engine and characters proofs), review lows, 2026-12-16 (for P6-01a / P6-04a)
- Strict draft decode refuses unknown keys but accepts a repeated key (`{"text":"a","text":"b"}`: the last one wins). P6-01a's validator should pre-parse and refuse any repeated key. **Done in P6-01a turn 1 (D446).**
- P6-04a design constraint (reviewer B2, fixed in the proof): tombstones must cover the event ref, not only the memory id, or a story.db restored from before an unlock re-remembers a deleted event memory on the next reconcile.
- The AC9 test checks the request's field names (no private field exists); the real P6-04b request also needs the design's planted-string test on the serialized body.
- Proof scene nodes now bind only through the scene writer (`StoryRules.nextNode` skips class `scene`): keep that rule in P6-01a.

## P6-01a turn 1 (story engine core, save-free), review lows, 2026-12-16 (for P6-01a turn 2 / P6-01b)
- A backdated log or a new break day can merge two streak runs, which changes the `streak:<tier>:<first day>` key: one continuous streak could earn a second silver scene (the first stays read). Accepted with the design's key choice; revisit if it shows up.
- The mock writer's filler beats ("Synthetic beat N of …") can contain a locked name of an older synthetic canon (P5-01's test world), so on such a base some mock drafts are refused (smoke checks zero refusals only on a fresh base).
- Desk tickets carry in-memory job ids; the branch-cancel path reaches the P4-13 queue (`StoryEngine.QueueJobs`, tested) once P6-01b puts story jobs in the queue with their real job ids.
- Smoke P6-01a on a phone whose story P5-01 switched on: `sleep 3` after the +1 lets the app's own reconcile finish before the hook's pass; a very slow reconcile overlapping it could make SAME_DB flake (never a false pass).
- Validator word lists are fixed English lists (D446); a real model in P6-01b may need a measured false-positive check on its first drafts (2 tries a beat: a false positive leaves the beat planned).

## P5-12+13 (card book), 2026-12-16
| Item | Where | Status |
|---|---|---|
| 1000+ synthetic cards: scroll smoothness and memory on a real phone; landscape and TalkBack checked by a person | P5-15 benchmark / phone session | Open |
| B33-T04 route timing (≤ 300 ms) measured on a real phone | P5-15 benchmark | Open |
| Spoiler covers in notifications, recap, vault preview, widgets and exports: no milestone card exists until the switch (G05/G19 numbers approved 2026-12-16); apply `CardShelf.locked` there in the milestone activation follow-up | P5-11 activation follow-up | Open |
| Paid D232 card art for milestone cards and the remake of all sticker cards (D233 C) | own G07 envelope card | Open |
| History shows the source, date and odds but not the title or boss behind a copy (§3.6 "title/boss"): `CardAcq.ref` is a ledger ref; resolving it to a library title or boss name needs a Room lookup per line. Matters once milestone and kill cards exist (review P5-12 B1/A1) | P5-11 activation follow-up | Open |
| Card inspection opens as a plain dialog; the shared-element growth from the grid (§3.5) is not built (only the B33-T04 cover route has shared elements) (review B3/A1) | P5-15 polish | Open |
| Shine has a drag control only; no keyboard/D-pad nudge (§3.5 "touch/keyboard fallback") (review B4) | P5-15 polish / P7 accessibility pass | Open |
| At FULL motion the shared cover also flies between Home and Library (same `cover-<id>` key on both), not only to the detail page; harmless, keep or limit to `item/{id}` (review A4) | P5-15 polish | Open |
| `CardShelf.entries` is rebuilt on every Hero list rebuild; cheap at 164 cards, remember it by `st.cards`/`st.stickers` before 1000+ cards (review A6) | with the 1000+ card benchmark above | Open |
| A missing spoiler card can be revealed (display only; the cabinet button stays hidden for cards not owned) (review A5) | milestone activation follow-up | Open |

## P7-01 build (discovery), 2026-12-16
- **Paid AI text in Discover (D272 B):** needs its own G07 envelope card and a gateway text-job route (financial contract change, one at a time, rule 18); until then the real app's "Ask AI why" answers "not switched on yet, nothing sent or spent".
- **C09 physical background test (G23):** the daily Discover refresh (and P7-02 ritual alarms) must pass the physical window (reboot, Doze, permission revoke, duplicate job, clean-up) before the real app's release (RELEASE_GATE).
- From P7-01p, still open: TVmaze US-only schedule; AniList "(0 ratings)" wording; Open Library sorted search slow (honest timeout).
- Review lows (fix round): Steam's review summary still answers "too big" for some games even with `num_per_page=0` (games may show "No rating"; try `appreviews` with `filter=summary` or the store `appdetails` metacritic score later); the background refresh merges the whole fetch under the lock (fine at today's sizes); the Someday preview has no cover image yet; "Ask AI why" is hidden in the real app until the D272 envelope exists (shown again by the same switch).
- Rule-27 gotcha candidate: a new top-level screen must be added to `SettingsRoutes.topRouteAllowed`, or `open_route` links (smoke screenshots, shortcuts) silently land on Home (P7-01 first run). *Kept (pass 4, D560): seen once; rule 27 adds a line when a mistake repeats.*

## P7-02 build (rituals), review lows, 2026-12-16
- The Home in-app card is read once when Home opens; it does not appear while Home stays open as a window starts (next visit shows it).
- A "Not today" from a nudge posted before a time-zone change compares the game day of the new zone.
- Notification "Open" when the title was deleted meanwhile opens Home (the tap still counts as answered).
- The alarm uses `setWindow` (10 min); the exact start can be up to 10 minutes late by design (no exact-alarm permission).
- Fix check N3: the Rituals page shows "Rituals" as page title and card title (CardTitle ignores LocalCardTitles); cosmetic, and the smoke "page drawn" check should look for a page-only text when this changes. **Done** (leftovers pass 4, D560: the first card shows only its explanation on its own page; smoke `P7-02` looks for "manga after dinner" and counts "Rituals" once).

## P7-02p (rituals proof), review lows, 2026-12-16 (for the real P7-02 build)
- The pretend clock's DST fix (`RitualsProof.now()`, wall-clock time) has no unit test (proof only; the real build uses the real clock and `DayRules`).
- Process death: proof rituals live in memory; the real build keeps rituals and "already nudged" in `files/rituals.json` (D271) and must prove the same suggestion after process death (AC8) and C09 (reboot, Doze, duplicate job, permission revoke) in the physical test window.
- Ritual keys in the proof come from SHA-256 of a seed; the real build mints `rit_<32 hex>` from SecureRandom.
- The fortnight re-checks every 30 min in a window; the real build arms the window start plus a drive retry (like B25), not a 30-min poll.
- D274 decided A (owner, 2026-12-16): no more card needed.
- **Done in the P7-02 build:** the three final-review lows below (createdDay + Not-today days, in-app recorded only when drawn, settle before acting), SecureRandom keys, saved state (AC8).
- Final review (9.1): "Welcome back" can show on a ritual made today (missed days are counted from the last log, not from when the ritual was made); give rituals a `createdDay` and skip days marked "Not today".
- Final review: with notifications off, an in-app card is marked shown when the window opens even if the app is never opened, so 3 such days could pause a ritual unseen; mark in-app nudges only when drawn, or don't count unseen ones as ignored.
- Final review: `answered()` / `notToday()` reset the ignore count at once; older shown nudges settled later count from 0 again (only after a gap with the app closed). Settle before acting in the real build.
- Final review nits: the Right now card doesn't tick on the real clock while open; `plan()` called 00:00–04:00 covers 6 future days. *Kept (pass 4): a call before 04:00 gives the same 6 future days as a call that evening (today's window already past); the only caller asks 8 days and arms just the next alarm, so nothing is missed. The ticking card is cosmetic.*

## P6-06p (world map regions proof), review lows, 2026-12-16 (for the P6-06+07 build)
- Register the `rgn:` derived kind in the D128 registry (`web/ids.js` `KINDS`, `scripts/ids-check.mjs`) when the real catalog moves to `assets/world/catalog.json`; the proof keeps ids in code only.
- The shortcut bar must stay on screen (pinned, not inside the scrolling map card) in the real map screen; the proof only shows it in the card.
- The animated walk (`LaunchedEffect` loop) is not exercised by the smoke run (the hook walks at once): cover it with the P6-05 renderer's frame hook or the owner's look check.
## P6-07p sanctuary proof, review lows, 2026-12-16 (for the P6-06+07 product build)
- No draw-time budget: the 600-companion frame time is printed as info only; the product sets a limit (AC 1 style).
- Up to ~30 `saveLayer` calls a frame for hue-turned painted pieces; the product should bake a tinted piece set per companion instead.
- Painted pieces keep their painted light; emblems, shrines, steles and camp are code-drawn placeholders (paid art only under a G07 envelope).
- Synthetic expeditions: random companion/region; the product reads the frozen `exp:` ledger outcome (D219).
- `STATES_OK` hook line repeats `Demo.where`; the product's placement test belongs on `Companions.where`/`sanctuary`/`memorial`.
- Memorial status chip "Revived" filters state REVIVED only; companions that came back and later finished/paused are found by "All" (product: a "Came back" filter on the fall records).
- A cancelled (stale) build can still finish last and set BUILT_*: only ever a false smoke failure, never a false pass.

## P6-05 (living world, Hobbies Test only), 2026-12-16
- The picture draws at most 3 companions (the map has 3 spots; the strip followers too); all are rows in "Who is here". Let the strip followers take every companion, or rotate them.
- ~~The Home preview keeps the full map layers (about 20 MB on a 1080 px phone) for one still frame while Home is shown: render it once into one view-sized bitmap and drop the layers before the real app switches it on.~~ World switch-on prep (D671): one flat view-sized bitmap.
- The story chapter count is re-read when the hero or the achievements change, not on a story-only change (a chapter unlocked alone shows on the next reopen; nothing is lost, the world is derived).
- `worldKindsNeverCollideWithRecordKinds` checks `Ids.KINDS` only, not `web/ids.js` (the two lists agree today).

## P6-06+07 (regions + sanctuary views, Hobbies Test only), 2026-12-18 (reviews 8.6 / 8.6, fixes applied)
- ~~Regions count titles that are Finished now: a re-read, a deleted title or an older backup can lock a region again; count finish events (logs or finish claims) before the real app switches the world on (A-F4).~~ World switch-on prep (D670): kept completion records count too. Left: an older backup restored without those records still counts only what it holds (it is that save's history).
- The ford opens on 2 story chapters, not a validated chapter id (no per-chapter unlock ids yet; A-F5).
- The emulator test save may hold no companions or trips: seed one companion + one expedition through a test hook so the device run proves non-empty sanctuary rows (A-F2).
- AC7 on the device compares gold and the claim count; reuse a save hash (like P6-07p's `SAVE_SHA`) for a stronger check (A-F3).
- A revived companion whose title was removed is listed as "with your hero" (text only; B-4). Trips: newest 200 only, logs deleted = trip left out, pre-ledger trips show rolled gold without perks (B-7).
- The P6-06p proof rows still name 5 shortcuts incl. Timer; the live map has 4 (timer on Home's Log card).
- The `rgn:` kind stays out of the D128 record registry (D410 pick 3: static place ids, never saved); the P6-06p row above is closed that way.
- (Fix verifiers, lows) The Sanctuary search/family/status filters were shared between the demo and the live list: cleared on each switch since D672. The hook's fixed ROWS count was removed (the device run compares SANCT_ROWS with SAVE_ROWS). `RegionsLive.ready` has no unit test, and on a revisit the last save's regions show for one frame before the new read lands (same data unless the save changed while away).

## World switch-on prep (D670-D672), 2026-12-18 (reviews 9.3 / 9.3)
- An Undo of a finish keeps the region open until the next reward round withdraws the record (`Runs.reconcile`); self-heals.
- Home's flat preview fixes the weather at build time: a Home kept open past midnight shows yesterday's weather until the next rebuild. On views wider than 1080 px the flat picture is upscaled (cosmetic).

## P5-14 (crafting, 2026-12-16; reviews 9.2 / 9.2)
- (ChatGPT F04, kept deferred as its review allowed) An Undo of a surprise (with no redo of the same log) doesn't put its pity counter step back: a +1 and Undo on another title can move a counter by one (each step costs the duplicate copy; bounded by the surprise cap per day). Fix later: keep the counter step in `SurpriseGift` and reverse it in `Surprises.takeBack` (a save-format change, so with the next hero format bump).
- After 20 newer protections a protected surprise's mark is gone and its redo is a plain duplicate (the frozen card itself is kept in the mark since the ChatGPT closeout, F03). Neither favours the player nor moves counters.
- An Undo whose craft was folded into the ledger checkpoint (4,000+ entries later) is checked by shape only (ChatGPT F05): the fold keeps seqs, not entries.
- (Closeout verifier A) The Undo button keeps its hero token per craft ref; if a restore brings back a hero with that same craft still in its window, Undo says "can't change right now" until the screen redraws (fails safe, nothing written).
- (Closeout verifier B, L1) Hobbies Test data from the earlier P5-14 test builds (old `craft:<n>` refs or `x:<event>` marks) is refused by the stricter check; never shipped. Phone tests use fresh Hobbies Test data.

## P7-07 (widget looks build), review lows, 2026-12-16
- `WidgetWording.source()` ("measured by Steam") is not shown on any widget yet (Now has the room); add when the Now card is next touched. **Done** (leftovers pass 4, D560: the Now widget's lower line starts with it when an app measured the number; not on the small size or the Cover look).
- Long progress lines can be cut on narrow one-line All-moments rows ("S2 · Episode 5 of 12 · about 2 h left (estimated)"); check on the phone.
- C09: 24 h widget update count on a real launcher, resize and deep-link taps, offline refresh and low memory are not emulator-proven (phone / Ultimate Bug Check).
- Android's own device backup copies Glance's per-widget files (`datastore/`), so a restored widget with a re-used id could get an old look (harmless; unknown looks draw Cozy).
- Hero scene: drawn live, not from the cached P6-05 scene; an upstream flow error ends that Glance session's updates until the next one (the draw itself keeps the last good picture).
- `MomentWidget` reads its chosen moment once per Glance session (pre-existing); Settings › Widget looks could list ghost widget ids a launcher never cleaned up.
- The look screen draws the widget twice per new Glance session on the hero scene (first frame + flow); harmless cost.

## P7-07p (widget looks proof, Hobbies Test only), 2026-12-15
- Design §3 says +1 is "disabled in the car moment and hidden while driving"; the proof hides it only on the car pick while driving (like the live Now widget). The build settles which reading is meant.
- The hero lab renders the painted scene live (`HeroArt.render`), not the cached P6-05 scene with "last safe picture" fallback; on failure it shows text.
- Update budget measured 20 s idle on the style lab only; C09's 24 h count and the hero lab's day/night ticker belong to the build. Lab widgets have no periodic update (`updatePeriodMillis=0`), so home-screen lab widgets can go stale between Glance sessions.
- `build.yml` does not grep the built real-app manifest for `LabWidgetReceiver` (owner-only file); `WidgetLabTest` checks the source manifests. Add one line when build.yml is next changed by the owner.
- Without "Always allow" the permission screen binds one preview per try (note on the page tells the owner to tick it).
- Nits: "sample art" chip also shows on Minimal (which draws no picture) *(already fixed in the P7-07 build: `sample` needs a look other than Minimal; checked in pass 4)*; `cap:<n>` hook throws on bad input (test only) *(already fixed: `P707Hooks` reads it with `toIntOrNull()`; checked in pass 4)*; the smoke cover threshold assumes a 150×225 ARGB cover.

## P5-14b (card packs, 2026-12-16; reviews 9.2 / 9.2)
- **Damaged `card-packs/registry.json` stops backups and restores until repaired** (like the story store). Needs storage corruption of an atomic, read-back file. Fix later: keep a last-good copy, or let a restore proceed with the unreadable file set aside. Track in P7-11.
- Drop pool: a millisecond window between the registry write and the catalog publish (a pull in it uses the older pool; nothing paid twice). (Clock set back and one folded entry: fixed by ChatGPT F07.) Residual: when both the first payment and its Undo were folded out of the ledger (3000+ later entries), a redo draws fresh from today's pool (net zero, never paid twice). A redone pity card shows odds instead of its pity mark (cosmetic; `RewardRound` could set `protectedIds` when `Crafting.markOf` finds a mark).
- Closeout review B-1 (partly fixed): a phone whose registry names a card without its library row (only by storage damage) can't make a checked backup or safety copy until repaired (orphan rows are removed automatically; the Hobbies Test "new phone" helper keeps pack rows). Fix later: re-register missing pack rows from the registry as files-needed rows. Track in P7-11.
- ChatGPT F10: the ZIP reader checks each entry's local header name and offset, not that its method, flags, CRC and sizes match the central directory (the bytes are still size-capped and every picture is hashed and decoded). Fix with the next pack format change.
- Spoilers: an EPIC+ pack spoiler card that drops is celebrated with name and art; "Hide again" only for milestone spoilers; spares list and Hobbies Test picture library show pack spoiler names.
- Re-import of an installed pack at the same version (to repair a missing picture) is refused; remove + reinstall repairs it. Design §3.4 text to align. **Done** (leftovers pass 4, D560: `P5-14b_design.md` §3.4 now says so).
- Owned pack cards are not listed in the card book when no registry describes them (counts stay; show as "unknown pack card").
- Removing a pack or adding a card to a completed set takes its cosmetic title away; removed packs count toward the 50-pack cap; no free-space check before staging (copy failure cleans up); 1000 drop steps block remove; "Nothing changed" shown after a test-only commit-point stop.
- Restoring a v14–25 backup also checks the phone's kept pack picture files: a damaged one rolls that restore back (fails safe).
- The hero JSON online still carries a worn pack title's id `set:<ns>:<setId>` (namespace and set id; not titles or names).
- Tests: hostile fixtures assert refusal, not each reason; the case-insensitive duplicate check is unreachable with allowed names (defensive); `cloudTitle` test uses hand-written ids.

## P7-08p (history import preview + export files, 2026-12-16; for the P7-08 save-chain build)
- A title with a stored value outside the portable limits (e.g. a rating outside 1–5 from an outside edit) makes the portable export refuse whole instead of exporting; decide clamp vs refuse in the import build (review A-F7).
- The preview's plan build itself is not cancellable (reading is); fine for 10 000 rows; the real page should have a Cancel control (A-F6).
- A process kill in the middle of copying a verified export to the picked document can leave a partial file there (the temp route only guards up to delivery); the real page could write a `.part` document and rename where the provider allows (A, R2 note).
- `ImportPlan.norm` turns emoji- or punctuation-only titles into "" so they match each other; use the raw title as a fallback key (B-F5). **Done** (leftovers pass 4, D560: such a title keys on its own NFKC text marked "~", invisible emoji marks dropped; `P708ImportTest.normalisation` and `emojiOnlyTitlesNoLongerMatchEachOther`).
- One Goodreads review over 64 000 characters refuses the whole export (design limit applies per CSV record, including columns never read); consider skipping that row instead (B-F5). *Kept (pass 4): loosening a strict-reader limit is an import-safety choice (R4) for the P7-08 build.*
- `Steam.owned` reads playtime through `Http.int`, which truncates a decimal; Steam sends integers (A-F4). *Kept (pass 4): no effect today.*

## P7-08 (history import save part, 2026-12-18; reviews round 1 A 8.4 / B 8.7)
- P7-08p leftovers decided: the export still refuses whole on a stored value outside the portable limits (an exact file or none, R4); no Cancel for the plan build (fast at 10 000 rows); a process kill while copying to the picked document can still leave a partial file there; one Goodreads review over 64 000 characters still refuses the file (R4); Steam playtime truncation has no effect. All kept.
- A-F5: replaying an imported finish writes an ordinary run-1 record with the imported date (no `imported` flag on the record as the design sketched); the year review can then count it once it is no longer the imported finish; imported finishes with no date can't be replayed (NOT_FINISHED). Low; fix with the next run-record change.
- B-L4: an import of more than 600 dated finishes can push a real recent finish out of the recap memory (`seen`, KEEP=600), giving it a second recap (celebration only; claims stop any second payment).
- B-L6: a woken or replayed imported title's run-1 record lists its frozen (never paid) drops as that run's rewards. History display only.
- B-L7: an older (format 32) app on a second device keeps an online import marker in `extra` and writes it into its own v32 backups, which the new app then refuses (fails closed, rare).
- A-F7 / B-L5: the pre-migration copy runs once on the main thread in `Application.onCreate` (a large database may stall the first start after the update); the page's actions run in list-item scopes, so scrolling away cancels an import/undo (rolled back safely, message lost).
- Web stats show imported finishes in their finished lists (display only; the phone stays the reward source).
- Round 2: the Museum "finished" total (`Museum.totals`) still counts imported finishes (history display); a goal made on a woken current pick is skipped for good if the owner switches picks before any log (the title leaves the reward view), unlike an own title; an imported unfinished title marked Finished with a date before the import pays its kill like an own title (one owner action, not a flood). Final check (A 9.1): a goal made on a reopened imported finish before its first +1 is skipped the same way; the AC3 tripwire does not see readers through `repo.allNow()`/`activeNow()`/`allLogs` (pickers, sync and the recap path, which skips imported finishes itself).
- ChatGPT closeout (D725), internal round 2 (A 9.2 / B 8.8 → fixed): A-L1 after a length is LOWERED on an awake imported audiobook and its time left is then edited by hand, the anchored boss run can sit one drop above the "now" view, so one drop can pay without logged listening (never the imported part; bounded). B-2 (safe direction): a length raised while awake counts the extra as imported and pre-claims drops (underpay). B round-2 #1 leftover: if a time left is entered on a dormant imported audiobook AND a log is added before any reward round runs in between, the "now" view subtracts that log once (at most the drops of that log's minutes). A-L5 / policy: a chapter-based audiobook (no time left) imported at chapter 0 pays drops for a chapter count entered later, like every other type (D720: unrecorded earlier progress counts). B-N5 nit: an edit gate busy for another reason also shows "A restore is running". Correction check (9.3): a time left typed wrong on a DORMANT imported audiobook is claimed at once and stays claimed after the fix (underpay, as for awake titles); the dormant pre-claim adds up to 9 drop ids per dormant imported audiobook with a time left to the hero file (bounded). All low; fix with the next reward-rule change or owner policy pass.

## P6-04a save-free (2026-12-16, PR #151)
| # | Finding | Severity | Where to fix |
|---|---|---|---|
| A-L3 / B-F5 | Talk silence covers quiet hours (21:00–04:00) and driving, not an owner bedtime set before 21:00 (same app-wide rule as the game master, `HeroCreator.calm`). | L | Real-app activation of P6-04 (with the memory part) or a shared calm helper |
| B-F6 | The talk line is recomputed when its LazyColumn item scrolls back into view, so a reaction may turn into a greeting and an open answer closes. Cosmetic, nothing written. | L | P6-04 memory part (hoist the scene to the screen) |
| B-N2 | Older P6-04p quiet lines (`hero.cheerful/stern/curious.quiet.1`, `cmp.f3.quiet.1`) have two short sentences; STYLE_GUIDE §6 says one. **Done** (pass 5, D615: one sentence each, same keys; DIALOGUE_BANK.md matches; a test holds every quiet line to one sentence, no "!"). | L | Next bank wording pass (same keys) |

## Leftovers pass 4 (D560, 2026-12-16, PR #193)
- Smoke P7-02 "hero untouched" compared `RpgState.hashCode()` in memory. With P7-07 run first, the hash differs after an app restart while `rpg_state.json` is field-for-field identical (run on 819756d). The section now checks the saved hero; the cause of the unstable in-memory hash (a field that doesn't survive a reload the same way) is not traced. Low: nothing saved changes. Look at it with the next hero-format change or P7-11.

## Leftovers pass 5 (D615, 2026-12-17; reviews 9.3/9.3)
- Review A F1: the P6-04a2 device check proves a forget still works but not the scrub itself; a Hobbies Test hook could print `PRAGMA secure_delete` and the `story.db-wal` size after a forget (expect 1 and 0) and assert them. Low; do it before memories reach the real app.
- Review A F3 / B F3: smoke P4-13 `OTHER_WAITING` also counts NEEDS_REVIEW / OFFLINE_WAIT / PRIVATE jobs the mock never sends; no section before 0350 leaves such jobs today (states are printed if one ever does). Narrow it to "would be sent" if a full run ever trips on it.

## D540 (emulator update test skips lab builds, 2026-12-16, PR #185)
| ID | Finding | Sev | Target |
|---|---|---|---|
| A-1 / B-3 | The number gates in `smoke.sh` (`>= 190/228/333`, `< 256`) and `0070-B20.sh` still assume tag numbers form one app line; D540 filters only lab lines that split off before P4-11. A lab branch cut after P4-11 that lacks a later-gated hook would slip through. Use "candidate is an ancestor of integration or contains its merge-base with HEAD", or one anchor commit per highest gate. | L | Next smoke.sh tooling pass |

## P6-01a turn 2 (story version 2, format 27), 2026-12-16 (for P6-01b / P6-03 activation)
- The stored engine's unlocked scenes don't feed the P6-03 reveal yet (the Hobbies Test shadow does); wire them when the reveal goes live.
- With story jobs in the P4-13 queue (P6-01b), an OPEN ticket restored from an older backup can name a job the queue doesn't have: close it as CANCELLED on start-up (never resend blindly).
- D242 job wire v2 (text result, size cap, sha256, golden fixtures on both sides) moved here from P6-01a (D447).
- Review A F6 / B F5: an exact restore of an older backup rewinds the tickets and so the 2-tries count (D154). Harmless with the mock writer; with a paid writer the per-node try limit must come from the non-rewindable journal (rule 14, C02), not from the tickets.
- **2026-12-17 (D595-D598, `reports/P6-01b_safety.md`):** (1) PHONE HALF built (D596 try list outside backups); the journal binding (D598, with its key-stability test) stays **MANDATORY** before any paid story writer is switched on. (2) built (D597; P6-01b's queued writer must answer `Writer.inFlight` from the queue). D242 wire v2 moved to P5-PICb2 (D595).
- **MANDATORY P6-01b activation prerequisites (ChatGPT closeout 2026-12-16):** (1) the paid writer's per-node attempt limit comes from the non-rewindable journal, never from the restorable tickets; (2) orphan OPEN tickets (a job the queue doesn't have) are closed on start-up. P6-01b may not switch a paid writer on without both.
- Closeout review N2 (info): story.db reading now checks today's rules, so a stored canon that fails a later, stricter rule would block reading (and backups) until fixed: any new story rule needs a matching upgrade or a "from" date.
- Review B F4: restoring a format 16–26 backup with a story turns the stored engine off (exact restore, no `scenesFrom` in version 1), while a pre-16 backup keeps the phone's clock. Both defensible; revisit when the engine has a real-app switch.
- Review B F3c: if a version-1 story.db ever kept failing its rewrite, each hero change would make another `before-p601a` copy (bounded to the newest copies by pruning; Hobbies Test only).

## P5-15 (Phase 5 end full run, D438, 2026-12-16; reviews 9.5/9.6, 9.2/9.2, 9.2/9.3)
- ~~**MUST before release (P7-09):**~~ **DONE 2026-12-17 (D580):** the start-up crash class fixed in `QuietHours` (D438) has the same latent shape in
  `RitualEngine.state` (`rituals/RitualEngine.kt`, first touched on a background coroutine in the real app,
  `HobbiesApp`) and `Discover` (`discovery/Discover.kt`, first touched by `DiscoverWorker`): Compose state inside a lazy
  `object` created off the main thread. Move them to StateFlow (or create them on the main thread) and add a cheap check
  that flags snapshot state in `object`s of non-UI packages.
- No automated guard for the QuietHours crash; evidence is the full-run logcat (0 `IllegalStateException`).
- `CompanionsUi` night pose and paint read `QuietHours.isQuiet()` without observing the test clock (Hobbies Test only). **Done** (leftovers pass 5, D615: the companion row collects `QuietHours.clockForTestFlow`; the paint loop already reads it every frame).
- P7-01/P7-02 compare the saved hero's per-field hashes; `heroFields` sorts plain arrays, so a reorder-only write is not
  seen; a raw file hash line would close that. The reason the in-memory `RpgState.hashCode()` moved with every saved
  field equal was not found.
- P4-13 prints `OTHER_JOBS` after delivering earlier sections' jobs but does not assert none are left waiting. **Done** (pass 5, D615: hook line `OTHER_WAITING` = other sections' askable jobs except budget-deferred ones, asserted 0, states printed).
- B15-B16 de-duplicates the sticker-book tile across its two screens (a doubled tile in one screen would pass).
- Older-format fixtures (`OldFileFixture`) strip only what the app refuses; e.g. a "format 13" file still carries later
  hero parts the app ignores there.
- `DraftCheck.problems` (story drafts) uses a plain `contains`, so "Side tale 1" locked would wrongly refuse a draft that
  names "Side tale 12" (too strict, never a leak). **Done** (pass 5, D615: `DraftCheck.mentions`, a digit at the phrase's edge must not run on into another digit; letters still match inside words, so a plural never slips through; `StoryLeftoversTest`).
- P7-02's checks share the real Home screen: the section now leaves Home first; a real-clock-free in-app card check would be sturdier.
- **Phase 5 ChatGPT audit (owner pasted 2026-12-16 21:18 UTC, ACCEPTED WITH CONDITIONS 8.5; F01 fixed and F02 = the
  full run on the corrected commit, both in the D438 closeout), deferred:**
  - **F03 (DONE 2026-12-17, D587, `BackupSectionMatrixTest`):** a compatibility matrix per backup section for older formats (which section each format 16–26 carries, what an
    older file restores to, what a newer app drops), checked by a test instead of per-batch fixtures (`OldFileFixture`).
  - **F04 — MUST before paid activation (P5-05b / P5-PICb go-live):** paid wardrobe privacy (look keys never online, never
    in logs) and the wardrobe pump vs paid import exclusion (one writer at a time, same key), re-proved on the paid path.
  - **F05:** quiet-vault presentation coverage for quests, raids and goals (night / car lines shown later), like the
    surprise and milestone-card lines.
  - **F06 (DONE 2026-12-17, D585, `CardPackReinstallTest`):** `CardPackStore.install` READY fast path should verify the actual picture bytes (`fileVerified`) and handle a
    registration conflict; add tests for a missing or corrupt READY file during reinstall. (Not changed now: PR 205 is
    open on that code.)
  - **Closeout review (both reviewers, F01 round 1):** surprises have the same shape as the card gap fixed in F01:
    `HeroBook.notePaid` records only payments, not a newer round that found a surprise already paid / already taken back.
    Lower risk (surprise ids come from log ids, so a redo is a new id), but re-check with an R7 test before release.
    **Re-checked 2026-12-17 (D586, `SurpriseStaleRoundTest`): does not occur for log-based surprises** (an undone log stays in
    its day's `seen` set, so a stale round never rolls it again; a redo replays the same id, shielded by `paidAfter`).
  - **F01 final verification (9.4 / 9.3), Low:** some history changes start no reward round (`Repository.save(item)` typed
    correction, add, delete, move, hold, make active, Kobo switch only call `changed()`); with the F01 skip, a stale
    round's first sight of a just-added title or a typed take-back can then wait for the next round (+1, sync, app
    start), past the Undo window. Never a wrong take-back or regrant. Fix: call `rpgUpdate()` from those paths and reword
    the `HeroBook.cardRound` comment ("each change starts one"); drop the unused `HeroBook.cardsJudgeable`.
  - No paid rehearsal in Phase 5; paid generation stays switched off (P5-PICb rehearsal moves to Phase 6/7).

## P6-04a save part (story version 3 memories, format 28), 2026-12-16 (PR #198)
- Review B F4: no unit test drives `Story.changeMemories`' restore-generation/guard drop or a restore rollback with tombstones (no Android test runner in unit tests); covered by the code path shared with `reconcile` and the P6-04a2 device restore check. Add when instrumented tests exist.
- Review A/B F6: `Story.deleteMemory` refused during a running restore returns false silently (the screen shows nothing); show "Try again in a moment" when memories reach the real app. **Done** (pass 5, D615: Memories card shows "That memory couldn't be forgotten just now. Try again in a moment." when the forget is refused or fails with an error and the memory is still there; hidden again when a restore starts or ends).
- Review B (info): SQLite WAL/journal files may briefly keep deleted memory text on the disk until the next checkpoint; app-private storage. Consider `secure_delete` / a checkpoint after a forget before real-app exposure. **Done** (pass 5, D615: every story write sets `PRAGMA secure_delete = 1` on its transaction's connection; a forget then runs `wal_checkpoint(TRUNCATE)`, best effort, outside the lock, failure logged and never undoing the forget. No unit test: Room needs a device; covered by the P6-04a2 device forget check).
- Review A F5 (mostly removed by F1b): the `failcopy` test switch is one-shot and global; any other story write could consume it. Keep device checks ordered so nothing else writes in between.
- ChatGPT closeout (2026-12-16): F05 (export vs forget) is coordinated in `Story.exportMemoriesFile`/`dropExport` (epoch + lock) but has no unit test (needs a Context); add with instrumented tests. A copy another app already received is outside the app's control.
- ChatGPT closeout F04 note: active summaries must equal `Memories.clean(summary)`, so a later change to the banned-word list could make stored memories invalid and block reading: any such change needs a matching upgrade or a "from" date (same as N2 above).

## P7-04a (hero sync contract, 2026-12-16)
| ID | Finding | Sev | Target |
|---|---|---|---|
| P7-04a-1 | The online replacement takes stable sections such as encounters without a section-level check of their own (only companions, wardrobe, identity and cards have one). Pre-existing; the contract is golden-equal to it. | L | P7-04b or the next hero-format batch |
| P7-04a-2 | `restore_commit` keeps unstaged `rpg` rows: an old `hero_view` stays after a profile restore and is shown as stale by its epoch until the next write. By design; note for P7-04b's server drafts. | L | P7-04b → **Disposition (P7-04b, D604):** kept by design; `hobbies_hero_read` reports such a view as not fresh (old epoch), so readers show "updating" (test D604 replace). |
| P7-04a-3 | `heroNewer` stays set when the newer online hero row is later deleted (pull skips deleted hero rows): hero push and "Replace my online profile" stay refused until a hero row arrives again or a recovery resets it. Safe direction; no client deletes rpg rows. | L | P7-04b (server refuses rpg deletes) → **Drafted (P7-04b, D600):** the server refuses every `rpg` delete (`hobbies_write` per-row `invalid` + trigger `records_keep_rpg`), so no new deleted hero row can appear; live with the P7-13 deploy (rule 8). |
| P7-04a-4 | The server's delete path skips the rpg writer check (`p406_ids_wire.sql`: `if v_mode = 'delete' then continue;` before it), so any signed-in client could tombstone `rpg/*`. The phone now sends the hero alone past a deleted view row; the server should refuse rpg deletes. | L | P7-04b server drafts (rule-8 card at P7-13) → **Drafted (P7-04b, D600):** `supabase/deploy-later/20261217120000_p704b_hero_guards.sql`; live with the P7-13 deploy (rule-8 card). |
| P7-04a-5 | Golden test never feeds an online ledger (the helper strips it; `Ledger.forCloud` never sends one) and does not use the `b04b`/`p4-06` fixtures the design names (it uses 7 others + formats 14-26). | L | Next hero-format batch |
| P7-04a-6 | ChatGPT F01/F02 server side: the writer claim should be bound to the inspected hero rev, epoch and generation, and `hobbies_write`/the claim should refuse a hero of a newer `heroFormat` in the same transaction (the phone now re-reads after the claim and checks formats on every answer; an older app is only fenced by `wireMin` 2). | M | P7-04b server drafts (rule-8 card at P7-13) → **Drafted (P7-04b, D602/D603):** server `heroFormat` check (write + replace) and a claim bound to hero rev, epoch and the caller's format (optional arguments). **Open:** the phone must pass `p_hero_rev`/`p_epoch`/`p_hero_format` (next sync batch, before P7-13). → **Phone half done (P7-04c, D745):** bound claim sent, `newer`/`changed` handled, 404 fallback to the B04b claim. |
| P7-04a-7 | ChatGPT F03: readers (P7-06 web, connector) should read hero, view and head in one consistent read (one database function); the freshness rule is safe for separate reads (never an older hero's view), this only avoids a needless "updating". Precondition for the first reader with G09. | L | P7-04b / P7-06 → **Drafted (P7-04b, D604):** `hobbies_hero_read` (one stable SQL statement, freshness decided on the server). First reader still waits for G09 (P7-06). |
| P7-04a-8 | Final closeout check (minor): if taking a readable-again online hero keeps failing on the phone (e.g. the ledger copy fails each time), the phone stays safely blocked but only shows the old "newer version" note; add a note that the take failed. | L | P7-04b → Phone side, not in the P7-04b server drafts (next sync batch). → **Done (P7-04c, D748):** note `TAKE_FAILED`, once. |
| P7-04a-9 | Final closeout check (nit): an `rpg:hero` key set aside stays aside if the row vanishes completely (null, not marked deleted); hero rows are only marked deleted, so practically unreachable. Optional: drop an `rpg` key from the aside list when its row is gone. | L | P7-04b → Phone side, not in the P7-04b server drafts (next sync batch). → **Done (P7-04c, D748).** |
| P7-04b review r1 (A F6) | Phone: a `hobbies_restore_commit` answer `invalid` (new D602 reason: the save's hero is older than the online one) falls in the `else` branch and keeps `pendingReplace`, so it is retried every sync; clear it on `invalid` with a note. Not reachable today (the phone refuses a newer online hero first) | L | next sync batch (before P7-13) → **Done (P7-04c, D746).** |
| P7-04b review r1 (B) | Phone: a hero write answered `invalid` (D602: older format than online) only notes "couldn't be sent" and resends every sync; check the returned hero row with `newerThanMe` and set `heroNewer` | L | next sync batch (before P7-13) → **Done (P7-04c, D746).** |
| P7-04b review r1 (B F4) | Phone: send the bound-claim arguments (`p_hero_rev` = the live hero row's rev or 0, `p_epoch`, `p_hero_format` = `HERO_FORMAT`) and treat `newer` like `heroNewer` | M | next sync batch (before P7-13; P7-04a-6 phone half) → **Done (P7-04c, D745).** |
| P7-04b review r1 (B F3) | Before the P7-13 deploy, replay the recorded 1.0.77 request shapes against the hero guards (C10, AC14): direct `rpg` deletes and format-lowering writes are now ignored | L | P7-04b staging / P7-13 deploy card |

## P7-09d (save-free a11y/speed slice, 2026-12-16; for P7-09 proper / P7-10)
| ID | Finding | Sev | Target |
|---|---|---|---|
| scope (D556 pick 4) | A11Y-5 outside the title page: ~~`Library.kt`, `Sheets.kt`, `InterceptActivity.kt`, `BossDefeated.kt` stars~~ done in P7-09e (D610); still open: `Hero.kt` | L | P7-09 proper, after #149/#209 merge |
| scope (D556 pick 4) | ~~A11Y-6 in `Library.kt` and A11Y-11 (Stats weekday column, `maxLines = 1` titles)~~ done in P7-09e (D610) | L | done |
| scope (D556 pick 4) | PERF-10 on Home (`Home.kt` glow reads an infinite value in composition); ~~PERF-7 rest~~ done in P7-09e (moment widgets share one flow; forced updates kept on purpose, D611 pick 4) | L | P7-09 proper, after #149 merges |
| P7-09e verifier | In landscape or on a tablet the Stats heatmap grows taller with the width (squares are width-bound; before it was capped at 120 dp). Look/taste check in P7-10 | L | P7-10 |
| review A6 / B5 | Several P7-09d tests only read source text; the repo has no Robolectric/Compose semantics harness to check toggleable, checkbox and stepper nodes, `CoverCache.blurFor` or the `forItem` query on a real database | L | P7-09 proper / P7-11 (test harness decision) |

## P6-08 (museum, save-free part), 2026-12-16 (fix check 9.2; for the P6-08+09 save-chain build or later)
- P6-08: remove or align the old "five-stars" set in the P6-08p proof's `CollectionsPreview` (the real catalog has no rating set, D441) before P6-09 reads collections.
- P6-08: trophy and gallery dates use the phone's zone; show them in the DayClock zone they happened in, like the journal.
- P6-08: the journal has a period filter but no date jump (B38 asks for one); add a "jump to date" before the switch-on.
- P6-08: the period filter counts wall-clock time, not DayClock game days.
- P6-08: leaving the walk-in room returns the journal to the top and one page (the list state is dropped while the room shows).
- P6-08: the share preview text is built on the main thread on every switch change; build it off-thread for very long journals.
- P6-08: the shared journal file stays in the cache until the next share overwrites it (not in backups).
- P6-08: rows without a recorded time sit under the "before records" day heading (their detail says "not recorded").
- P6-08: the device check's save fingerprint covers only the hero file; add the library database.
- P6-08: the device "kind filter narrows" check also passes with 0 rows; seed a boss row so it proves the filter.
- P6-08: the P6-08p proof screen stays reachable by its test deep link `museum`; retire it at the switch-on.
- P6-08: owned card-pack cards (P5-14b, no built-in set) are not shown in the museum's card gallery yet and no collection counts them; add them (via `PackCatalog`) before the switch-on.

## D580 (start-up crash class in RitualEngine / Discover / ReaderMarks, 2026-12-17; reviews 9.3 / 9.3)
- Hobbies Test only: test hooks run on `appScope` (`Dispatchers.Default`, `HobbiesApp.kt`), and some hooks touch `ui/` objects that hold Compose state without switching to Main first (e.g. `P602bHooks` → `StoryReader`, `P410Hooks` → `ArtLabState`; also P413, P410m, P411, P5Paid*, P508a/p, P610, P611, P707, P708p, P608). If that is the object's first touch while a recomposition is running, it can hit the same "state created after the snapshot was taken" crash (a possible flaky smoke run, never the real app: there no worker or start-up code touches a `ui/` object). Fix: wrap those hooks' `ui/` object access in `withContext(Dispatchers.Main)` like P601p/P602p/P608/P701 already do, or move those objects to StateFlow. The D580 guard deliberately skips `ui/`.
- Info: `DiscoverRow` and the Someday dialog each collect the whole Discover `Ui`, so every row recomposes on any field change (5–20 rows; acceptable).
## P6-09 (collection rewards, save part, backup format 29), 2026-12-16 (for P6-05 world / P6-09 follow-ups)
- D576: the unique collection card and display frame (D263 looks) need art through the one gateway and a G07 envelope; only the title ships now.
- Review B-F6: a finish dated in the future by a client whose clock runs ahead counts as after the clock (marked paid at activation). Low; consider capping member times at the round's `now`.
- Review B-F8 / A-F5: a mark can read "reward earned" one round before its gold is paid; the opt-out switch is silently blocked while the phone is read-only or another device writes the hero (say why on screen).
- Review A-F7: `CollectionBook.problem` could also refuse a paid mark dated before the clock.
- Review A-F8: milestone lines on the way pay 0 gold and show only as a hero log line; a proper celebration belongs to P6-03 presentation.
- Review B-F9 / residual: the smoke `reset` keeps real sets' claims; with collections on from the first round, later smoke sections that count exact gold or ledger lines after many finishes could see a collection line. Watch the phase-end full run.
- The P6-05 world's village monuments (`bld:mon-<slug>`) should read `colDone` marks, like the museum's walk-in room.
- Owned card-pack cards (P5-14b) still count in no collection (see "P6-08").
- Review B-F4: unit tests for the remaining dating rules of `Collections.times` (core moments, boss wins, replays dated per record, companions' final form, cards with legacy, folded or not-yet-rolled-out books); all date conservatively.
- Review A-F3.3: no unit test drives the store's `colOk` binding (safety copy tied to its save) directly; covered by the device section's failcopy/okcopy and by `CollectionBook.switchOn` tests.
- ChatGPT F01 (P6-09 closeout): the companions' final-form path into a collection is covered by the same ward order as cards (settle runs after `Companions.round` and `Cards.round`), but has no dedicated same-round companion test yet; add one with the P6-05 world follow-ups.
- P6-09 closeout B-N2 (rule 5 edge, older than the closeout): in the round that stamps `collectionsFrom`, cards granted in that same round carry the stamp's time and count as at/after it (could complete a card set at once). Consider `>` for the stamping round with the P6-05 follow-ups.
- P6-09 closeout N1: the unit tests copy the store's order (pay, ward, settle); add a store-level test of `RpgStore.process` calling `CollectionBook.settle` when a Robolectric store harness exists.

## Media cards B (screens, save-free, 2026-12-16; for media cards A)
| ID | Finding | Sev | Target |
|---|---|---|---|
| review A1 / B2 | The `MEDIA-B` emulator section checks the model through the hook and that the app keeps running, but never opens Hero > card book or the shop, so the shelf and shop composables aren't drawn on a device. Add a hook navigation or a screenshot when A switches it on. | L | media cards A |
| review B2 | `MediaShelf.sets` is a plain field (not Compose state): shelves redraw only when the card book is drawn again. A must make its real source observable. | L | media cards A |
| review A3 | Lazy-list keys rely on unique title keys; A must keep `Title.key` unique (one frozen list per title). | L | media cards A |
| review B3 | The media shelves ignore the card book's filter, rarity, collection and search chips. | L | media cards A / P7-09 |
## Phase 5 audit leftovers (F03/F06/R7), 2026-12-17 (D585-D587)
- R7 test covers log-based surprises only: add a stale-after-undo case for first wins / combos (`winsFrom` set, DayWins moves to
  another live log) and expedition gifts, and one with a sticker-returning roll (the sticker take-back path). Low.
- `CardPackReinstallTest` uses a fixed restore generation: no test drives a restore racing the reinstall fast path (the code is
  guarded: `registerIf`/`adoptIf`/`fetchIf` check the generation and the commit checks it again). Low.

## Media cards A (save part, backup format 30, 2026-12-17; for media cards C)
- A-1: lists are installed only by the Hobbies Test hook; part C (AI list route, D535/D547) calls `MediaCards.install` and lifts D634 with an owner card.
- A-2: the shop row buys at once (like the other shop rows); a confirm sheet with the card's tier and name could follow with the C pictures.
- A-3: `MediaShelf.sets` is fed after each reward round and buy (not observable); the shelf can lag one round behind a progress change.
- A-4: a title deleted inside the Undo window keeps what its last step granted (like milestone cards, review F2/F5).
- A-5: a Deity on a step passed before the title was first judged can't be had (never earned there, never sold); also an Undo never lowers a baseline (a mistaken first "finished" makes the earned cards shop-only), like milestone baselines.
- A-6: no confirm before a media shop purchase (crafting has one); final purchase up to 3000 gold. Taste: owner card with part C.
- A-7: FIXED by the ChatGPT closeout F01 (2026-12-17): a drop never re-draws; the online replace follows the claims with the cloud-recovery rule.
- A-8 (closeout F01): a card bound to a taken-back drop stays reserved for that drop (other drops skip it), so a title whose step is undone and never redone keeps that random card out of the pool; revisit with part C if pools turn out small.
- A-9 (fix check L2): a media purchase between a saved Undo and the round that judges it still uses the old step (as if bought just before the Undo; final and valid). Re-read the title under the lock if part C wants it exact.
- A-10 (fix check L3/L4): a round the write check refuses (book at its limits) also skips its baseline/step bookkeeping and take-backs; a clock set ahead at switch-on stalls media until real time catches up (fails closed). With part C.
- A-11 (fix check M1 policy, owner to note with part C): lists never go online, so recovery onto a phone without them can't rebuild media history; earned cards come back by progress, shop purchases from the old phone are not refunded. Fix check: the re-installed title is judged at its current step, so earned cards of steps already passed become shop-only (gold again) and a passed Deity can't be had (A-5).
- A-12 (fix check L1): a media card can fold into up to 5 card-record lines over repeated online recoveries; 6 000 cards x 5 could pass Cards.MAX_FOLDED (backups then refused, fails closed). Normal use stays ~12 000. Revisit (fold media lines per title) with part C.
- A-13 (cosmetic): install's release of leftover copies is booked by the ledger guard as drift (an "adjust" line) instead of a named correction.

## P5-PICb2 (paid AI text wire, 2026-12-17; for the text rehearsal, media cards C, P6-01b and the picture recipes batch)
- **MUST before the text price card:** a measuring rehearsal (own owner envelope) for both recipes: tokens in/out, web searches, latency against the function's time limit; re-size `text_in` / `text_out` / `web_search` maxima from it. `text_in` is not a hard provider cap (search results feed back); an overrun freezes the journal (fails closed).
- **MUST at the same rehearsal:** confirm the Responses API request and usage shape and the refusal codes (written without a live call); only then propose the `free_refusals` list for approval (now `401:*`, `429:*`; a content-policy 400 stays HELD until shown free).
- **Rehearsal part 1 (lab run #67, 2026-12-18, D680):** the real usage shape adds `input_tokens_details.cache_write_tokens` (+ optional `cache_write_tokens_details` {ttl_30m_tokens, ttl_12h_tokens}); cache writes are billed ABOVE input (gpt-6.1-terra $1.25 (30 min) / $2.50 (12 h) per M against $1). The strict parser held the answer (correct, fail closed). Fix: requests send `prompt_cache_options: {mode: "explicit"}` (no breakpoints = no writes) and only answers with every write count 0 are priced; any write stays held. Measured (1 list): 9,198 in / 2,251 out (68 reasoning) / 1 search / 42 s; list of 30 valid entries. Long-context prices ($2 / $7.50) may apply above a threshold: an answer whose input is above the route's `text_in` maximum is priced at 2x in / 1.5x out (above the worst case: settles and freezes, D134); confirm the real threshold with the price card. Cache writes have no route dimension: they are kept at 0 (explicit mode) or held; price them as their own dimension before any route that uses caching (reviews 9.1 / 9.0).
- A call the function can't finish inside its time limit is held at the worst case and its text is lost; the reconcile step (owner's usage figure) settles it. Consider a background/poll mode if the rehearsal shows long calls.
- A `cardcheck` whose request text is over half of `text_in` (a very large draft) is refused before sending (free); size with the rehearsal.
- No persistent breaker for account-level refusals on the server (the phone waits six hours and stops its pass; one send per request bounds it).
- After a lost queue file, a request whose try 1 was a free refusal waits six hours again before the (already answered) try 2 is asked: harmless, slow.
- The in-app mock refuses a brief its recipe doesn't know by failing the whole request (as the real gateway does), so such a job is asked again every pass; the consumer must build valid briefs (title ≤ 200 characters, known media type). Part C: clip or refuse before `plan`.
- Text copies live 30 days (D663); part C should save the list into its own (backed-up) data promptly; a longer server life or an export is a later choice.
- Picture recipes (hero spec, chosen-look reference, phone corner check, the image adapter's free-refusal list) = a later batch on wire v2 (D660); the P5-PICb1 rows re-dated "P5-PICb2" that concern pictures move to that batch.
- P6-01b (paid story writer) must state its brief fields and recipe on this wire (D598 binding = D662's rule) and confirm no further wire change.
- The real app's text queue (`Generation.text` = null) and its gateway keying (`keyOf` is picture-only) come with the switch-on card. **Built in C3b-5 (2026-12-19, D681):** `Generation.text` builds the real app's queue on `HttpGenGateway` once `REAL_GATEWAY_URL` is set (go-live); texts arrive in the answer and are never opened by hash, so the text queue's key lookup answers none (`textKeyOf`).
- Review round 1, accepted as known: (A-F6) a listed free refusal that arrives after the gateway's own timeout has already held the try freezes the journal (conservative; the owner unfreezes); decide with the rehearsal whether a late listed refusal is only recorded. (A-F11) an identical text bought again keeps the first object's 30-day clock (storage `created_at`). (B-F8) when the queue trims at 400 jobs a trimmed READY job no longer freezes its entitlement's brief. (B-F10) a sink that calls the queue's changing methods waits for itself; a lost queue file after a free-refused try 1 waits six hours before the already delivered try 2 is fetched. The recipe-check failure rate (texts thrown away for a broken limit) is to be measured at the rehearsal (A-F2).
- Fix check (9.2), lows accepted: (N1) a job ended after three unreadable answers can only be re-bought by the owner's re-queue; let `redeliver` also take it (same key, free) when part C wires the screens. (N2) the switch-on card must redeploy the gateway with wire v2 BEFORE the app switch, or every queued text job fails once (nothing booked). (N3) `checkRoutes` should require a fallback route to have the same recipe (no such route exists). (N4) no test pins the schema part of the size guard or the trim order. (N5) the queue file's entitlement, ordinal and try are not bound to a stored key (only a hand-edited file could use it). **Resolved by the ChatGPT closeout (F05 seal).**
- ChatGPT closeout (8.3, e8745e1d; verifier 9.3), lows accepted: (V1) an entry dropped for a damaged seal or a duplicate (also every text job of a pre-closeout queue file: no seal) also drops the phone's one-entitlement-one-brief freeze for it (same class as D665 lost file); part C keeps its own brief freeze. (V2) `runOnce` re-seals a record that fails its in-pass re-check as FAILED instead of dropping it (unreachable today). (V3) MUST in the rehearsal: confirm real answers carry message `status: "completed"` and echo draft names exactly (else billed failures, max 2 tries).

## Media cards C1 (save-free, mock route, 2026-12-17; for C2 / C3)
- C-1 (MUST before paid routes, money): a refusal can cost up to 4 sends per card (round 1's two tries, then round 2's two). Before C2, a documented free refusal on round 1 should go straight to the gentle round (no second same-brief try), and round 2 only after a FREE refusal (not after charged failures; D154(d)); else put the 4-try worst case in the D653 envelope. Align D655's "refused or failed" wording then.
- C-2 (MUST before paid routes): the picture pump runs from the card book screen (Hobbies Test only, now cheap: the queue runs only while a card picture waits). With paid routes, move it to the existing worker path and check ownership again just before dispatch.
- C-3 (MUST with the real list route): the stored once-a-day retry state for list requests (`wanted(lastTry)` exists, nothing stores the day yet); a finished backlog never asks (done in C1), but rank started titles by recent activity, not id.
- C-4 (R1, display): pictures are keyed by item id + card ord + save history; a same-history restore of an older database that reuses an item id could show the old title's picture. Bind the key to the list (`set.at`) in C2.
- C-5 (parse leniencies, before reasons/links are saved in C2): extra and duplicate JSON keys are accepted (last wins), `+40` / `040` positions pass; design §4 rule 3 says 1–2 links, D651 and the code allow 0–2: settle the text.
- C-6 (evidence): the emulator section checks the app still runs with painted cards but does not open the card book; the painted look is a phone check.
- C2 status (2026-12-18): C-3 superseded by D657 (no daily retry; an owner "try again" tap instead, C3). C-5 done in C2 (strict exact-key reading, plain integers, 0–2 links, a bad link dropped). C-1 and C-4 move to the picture recipe batch; C-2 to C3.

## Media cards C2 (format 31, mock text routes, 2026-12-18; for C3)
- C2-1 (MUST before switch-on, D654): the list pass runs from the Hero screen and the test hook only (Hobbies Test); with paid routes it moves to the worker path, with the owner's "try again" tap for a FAILED/CANCELLED list (D657, `TextQueue.requeue`).
- C2-2 (display): a "may contain spoilers" gate for the backs of non-spoiler cards (D656 shows their reason at once).
- C2-3 (phone look): the card back dialog (tier, reason, links) is not opened by the emulator section; a phone check.
- C2-4 (money, with D653): a mock list never refuses; a real refusal ends the title with a refusal marker until the owner's tap. Size the envelope for 2 questions × 2 tries per title.
- C2-5 (with C3's "try again" tap): a refusal marker (a bad answer, a changed title, a refused install) ends the title; the tap must also clear the marker and plan a NEW ordinal (`requeue` takes only FAILED/CANCELLED jobs, so a READY-but-refused list needs its own path).
- C2-6 (D657 record, review C2): FAILED/CANCELLED lives only in the text queue file (a cache, trimmed at 400 jobs) and the markers in `noBackupFilesDir`; if both are lost a job cancelled before it was sent could be asked again without a tap. Keep a small durable "ended" record before switch-on.
- C2-7 (Hobbies Test): `runOnce` with the media-list sink also answers `cardlist` test jobs of other hooks (P5-PICB2) if the Hero screen is open during that section; give the sink an owner check (`ml:`/`mc:` of this hero) before C3.
- C2-9 (rare, money): tidying can make a name empty or make two names the recipe saw as different equal ("a repeated card"); that paid list ends with a marker. Check repeats on the raw names, or have the recipe refuse what the phone would.
- **(C3a, D659, 2026-12-18: blockers 1–5 done mock-only: ended record, frozen brief file, `PAID_APPROVED` gate + owner tap, plans bound to the expected history (dispatch was already generation-bound), expired copy = failed + tap. C2-1 → foreground only; C2-5 → the tap requeues a refused READY answer; C2-7 → `runOnce(only)`.)** **PRE-PAID-SWITCH BLOCKERS (ChatGPT C2 closeout, 2026-12-18; none built now, production stays mock-only and off):** (1) a durable ended-request history (C2-6), (2) recovery of the original frozen brief when the queue file is lost or trimmed, (3) an explicit owner paid authorization per new ask (D657 tap; C2-1, C2-5), (4) dispatch bound to the save's restore generation as well as its history, (5) an expired server copy on redelivery (after 30 days) handled as a final, owner-visible end, never a new paid ask.
- C3a-1 (rare): an ended record whose queue file was lost has no job to ask again, so "Try again" shows the title but can't re-ask it (no money is spent). Before C3b: let the tap plan from the frozen brief file with the next ordinal the journal allows. **Done in C3b-1 (2026-12-18):** the tap plans the frozen brief as ordinal 1 again (same key: the journal hands back what it already has for free); each later tap moves one ordinal on. Known limits (reviews 9.2/9.2): a title whose earlier ordinals all ended may need one extra tap per ended ordinal (a replay of what the journal holds is free; a try that never reached the journal is bought then, once, on the tap; never bought twice); a title with no brief file (started before C3a) stays listed but its tap asks nothing (no money). Untested: a sent-and-failed request replayed after a lost queue (covered by the journal's key rules; add a mock test with the picture recipe batch).
- C2-8 (M3 detail): the title and media re-check reads the title list just before the guarded install, not under the store's lock (Room and the hero store are separate); a title deleted in that gap leaves a frozen list for a missing id (harmless: no title, no step, no reward; part A's cleanup rules apply).
- C2-10 (full-run fix 2026-12-18, reviews 9.3/9.2): the emulator run switches the Hero screen's automatic list pass off (flag file `no_backup/media-lists-auto-off`, `MediaListJobs.autoOff`, Hobbies Test only), so the automatic trigger itself (Hero.kt `LaunchedEffect`) is no longer exercised on the emulator; MEDIA-C covers the pass logic by hook. Optional: MEDIA-C removes the flag, opens the Hero tab once on its own title, then writes it back.
- C2-11 (test fixture, LOW): `OldFileFixture` takes media cards back for files below format 30, but still leaves collection marks (format 29+) and ascension marks (format 32+) on the hero and media card backs for a format-30 target; a future shard order putting P6-09/P6-11 before P4-12/P5-08a/P5-11 would bring back the same kind of refusal. Strip them the app's way (collection marks may carry claims) when that happens. Fixture test covers earned cards only (not drops/buys or heroEdit combined).

## P6-11b (ascension marks, backup format 32, 2026-12-18; D685-D687)
- P6-11b-1: the ascension monuments as village places `bld:mon-asc-<n>` (world catalog rule on held ranks, a monument look); today they are drawn in the Overview ranks card only. After the world switch-on batch merges (no parallel catalog edits).
- P6-11b-2: web (and Claude) display of the held rank from the online hero row (`stable.ascend`, read only, rule 6): with P7-06 wave C.
- P6-11b-4: an ascension look variant through the wardrobe (design §4 "look variant", paid art via gateway + G07): not built (D685 scope); with the paid-art work.
- P6-11b-5 (verify N1, LOW): a mark stamped at the mark-clock floor (later than the real clock after a clock or zone change) gets no Undo straight away, and Undo may appear once real time passes it; looks only (the rank can be taken again). Fix: measure Undo on the other marks' clock or word the message.
- P6-11b-6 (verify N2, LOW): the ranks card's remembered token can stay stale after a restore that produces an identical hero (taps fail safe as BLOCKED until the hero changes). Fix: also key on the restore guard / replacement generation (same pattern in HeroCreatorUi).
- P6-11b-7 (ChatGPT F04, LOW): a clock rolled back into an Undo window that had already passed can reopen Undo until real time passes it again; looks only.
- P6-11b-8 (ChatGPT F05, LOW): at the 60-mark limit the "Undo is possible for 10 minutes" / "take it again any time" wording can promise an action that is no longer offered; reword for the full list.
- P6-11b-3: owner phone look (relaxed session): Settings › Home & moments › Ascension ranks on; Hero › Overview › Ascension ranks card (only from hobby level 30, so on the real hero later).

## P6-01b paid story writer (2026-12-18, D695-D699; for the D248 pilot and the switch-on)
- MUST before any paid story send: the D248 pilot envelope card (D699): amount, request count, the lab route approved for the pilot only; the pilot measures real input/output/latency and re-sizes `openai-lab-text-story` (now 20,000 in / 8,000 out, guessed) and decides its free-refusal list (empty now).
- MUST before the real app writes paid stories: ~~a lab or app runner for the pilot~~ (lab runner built 2026-12-18, D702, lab PR), the real app's text queue (`Generation.text` is null outside Hobbies Test), an app route on the app account with its own price card, and the switch-on card.
- Hero and companion names in the prose (D695 sends none); a choice for a later story-format change.
- The gateway's answer check does not repeat the phone's content-word and spoiler checks: a draft refused only on the phone ends that beat's paid route (fail closed). Measure the rate in the pilot.
- **DONE 2026-12-18 (D700: `Story.choose` + `prepare` cancels; the choice screen itself still to come).** Review A-3 / B-F4 (with the choice screen): wire `PaidStoryWriter.cancelNodes` next to `StoryEngine.chooseStored`; let `prepare` also cancel never-sent story jobs whose node is gone or CANCELLED (a stale read before a restore can plan one); they stay PLANNED and count toward the queue's 400-job limit until then.
- **DONE 2026-12-18 (D700, `reports/P6-01b_pilot_ready.md`).** ChatGPT closeout F04 (MUST before the pilot / any paid send): re-check the ticket right before the dispatch (OPEN, recorded in this phone's try list, node still PLANNED with no `src` and not refused, same save generation), coordinated with branch cancellation (wire `cancelNodes` next to `chooseStored`, the A-3/B-F4 row above), so a choice between the pass and the send can't let a cancelled beat's request go out.
- **DONE 2026-12-18 (D701).** ChatGPT closeout F05 (MUST before the pilot / any paid send): verify the privacy provenance of the fact wording sent in the brief (`f1`..`f6`): show it holds only story canon the engine wrote (no title name, hero/companion name, personality text, private record or user-typed text), with a test over the real fact sources; decide B-F6 below with it.
- **DECIDED 2026-12-18 (D703: only a v1 canon version is sent; a foreshadowed truth never).** Review B-F6 (for the owner's pilot card / ChatGPT): the brief sends each cited fact's FIRST non-draft version, which can be canon text of a beat nobody has read yet (a foreshadowed truth). It leaves the phone only to the writer (story text, no private data), but it is wider than "visible canon" in D246's wording; the phone's spoiler check still guards the reader.
- **P6-01b pilot-ready (2026-12-18, D700–D703):** (1) After the pilot run: Claude decrypts the drafts and runs them through the phone's `DraftCheck` (content words, spoiler wall) in a local test, to measure the phone-only refusal rate the gateway can't see; (2) the sizing card re-sizes `openai-lab-text-story` (text_in / text_out from the measured maxima), decides its free-refusal list and confirms D664/D668 for story; (3) `Story.choose` has no screen yet (FQ09 choice screen); (4) a choice waits for a running pass to end (at most the pass's current request), acceptable for an owner tap; (5) planner facts reach the writer as one fixed sentence, so main beats citing them give the writer little to go on: judge in the pilot. (6) Review A-M1/B-L3: a never-sent request whose beat now asks another question (a writer fact's beat revised, or a job queued by an older Hobbies Test build with the old `Side tale <id>` wording) is cancelled and its ticket closed; the queue then refuses a new brief for the same entitlement, so that beat stays with the local writer (no money; Hobbies Test only; a choice for the switch-on: re-plan under a new ordinal on an owner tap, or leave it). For a phone test, clear Hobbies Test's text queue first (`test_p601a store:paid:forget`). (7) Review A-L4/B-L4: WRITER provenance is read from story.db itself, so a hand-edited story file with a forged `src` and STORED ticket would pass; a per-fact-version source job would close it (save-format change). (8) Review A-L2: a SENT story job whose beat was cancelled stays as the journal answers it (prepare no longer re-cancels it every pass). (9) Review B-L5: with 1 attempt a key, a try the gateway released before sending still counts: the pilot then stops (fails closed) and a part 2 needs a new variant.
## P6-12a (Phase 6 polish part a, 2026-12-18; D710-D712)
- P6-12a-1 (LOW, for P7-10): the museum (`hall`) has no Continue bar, so +1 is one Back away instead of on the screen (the village views have it). A look choice for the integrated polish pass.
- **DONE in P6-12b (D713) for the year lanterns; VaultReveal/CinematicPlayer accepted as short presentations, no change:** P6-12a-2 (LOW, review B F7, pre-existing): the Year in review lantern loop (`YearReviewScreen.kt`) wakes on every vsync (no frame sleep) and does not follow battery mode; VaultReveal/CinematicPlayer are short uncapped presentations. Cap with `SceneMotion.frameDue(…, PowerSave.fps)` + `frameSleepMs` in P6-12b or P7-10.


## P7-09f rest of the security pass (2026-12-18, D715-D719)
| Source | Item | Target | Status |
|---|---|---|---|
| P7-09f D716 | Vendor the pinned Supabase library into `web/` so the web policy can allow scripts from the site only; needs the browser test's stand-in route (`supabase/tests/`) and a CI provenance check against the npm package (`.github/`), both owner-merged | owner-merged follow-up before the web goes live (P7-13) | Open |
| Bug Check dry run (private notes) | A small connector error-text hardening item (details in the owner's private notes) | `supabase/functions/hobbies-mcp`, owner deploy (rule 8) | Open |
| P7-09 PRIV-8 | Connector secret accepted in the address path may reach request logs: prefer the header, then rotate | owner (live Supabase, rule 8) | Open |
| P7-09f D717 | The tile's locked line refreshes when Quick Settings opens; unlocking with the panel already open keeps "Unlock to see the title" until it opens again (fails private) | P7-10 polish | Open (info) |
| P7-09f review A F3 | Positive emulator check that a real "One moment" widget's set-up screen still opens (bind one through the lab host, start set-up, expect it resumed) | P7-09 proper / P7-12 | Open |
| P7-09f review B F4 | Browser-test case for the web link wiring (stand-in `setSession` returning another user; refused link never reaches it); `supabase/tests` is owner-merged | with the D716 vendoring follow-up | Open |
| P7-09f review B F5 / A F5 | Narrow `connect-src` to the site and the configured Supabase host; after the next web deploy, sign in, +1 and open a cover with the browser console open (no policy errors from the real library) | P7-13 web deploy check | Open |
| P7-09f review A F4 / B F6 | Tile label keeps the moment emoji and "+1 chapter" while locked (no title; matches the owner pick). A signed-in browser opening its own link is told to sign out first (harmless wording) | P7-10 polish | Open (info) |
| P7-09f fix check A | If the local sign-out after a wrong-account answer fails on the network, the stored session stays until the next sign-out (needs the server to answer for an account other than its own verified token: practically unreachable); other open tabs of the web app hear the library's SIGNED_IN before the account check | with the D716 follow-up | Open (info) |

## P6-01b D704 story route sizing, review lows, 2026-12-18 (before the paid story writer is switched on)
- The story prompt still allows prose up to 12,000 characters and 12 panels, more than 3,000 output tokens can hold: a model that writes very long is cut off (a billed failed try, at most 2 a beat, about $0.046). Tighten the prompt's length limit (promptVersion bump, same limits in DraftCheck) before switch-on; the pilot's largest beat was 818 tokens.
- The adapter's byte check leaves out the provider's own per-request overhead (message framing, rendered schema). Story keeps ~770 bytes of headroom; a future no-search route sized close to its own request should keep a fixed margin (for example `text_in - 500`). Input above `text_in` is booked at the long-context rate and freezes the journal (fails safe, never under-books).

## P7-04c (hero sync, phone half, 2026-12-18)

| ID | Finding | Sev | Where next |
|---|---|---|---|
| P7-04c-1 | Write answers (`SyncEngine.results()`) are still read loosely (missing kind/id skipped, missing rev 0); they answer this phone's own writes. Make them as strict as pulled rows. | L | P7-09: done in P7-09 part 2 (D773) |
| P7-04c-2 | Tests: no test drives the `readAll` older-row/stall refusal, and none checks that an unchanged held-back hero makes no recovery copy (fix check nits). | L | next sync batch |
| P7-04c-3 | A refused `merge` of the current pick (ACTIVE) is resent every sync, as before P7-04c (the server only applies the two-picks rule to non-merge writes; the phone skips remembering every ACTIVE refusal to stay safe). | L | next sync batch |
| P7-04c-4 | ChatGPT closeout check N3: a refusal is also forgotten when its row is skipped for another reason this round (set aside, deleted online, session of a set-aside title); when the row comes back it is sent once more and the "refused" note may show again. Noise only. | L | next sync batch |
| P7-04c-5 | ChatGPT closeout check N4 (older): while a half-finished recovery waits (needs "recovery" + barrier), the card still says "this phone is empty"; the action (Use my online profile) is right, the wording isn't. | L | visual/UX cleanup pass |

## P7-06 C1 (hero display rows, 2026-12-19)

| ID | Finding | Sev | Where next |
|---|---|---|---|
| P7-06C1-1 | First contact writes the display rows twice (the first hero write raises the generation, then view and today are refreshed once): P7-04a behaviour, now with two rows. | L | next sync batch |
| P7-06C1-2 | Expedition state, ranks (Hobbies Test only) and card holo/set progress are not in the display rows; add a section version when C3 needs them. | L | C3 |
| P7-06C1-3 | **CLOSED 2026-12-19 (ChatGPT closeout F03, D764):** largest whole sections left out until it fits; a core over the cap = no view, hero still sent. Review A-F7: the 256 KB trim shortens only the long lists (events, won fights, runs, companions, goals); a view made big by owned cards, open fights, quest slots or companion life lists stays over the target (the server sets no row limit). | L | C3 |
| P7-06C1-4 | Review B-F3: the hero row's summary (and the view's core numbers) is worked out from its own history read (`cloudJson` -> `hero(st)`), not the snapshot the today row uses; display only, same as `cloudExact` before. | L | next sync batch |
| P7-06C1-5 | **CLOSED 2026-12-19 (ChatGPT closeout F04, D764):** display rows the strict reader would refuse (incl. non-finite numbers) are not sent; the hero is. Review B-F5: a non-finite number (NaN/Infinity) in a display row would make the whole atomic write invalid JSON and hold the hero back (the same risk already exists for the hero row's own doubles); drop such a display row before sending. | L | P7-09 |
| P7-06C1-6 | Review A-F10: when today's content can't be built (an error, or unpaid events the real round never pays) the snapshot and hero are worked out again every sync (key not recorded); add backoff or a one-time note. | L | next sync batch |
| P7-06C1-7 | Review B-F1: the real `AndroidLocalSave.heroTodayKey` wiring is not run on a device (its pure part `HeroToday.keyText` is tested input by input); add KEY_SAME / KEY_PAUSE lines to the P7-06 hook. | L | next sync batch (phone hook work; was C2, moved by D767 note in reports/P7-06_C2.md) |

## P7-06 C2 (web Hero tab, 2026-12-19)
| ID | Finding | Sev | Target |
|---|---|---|---|
| P7-06C2-1 | JavaScript reads `2.0` as `2`, so a whole-number field written as `2.0` passes the web reader but not the phone's; the phone never writes one (kotlinx writes whole numbers without a fraction). Same in the connector copy (C4); known limit. | L | P7-13 |
| P7-06C2-2 | The head is asked again for every live `rpg` row while the page is open (one small extra read per hero sync); the one-read server function (P7-04b) removes it. | L | P7-13 |
| P7-06C2-3 | **CLOSED 2026-12-19 (C4, D768):** `PHONE_KINDS` recognised by `web/ids.js` / `ids.ts`, never made off the phone, checked against `Ids.kt`. | L | C4 |
| P7-06C2-4 | The today row holds total XP and what is left to the next level, not the within-level pair the phone's bar uses; the web says "N XP to Level L+1" without a bar (review M2). A `numbers` v2 with `xpThisLevel`/`xpForNext` lets the web draw the phone's bar. | L | next sync batch |
| P7-06C2-5 | The page doesn't redraw by itself at 04:00 (game-day change): an open page keeps showing yesterday's row as today's until any re-render or reload (review L5). | L | P7-13 |
| P7-06C2-6 | A failed head re-read on a live `rpg` row sets the head to unknown, so the page shows "updating" until the next successful read (fails safe; review L6). | L | P7-13 |
| P7-06C2-7 | **CLOSED 2026-12-19 (C4):** `day()` uses `setUTCFullYear`, so 4-digit years below 100 read like the phone. Was: `day()` accepts years below 100 the way the phone's `LocalDate.parse` does not need to (4-digit years only are written); review L7. | L | C4 (same port) |
| P7-06C2-8 | Offline: no "offline" label on the Hero tab, the last read stays (review F6); the "older app" wording also shows for a view v3 (newer phone) where "update this page" fits better (F6); the state line is `role=status` and is re-announced on every re-render (F7). | L | P7-13 |

## P7-06 C4 (Claude hero tools, 2026-12-19)
| ID | Finding | Sev | Target |
|---|---|---|---|
| P7-06C4-1 | The connector reads head, view and today, then the hero row last (review B-F5: revisions only rise, so a display row is judged against a hero row at least as new; no mix of an older hero with newer rows); still separate reads, so a race can show "updating" once. `hobbies_hero_read` (P7-04b draft) removes it. | L | P7-13 |
| P7-06C4-2 | `get_collection` and `get_title_history` show only the view's newest 50 wins/runs (`more` counts); older ones stay on the phone. | L | — |
| P7-06C4-3 | ChatGPT closeout 9.2 ACCEPT residual (F02, LOW): `safeText` covers the free-text fields (words, summary text, next-reward line, game master line, boss name); `heroClass`, a companion's `plan`, a run's `progress` and a set's `slug` are passed as the readers give them, so a malformed row could carry private text there. Future connector hardening: check those against the phone's fixed values or pass them through `safeText`. | L | connector hardening (later) |

## Phase 6 audit (ChatGPT 8.6, accepted with conditions, 2026-12-19; F02 CLOSED by the ChatGPT focused review 9.5 (PR 258, D713); F01 CLOSED: seven-shard full run 50470263752 on fb14b26b all green, 2,908 checks, P6-12b §5.1)
| Source | Item | Target | Status |
|---|---|---|---|
| Phase 6 audit F03 (MEDIUM) | A custom bedtime before 21:00 is not respected the same way across character talk, the world and the reveal (check each against the user's own bedtime start, not a fixed hour) | P7-10 polish (before release) | Open |
| Phase 6 audit F04 (MEDIUM) | A reveal that is already open must calm down at once when driving, quiet hours or the motion setting change (today it reads them when it opens) | P7-10 polish (before release) | Open |
| Phase 6 audit F05 (LOW) | Mark the stored story → reveal binding and the village monuments as PARTIAL in the seam table (I08/I09) until their consumers are live in the real app | P7-10 / next seam table | Open |
| Phase 6 audit F06 (LOW) | A precise test that a hidden living scene draws no frames (today: background ticks vs a foreground control window) and a short note on what a visible idle scene still draws | P7-10 | Open |
| F02 review (LOW) | Crafting marks `x:<event>#<card>` are not read by `HeroIdRefs` (they name surprise events, not titles; add a rule if an event id ever names a title) | When crafting ids change | Open |
| F02 review (LOW) | Optional sanity cap: a crafted backup naming a number near `Ids.PHONE_END` could push the restored floor there and use up the phone band (refuse a floor far above the restored table) | Ultimate Bug Check | Open |


## P7-09g (P7-09 proper part 1, 2026-12-19, D770-D772)
| Source | Item | Target | Status |
|---|---|---|---|
| review B (A11Y-8) | Whether TalkBack announces the banner's polite live region on its first appearance is unproven (Compose may not announce a node's first appearance); owner TalkBack phone step, else announce explicitly | P7-09 part 2 / owner phone | Open |
| review A2 (BAT-12) | Below Android 13 a listener switched off while bound stays bound (inert) until its next connect (BAT-12 itself moved to P7-09 part 2: `sync/` needs ChatGPT) | Known limit | Open (info) |
| review A3 (BAT-3) | A stay longer than ~90 min with patchy accuracy gets readings every 30 min (fewer chances to confirm) | Known limit (D771) | Open (info) |
| P7-09M | +1 on a 20,000-log library waits ~0.5 s for its reward round (PERF-2) | P7-11 | Known limit (D773): hooks and emulator sections read rewards right after a +1; normal library +1 = 183 ms |
| P7-09h closeout verify | A live join that never gets any reply has no timeout (connected socket, `live=false`); the Phoenix server always replies | P7-11 | Open (low) |
| P7-09h closeout verify | Before Android 13, Listen switched off and on again within one playing stretch records that whole stretch, including the off time | P7-11 | Open (low) |
| P7-09h review B L3 | A token refresh answered 408/429 shows "can't be reached" and writes a sign-in CrashLog note instead of the offline text (no sign-out; backs off 30 s … 30 min) | P7-11 | Open (low) |
| P7-09M | Two Library and two Hero clickable nodes are small or unlabelled in the dump; name them (print bounds) and fix | P7-09 part 2 | Open |
| D771 | Sync items BAT-7, BAT-8, PERF-4a, PERF-8a, token refresh 408/429 sign-out (DEFERRED L643), loose write answers (P7-04c-1) | P7-09 part 2 (ChatGPT) | Done in part 2 (D773) except PERF-8a: known limit, P7-11 |

### Hero scene blank square fix (owner screenshot 2026-12-19, D318 display guard; reviews 9.2 / 9.1)
| Source | Item | Target | Status |
|---|---|---|---|
| Review A-F2 / B-F6 (LOW) | The hero creator's preview scene and identity/wardrobe thumbnails (`HeroCreatorUi` `IdentityImage`, `HeroCreator.bitmap`) still show the mock's opaque square in Hobbies Test; apply the same cut-out rule there if rule 30 should cover thumbnails | P7-10 polish | Open |
| Review B-F2 (LOW) | The scene check uses `Bitmap.hasAlpha()` (format can hold transparency); an RGBA picture with an opaque background would still pass. Imports already check the corners; a display-side corner check would match them | P7-10 polish | Open |

## P7-04b hosted staging rehearsal (2026-12-19, D780)
| Source | Item | Target | Status |
|---|---|---|---|
| hosted Security Advisor | `hobbies_caller(uuid)` is reachable over `/rest/v1/rpc/` by signed-in users (it only returns their own id or refuses); revoke EXECUTE from `authenticated`/`anon` in a later migration (the other `hobbies_*` functions call it as definer). Low. | before or at P7-13 L2 | OPEN |
| hosted Security Advisor | Leaked-password protection is off by default on a new project; the apps sign in by e-mail link, so optional. Owner may switch it on for the live project at L3. | P7-13 owner settings | OPEN |
| staging scope | Not covered on staging: e-mail-link mail delivery, Realtime delivery, the real web page and the real `hobbies-mcp`/`hobbies-pair` deployments (covered by Node/DB CI jobs and the L3 live checks). | P7-13 L3 checks | OPEN |

### Phase 7 audit closeout (ChatGPT 8.5 accepted with conditions, 2026-12-19; D782–D784)
| Source | Item | Target | Status |
|---|---|---|---|
| Audit F03 (Phase 6 F03) | Custom bedtime window consistent everywhere it is read | Phase 8 | Open |
| Audit F03 (Phase 6 F04) | Calm mode applies at once when driving, quiet hours or reduced motion change (no wait for the next minute tick) | Phase 8 | Open |
| Audit F03 (P7-09M) | Four small or unlabelled nodes: Hero "+1" ~46 px, Hero "Lively" pill, Library "Paused" pill, unlabelled Library card-sized view | Phase 8 | Open |
| Audit F03 (A11Y-8) | TalkBack reads the still loot/streak banner on its first appearance (owner phone step) | Phase 8 | Open |
| Audit F03 (Phase 6 F06) | Hidden-scene rendering checks (scenes drawn while hidden) | Phase 8 | Open |
| Audit F04 | Malformed `operations` / `privateBox` backup sections (`BackupFormat.kt:298–299, 402–403`) refused whole, save untouched | Ultimate Bug Check | Open (registered in RELEASE_GATE) |
| Audit F04 | Extreme ID-floor values (near Long max, negative, mixed) through restore and sync | Ultimate Bug Check | Open (registered in RELEASE_GATE) |
| Audit F02 note | `web/imports.js` reads the import time as a JS number: exact up to 2^53 ms (year 287,000); a marker beyond that is still valid but compared approximately | — | Known limit |
| Audit F02 review (A/B 9.3) | Shared import fixture edges not yet in `import-parity.json` (log exactly at the import time, 0-minute/0-unit log after it, `importBase` without `importId`, v1 marker, imported finish reopened ON_HOLD); reviewers probed all five and the web matches Android | Next touch of the fixture | Open |
| Audit F02 review | Android quirk copied faithfully by web: an imported finish reopened by hand (not FINISHED, `finishedAt` still at or before the import) counts as a stats finish (`Wellbeing.kt:69`); arguably against D720 | Ultimate Bug Check (decide) | Open |
| Audit F02 review | Web `isImported` reads top-level keys only; Android also matches nested `extra` keys. Same result today because `CloudRows.kt` writes extra keys to the row's top level | — | Known limit |
| P8-W1-B1a review (A F5 / B F6) | Back from a Home "Up next" queue tap returns to the start tab when it isn't Home (existing `library(m)` pops to the start destination) | Wave 1 Batch 10 | Open |
| P8-B1a-SANCT review (B F6) | Large density with a banner can push the in-panel boss below the dock (reachable by scrolling) | B2a or Wave 1 Batch 10 | Open |
| P8-B1a-SANCT review (B F10) | Status-bar legibility over the window checked on one sky only; check dawn/day on the phone | Owner phone check | Open |
| P8-B1a-SANCT review (B F8) | Due ritual card now sits after Welcome / next reward / Habits / village (still above Other moments) | B2a | Closed in round 2 (F10: ritual before the moments, optional cards last) |
| P8-B1a-R2 review (A F3) | At 1.5x text the window draws ~117 dp, below the 1.3x band (120-144) | Art Director round 2 | Open |
| P8-B1a-R2 review (B F4) | Opening Today folds the window, so the fraction chip moves up under the finger | Art Director round 2 (taste) | Open |
| P8-B1a-R2 (F03) | Global bottom-navigation labels at 2x text (e.g. Settings) are not part of this Home round | Wave 1 Batch 10 | Open |
| P8-B1a-R3 (F16) | What now sheet: lead with the recommended title and Start; filters as a refinement | Later Phase 8 batch (registered only) | Open |
| P8-B1a-R3 (F17) | Confirmation/Undo lane: the light snackbar covers the queue after +1 | B2a | Open |
| P8-B1a-R3 review (B F5) | Compact rows still say "Episode 1 of 2 tonight" (focus/large cards say "1 of 2 tonight") | Art Director round 3 (taste) | Open |
| P8-B1a-R3 review (B F6) | The narrow-timer fold is instant: on a 360 dp phone starting/saving a timer moves the focus card by the window height | Art Director round 3 (taste) | Open |
| P8-B1a-R3 review (A F7) | Capture: test_ui "set:" resets every display setting not named (old behaviour), so motion steps end on defaults | p8-capture tooling | Open |
| P8-B1b review (A F4) | Default accent "Twilight violet" is #CE9AF5 on the phone; web (look.js, style.css) and the connector (look.ts) still draw #A78BFA for the same synced choice | Web look batch (look.ts needs an owner-approved deploy, rule 8) | Open |
| P8-B1b review (A F5) | Two docks (village + tabs): if the village dock wrote last and leaves, `dockRestId`/`dockTimerId` reset while the tab dock still shows; the panel can show a duplicate +1/timer until a key changes (never a missing one; existed for the timer since Wave 1) | Wave 1 Batch 10 | Open |
| P8-B1b review (A F6) | When the dock steps aside (keyboard, Hide for today) the panel's +1/timer return one frame later (LaunchedEffect) | none (accepted) | Open (info) |
| P8-B1b review (B F5) | "Make it one line" at the top of Home: the one-line bar is redundant with the focus panel and hides, so the bar looks gone (the panel has +1 and timer) | Art Director B1b (taste) | Open |
| P8-B1b review (B F8) | In "Your order" the Home dock always carries the focus title; the What-now pick's "Continue in <app>" stays on Hero, What now? and the card's app button | none (owner-approved design) | Open (info) |
| P8-B1b | Compact rows: 48 dp Up next targets keep a row near 107 dp (about -14%, not the -25-35% asked); further height needs the queue line beside the position or smaller targets | Art Director B1b | Open |
| P8-B1b (smoke c7aec3a) | W1-B1A "Up next opens the moment's queue" failed once on the 320x640 dp smoke emulator (411 dp captures open the queue from the panel and a row) | Full run after the Wave 1 redesigns (D790) | Open |
| P8-B2a review (B F4) | A newer +1 dismisses the older lane at once; if that newer +1 then ends in a question (caught up / looks done / refused), no lane is left (the older save stays; Undo through the title's details) | none (accepted) | Open (info) |
| P8-B2a review (B F6) | Fade-through: a predictive Back swipe shows the destination only after the first 40 % of the transition (no early peek) | Wave 1 Batch 10 (motion pass) | Open |
| P8-B2a review (B F7) | Lane lines are read as two TalkBack nodes; merge the text column so they are read together | Wave 1 Batch 10 (a11y pass) | Open |
| P8-B2a (capture 1321) | The hit animation was not seen on the 1321 recording (HP changed, no light/recoil/figure); rewired to an explicit hit event in b57fc7f9 + logcat `P8Hit`; not re-captured (owner stopped screenshots 2026-12-21 15:25 UTC) | Owner phone check / full run after the redesigns (D790) | Open |
| P8-B2a F17 | +1 then Undo restores titles and history exactly but leaves the hero's `stable.sinceChest`, `stable.surpriseDays`, `stable.xp` changed (reward round after Undo); whether they should return is a reward-rule question (rule 5) | Own decision (owner) | Open |
| P8-F1 review (A F5) | New-skin corners reach Material shapes and `Radius` only; ~50 literal `RoundedCornerShape(20/14/12.dp)` in `ui/` keep the current look's corners | P1 / screen-family batches (D811) | Open |
| P8-F1 review (A F4) | The switch check runs on a save without paid claims (CLAIMED 0 → 0); the "no file written" check (hero file included) is what proves no reward changes | Full run after the redesigns (D790), on a hero with claims | Open (info) |
| P8-F1 final review (A m1/B M2) | F1-SKIN parity asserts the density override applied but not the size override, and nothing checks after the loop that both are reset | Next change to `0820-F1-SKIN.sh` | Open |
| P8-F1 final review (A m2/B M1) | Duplicate skin-chip filter in `sk_actions` (second copy is dead code) | Next change to `0820-F1-SKIN.sh` | Open |
| P8-F1 final review (A m3/m5, B M4) | Parity view is wide (Home takes its wide layout); a list longer than the enlarged view would be cut again; normal-size skin rendering is covered by the D790 light checks and Art Director captures, not by parity | P1 / screen-family captures | Open (info) |
| P8-F1 final review (A m4) | `W`/`H` come from the current `wm size`; an override left by an earlier section would be doubled (reset follows) | Next change to `0820-F1-SKIN.sh` | Open (info) |
| P8-F1 final review (B M3) | Negative control proves `diff` sees a removed line, not that `sk_actions` sees a removed element | Next change to `0820-F1-SKIN.sh` | Open (info) |
| P8-P1 round 2 (A N2) | Arena: a no-picture stand-in can touch a two-line boss name with its fight line | Tier 1 detail pass | Open |
| P8-P1 round 2 (B N1) | Archipelago at 320 dp: the picked island's larger label can cover part of a neighbouring island | Tier 1 detail pass | Open |
| P8-P1 round 2 (B N2) | Moment places report focusable=false (clear-and-set semantics); TalkBack and keys still reach them | Tier 1 detail pass | Open |
| P8-P1 round 2 (B N3) | Arena Hero rail shortcuts (Bosses/Quests/Skills) not tapped on the device | Next change to `0830-P1-SKIN.sh` | Open |
| P8-P1 round 2 (A N4) | P1-SKIN: "fully on screen" uses a 30 px height floor; `p1_tap_top` assumes the node top is above the dock | Next change to `0830-P1-SKIN.sh` | Open (info) |
| P8-P1 round 2 (A N5) | `SkinArt` cache holds 16 of 19 pictures; skins can evict each other's plates (stand-ins show meanwhile) | Next skins art batch | Open (info) |
| P8-P1 round 2 (A N3) | The skin pictures (~0.8 MB) also ship in the real app's APK, unused until the gate | FQ01 release check | Open (info) |
| P8-P1 look fixes (A F1) | Archipelago: lifting the picked island (zIndex) also gives it taps where island boxes overlap; at S26 width a label can still sit under a neighbouring island | Tier 1 detail pass | Label part fixed (D824: labels in a top layer); overlapping tap areas stay open |
| P8-P1 look fixes (B 1) | Hero stand-in crop uses `offset`, which mirrors in right-to-left languages (use `absoluteOffset`) | Next change to `Hero.kt` skin frame | Fixed (D824) |
| P8-P1 look fixes (B 2-4) | Nits: FAB skin test via `SkinType.current`, repeated 380 dp threshold, no end-of-section `wm` reset in P1-SKIN | Next change to these files | Open (info) |
| P8-P1 last pass (D824) | Skin Hero still mode shows only backdrop + still hero: the new-weapon fly-in (still marked seen), rank aura, home and damaged home picture (the text line stays), time-of-day sky, low-HP look, completed-set frame, companion in the scene and the living motion show only in the scene view; the scene/companion test pickers do nothing there; the hidden scene picture is still rendered (wasted work); SkinArt cache 16 now holds more pictures | Hero rig batch (Wave 1 Hero family) | Open |
| P8-P1 last pass (D824) | Still Knight has two looks (level < 10 / 10+); gear tiers and wardrobe are not reflected until the Knight rig | Hero rig batch | Open |
| P8-P1 last pass (D824) | Label layer: labels can overlap each other at narrow widths, and a label lying over a neighbour island sends its tap to that island; Orbit/Archipelago backdrop crop and figure size to check on the S26 pictures | Tier 1 Home/Hero family batch | Open |
| P8-P1 look round 2 (D826) | Package B: Library spacing, Discover/Museum consolidation, richer per-skin differentiation of shared screens | Package B | Open |
| P8-P1 look round 2 (D826) | Orbit Library decorative arc may cross the header controls | Package B | Open |
| P8 big test part 1 (D863) | `rememberHomeBoss` keeps the previous place's boss (name, TalkBack, tap target) until the new one is worked out after a place tap; a fast tap can open the old boss (reviews A7/B5) | Part 2 | Fixed D864 |
| P8 big test part 1 (D863) | After "Back to the current look", a tab with a saved Mythic sub-page can reopen it without the tab bar (Back recovers; Hobbies Test only) (review A6) | Part 2 | Fixed D864 |
| P8 big test part 1 (D863) | Arena `silhouetteLight`: stage-sized Offscreen layer redrawn per frame; `travelBorder`/`orbits` allocate Paths per frame (A5/B2/B6) | Part 2 perf | travelBorder fixed D864; silhouetteLight layer kept (needed for the mask); orbits Paths open |
| P8 big test part 1 (D863) | Hobbies Test card preview (TestCards) is ON by default and hides crafting for preview cards; no guard test that its pref stays out of backups (B4) | Mythic thread | Open |
| P8 big test part 1 (D863) | 0 % bars lost their sliver in the current look too (D826 applied app-wide); titleboss pack re-pin (D824) not named in the P1 report's scope (B8/A8) | Owner/report | Open |
| P8 big test part 1 (D863) | Small-test APK minify uses `-dontwarn **`/`-ignorewarnings`: run `[small-test]` smoke before handing one out (A9) | Each small build | Open |
| P8 Motion VI.2 (D875) | Archipelago water is local motion only (sun glitter, swell highlights); the reference's per-pixel swell, tide foam round each island and sun-slope glints are not drawn | Later look round | Open |
| P8 Motion VI.2 (D875) | Page-turn sheet without the warm paper tint on partly transparent edges; petals/leaves as ellipses, not the notched petal shape | Later look round | Open |
| P8 Motion VI.2 (D875) | Device evidence: frame pacing, memory and battery of the VI.2 Homes on the phone (local captures only so far) | Owner phone test / big test | Open |
| P8 Boss Motion 03 (D880) | The active boss view and the encounter circle keep their still pictures; only the three skin Homes animate (one player per boss) | Later look round | Open |
| P8 Boss Motion 03 (D883) | Calm plays no ending (the still swaps); Archipelago shows no ending when the finished title has no next boss (the card leaves with it) | Later look round | Open |
| P8 Boss Motion 03 (D881) | Endings and sparks are drawn on a grid of at most 3/4 of the reference frame, so the effect particles are the kit's design but not pixel-identical to its 768 x 960 pass; Bedtime titles show no hits or ending | Later look round | Open |
| P8 Boss Motion 03 (review) | Shake offsets are read during composition in Arena/Archipelago (the stage recomposes during a shake); Calm hit moves the idle phase | Performance pass | Open |
| P8 Boss Motion 03 (D882) | No genuinely unseen compatible boss painting was available: reuse is proven only with the kit's cross-art fixture (style 5 painting 3 on template 5 pose 2, preflight) and mismatch cases | When new boss art is authorised | Open |
| P8 Boss Motion 03 (D881) | Device evidence: frame time, memory and battery of the CPU actor on the phone (local captures only so far) | Owner phone test / big test | Open |
| Bug hunt (owner decision) | Kobo switched back on with no current pick: if the archived pick was finished or moved to Someday while Kobo was off, Up next returns with no ACTIVE title (MomentSwitch.restore). Proposed: promote the front of Up next. Shared reconcile contract + golden fixture | Owner decision | Done (D965, owner 2026-12-24) |
| Bug hunt (owner decision) | Phone timers have no upper limit: a forgotten timer logs 24 h+ as one session (stats, minutesLeft, quests). Proposed: ask "Save X h?" above ~6 h and refuse > 24 h (built as D966 on the phone's Stop path only, not in the shared rule) | Owner decision | Done (D966, owner 2026-12-24) |
| Bug hunt (owner decision) | Settings > Backup history lists only daily/before-restore/sign-in/import/recover copies; the automatic safety copies before rollouts (before-p6xx-, before-history-import-) can't be restored from the app. Proposed: list any before-<tag>- copy (backups UI) | Owner decision (backups) | Done (D967, owner 2026-12-24) |
| Bug hunt (D921 review) | DND after restart guesses the night from the hour (07:00-18:59 = end now); an early bedtime before 19:00 or a phone off all day can end DND too early/late. Better: store when DND was switched on | Later polish | Open |
| Bug hunt (D923 review) | The 12.5 s widget Undo refresh runs in the app process; if Android stops it right after a notification/tile +1, the pill stays until the next widget update (old limit too) | Later polish | Open |
| Bug hunt (D924 review) | Detail and Mythic Detail Start timer give no feedback when the start is refused (no wrong message either) | Restyle screens | Open |
| Bug hunt (review) | Several new fixes are proven by source-text checks (D920, D922, D923, D926, D928, D929); runtime proof comes from the core emulator set and MYTHIC-FIX only | Ultimate Bug Check | Open |
| P8 animations (D942) | Ambient VI.2 lights could draw at 60 fps on a 120 Hz screen (about half the light work) but move slightly less fluidly: owner taste call | Owner option | Open |
| P8 animations (D942) | Boss Motion on the GPU (`Canvas.drawVertices` + `BitmapShader`, as D932 plans) would cost far less CPU but is not pixel-identical (no depth buffer, other filtering): needs a look check | With the Blender build | Open |
| P8 animations (D942) | Companions still throws away about 100 KB per frame (layered pet art); caching it needs its own picture check | Later speed pass | Open |
| P8 animations (D941) | Phone frame time, heat and battery of the animated looks are not measured (host and emulator numbers only) | Ultimate Bug Check | Open |
| P8 done card (D992) | Fold the same save's big moments (level-up, rare find) into the done card itself instead of playing them after it; needs the vault's shown-marks from the card (D254 path), so its own review | Later polish | Open |
| P8 done card (D990) | Companion pet beside the hero on the card | Blender build (D930-D936) | Open |
| P8 done card (D990) | Notification-shade Stop and widget Save still give the toast (no app screen to show the card on) | Owner option | Open |
| P8 done card (review) | Turning the phone while the card plays starts its show again (the rewards are unchanged; only the animation repeats) | Later polish | Open |
| Quiet titles (D983 review) | A screen rotation while "Still into it?" is open closes it, and that quiet stretch counts as asked (no repeat, but the question is lost) | Later polish | Open |
| Quiet titles (D983 review) | A finish recap that arrives after "Still into it?" opened can stack over it (same as the older prompts) | Later polish | Open |
| Quiet titles (D983 review) | First run after the update: a title resumed from Someday shortly before, with old progress and an old start date, is asked about at once; an unreadable memory file starts over (asks again) | Known limit | Open |
| P8 widgets/web (D945-D950, review 2) | `web/style.css` skin styling uses `color-mix()`: browsers older than ~2023 drop the scene, veil and borders (page stays readable) | Later polish pass | Open |
| P8 widgets/web (D945-D950, review 2) | `HeroWidget`/`HeroSceneWidget` `Framed(...)`: clickable now before cornerRadius/background; expected no visible or tap difference, traceability only | Later polish pass | Open |
| Bug hunt choices (D966 review) | Repository.stopTimer (expected/24 h branches), discardTimer and Timer.begin CHECK_FIRST are guarded by source checks and one ProgressOps behaviour test, not by Repository-level behaviour tests; small wording nits (deleted title says "a title"/"already stopped"; after CHECK_FIRST the new timer needs a second tap) | Later polish | Open |
| D968 review (A1/B3) | The start-up look-up budget is checked between titles, so one look-up already running can add up to ~36 s (search + details, 8 s connect / 10 s read each); a hard cap needs interruptible network calls | Later polish | Done (D968: each look-up gets only the time left; one that runs over is abandoned and writes nothing) |
| D968 review (B1/A2) | The one-time cover fill is marked done only after a full pass; on a phone with many titles that never match it spends up to 12 s at every start (random order, so every title is reached). Consider remembering tried titles | Later polish | Open (low) |
| D968 review (A3/B2) | Seed titles left without a cover after a future seed bump on a phone whose one-time fill is done wait for "Find info" (no automatic retry) | Next seed bump | Open (low) |
| D967 review (A1) | Backup history shows the newest 4 copies first; after a rollout up to ~3 "Before an update or a big change" copies per tag can push the daily copies behind "Show all", and they look alike (only the date differs). Add the step name or group them | Later polish | Open (low) |
| D970 review (F3/L1) | "How far?" checks the title and then saves in two steps, so a linked-app sync landing in that split second is not seen (a plain +1 has the same gap). Fix: pass the expected progress into `addProgress` and compare it inside the lock | Next change to addProgress | Open (low) |
| D1054 review (B-M3) | Story pages: timer-only progress (audiobook minutes left, game hours against an estimated length) does not move the percentage page grid, because the story frontier is in chapters/percent. Use `Progress.fraction` for a time-based grid, or fall back to session pages when the position stays still | Story pictures batch (D518) or the real-app switch-on | Open (low) |
| D1054 review (A-F5) | Story pages are written 3 ahead also for finished titles that can earn no more; once the paid writer is on, plan page nodes only for open runs up to earned + horizon, so no money goes to pages that can never unlock | D518 / G07 paid writer batch | Open (must before paid page writing) |
| D1054 review (B-L1/L3) | PAGES device check: count the first going title's own pages (opening page, a 10 % step) and run an Undo on the device; reader order by unlock time instead of pages first, if the owner prefers | Next story batch | Open (low) |
| D1054 review round 2 (A-L1/B-L-a, B-L-b, A-L3, B-L-c) | Story pages: owed titles still wait behind 6 active titles for a planning slot (plan owed titles outside MAX_TITLES); a fresh known-length run with 3+ logs before its first pass, and run 2+ of an imported title, start the grid where the story first sees it (pass 'already paging by sessions' from the state, `imported && run == 1`); the empty-reader text assumes the engine clock is on | Next story batch | Open (low) |
