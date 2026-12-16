# P7-09 pre-audit: speed, battery, accessibility and privacy (read-only)

**Status:** READ-ONLY PRE-AUDIT, 2026-12-15, on `integration` at `33a0de5`. No app code, tests, builds or emulator runs
were changed or started. This is the "Step 1 read-only profiling" input for the P7-09+P7-10 stack
([P7-09-13_plan.md](P7-09-13_plan.md) §3); it authorizes no build (the P7-09 row in `EXECUTION_ORDER.md` still needs its
dependencies integrated, the D287 card and its GO).
**Method:** static code reading of `app/src/main` (222 Kotlin files), the manifest, `res/xml`, `web/`, `supabase/functions/`,
the backup rules and every `DEFERRED.md` row aimed at P7-09 (54 lines). Four parallel read-only passes (speed, battery,
accessibility, privacy), key findings re-checked by hand at the cited lines. **Nothing here is measured:** every cost is
inferred from code. No benchmark numbers are claimed (B48-T01); §6 lists the measurements the build must take first.
**Risk rule:** every item below is LOW-RISK unless marked **RISKY child** (touches a save format, backup, migration or
private box key material: split out as `P7-09r-n` with its own GO, D144 / plan §3). Items marked **sync** get the one
external ChatGPT review (rule 19) whatever their label.

## 1. Summary

| Area | High | Medium | Low | Already good (short) |
|---|---|---|---|---|
| Security / privacy | 1 | 3 | 6 | private box off every backup; secrets and cloud stores excluded; no cleartext; no prayer/gym data in cloud, web, widgets or AI payloads; all PendingIntents immutable (one justified exception) |
| Battery | 2 | 8 | 3 | all periodic work `KEEP`; Hobbies Test schedules no background jobs; no wake locks or foreground services; prayer alarms one at a time |
| Speed | 2 | 6 | 5 | indices on items/logs; keyed lazy lists; boss and living scene worked out off the main thread; cover thumbnails size-limited |
| Accessibility | 2 | 5 | 5 | 48 dp design-system minimums; sp type ramp, font scale never clamped; palette contrast ≥ 4.9:1; all infinite motion gated on Motion level and Android "Remove animations"; only `BackHandler` used |

**Fix first (in this order):** S-1 sign-in link hardening (sync), BAT-1 endless gym retry, PERF-1 shared snapshot,
A11Y-1/A11Y-2 the +1 buttons, BAT-5/6 blocker scanning, PRIV-3 unredacted sync errors.

## 2. Prioritized fix list

