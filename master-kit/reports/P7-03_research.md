# P7-03 research note: what Mihon supports for another app (read-only, primary evidence)

**Status:** RESEARCH DONE 2026-12-15 (DESIGN, read-only: no app code, no builds, no tests, no spending).
**Gate:** G24 (bounded integration or fork only with evidence; otherwise an approved manual fallback). Stays OPEN until
the owner's D275 card.
**Risk (D144):** DESIGN. **Contracts:** C01, C11. NON-CONSUMER (no paid path).
**Method:** Mihon's own source code, read at a named release tag and at the current `main` head; fork manifests read
from their default branches; GitHub issue search. Nothing below is from memory; every claim names its file.

## 1. Sources checked (2026-12-15)

| What | Where | Version |
|---|---|---|
| Mihon source | `github.com/mihonapp/mihon` | release tag **v0.21.3** (`feadad5`, 2026-10-26) and `main` head `2cf5477` (2026-12-12) |
| Mihon licence | `LICENSE` | Apache 2.0 |
| Fork: Komikku | `komikku-app/komikku`, `app/src/main/AndroidManifest.xml` | default branch head `d811934`, 2026-12-15 |
| Fork: TachiyomiSY | `jobobby04/TachiyomiSY`, `app/src/main/AndroidManifest.xml` | default branch head `23cdd43`, 2026-12-15 |
| Feature requests | web search "Mihon intent add manga to library download chapter from another app feature request github" (2026-12-15); the GitHub issues API itself was not reachable from this session | 2026-12-15 |

The source manifest (`app/src/main/AndroidManifest.xml`, not the merged one) and `Constants.kt` are identical at
v0.21.3 and at `main`; every entry below exists at both. One real difference: the **link-resolving API changed** on
`main` in commit `f8d0357` ("Implement tachiyomix 1.7 source API", 2026-12-11). v0.21.3 uses
`source/online/ResolvableSource` (`getUriType` / `getManga` / `getChapter`, extensions-lib 1.5); `main` uses
`source/ResolvableSource` (`isResolvable` / `resolve`). So whether a link resolves depends on the installed extension
being built for the installed Mihon's API. v0.21.3 lines: `MainActivity` l.603–645, `DeepLinkViewModel` l.52–67. Line
numbers below are for `main` `2cf5477`.

## 2. Every way in from outside (Mihon `app/src/main/AndroidManifest.xml`)

| Entry | Component (exported) | Action / data | What Mihon does | Code |
|---|---|---|---|---|
| Launcher | `MainActivity` | `MAIN` | opens the app | manifest l.52–61 |
| Shortcut actions | `MainActivity` (explicit intent) | `eu.kanade.tachiyomi.SHOW_LIBRARY`, `SHOW_RECENTLY_UPDATED`, `SHOW_RECENTLY_READ`, `SHOW_CATALOGUES`, `EXTENSIONS`, `SHOW_DOWNLOADS` | switches to that tab (Downloads = the download queue screen). `app/src/main/shortcuts.xml` publishes only the first four as launcher shortcuts; the others work only as explicit intents | `core/common/.../Constants.kt` l.15–21; `MainActivity.handleIntentAction` l.657–671 |
| Open one manga | `MainActivity` | `eu.kanade.tachiyomi.SHOW_MANGA` + extra `manga` (Long) | opens the manga **by Mihon's own database row id** | `MainActivity` l.659–663 |
| Title search | `DeepLinkActivity` (also handled by `MainActivity` directly) | `eu.kanade.tachiyomi.SEARCH`, extras `query`, optional `filter` | **global search** across installed sources (never a link lookup) | manifest l.135–138; `MainActivity` l.688–694, l.727–729 |
| Link / text search | `DeepLinkActivity` (which only forwards to `MainActivity` with CLEAR_TOP/NEW_TASK, `DeepLinkActivity.kt` l.13–17; `MainActivity` also handles it directly) | `android.intent.action.SEARCH` (extra `query` = `SearchManager.QUERY`) or `SEND` `text/plain` (extra `android.intent.extra.TEXT`) | `DeepLinkViewModel`: takes the **first** installed source whose `ResolvableSource` says it can resolve the text; if it resolves, opens **that manga's page**, or the **reader** for a chapter link; otherwise (no match; on `main` also when the source throws, l.52) a global search with the text | manifest l.129–143; `MainActivity` l.677–686; `DeepLinkViewModel.kt` l.48–68; `DeepLinkScreen.kt` l.43–50 |
| Backup file | `MainActivity` | `VIEW` on a `.tachibk` file | opens the **Restore backup** screen; the person confirms | manifest l.85–110; `MainActivity` l.696–700 |
| Extension store | `MainActivity` | `VIEW` `mihon://extension-store`, `tachiyomi://add-repo` | adds an extension repository after confirmation | manifest l.63–83 |
| Tracker login | `TrackLoginActivity` | `VIEW` `mihon://…` / `app.mihon://…` | OAuth return for trackers (AniList, MAL, …) | manifest l.182–212 |
| Settings | `DeepLinkActivity` | `APPLICATION_PREFERENCES` | opens Settings | manifest l.144–147 |

