# P7-01 + P7-02 design: discovery, ranked recommendations and gentle rituals (early, paper only)

**Status:** EARLY DESIGN (paper only), written 2026-12-15 by the roadmap planning thread; picks marked (D198) were made
by Claude under the owner's standing D198 rule and can be changed by the owner before the build. Build needs the
dependencies integrated and its own GO (D198: approval of this plan = build GO after the batch before it merged).
**Gates:** G09 (privacy), G23 (discovery data/sources/feedback and reminder frequency + C09 harness), G15 (P7-02 quiet
display). All OPEN. G07 (spending envelope) for the paid part of P7-01 only.
**Contracts:** P7-01 C01, C02, C06, C11 (AM-02: P7-01 is a PAID CONSUMER, I14); P7-02 C01, C06, C09, C11 (NON-CONSUMER).
**I-rows:** I13 (consumer of verified outcome/habit/metadata projections), I14 (P7-01 only).
**Inherited cases:** no primary cases; supporting clauses of B28, B29, B31, B42, B45, B46 (crosswalk) are reported per clause.
**Kit files read** (Drive, sha256 equal to MANIFEST): `prompts/P7-01.md`, `prompts/P7-02.md`, `DECISIONS_AND_GATES.md`,
`specs/AUDIT_CORRECTIVE_CONTRACTS.md`, `specs/ANDROID_UX_AND_QUALITY.md`, `registers/INTEGRATION_ACTIVATION.md`,
`registers/ORIGINAL_ACCEPTANCE_CASES.md`. Not read: `specs/AI_GENERATION_AND_BUDGET.md`, `specs/BEHAVIORAL_DESIGN_BIBLE.md`
(the build must read and hash them first; rule 17).
**D-numbers:** D270–D274.

