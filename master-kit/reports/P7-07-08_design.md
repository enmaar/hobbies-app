# P7-07 + P7-08 design: widget themes and portable history import/export (early, paper only)

**Status:** EARLY DESIGN (paper only). **P7-08 parts superseded by [`P7-08_design.md`](P7-08_design.md) (2026-12-15; D350–D355 replace D284/D285).**, written 2026-12-15 by the roadmap planning thread; picks marked (D198) were made
by Claude under the owner's standing D198 rule and can be changed by the owner before the build. Build needs the
dependencies integrated and its own GO (D198: approval of this plan = build GO after the batch before it merged).
**Gates:** P7-07 G06, G15, G18; P7-08 G08, G09, G20, G24. All OPEN.
**Contracts:** P7-07 C01, C09, C11 (CACHED-CONTENT READER; AM-02: widgets never trigger paid generation);
P7-08 C01, C02, C03, C11 (CACHED-CONTENT READER).
**I-rows:** I12 (P7-07 consumer of scene manifest + streak tier), I11 (P7-08 consumer of wire/asset manifest).
**Inherited cases:** P7-07 B31-T04, B41-T04, B46-T01, B46-T02, B46-T03; P7-08 B47-T01, B47-T02, B47-T03.
**Kit files read** (Drive, sha256 equal to MANIFEST): `prompts/P7-07.md`, `P7-08.md`, `DECISIONS_AND_GATES.md`,
`specs/AUDIT_CORRECTIVE_CONTRACTS.md`, `specs/ANDROID_UX_AND_QUALITY.md`, `registers/INTEGRATION_ACTIVATION.md`,
`registers/ORIGINAL_ACCEPTANCE_CASES.md`.
**D-numbers:** D282–D285. **Kept as two separate builds:** they share no code or screens.

## 1. Goal
**P7-07:** give the existing Glance widgets four styles (Cozy dark, Glass, Minimal, Cover), sizes and per-widget
settings, a hero-only scene with day/night, streak tiers and a safe one-tap +1/Undo, and update all progress wording in
widgets and notifications together. **P7-08:** import past history from other services with a preview and no reward
flood, and add a portable export (readable JSON/CSV plus an asset pack) that is separate from the exact Hobbies backup.

## 2. What exists today
- Widgets (Glance): `widget/HeroWidget.kt`, `HobbyWidget.kt`, `MoreWidgets.kt` (`NowWidget`, `MomentWidget`,
  `StreakWidget`), `BlockerWidget.kt`, shared `WidgetData.kt`, `WidgetUi.kt`. D14: extend the hero widget, no duplicate surface.
- Streak tier producer `streakTier {tier, days, version}` for the widget snapshot is designed in P5-03 (I12), not built
  yet (not in code); scene manifest is P6-05.
- Notification texts: `system/Notifier.kt`; quiet hours `system/QuietHours.kt`; car/bedtime D187/D188.
- Backup: `backup/BackupFormat.kt` (format 16 on `integration`, 17 after P5-02b), `Backups.kt`, `RestoreEngine.kt`;
  pictures `pictures/LibraryManifest.kt`, `PictureBackup.kt` (P4-11/12); private box `privatebox/*` (P4-12b).
- Share-link parsing for Goodreads/MAL/AniList/Steam ids: `net/ShareLinks.kt`; Steam playtime via Web API: `sync/Sync.kt`.
- Media types: audiobook, manga, e-book, game, anime, series (`data/Model.kt`); **no film type**.
- Kill rewards need logged progress (`rpg/RpgEngine.kt:376`), so a finished title without logs pays no kill. **But XP
  also counts unlogged progress** ("progress from before the app": `Rpg.legacyMinutes`, `RpgEngine.kt:293-303`, added in
  `StableRewards.credited`, `StableRewards.kt:347`), stat points use the same minutes, and B21 writes a run-1 record for any
  finished title it first sees (`rpg/Runs.kt:15-16`).
- Deferred: "two `hobbies-pictures` folders" (P4-12a B-L2b) and "readable private export with owner controls" (P4-12b L6) → P7-08.