Not exported or not usable from outside: `NotificationReceiver` (exported=false), `ExtensionInstallService`
(exported=false), the `FileProvider` (exported=false). Downloads and library updates run as WorkManager workers (only
the library's `SystemForegroundService` entry, l.232–235, which is not an API). The only exported provider is Shizuku's (extension
installs). There is **no content provider, broadcast or bound service** that lists the library, adds a manga or starts a
download.

## 3. Answers to the P7-03 questions

1. **Supported way to add a manga to the library from another app?** **No.** No action, extra, provider or broadcast
   does it. The only paths that end with a library entry are the person tapping *Add to library* on a manga page, or a
   person-confirmed backup restore.
2. **Supported way to download chapters from another app?** **No.** `SHOW_DOWNLOADS` only shows the queue screen; queueing
   happens inside Mihon (manga page, or the library's automatic download of new chapters, a Mihon setting).
3. **Open one exact manga?** Two supported ways, each with a limit:
   - `SHOW_MANGA` needs Mihon's internal row id. Hobbies can't know it (it is not in any export; backups carry
     `source` + `url`, not row ids: `data/backup/models/BackupManga.kt` ProtoNumber 1–2).
   - `ACTION_SEARCH` / `SEND` **with a source page link** opens that manga's page directly, **if** an installed extension
     implements `ResolvableSource` for that site (`source-api/.../ResolvableSource.kt`). Whether a given extension does
     is up to that extension; when none does, Mihon falls back to global search with the link text (harmless, visible).
   - Note: the `eu.kanade.tachiyomi.SEARCH` action Hobbies uses today always runs a *title* search; a link sent with it
     is not resolved. A link must go out as `ACTION_SEARCH` (or `SEND`).
   - Side effects of the link path (all inside Mihon, none by Hobbies): Mihon fetches the manga from the source, and
     for a new manga stores a row in its own database that is **not** in the library (`networkToLocalManga`); a chapter
     link also fetches the chapter list (`DeepLinkViewModel` l.59, l.64–70). When no source resolves it, the global search
     for the raw link text usually finds nothing, so the hint offers "No result? Use title search".
4. **Open the library filtered to one title?** **No supported way.** Mihon can filter its library from inside
   (`TabEvent.Library(query)` from the manga screen, `HomeScreen.kt` l.211–215, l.330, `LibraryTab.kt` l.254), but
   `SHOW_LIBRARY` carries no query. This is why Hobbies' `MihonOpener` (accessibility) types the title today. One
   supported way does reach the owner's own copy: a **resolvable link**. `networkToLocalManga` upserts on
   (`source_id`, `remote_url`) (`data/src/main/sqldelight/.../manga.sq` l.328–349), so when that manga is already in the
   library, the link opens the existing library entry. Without a link, the helper stays the only way.
5. **Progress back into Hobbies?** Through trackers only: Mihon updates AniList/MAL/Kitsu/… itself; Hobbies already reads
   AniList (`data/ConnectedApps.kt`). Mihon has no read-only progress API.
6. **Backups as a bridge?** Technically possible both ways, not recommended now:
   - *Write:* Hobbies could build a gzip-protobuf `.tachibk` with one manga (`source` id + `url`) and hand it to Mihon's
     restore screen. Needs the source id and the exact source path (Hobbies has neither), the restore UI is meant for
     whole backups, and a wrong file could touch the person's library or settings. **Rejected** (data-safety risk on
     another app's data for one tap saved).
   - *Read:* Hobbies could read Mihon's automatic backup file (owner-picked folder) to learn which titles are in the
     library and the last chapter read, offline, without AniList. Read-only and local, but it is a new data source and a
     parser for a format Mihon does not promise to keep (it keeps old ProtoNumbers, `BackupManga.kt` comments).
     **Deferred** (DEFERRED.md "P7-03 research"), not in P7-03.
7. **Forks with a supported add/download API?** **None found.** Komikku (`d811934`) and TachiyomiSY (`23cdd43`) expose
   the same actions as Mihon (`SEARCH`, `eu.kanade.tachiyomi.SEARCH`, `SEND`, `VIEW`, plus launcher/package-replaced);
   both also export `exh.ui.intercept.InterceptActivity` (Komikku manifest l.298ff), which opens http(s) links of a few
   fixed sites, like Mihon's link path. No add or download action.
   Building or maintaining a fork means a second app with its own signing and updates: out of scope; never built in
   P7-03 without a separate GO (design §3).
8. **Licence and terms.** Mihon is Apache 2.0; sending it intents is ordinary Android use and needs no licence. Hobbies
   never fetches, scrapes or stores manga source pages (extensions belong to third parties; their site terms vary), and
   P7-03 adds no network call.
9. **Feature requests.** No open or merged Mihon issue/PR adds an external add-to-library or download API (search
   2026-12-15; nearest are unrelated, e.g. #3443 metadata-only download, #3665 alternative sources).

## 4. What exists in Hobbies today (integration head `33a0de5`)

- `system/AppLinks.kt` l.60–98: `mihonIntent` sends `SHOW_RECENTLY_READ` (current pick) or `eu.kanade.tachiyomi.SEARCH`
  + `query` = title; `openMihon` sends `SHOW_LIBRARY` (CLEAR_TASK) and lets `MihonOpener` type the title when the
  scroll catcher is on; on failure it opens the app plainly. Callers: Home/moment opener (`AppLinks` l.54), the scroll
  pop-ups (`InterceptActivity` l.143, `BlockActivity` l.225).
- `system/MihonOpener.kt` (120 lines): accessibility helper that searches the *library* and taps the match. Opening
  only; it never adds or downloads.
- The package name is a setting (`mihonPackage`, `data/Prefs.kt`), so forks work the same.

## 5. Outcome for the design

The expected case holds: **no supported add/download contract exists.** P7-03 therefore follows design §3 Step 2
"No supported contract", with these precisions from this note (now in `P7-03_design.md`):
- a pasted source link goes out as `ACTION_SEARCH` with `query` = the link (not the `eu.kanade.tachiyomi.SEARCH` action),
  so Mihon opens that manga's page (reader for a chapter link) when an extension built for the installed Mihon can
  resolve it, including the owner's existing library copy;
- the title fallback keeps `eu.kanade.tachiyomi.SEARCH` + `query` (global search), and the "Recently read" / library
  paths stay as they are.

G24 disposition is the owner's D275 card (gate approval, rule 19). Recommended: **A**, supported links + manual
Add/Download in Mihon.