## 1. Goal
Two calm helpers on top of what already ranks today. **P7-01:** a separate Discover list of new games, manga, anime,
series and audiobooks with real (verified) ratings, one-line reasons and like/dislike feedback, a ranked top 10 per
category, one tap to Someday; never added to Up next by itself. **P7-02:** user-chosen rituals ("a chapter after
dinner") with explainable, rare, opt-in nudges, a forgiving return and a tiny "minimum adventure" that still counts as
real activity; no guilt, nothing in the car, nothing at bedtime, no queue changes.

## 2. What exists today
- Moment ranker: `data/Suggest.kt` (habit by hour/weekday, clock fallback, P4-03 eligible set) and `data/WhatNow.kt`
  (B22 D75/D76: ranks current picks only, plain reasons, car never a candidate).
- Outcome learning and honest stats: `data/ScrollLearning.kt` + `system/ScrollCatches.kt` (B23 D78, phone-only file),
  `data/Wellbeing.kt` (B24 D81–D83), `system/WeekGoals.kt` (phone-only weekly goal, no reward).
- Metadata and honest ranking: `net/Metadata.kt`, `net/LinkLookup.kt`, `net/Lengths.kt` (P4-04, D112 clear-match rule).
- Notifications: `system/Notifier.kt` (channels incl. silent drive-end, releases at most once a day), `system/QuietHours.kt`
  (21:00–04:00 calm), `system/ReleaseAlerts.kt` (B25 D90 digest, phone-only); prayer reminders `prayer/PrayerReminders.kt` (D166).
- Paid path: `generation/GenGateway.kt`, `GenQueue.kt` (P4-13a, D154 journal). Kobo eligibility D103/D104.
- Deferred to P7-02: DEFERRED "Review A F2 / B F2 (rest)" (reminder "already shown/armed" kept in memory only).

## 3. Design
**Discovery records (P7-01).** Candidates come only from sources that return real ids and ratings (AniList, RAWG/IGDB
with the owner's key, Open Library/Google Books, the existing metadata sources). A candidate key has the D128 derived
shape `disc:<source>:<part>`, so a refresh never duplicates it; `<part>` is the source id when it already fits
`[a-z0-9-]`, else the first 16 hex of its SHA-256 (Google Books / Open Library ids are mixed case); the exact source id is
kept in its own field. `disc` and `rit` keys stay local to the phone-only files (never on the wire, not added to
`Ids.KINDS`), so P7-01/02 touch no IDs (rule 19/28); if P7-08 carries these files into the backup it registers them. No source answer = no candidate (never an invented title
or score); the rating shows its source and count, "no rating" when absent. Ranking = the P4-04 honest score plus the
owner's explicit feedback (like / dislike + reason chips "too long", "not my genre", "already know it"); a dislike
hides that candidate and lowers its tags. Top 5–20 per category, default 10. Disabled Kobo: e-books are not discovered
while Kobo is off (D103). "What now" and the current picks are untouched.
**Add.** One tap "Someday" creates a normal title through the existing item write path (wire v1 create, existing id
allocator); a preview sheet first; never Up next, never a current pick.
**Rituals (P7-02).** A ritual = moment + chosen days + a time window + optional place context (home / not driving),
minted key `rit_<32 hex>` (local, see above). The nudge is explainable ("You chose: manga after dinner"), at most one ritual nudge a day,
per-ritual opt-out, auto-pause after 3 ignored nudges with a one-line "paused, turn back on any time". Minimum adventure
= the smallest real step of the current pick (one chapter, one episode, 10 minutes timed); it counts only when it is
actually logged. No XP, quest or reward is added by P7-02; existing rewards still come only from real logs (rule 5
unchanged, no "from" timestamp needed). Forgiving return: after a gap the nudge offers the smallest step, never a streak
warning. Suggestions are kept in a saved state so rotation or process death shows the same suggestion.
**Storage (D271).** Discovery cache + feedback (`files/discovery.json`) and rituals (`files/rituals.json`) are phone-only
atomic files like D78/D83/D90: not in Hobbies backups, not synced, not in Android backup. Losing them resets taste
learning and rituals only. P7-08's planned backup-format bump may carry rituals and feedback later (§6 of P7-07-08).
**Background (C09).** One daily WorkManager job for discovery refresh (free sources only) and exact-ish alarms for
ritual windows, re-armed at boot and after restore; "already shown" saved before posting (fixes the deferred F2 row).
Hobbies Test keeps no background reminders: proof uses the test hooks plus one owner-approved time-limited physical switch.
**Calm.** Nothing while driving (silent channel, retried after the drive like B25), nothing in quiet hours or after
bedtime (D188: waits until morning), no sound; notification text never names private habits.
**Privacy and money (D272 card).** Free local path first: ranking and reasons are built on the phone from metadata
(templated reasons). AI-written reasons or AI discovery, if approved, are on-demand text jobs through the one gateway
and journal (AM-02, C02), counted in the monthly cap, mock provider in Hobbies Test; the prompt holds only titles, tags
and the like/dislike reasons, never prayer, fitness, places, times, scroll data or notes. Offline / cap reached: the
list shows the last cached result with "offline" or "monthly AI limit reached", never empty fake items.

## 4. Build split and risk
| Part | What | Risk (D144) | Review | Owner stop |
|---|---|---|---|---|
| P7-01 | Discover list, sources, feedback, Someday add, free reasons; gateway hook behind the D272 switch | LOW-RISK (no format/migration) | 2 internal | D272 card; G23 approval; G07 only if paid part is on |
| P7-02 | Rituals, nudges, minimum adventure, scheduler, cleanup | LOW-RISK | 2 internal | D274 card; G23; time-limited physical background test |
Not combined into one build: different screens (Library/Add vs Settings/notifications) and P7-02 needs P7-01 merged
(kit dependency). One design, two builds; may stack under D199. P7-03's tiny Mihon button may ride in the P7-01 build.

## 5. Acceptance criteria and evidence
1. Every shown title and rating traces to a source answer (unit fixtures with recorded answers; a source with no rating shows "no rating").
2. Like/dislike changes the order in a deterministic unit test; dislike hides the candidate after restart.
3. Offline and cap-reached states are honest (unit + hook); no paid dispatch without the gateway (static + runtime check, I14).
4. Kobo off: no e-book candidates; What now output identical before/after the build (golden test).
5. Someday add goes through the existing write path; nothing reaches Up next or current pick.
6. Prompt payload contains only allowed fields (unit test on the built payload).
7. Ritual nudge: one a day max, opt-out, auto-pause after 3 ignores, none in car/quiet/bedtime (unit + hook).
8. Rotation and process death keep the same suggestion; denied notification permission shows an in-app card only.
9. No progress, XP or home-workout credit without a real log (reward state byte-equal in a fixture run).
10. C09: permission revoke, reboot, Doze, duplicate job and cleanup proven in the physical test window; no production notification.
Emulator sections `[smoke-only:P7-01]` and `[smoke-only:P7-02]` (core set + own section).

## 6. Decisions
| D | Question | Pick | Type |
|---|---|---|---|
| D270 | One design for P7-01/02, or two builds? | One design, two builds (different screens; P7-02 depends on P7-01) | small (picked under D198) |
| D271 | Where do discovery feedback and rituals live? | Phone-only atomic files, no backup-format change; may move into the P7-08 format later | small (picked under D198) |
| D272 | AI in discovery (money + what leaves the phone) | A: free local only. **B (recommended): free local first; AI reasons/discovery only on tap, via the gateway, in the monthly cap, prompt = titles + tags + feedback reasons only.** C: automatic weekly AI discovery within the cap | OWNER CARD: money / privacy |
| D273 | Discovery size and refresh | Top 10 per category (5–20 setting), daily free refresh, manual refresh button | small (picked under D198) |
| D274 | Ritual nudge defaults (G23 frequency) | **A (recommended): rituals off until the owner makes one; max 1 nudge a day; auto-pause after 3 ignores.** B: one daily nudge on by default. C: no notifications, in-app ritual cards only | OWNER CARD: taste. **Decided A (owner, 2026-12-16)** |

## 7. Traceability
| Prompt clause / case / row | Section |
|---|---|
| P7-01 verified ratings, no invented titles/scores | §3 Discovery records, AC1 |
| P7-01 feedback alters ranking, top 5–20 target 10 | §3, AC2, D273 |
| P7-01 offline/cap fallback, journal | §3 Privacy and money, AC3, I14 |
| P7-01 disabled Kobo, What now unchanged, user confirms adds | §3, AC4, AC5 |
| P7-02 schedules/contexts, explicit feedback, forgiving return | §3 Rituals, AC7 |
| P7-02 rotation/process death, denied permission, no false credit, no queue change | AC8, AC9, AC5 |
| P7-02 scheduler/Doze/digest/cleanup, no production notification (C09) | §3 Background, AC10 |
| I13 consumer (no fake progress, privacy separation) | §3, AC6, AC9 |
| Shared notification wording with P7-07 | P7-07-08 design §3 |

**Depends on unwritten designs:** P6-12 (Phase 6 end state; assumed no change to the ranker), P6-10 (other I13
consumer; assumed it reads the same projections without writing them). P5-05/P5-06 not used.

## 8. Design check
One independent reviewer (fresh context, code + kit checked) 2026-12-15: 1 finding (H0/M1/L0); all taken:
F1 `disc:<source>:<sourceId>` broke the D128 part charset (mixed-case book ids) and registering kinds would touch
`Ids.kt` (never-auto list, `scripts/auto-merge-check.py:33`): keys hashed to `[a-z0-9-]`, kept local, not in `Ids.KINDS` (§3).