### Must (P7-09 build, before P7-12)
| ID | Sev | What (evidence) | Bounded fix | Risk |
|---|---|---|---|---|
| S-1 | High | The online-profile sign-in link is accepted without proof that this phone asked for it (`cloud/CloudAuth.kt` `handleRedirect`). Details deliberately kept out of this public repo; the fixing thread reads them in the owner's private project notes (`p7-09/security-notes-PRIVATE.md`). | Accept the link only for a sign-in started on this phone, with unit tests | LOW, **sync** |
| S-2 | Med | A shortcut entry point is reachable by other apps (manifest `QuickActionActivity`). Details in the same private note. | Restrict it; smoke line that shortcuts still work | LOW |
| BAT-1 | High | Gym Close write that keeps failing re-arms every 10 min forever, and takes a location reading (up to 20 s, fused → network → GPS) **before** deciding (`fitness/FitnessDetect.kt:37,46`; `RETRY_MS` `Presence.kt:17`; wake-up alarm `FitnessApp.kt:284`). = DEFERRED "Closeout B L1". | Time bound from `enteredAt` (no stored counter) and read lazily after expiry/pending checks | LOW (a stored counter in the presence record would be a **RISKY child**) |
| BAT-2 | Med | An "exit" event reads location even with no open stay (`FitnessDetect.kt:36`; `Presence.onExit` ignores `old == null`, `Presence.kt:60`). Driving past a gym spot costs a reading. | Return `ignore` before reading | LOW |
| PERF-1 | High | `repo.snapshot` (`data/Repository.kt:60`) is a cold `combine` without `stateIn`: each of ~12 screen collectors and every widget session runs its own full items + logs query and history walk on every change. | One app-wide `stateIn(WhileSubscribed(5 s))` | LOW |
| PERF-2 | High | Each +1 returns only after `afterLog()` (`Repository.kt:146-160, 285-289`): widget refresh, achievements (full snapshot) and the reward round (another full snapshot + hero write). Widget/notification taps wait on this; receivers run under `goAsync` limits. | Return after the Room commit; run `afterLog` as one debounced job sharing one snapshot. Restore's `awaitEditsDone` must still wait for it | LOW, but reward/restore ordering: both reviewers at high effort |
| PERF-5 | Med | `Rpg.hero` (full derivation, an O(missed × active days) `owed` count, `RpgEngine.kt:468`) runs in composition on the main thread (`Hero.kt:116`, `NextRewardUi.kt:101-102`). | `produceState` on `Dispatchers.Default` like `rememberHomeBoss`; single-sweep `owed`; unit test old == new | LOW |
| A11Y-1 | High | The +1 button (`ui/screens/Home.kt:306-318`) is ~38 dp tall, has no role, no title in its TalkBack label and no `onLongClickLabel` for "add an amount". Used on Home, Detail and the Continue bar. | `heightIn(min = Dim.touch)`, `Role.Button`, click/long-click labels, label "+1 ch, <title>" | LOW |
| A11Y-2 | High | Widget +1 circles 34–42 dp and Undo pills ~25–28 dp (`widget/MoreWidgets.kt:141,201,203`, `HobbyWidget.kt:148`, `WidgetUi.kt:94`); RemoteViews get no touch expansion. Labels lack the title. | 48 dp clickable box around the visual circle; "+1 to <title>" | LOW |
| BAT-5 | High* | Blocker scans the screen up to ~3×/s while YouTube/Reddit content changes (throttle 300 ms, `system/Scroll.kt:311`): all window roots, 10 view-id lookups, a walk of up to 2,500 nodes (`:123,189,319-322`), plus a 1.5 s watchdog (`:243`). *Magnitude suspected. | After a "no Shorts" result, react to window-state changes and clicks plus the watchdog only; one id prefix first; no watchdog when the blocker is off or a pass is active | LOW |
| BAT-6 | Med | Accessibility config listens to content-changed and scrolled events from **every** app (`res/xml/scroll_catcher.xml`, no `packageNames`, no `setServiceInfo`); a new prefs collector starts on every reconnect and is never cancelled (`Scroll.kt:258`). | Window-state only by default; widen with `setServiceInfo` while a target app is in front; keep and cancel the collector job | LOW |
| PRIV-3 | Med | Linked-app sync errors skip `Redact` (`sync/Sync.kt:95,117`) and are saved in the backed-up `settings` store, shown in a notification and uploaded as the phone status (`cloud/CloudSync.kt:164`); Steam/RAWG URLs carry keys in the query (`Sync.kt:237,243,265`, `net/Metadata.kt:224`). Same for `Backups.friendly` (`backup/Backups.kt:519-527`). | `Redact.text` on write and on read into the status; unit tests | LOW (text only, no format change) |

