# Hobbies — rules for every change

A personal Android hobby tracker (`app/`), a web version (`web/`) and a Supabase backend (`supabase/`).
The full plan lives in [`master-kit/`](master-kit/README.md): roadmap, requirements, decisions, batch prompts and reports.
For work on a roadmap batch, also read `master-kit/CLAUDE.md`, the live register [`master-kit/EXECUTION_ORDER.md`](master-kit/EXECUTION_ORDER.md) (the only place that says which batch is authorized) and that batch's just-in-time prompt. Since 2026-12-07 the plan is **Master Kit v1.1** (P4-01 … P7-13; index in [`master-kit/v1.1/`](master-kit/v1.1/README.md), full text in the owner's private Drive kit). The old prompts `master-kit/prompts/B26.md`–`B49.md` are **historical: do not execute**.

## Releasing
0. **Public repository.** `enmaar/hobbies-app` is public (free CI). Everything pushed here is visible to anyone: never commit keys, passwords, tokens, real saves or personal data. The old private repository `enmaar/Hobby-Tracker` is archived history only.
1. **Merging into `main` is a production release.** `.github/workflows/build.yml` publishes `Hobbies.apk` to the `latest` release, and the app's "Check for update" button installs it. Never merge without the owner's explicit approval (the owner says "merge").
2. Unit tests must pass before anything is published. Never skip, disable or weaken a test to get green.
3. Test on **Hobbies Test** (the debug build: package `com.hobbies.tracker.test`, own test signing key, no online profile, no update button, no background reminders or backups). It installs next to the real app and never touches its data. Never install a test build over the real app, and never reset or uninstall the real app.

## Testing policy (permanent; D32, amended by the owner 2026-12-01)
Supersedes all earlier conflicting testing instructions.
- Classify every implementation batch as **RISKY** or **LOW-RISK** (in its report).
  - **RISKY:** batches that affect save data, backup/restore, migrations, synchronization, updates, releases or signing.
  - **LOW-RISK:** all other batches.
- Run the unit tests on every change.
- RISKY batches get **one targeted emulator check** at the end of each batch, on its final code.
- LOW-RISK batches may be grouped in sets of 3–5, with **one combined targeted emulator check** at the end of the group.
- Every targeted emulator run includes the relevant batch checks plus the short **core set**: (1) installation, (2) update over the previous build, (3) app startup, (4) a +1 action, (5) a backup and restore round trip.
- Unreliable emulator taps are fixed or replaced by reliable equivalent checks (for example the Hobbies Test-only test hooks); redundant flaky actions are removed instead of re-running them. Meaningful regression coverage is kept.
- If a closeout changes no application code, the last successful emulator evidence stays valid and is not re-run.
- **Ultimate Bug Check** before any production release (see `master-kit/RELEASE_GATE.md`): all unit tests, the full emulator regression suite, every earlier batch's phone checklist, an upgrade from the current real app using an isolated copy of the owner's real save (never connected to live sync), verification of migration, progression, inventories, rewards, backups, restore, sync and signing, a final owner phone test, and the owner's explicit approval.
- All existing backup, save-data protection, documentation and owner-approval safeguards stay in force.

## Data and rewards
4. Never re-key or mass-migrate existing item or log IDs. New kinds of records may get new ID schemes.
5. Rewards are derived from history and paid once per stable event ID (`RpgState.claimed`). Any change to how XP, quests, loot or surprises are calculated must keep claimed IDs and apply only from a "from" timestamp (like `surprisesFrom`), so old history never pays out again or gets taken away.
6. The phone is the only writer of the hero (`rpg_state.json`, cloud row `rpg/hero`). Web and Claude only read it. Never round-trip the hero JSON through JavaScript (its `seed` is a 64-bit number).
7. Room schema changes need a version bump, a migration and the exported schema in `app/schemas/`.
8. No changes to the live Supabase project (schema, functions, data) without the owner's explicit approval.

## Secrets and privacy
9. Never create a new production signing key: a different key can't update the app on the phone. (One owner-approved exception, D71, 2026-12-04: this public repository `enmaar/hobbies-app` uses a new key because the old one was in the old private repository's history. Don't change it again.) Hobbies Test is signed only with its own test key (`app/hobbies-test.keystore`), never with the production key. Never print or copy signing passwords, API keys, tokens or personal data into reports, logs, commits or comments.
   Since B05a the production key file and its password exist only as GitHub repository secrets (`HOBBIES_KEYSTORE_BASE64`, `HOBBIES_SIGNING_PASSWORD`); there is no fallback in the code. Missing or wrong secrets stop the build (fail closed), and CI compares the real app with the pinned production certificate (`PROD_CERT` in `build.yml`). Development branches don't use the production key unless a commit message contains `[signing-check]`. Keys and tokens on the phone live only in the `secrets` store, which every backup leaves out; error texts pass through `system/Redact.kt`.

