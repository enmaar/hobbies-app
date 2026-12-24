package com.hobbies.tracker

import android.app.Application
import android.content.Context
import com.hobbies.tracker.data.AppDatabase
import com.hobbies.tracker.data.Prefs
import com.hobbies.tracker.data.Repository
import com.hobbies.tracker.system.BackupWorker
import com.hobbies.tracker.system.Bedtime
import com.hobbies.tracker.system.Midnight
import com.hobbies.tracker.system.Notifier
import com.hobbies.tracker.system.CrashLog
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class HobbiesApp : Application() {
    /** Background work. An error in one job is written down instead of closing the app (and the Shorts blocker with it). */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> CrashLog.error(this, "background", e) })
    lateinit var repo: Repository
        private set
    lateinit var cloud: com.hobbies.tracker.cloud.CloudSync
        private set
    lateinit var rpg: com.hobbies.tracker.rpg.RpgStore
        private set
    /** B17: Boss defeated recaps and "did you finish it?" questions (see data/Completions.kt). */
    lateinit var completions: com.hobbies.tracker.data.CompletionInbox
        private set
    /** Completed when the start-up work below (recovery, seeding, cover look-ups, rewards) has finished. */
    val startupDone = kotlinx.coroutines.CompletableDeferred<Unit>()
    /**
     * D968: which start-up step is running and how long each one took (ms), so a Hobbies Test hook that times out waiting
     * for [startupDone] can say where start-up is. Memory only, never saved or shown.
     */
    private val startupTrace = java.util.concurrent.ConcurrentLinkedQueue<String>()
    @Volatile private var startupStep = "start"
    @Volatile private var startupStepAt = 0L
    private val startupAt = android.os.SystemClock.elapsedRealtime()
    private fun step(name: String) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (startupStepAt > 0) startupTrace.add("$startupStep:${now - startupStepAt}")
        startupStep = name; startupStepAt = now
    }
    /** D968: the "still running" line of a hook that gave up waiting for start-up, with the step it is on. */
    fun startupStillRunning(): String {
        val now = android.os.SystemClock.elapsedRealtime()
        return "STARTUP=still running (step $startupStep for ${now - startupStepAt} ms, ${now - startupAt} ms since the app started)\n" +
            "STARTUP_STEPS=${startupTrace.joinToString(",")}\n"
    }

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        // Phase 8 F1 (D816): this phone's skin before anything draws (the real app always the current look).
        com.hobbies.tracker.ui.theme.Skins.load(this)
        // D945: the widgets wear the same skin and redraw when it is switched (read only; nothing saved).
        com.hobbies.tracker.widget.WidgetSkin.watch(this)
        com.hobbies.tracker.ui.screens.TestCards.load(this)
        com.hobbies.tracker.ui.screens.Vi2.load(this)
        com.hobbies.tracker.ui.bossmotion.BossMotion.load(this)
        val db = AppDatabase.build(this)
        // P4-05 closeout round 2 (correction 3): a title leaving its list is marked away in release memory before the
        // row changes (also from sync), so a fast leave and return still rebaselines it.
        com.hobbies.tracker.data.ItemWrites.hook = { old, new -> com.hobbies.tracker.system.ReleaseAlerts.titleWrite(this, old, new) }
        com.hobbies.tracker.data.ItemWrites.onError = { e -> CrashLog.error(this, "releases", e) }
        repo = Repository(this, db, Prefs(this), scope)
        runCatching { com.hobbies.tracker.rpg.Stickers.load(this) }.onFailure { CrashLog.error(this, "stickers", it) }
        // P5-14b (D478): the card packs' catalog (and their drop steps) before the first reward round. No-op without packs.
        runCatching { com.hobbies.tracker.rpg.CardPackFiles.loadOnStart(this) }.onFailure { CrashLog.error(this, "card packs", it) }
        // P6-09: the shipped collection catalog, before the first reward round (empty on a failure = no collection rewards).
        runCatching { com.hobbies.tracker.museum.Collections.loadShipped(this) }.onFailure { CrashLog.error(this, "collections", it) }
        rpg = com.hobbies.tracker.rpg.RpgStore(this)
        // B17: made before a restore may be found unfinished below, so a recovered save is recorded without recaps.
        completions = com.hobbies.tracker.data.CompletionInbox(this)
        // B02b: if the app was closed during a restore, nothing may sync or pay out until the safety copy is back.
        val interrupted = com.hobbies.tracker.backup.Backups.engine(this).restoreInProgress()
        if (interrupted) com.hobbies.tracker.backup.RestoreGuard.active = true
        cloud = com.hobbies.tracker.cloud.CloudSync(this, db, repo, scope)
        cloud.start()
        Notifier.createChannels(this)
        // B17: every change to the library (a finish here, on the web, in Claude, a sync, a restore) is checked for new
        // completions, so each one gets exactly one recap, whichever way it was finished.
        // Closeout F02: also read again the moment a restore ends. Reads during a restore are skipped, and a restored library
        // that looks the same emits nothing new, so without this a recap from before the restore could survive it.
        scope.launch {
            kotlinx.coroutines.flow.combine(repo.allItems, com.hobbies.tracker.backup.RestoreGuard.running) { items, running -> items to running }
                .collect { (items, running) -> if (!running) runCatching { completions.reconcile(items) }.onFailure { e -> CrashLog.error(this@HobbiesApp, "recaps", e) } }
        }
        scope.launch { try {
            step("restore-recovery")
            if (interrupted) {
                val r = runCatching { com.hobbies.tracker.backup.Backups.recoverOnStart(this@HobbiesApp) }
                    .getOrElse { com.hobbies.tracker.backup.RestoreResult.NeedsRecovery(it.message ?: "error") }
                com.hobbies.tracker.backup.Backups.showNotice(r)
            }
            // P4-12b (D159): an interrupted private box restore is settled before anything uses the box (no-op without a box).
            step("private-box")
            runCatching { com.hobbies.tracker.privatebox.PrivateBox.recoverOnStart(this@HobbiesApp) }
            // P4-15 (D161): private habits read the box once it is settled (pays a live mark that lost its claim; no-op without a box).
            step("habits")
            runCatching { com.hobbies.tracker.habit.Habits.onStart(this@HobbiesApp) }
            // B03b: remember once when the one day rule arrived (saves without a hero use it for their streak).
            step("prefs")
            runCatching { repo.prefs.markDayRule(System.currentTimeMillis()) }
            // B05a: a RAWG key from an older version moves out of the backed-up settings into the secrets.
            runCatching { repo.prefs.moveRawgKeyToSecrets() }.onFailure { CrashLog.error(this@HobbiesApp, "move RAWG key", it) }
            step("schedules")
            Midnight.schedule(this@HobbiesApp)
            com.hobbies.tracker.system.Shortcuts.publish(this@HobbiesApp)
            // Hobbies Test (BuildConfig.IS_TEST) has no background reminders, linked-app syncs or daily backups,
            // so it never nudges you twice next to the real app. Everything can still be tried by hand.
            if (!BuildConfig.IS_TEST) {
                runCatching { Bedtime.schedule(this@HobbiesApp) }.onFailure { CrashLog.error(this@HobbiesApp, "bedtime schedule", it) }
                com.hobbies.tracker.system.WeeklyRecap.schedule(this@HobbiesApp)
                com.hobbies.tracker.sync.SyncWorker.ensureScheduled(this@HobbiesApp)
                BackupWorker.ensureScheduled(this@HobbiesApp)
                runCatching { com.hobbies.tracker.system.ReleaseAlerts.reschedule(this@HobbiesApp) }
                // P7-01 (D273): the daily free Discover refresh (does nothing until Discover was used once).
                runCatching { com.hobbies.tracker.discovery.DiscoverWorker.ensureScheduled(this@HobbiesApp) }
                // P7-02 (D274 A): the next ritual window alarm; nothing is armed until the owner makes a ritual.
                runCatching { com.hobbies.tracker.rituals.RitualEngine.reschedule(this@HobbiesApp) }
            }
            step("seed")
            // D968: the cover look-ups below (seed and one-time fill) share one time budget, so a slow network never keeps
            // start-up busy for long; the rest is tried at the next start.
            val lookups = com.hobbies.tracker.data.StartupLookups.budget()
            runCatching { repo.seedOnce(lookups) }
            // P4-03 (D101): the save matches the Kobo switch (off by default) before the first reward round.
            step("moment-switch")
            runCatching { repo.settleMomentSwitch() }.onFailure { CrashLog.error(this@HobbiesApp, "moment switch", it) }
            // P4-05 (D123): release memory takes the fingerprint of its title (B25 files) or is dropped for another save's.
            // Closeout (correction 1): tied to the restore generation (nothing at all while a restore or recovery runs).
            step("releases")
            runCatching { com.hobbies.tracker.system.ReleaseAlerts.reconcile(this@HobbiesApp) }
            step("covers")
            runCatching { repo.enrichPrefillOnce(lookups) }
            step("rewards")
            runCatching { rpg.process() }
            step("done")
        } finally { startupDone.complete(Unit) } }
        // D984: a running timer's quiet "Still playing?" alarm is set again whenever the app starts (a force-stop clears it).
        scope.launch(Dispatchers.IO) {
            runCatching { com.hobbies.tracker.system.Timer.armNudge(this@HobbiesApp) }
                .onFailure { CrashLog.error(this@HobbiesApp, "timer nudge", it) }
        }
        // P4-11 (D152): only if a picture library exists (the real app has none yet): clean unfinished downloads,
        // re-queue interrupted ones and flag missing files. Never deletes a picture or a row.
        scope.launch(Dispatchers.IO) {
            runCatching { com.hobbies.tracker.pictures.Libraries.recoverOnStart(this@HobbiesApp) }
                .onFailure { CrashLog.error(this@HobbiesApp, "picture library", it) }
        }
        // P4-05 closeout (correction 5): whenever the library changes (here, the web, Claude, a sync, a restore that just
        // ended), release memory follows it at once: a title that stops being followed rebaselines then, not only at
        // the next check, so leaving and coming back between two checks never announces what came out meanwhile.
        scope.launch {
            startupDone.await()
            kotlinx.coroutines.flow.combine(repo.allItems, com.hobbies.tracker.backup.RestoreGuard.running) { _, running -> running }
                .collect { running -> if (!running) runCatching { com.hobbies.tracker.system.ReleaseAlerts.reconcile(this@HobbiesApp) }.onFailure { e -> CrashLog.error(this@HobbiesApp, "releases", e) } }
        }
        // P5-01 (D170): only on a phone whose story was switched on (Hobbies Test only for now; the real app has no story.db):
        // at start-up and after every hero change, owed chapters for new triggers, then unlocks. Never during a restore.
        scope.launch {
            startupDone.await()
            kotlinx.coroutines.flow.combine(rpg.state, repo.allItems, com.hobbies.tracker.backup.RestoreGuard.running) { st, items, running ->
                listOf(st.claimed.size.toLong(), st.ledger.seq, st.stable.runs.hashCode().toLong(), items.hashCode().toLong()) to running }
                .distinctUntilChanged()
                .collect { (_, running) ->
                    if (!running && com.hobbies.tracker.story.Story.exists(this@HobbiesApp))
                        runCatching { com.hobbies.tracker.story.Story.reconcile(this@HobbiesApp) }.onFailure { e -> CrashLog.error(this@HobbiesApp, "story", e) }
                    // P6-01a (save-free): the in-memory engine pass, only while its Hobbies Test switch is on (off by default).
                    if (!running && com.hobbies.tracker.story.StoryShadow.on) com.hobbies.tracker.story.StoryShadow.run(this@HobbiesApp)
                }
        }
        // P7-09 BAT-12: the Listen listener unbinds itself while Listen sync is off; switched on again (here, a restore or a
        // sync of the settings), it is bound again.
        scope.launch {
            repo.prefs.flow.map { it.listenSync }.distinctUntilChanged()
                .collect { on -> com.hobbies.tracker.sync.ListenSyncService.rebindIfOn(this@HobbiesApp, on) }
        }
        // P4-03 (D101, "the switch wins"): whenever the library or the switch changes (here, a sync from the web or
        // Claude, a restore that just ended), a switched-off moment's pick and Up next are archived again and a switched-on
        // moment's archived titles come back. Idempotent: a settled save emits nothing to do.
        scope.launch {
            startupDone.await()
            kotlinx.coroutines.flow.combine(
                repo.allItems,
                repo.prefs.flow.map { it.ui.offMoments }.distinctUntilChanged(),
                com.hobbies.tracker.backup.RestoreGuard.running,
            ) { items, off, running -> Triple(items, off, running) }
                .collect { (items, off, running) ->
                    if (!running && !com.hobbies.tracker.data.MomentSwitch.settled(items, off))
                        runCatching { repo.settleMomentSwitch() }.onFailure { e -> CrashLog.error(this@HobbiesApp, "moment switch", e) }
                }
        }
    }
}

val Context.repo: Repository get() = (applicationContext as HobbiesApp).repo
val Context.cloud: com.hobbies.tracker.cloud.CloudSync get() = (applicationContext as HobbiesApp).cloud
val Context.rpgStore: com.hobbies.tracker.rpg.RpgStore get() = (applicationContext as HobbiesApp).rpg
val Context.completions: com.hobbies.tracker.data.CompletionInbox get() = (applicationContext as HobbiesApp).completions
val Context.appScope: CoroutineScope get() = (applicationContext as HobbiesApp).scope