### Should (P7-09 build)
| ID | Sev | What (evidence) | Bounded fix | Risk |
|---|---|---|---|---|
| BAT-7 | Med | Cloud sync every 15 min with network only, always a head + pull + status put, full per-item fingerprinting (`CloudSync.kt:505-508`, `SyncEngine.kt:733-780`). `KEEP` means a new period never reaches existing installs. | 30–60 min, `setRequiresBatteryNotLow`, status only when changed; `UPDATE` policy once | LOW, **sync** |
| BAT-8 | Med | Live channel reconnects every 5 s with no backoff and calls `requestSync(0)`, cancelling the 30 s…30 min sync backoff (`CloudSync.kt:482-488`, `:316`). Offline with the app open = connect + sync every 5 s. | Exponential reconnect 5 s → 5 min, reset on join; no forced sync after a failed one | LOW, **sync** |
| BAT-3 | Med* | Inconclusive indoor readings retry every 10 min up to 4 h, each possibly ending in an 8 s GPS try (`Presence.kt:73`, `FitnessApp.kt:140-152`). | Skip GPS in background when fused exists; stop after N inconclusive readings | LOW |
| BAT-10 | Med | Widgets also refresh by `updatePeriodMillis` 30 min (Now, Hero, Blocker) / 60 min (others), which wakes the phone; Hero widget re-renders a 432×240 bitmap each time (`widget/HeroWidget.kt:71`). Updates are already event-driven. | 0 or a few hours where nothing is clock-based (check Now/Blocker first) | LOW |
| PERF-6 | Med | `Application.onCreate` reads and parses on the main thread before the first frame: stickers, hero file (+ possible migration write), completions inbox, sync state (`HobbiesApp.kt:39-56`); `runBlocking` DataStore read in `MainActivity.kt:100`. | Lazy/IO loads gated on a loading state; tiny theme mirror for the first frame; keep the interrupted-restore check first | LOW (startup order: careful) |
| PERF-7 | Med | Widgets hold live unshared snapshot flows and are also force-updated (23 call sites); covers re-blurred per build (`WidgetData.kt:82`); `CoverCache.mem` is an unbounded HashMap. | Shared state (PERF-1), cached blurs, `LruCache` | LOW |
| PERF-4a | Med | CloudSync re-encodes the whole hero JSON on every hero state emission to fingerprint it (`CloudSync.kt:350`). | Cheap key (`ledger.seq`, `claimed.size`) + `debounce` | LOW, **sync** |
| PERF-8a | Med* | Each sync re-parses every stored base and rewrites the whole sync-state file up to 29 times, some per outbox op (`SyncEngine.kt:562-568,730-744`). | Parsed-bases cache by rev; one save per page | LOW, **sync** (file layout unchanged) |
| PERF-3 | Med* | The reward derivation runs inside the hero lock (`RpgStore.kt:310`, `HeroBook.kt:114`): shop, gear and sync replace wait on an O(logs) pass. | Precompute outside, compare-and-commit inside | LOW, rule 5 idempotency: high-effort review; may be left if PERF-2 is enough |
| A11Y-3 | Med | "What now?" text on the purple→pink gradient: subtitle (80 % white, 13 sp) falls to ~2.5:1, title to ~3.1:1 (`Home.kt:290-297`). | Dark scrim under the text, full-white subtitle | LOW (look: P7-10 owner check) |
| A11Y-4 | Med | Habit and gym month grids: marked days are colour-only, numbers ~1.5:1 on the marked bubble, fixed 22 dp boxes clip at large text, TalkBack reads 1–31 without state (`Habits.kt:204-205`, `FitnessUi.kt:151-152`). | Readable number colour + ✓/ring, `sizeIn`, one merged spoken summary (as `Stats.kt:331`) | LOW |
| A11Y-5 | Med | 30 of 56 clickables have no role or click label; small chips 24–40 dp with no selected state (`Detail.kt:139-144`, `Library.kt:457-459`, `Hero.kt:737-739`, `Sheets.kt:202-203,249-252`, `InterceptActivity.kt:168-175`, rating stars `BossDefeated.kt:329-333`). | `ChoiceChip` and `LinkText` in `Ds.kt`, then replace; star row `stateDescription` | LOW |
| A11Y-6 | Med | Rows with a Switch/Checkbox inside are read twice and have no role (`Library.kt:505-507`, `Detail.kt:329-331`, ~40 dp). | Reuse `SwitchRow`; `toggleable(role = Checkbox)` | LOW |
| A11Y-8 | Med | Reward/streak/surprise banners show for 1.7 s with no live region, and with reduced motion the queue is simply cleared (`ui/fx/Fx.kt:181-189`), so TalkBack and "Remove animations" users get no feedback. | Still banner with `liveRegion = Polite` and the recommended timeout when not FULL or TalkBack is on. **`Surprise.onShown` must still fire only when really shown** (reward bookkeeping) | LOW, careful review |
| PRIV-4 | Med | Prayer, reminder and gym screens have no `FLAG_SECURE` (only `PrivateBoxPage.kt:87` and the recovery-code layer do): city-revealing prayer times and gym visits show in Recents and screenshots. | One `DisposableEffect` helper on those routes | LOW |