## 3. Design
**P7-07 widgets.** One style setting per widget instance, kept in Glance's per-instance state (device-local, D282); the
app-wide *default* style for new widgets rides P7-08's backup bump. Styles reuse `ui/theme/Theme.kt` colours; Glass and
Cover are drawn from cached bitmaps capped in size (Binder limit) with a flat fallback. Hero scene widget: shows the
cached P6-05 scene for the time of day, tap opens Hero; when the scene is missing it keeps the last safe picture or the
painted default (I12). Streak tier from the snapshot; unknown version → plain day count. One-tap +1 and Undo reuse the
existing log path (same op id rules), disabled in the car moment and hidden while driving; Kobo off → no Kobo widget
content. Updates: on log, on hour change for day/night, at most every 30 min otherwise; no network, no generation.
Wording: one shared text table for widgets and notifications ("12 of 40 chapters", "about 3 h left (estimated)",
"measured by Steam"), privacy-safe (no prayer or habit names, no spoilers past canon).
**P7-08 import.** Sources by supported export files only: Goodreads CSV, MyAnimeList XML (anime + manga), Steam via the
existing Web API (owned games + total playtime, no dated sessions). Letterboxd exports films, which the app does not track:
documented unsupported unless D285 adds a film type (B47-T03). Flow: pick file → parse offline → preview table (new,
matches, conflicts, unsupported rows with reasons) → manual mapping for unclear rows → owner confirms → one transaction.
Dedupe by (source, externalId), then normalised title + type; conflicts never overwrite existing progress.
Imported titles become normal items (Finished / Someday / On hold, rating, dates, progress) **with no sessions**, so no
log-derived quest, surprise or kill can pay. Because XP also pays unlogged progress (§2), the import first writes an XP
baseline into the hero's XP book (`StableRewards.xp`: `hiMin` = the imported title's legacy minutes, no XP added; the
book is in the hero, so it survives backup, restore and "use online"), then the titles; only progress above the baseline
pays later (rule 5 "from" point, claimed ids untouched). Stat points exclude the baselined minutes the same way, and B21
run records for imported finishes are history marked "imported" with no trophy reward. Baseline first, titles second:
a crash in between leaves only a harmless baseline. An import batch id `imp_<32 hex>` (D128 minted; `imp` is already a registered kind) is stored
with the created item ids and each one's fingerprint at import in an import ledger; "Undo this import" removes only
titles whose fingerprint is unchanged (touched ones stay, with a note); their baselines stay (harmless). Past completion is shown as "imported", never as a session or a streak day.
Large files stream in chunks; cancel leaves nothing written. Sync: created titles go out through the existing create
path in bounded outbox batches.
**P7-08 export.** (1) *Portable export* `hobbies-portable` v1: JSON with titles, sessions, ratings, dates, progress, tags,
plus readable CSV per type; no credentials, no secrets store, no hero seed. (2) *Asset pack*: owned pictures/manga/novel
assets with the P4-11 manifest and checksums; restorable on a new device. Exact restore stays the Hobbies backup; the
private box and the financial journal keep their own recovery (P4-12b, C02) and are not in the readable export unless
D285 says so. Interrupted export leaves no half file (temp file + rename).
**Backup format (D284).** P7-08 bumps the backup format once (number set at build time) to carry the import ledger, the
default widget style, and optionally the P7-01/02 phone-only files (D271). Older apps refuse the newer format (existing
rule). Automatic backup before the bump. **Money:** none (reader only).

## 4. Build split and risk
| Part | What | Risk (D144) | Review | Owner stop |
|---|---|---|---|---|
| P7-07 | Widget styles, sizes, hero scene, tiers, wording table | LOW-RISK | 2 internal | D283 taste card (G06); physical widget + accessibility test; measured background (C09) |
| P7-08 | Import (preview, ledger, undo), portable export, asset pack, format bump | **RISKY** (new backup format) | 2 internal + ChatGPT (save format, IDs) | D285 card; owner phone test; isolated new-device restore |
Not combined: no shared code. P7-07 may be combined with the P7-02 build only if both are still open (shared wording table).