## Development process (owner, 2026-12-01; permanent)
- **Shorter prompts.** Batch prompts list only what is new or specific to the batch; the permanent rules live in these repo docs and are not repeated.
- **Review policy (owner, 2026-12-05, D73; replaces the 9.5 rule):** a batch that scores **9.0 or higher** is accepted, unless a finding is a data-loss, corruption, update, restore or signing risk; only such a finding (or a missing required check) gets a closeout. Every other finding goes to the deferred register [`master-kit/DEFERRED.md`](master-kit/DEFERRED.md) instead of a new round. **At most 2 review rounds** per batch; **LOW-RISK batches get 1 round** (accept, or accept with a short fix list Claude applies without another review). Deferred findings are kept in that one file only, for the post-Phase-3 roadmap rethink.
- **Limited repeat phone testing:** one owner phone test per batch; repeated in a closeout only when visible behaviour or save/sync logic changed.
- **Phase handover files:** `master-kit/CHATGPT_HANDOVER.md` (copy in the project files) is the source of truth for a fresh reviewer chat. Claude updates it after every accepted batch (status table, decisions, blockers); the owner starts a new reviewer chat per phase with it.
- Each batch still delivers: `reports/Bxx.md`, a short ChatGPT review prompt, owner phone steps when there is a test APK, and updated ROADMAP / REQUIREMENTS / DECISIONS / DEVELOPMENT_LOG / RELEASE_GATE.

## Style
10. Keep the dark, cozy look, the moments (one active title each, plus Up next; five on by default, Kobo can be switched on in Settings and its history always stays; D100, owner 2026-12-07), the painted hero art and calm behaviour in the car and at bedtime.
11. Edge-to-edge scrolling on Home and Hero is intentional (D57, owner 2026-12-02): content may scroll behind the Android status bar. Don't add an opaque status-bar background or change the scrolling insets to prevent it, and don't report it as a defect.

## Master Kit v1.1 execution rules (owner, 2026-12-07; adds to the rules above, replaces none)
12. **Branches.** `integration` is the long-lived work branch (from build 228). Batch work runs on `claude/**` branches started from it and returns by an owner-merged pull request into `integration` ("fold into integration"). `main` stays untouched until the one final production release (FQ01); "merge" in rule 1 always means `main`. No manual `workflow_dispatch` runs unless the owner explicitly asks for one.
13. **Staged gates.** One owner-authorized batch at a time (recorded in `master-kit/EXECUTION_ORDER.md`; after P4-02 acceptance, rule 18 allows owner-authorized groups and parallel work); every gate G01–G27 is OPEN until actual evidence and owner approval. DESIGN batches are read-only: no code, fixtures, builds, tests or spending.
14. **Money.** No AI or provider spending without an owner-approved G07 envelope. Every paid request, retry, background job and fallback goes through one financial gateway backed by the non-rewindable journal (C02); a game restore never rewinds spending. Widgets never trigger paid generation. Budget policy BUD-01 authorizes nothing by itself.
15. **Acceptance safeguard.** D32 and D73 stay. No batch is accepted with an open critical financial, privacy or security failure, or a data-loss, corruption, update, restore or signing risk, whatever the score. Static test counts are not executed tests; no runtime proof is marked done without executed evidence.
16. **Privacy in this public repository.** Habit features (prayer, fitness) and their generic code may be public. Never commit original questionnaire answers, sensitive prompt wording, actual routines or times, private records, real saves, credentials, screenshots or identifying owner details. FQ05, G09 and C04 protections are unchanged. Privacy-check every commit.
17. **Specification access.** The full v1.1 specification is the private Drive kit; check the files a batch uses against `master-kit/v1.1/MANIFEST.tsv`. If a required specification cannot be read or its hash differs, stop and ask the owner.
18. **Fast plan (D99 / AM-08, owner 2026-12-07; effective only after P4-02 is accepted).** LOW-RISK batches may be grouped 3–5 for one independent review and one targeted emulator check (each keeps its own acceptance criteria); LOW-RISK designs need owner approval only. Up to three explicitly authorized batches may run in parallel when dependencies are accepted and code, state, contracts and test environments don't conflict; never two RISKY batches touching persistence at once, and shared financial, privacy, security, migration, reward, sync and release contracts change one at a time. Separate branches and workspaces; integrate accepted batches one by one in dependency order and refresh affected evidence. One combined Hobbies Test APK and phone checklist where practical; individual evidence stays mandatory. Before each parallel group, give the owner a table: batch IDs, dependencies, risk, shared-contract conflicts, integration order. D32, D73, D71, D85, all gates, C01–C11, the amendments, the B04b blocker and the Ultimate Bug Check stay binding; RISKY batches keep individual review and emulator/core checks; reclassify at once if critical scope appears. The 20–25-day target never overrides evidence, dependencies or approvals, and the decision authorizes no batch, spending or release.