### Could (P7-09 if time, else DEFERRED)
| ID | What | Fix | Risk |
|---|---|---|---|
| PERF-9 | Detail `LengthCard` collects the whole logs table for one title (`LengthCard.kt:60-61`) | DAO flow `WHERE itemId = :id` (index exists, no schema change) | LOW |
| PERF-10 | Home glow and shimmer read infinite animation values in composition (`Home.kt:284-285`, `Components.kt:82-83`) | Read in `drawBehind`/`graphicsLayer` | LOW |
| PERF-12 | Hero creator decodes full-size bitmaps for thumbnails (`HeroCreator.kt:348,375`); 28 MB hero-art LRU fixed size | `inSampleSize`; LRU from `memoryClass` | LOW |
| PERF-13 | Four background collectors each query all items (`HobbiesApp.kt:58,103,112,126`) | Shared `allItems` state | LOW |
| BAT-9 | "Keep the blocker awake" battery exemption (`SettingsExtras.kt:149-153`) removes Doze batching for the whole app | Note the cost, or drop if a Samsung test shows it isn't needed | **Owner card** (taste) |
| BAT-11/12/13 | Bluetooth receiver early exit; notification listener filter `ongoing` (API 33+) or `requestUnbind` when off; daily backup worker `setRequiresBatteryNotLow` | as named | LOW (BAT-13: backup scheduling, careful) |
| BAT-4 | Platform proximity alerts never expire in the real app (`FitnessApp.kt:235,272`); the GeofenceManager may poll often near a spot | Measure first; then gym-hours arming, or Play `GeofencingClient` | New library = **owner card** (rule 24) |
| A11Y-7 | Detail steppers say only "Less"/"More" (`Detail.kt:452-454`) | Name the field + `stateDescription` | LOW |
| A11Y-9 | Toasts for lasting instructions (`SettingsScreen.kt:491` and others) | Dialog or snackbar in-app | LOW |
| A11Y-10 | `GlowBar` exposes no `progressBarRangeInfo` | One modifier in `GlowBar` | LOW |
| A11Y-11 | Stats weekday column fixed 30×120 dp clips at 2× text (`Stats.kt:345`); key titles `maxLines = 1` | Flexible size; `maxLines = 2` at font scale ≥ 1.3 | LOW |
| A11Y-12 | 40 dp icon buttons (`Library.kt:423`, `ContinueBarUi.kt:165`); tap-to-close without label; motion setting re-read only every 60 s (`Fx.kt:151`); predictive Back opt-in only on `MainActivity` (move to `<application>`); text-field border 2.7:1 (`Ds.kt:281`) | as named | LOW |
| PRIV-5 | Release has `isMinifyEnabled = false` and no ProGuard file; the one log call `HeroScene.kt:87` writes a full exception to logcat | Route through `CrashLog` (R8 is release-build work, not P7-09) | LOW |
| PRIV-6 | CrashLog keeps whole traces unless they match private-box patterns (`CrashLog.kt:50-55`); serializer messages can quote JSON/titles; uploaded as the status | Cut "JSON input: …" tails and long message bodies | LOW, **sync** (status row) |
| PRIV-7 | Hobby notifications have no lock-screen visibility rule; the QS tile shows the title and runs +1 while locked (`Notifier.kt:49-56,118-150`, `QuickActions.kt:100-108`). Prayer is already `VISIBILITY_SECRET` with neutral text | `VISIBILITY_PRIVATE` + public version; `unlockAndRun` | **Owner card** (taste) |
| PRIV-8 | Connector secret accepted in the URL path (`supabase/functions/hobbies-mcp/index.ts:813-814`) may appear in request logs | Prefer the Bearer header in the web Settings text; rotate | Live Supabase change = owner (rule 8) |
| S-3 | An exported boot receiver does not check the intent action (harmless rescheduling); details in the private note | Action check like `FitnessBootReceiver` | LOW |
| PRIV-9 | Car Bluetooth name/address sit in the backed-up `settings` store | Move to a no-backup store | **RISKY child** (persistence move), only if the owner wants it |

### RISKY children (each needs its own GO; never in the LOW stack)
| Child | Content | Trigger |
|---|---|---|
| P7-09r-1 | Private box key and copy hygiene: DEFERRED 336, 337, 349, 352, 355, 443–451 (key age, pruning from one complete listing, unregistered copies, old-folder key), 335 tombstone purge | Owner wants it before release; else stays known-limit for P7-11 disposition |
| P7-09r-2 | Hero file size: fold/claimed compaction (PERF-4b) and legacy companion compaction (DEFERRED 622) | Only if §6 measurement shows slow rounds on the real-sized copy |
| P7-09r-3 | Sync-state layout and `operations` table index/pruning (PERF-8b, PERF-11) | Only if measured; sync + migration: ChatGPT review |