## 5. Acceptance criteria and evidence
1. Launcher sizes, resize, two instances with different styles, tap deep links (B46-T01).
2. Time-of-day change, offline refresh, restored app prefs, low memory, bitmap payload under the cap (B46-T02, B41-T04).
3. Measured update count over 24 h in the C09 window; same wording in widget and notification (B46-T03, B31-T04).
4. +1/Undo from a widget equals in-app +1/Undo; car/driving/Kobo off/quiet behave as specified; no paid dispatch (static + runtime).
5. Import fixtures: malformed, duplicate, missing dates, same title from two providers (B47-T01).
6. Large file, cancel, undo import, export → reimport gives exact totals; after import XP, level, stats, gold, claims,
   quests, surprises and trophies are unchanged (only baseline entries added), incl. a Steam title with 500 h imported;
   a real log after import pays only its own minutes (B47-T02).
7. Unsupported providers documented; no scraping (B47-T03).
8. Portable export opens in a plain JSON/CSV reader; asset pack checksum-restores on an isolated new device; interrupted export leaves nothing.
9. Format bump: old formats still restore exactly; older app refuses the new one; automatic backup before upgrade.
Emulator sections `[smoke-only:P7-07]`, `[smoke-only:P7-08]` (core set includes backup/restore round trip).

## 6. Decisions
| D | Question | Pick | Type |
|---|---|---|---|
| D282 | Where widget style lives | Per widget instance (device-local Glance state); app-wide default carried by P7-08's backup bump | small (picked under D198) |
| D283 | Widget styles and default look | **A (recommended): Cozy dark default; Glass, Minimal, Cover opt-in; hero scene shows the painted art with day/night.** B: Cover default. C: only Cozy dark + Minimal. Final pick on phone mockups (G06) | OWNER CARD: taste |
| D284 | Import and format mechanics | Imported titles without sessions, `imp_` ledger + undo, one backup-format bump in P7-08 | small (picked under D198) |
| D285 | Import scope and what the readable export may contain | **A (recommended): Goodreads, MAL, Steam; Letterboxd documented unsupported; private box and finance never in the readable export.** B: add a film type for Letterboxd (bigger scope). C: allow a readable private export behind an extra confirmation | OWNER CARD: privacy / scope |

## 7. Traceability
| Prompt clause / case / row | Section |
|---|---|
| P7-07 styles, sizes, hero scene, streak tiers, one-tap | §3 P7-07, AC1, AC4 |
| P7-07 bitmap/Binder, update budget, device-local vs portable | §3, D282, AC2, AC3 |
| P7-07 notification + widget wording, measured/estimated labels, privacy | §3 Wording, AC3 |
| P7-08 providers, preview/dedupe/mapping, no reward flood | §3 import, AC5, AC6 |
| P7-08 portable JSON/CSV, asset export, exact restore distinct, no credentials | §3 export, AC8 |
| P7-08 dry-run, owner-confirmed merge, rollback, cancel, large file | §3, AC6 |
| I11 / I12 | §3, AC2, AC8 |

**Depends on unwritten designs:** P6-05 scene manifest (assumed cached per time of day with a version), P6-08
(assumed it defines collection assets in the P4-11 manifest), P5-05 wardrobe (hero widget shows equipped look if listed
in the hero), P7-06 (P7-08 dependency, in `P7-04-06_design.md`).

## 8. Design check
One independent reviewer (fresh context, code + kit checked) 2026-12-15: 3 findings (H1/M0/L2); all taken:
F1 (High) "no sessions = no reward" was false: XP and stats pay unlogged progress (`legacyMinutes`) and B21 writes run
records for finished titles, so a Steam/MAL import would flood XP; XP-book baseline written first, stats/trophies excluded,
AC6 tightened (§2, §3, §5); F2 undo "untouched since" had no test: fingerprint per item in the ledger (§3);
F3 `streakTier` was listed as existing code: marked designed-only (§2).