## 3. DEFERRED rows aimed at P7-09 (triage)
Line numbers are in `DEFERRED.md` at `33a0de5`.

| Disposition | Rows |
|---|---|
| **Fix in the LOW build** | 398 (= BAT-1), 389 (fresh box read on delete), 390 (don't swallow cancellation), 426 (lab restore calls `afterPrivateBoxChange`), 428 (reminder double-tap), 363 (ordered `Habits.refresh`), 364 (no folder before the code is confirmed), 339 part (confirmation on "Restore private box" / "Empty the box"; "Delete private box" is new scope → owner), 340 (`BoxRestore.offer` visibility), 459 + 447 (dialog wording, owner's words), 458 (write-time key grammar check), 461 (unit test for the save gate), 466 (`newestBackupBox` ignores safety copies, + test), 341 rest (one listing per restore), 350 (clear rotation notice), 446 (tie test), 167 (living-scene cap 1080 → 1440 px if memory allows), 164 (pin shard update start to the newest `integration` build, CI script), 387 (write down the rest-week cap order) |
| **RISKY child** | 335, 336, 337, 349, 352, 355, 443, 444, 448, 449, 450, 451 → P7-09r-1; 622 → P7-09r-2 |
| **Device / owner evidence only** (code cannot prove it; goes to the P7-12 checklist) | 228, 241, 242, 253 (real Drive/SAF), 302 (UI-level asserts), 391 + 427 (Doze, OEM savers, reboot re-arm, real gym visit: the parked gym test), 435 (watch at the phase-end full run), 403 (permission loss tests: add what unit tests can, rest device) |
| **Accept as known limit** (safe direction or display only; P7-11 records the disposition) | 367, 368, 369, 370, 371, 388, 396, 399, 400, 401, 402 |

## 4. Acceptance cases this feeds
- **B48-T01** (baseline vs after, exact results): §6 measurements before any fix, the same after; report p50/p95 frame time and dropped frames, cold start, +1 latency, with device, build and method.
- **B48-T02** (large library / low memory, work scheduling, accessibility walkthrough): fixture with thousands of logs; `dumpsys jobscheduler`/`alarm`/`batterystats`; TalkBack walkthrough of Home, Detail, Hero, Habits and widgets (owner phone, short D165 steps).
- **B48-T03** (no regression of activity/reward data): reward state byte-equal on a fixture run before and after PERF-1/2/3/5.

## 5. Owner stops found
- **D287** (thresholds and default motion mode) is still an open owner card (plan §6).
- Small taste cards for the build: PRIV-7 lock-screen privacy, BAT-9 battery exemption note, BAT-4 Play geofencing (new library). Everything else can follow the D198 recommended picks.
- No real-save access, spending or live Supabase change is needed for the LOW build.

## 6. Measurements the build takes first (no numbers are claimed here)
1. StrictMode (`detectDiskReads`, `detectDiskWrites`) in Hobbies Test during a cold start; Macrobenchmark or `am start -W` cold start, 10 runs.
2. A +1 trace (Perfetto / `Trace` sections) on a synthetic large library fixture (e.g. 500 titles, 20,000 logs) and on a normal one.
3. Sizes of `rpg_state.json` and `cloud_sync_state.json`, row counts of `logs` and `operations` on that fixture (the owner's real save only inside P7-12, never here).
4. `dumpsys gfxinfo` / JankStats p95 frame time on Home, Hero and Library scrolling.
5. `dumpsys batterystats --charged`, `dumpsys jobscheduler`, `dumpsys alarm`, `dumpsys location` over a background window with the blocker and gym detection on (emulator for scheduling; real-world drain is owner phone evidence).
6. Accessibility Scanner / Compose semantics tree dump for every main screen at font scale 1.0 and 2.0.

## 7. Plain summary
The app is in good shape on the basics (backups keep private data out, animations respect Android's setting, most work runs
in the background). The pre-audit found about 45 things to tighten. The most important: one sign-in check, a gym retry that
can drain the battery, the blocker reading the screen too often, the app recomputing the same data many times per tap, and
the +1 buttons being too small and unlabelled for screen readers. Nothing here was changed yet; the P7-09 build fixes them.
