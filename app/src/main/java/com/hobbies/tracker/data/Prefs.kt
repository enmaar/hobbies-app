package com.hobbies.tracker.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.store by preferencesDataStore("settings")

data class Settings(
    val carBtAddress: String? = null,
    val carBtName: String? = null,
    val autoOpenListen: Boolean = false,
    val driveEndPrompt: Boolean = true,
    val bedtimeEnabled: Boolean = true,
    val bedtimeHour: Int = 22,
    val bedtimeMinute: Int = 30,
    val dailyGoal: Int = 2,
    val listenPackage: String = DEFAULT_LISTEN,
    val mihonPackage: String = DEFAULT_MIHON,
    val unlocked: Set<String> = emptySet(),
    val timerItemId: Long = -1,
    val timerStart: Long = 0,
    /** Old style (before B02b): one picked file that was overwritten every day. No longer written to. */
    val backupUri: String? = null,
    /** Last backup that was written AND checked (read back, seal matches). */
    val lastBackupAt: Long = 0,
    /** B02b: a picked folder (e.g. in Google Drive) that gets a new dated, checked file each day. */
    val backupFolderUri: String? = null,
    val lastFolderBackupAt: Long = 0,
    /** The last backup problem, in plain words, and when it happened (0 = none since the last success). */
    val backupError: String = "",
    val backupErrorAt: Long = 0,
    /** The last problem with the backup folder (separate from the copy on the phone). */
    val folderError: String = "",
    val folderErrorAt: Long = 0,
    /** After a restore, syncing with the online profile waits for a tap (0 = not waiting). */
    val cloudHoldSince: Long = 0,
    /** B03b: when this phone first ran the one day rule (0 = not yet). Only used for saves without a hero (the hero keeps its own). */
    val dayRuleAt: Long = 0,
    val enrichedPrefill: Boolean = false,
    val seedVersion: Int = 0,
    // Streaks & bedtime
    val streakFreeze: Boolean = true,
    val bedtimeEpisodes: Int = 2,
    val windDown: Boolean = true,
    val windDownDnd: Boolean = false,
    val dndByUs: Boolean = false,
    // Car
    val driveStart: Long = 0,
    // Scroll catcher
    val scrollApps: Set<String> = emptySet(),
    val snoozeUntil: Long = 0,
    /** Pop-up deal (D1000): the title of the open deal (0: none) and when it was made. This phone only: not in the Hobbies backup or sync. */
    val dealItem: Long = 0,
    val dealAt: Long = 0,
    val caught: Int = 0,
    val choseHobby: Int = 0,
    /** Break days (holiday, sick) as ISO dates, comma separated: no streak loss, no HP or XP loss. */
    val pauseDays: String = "",
    /** The day an ongoing break started (ISO date), or empty when not on a break. */
    val pausedSince: String = "",
    /** Scroll catches per week, as "weekId:count" (this week and the one before), for the weekly recap. */
    val caughtWeek: String = "",
    val caughtPrevWeek: String = "",
    // Weekly recap on Sunday evening
    val weeklyRecap: Boolean = true,
    // Shorts & Reddit video blocker
    val shortsBlock: Boolean = true,
    val shortsPassUntil: Long = 0,
    val blockCount: Int = 0,
    // Undo for the last +1
    val undoJson: String? = null,
    val undoAt: Long = 0,
    val undoLabel: String? = null,
    // Milestones: "at|emoji|text"
    val milestones: Set<String> = emptySet(),
    // App links (non-secret parts)
    val anilistUser: String = "",
    val steamId: String = "",
    val listenSync: Boolean = true,
    val syncInfo: Map<String, String> = emptyMap(),
    val lastAutoSync: Long = 0,
    val widgetTick: Long = 0,
    /** B12: appearance (card density, text size, covers, motion, holo, accent, start tab). Backed up and synced. */
    val ui: UiPrefs = UiPrefs(),
    /** B14: the Continue bar's own choices. On this phone only: not backed up, not synced. */
    val bar: BarPrefs = BarPrefs(),
    /** P5-02a (D178): the next reward bar's choices (Home switch, pin). On this phone only: not backed up, not synced. */
    val reward: RewardBarPrefs = RewardBarPrefs(),
    /** P5-02c (D181): show the local game master's line on Hero. On this phone only: not backed up, not synced. */
    val gameMaster: Boolean = true,
    /** P6-11 (D269): show the endgame ranks (badge and aura) on Hero. Off by default. On this phone only: not backed up, not synced. */
    val ranks: Boolean = false,
    /** P6-04a: characters talk on the Hero screen (local lines only). Off by default; this phone only (not in backups). */
    val characterTalk: Boolean = false,
) {
    companion object {
        /** D380 closeout F04: a stored bedtime is read as a real time of day (an old web/Claude value can be outside it). */
        fun clockHour(stored: Int?): Int = (stored ?: 22).coerceIn(0, 23)
        fun clockMinute(stored: Int?): Int = (stored ?: 30).coerceIn(0, 59)
        const val DEFAULT_LISTEN = "com.acmeandroid.listen"
        const val DEFAULT_MIHON = "app.mihon"
    }
}

class Prefs(private val context: Context) {
    private object K {
        val carAddr = stringPreferencesKey("car_bt_address")
        val carName = stringPreferencesKey("car_bt_name")
        val autoOpen = booleanPreferencesKey("auto_open_listen")
        val driveEnd = booleanPreferencesKey("drive_end_prompt")
        val bedOn = booleanPreferencesKey("bedtime_enabled")
        val bedH = intPreferencesKey("bedtime_hour")
        val bedM = intPreferencesKey("bedtime_minute")
        val goal = intPreferencesKey("daily_goal")
        val listen = stringPreferencesKey("listen_pkg")
        val mihon = stringPreferencesKey("mihon_pkg")
        /** Before B05a the RAWG key lived here (and so in Google's device backup). Now only read once, to move it. */
        val rawg = stringPreferencesKey("rawg_key")
        val unlocked = stringSetPreferencesKey("unlocked")
        val timerItem = longPreferencesKey("timer_item")
        val timerStart = longPreferencesKey("timer_start")
        val backupUri = stringPreferencesKey("backup_uri")
        val lastBackup = longPreferencesKey("last_backup")
        val backupFolder = stringPreferencesKey("backup_folder_uri")
        val lastFolderBackup = longPreferencesKey("last_folder_backup")
        val backupError = stringPreferencesKey("backup_error")
        val backupErrorAt = longPreferencesKey("backup_error_at")
        val folderError = stringPreferencesKey("folder_error")
        val folderErrorAt = longPreferencesKey("folder_error_at")
        val cloudHold = longPreferencesKey("cloud_hold_since")
        val dayRuleAt = longPreferencesKey("day_rule_at")
        val enriched = booleanPreferencesKey("enriched_prefill")
        val seed = intPreferencesKey("seed_version")
        val freeze = booleanPreferencesKey("streak_freeze")
        val bedEps = intPreferencesKey("bedtime_episodes")
        val windDown = booleanPreferencesKey("wind_down")
        val windDnd = booleanPreferencesKey("wind_down_dnd")
        val dndByUs = booleanPreferencesKey("dnd_by_us")
        val driveStart = longPreferencesKey("drive_start")
        val scrollApps = stringSetPreferencesKey("scroll_apps")
        val snooze = longPreferencesKey("snooze_until")
        val dealItem = longPreferencesKey("deal_item")
        val dealAt = longPreferencesKey("deal_at")
        val caught = intPreferencesKey("caught")
        val caughtWeek = stringPreferencesKey("caught_week")
        val caughtPrevWeek = stringPreferencesKey("caught_prev_week")
        val weeklyRecap = booleanPreferencesKey("weekly_recap")
        val chose = intPreferencesKey("chose_hobby")
        val pauseDays = stringPreferencesKey("pause_days")
        val pausedSince = stringPreferencesKey("paused_since")
        val shortsBlock = booleanPreferencesKey("shorts_block")
        val shortsPass = longPreferencesKey("shorts_pass_until")
        val blockCount = intPreferencesKey("block_count")
        val undoJson = stringPreferencesKey("undo_json")
        val undoAt = longPreferencesKey("undo_at")
        val undoLabel = stringPreferencesKey("undo_label")
        val milestones = stringSetPreferencesKey("milestones")
        val anilist = stringPreferencesKey("anilist_user")
        val steamId = stringPreferencesKey("steam_id")
        val listenSync = booleanPreferencesKey("listen_sync")
        val lastAutoSync = longPreferencesKey("last_auto_sync")
        val widgetTick = longPreferencesKey("widget_tick")
        /** B12: [UiPrefs] as one JSON text (defaults left out). */
        val ui = stringPreferencesKey("ui_prefs")
        val bar = stringPreferencesKey("continue_bar")
        val reward = stringPreferencesKey("reward_bar")
        val gameMaster = booleanPreferencesKey("game_master")
        val ranks = booleanPreferencesKey("ascension_ranks")
        val characterTalk = booleanPreferencesKey("character_talk")
        fun sync(source: String) = stringPreferencesKey("sync_$source")
        fun widgetMoment(id: Int) = stringPreferencesKey("widget_moment_$id")
    }

    val flow: Flow<Settings> = context.store.data.map { p -> p.toSettings() }

    suspend fun get(): Settings = flow.first()

    private fun Preferences.toSettings() = Settings(
        carBtAddress = this[K.carAddr],
        carBtName = this[K.carName],
        autoOpenListen = this[K.autoOpen] ?: false,
        driveEndPrompt = this[K.driveEnd] ?: true,
        bedtimeEnabled = this[K.bedOn] ?: true,
        // D380 review fix: a stored bedtime outside the clock (an old web/Claude value) is read as the nearest real time,
        // so the reminder, the screens and the phone's own backups (checked by BackupCheck.inspect) always work.
        bedtimeHour = Settings.clockHour(this[K.bedH]),
        bedtimeMinute = Settings.clockMinute(this[K.bedM]),
        dailyGoal = this[K.goal] ?: 2,
        listenPackage = this[K.listen]?.takeIf { it.isNotBlank() } ?: Settings.DEFAULT_LISTEN,
        mihonPackage = this[K.mihon]?.takeIf { it.isNotBlank() } ?: Settings.DEFAULT_MIHON,
        unlocked = this[K.unlocked] ?: emptySet(),
        timerItemId = this[K.timerItem] ?: -1,
        timerStart = this[K.timerStart] ?: 0,
        backupUri = this[K.backupUri],
        lastBackupAt = this[K.lastBackup] ?: 0,
        backupFolderUri = this[K.backupFolder],
        lastFolderBackupAt = this[K.lastFolderBackup] ?: 0,
        backupError = this[K.backupError] ?: "",
        backupErrorAt = this[K.backupErrorAt] ?: 0,
        folderError = this[K.folderError] ?: "",
        folderErrorAt = this[K.folderErrorAt] ?: 0,
        cloudHoldSince = this[K.cloudHold] ?: 0,
        dayRuleAt = this[K.dayRuleAt] ?: 0,
        enrichedPrefill = this[K.enriched] ?: false,
        seedVersion = this[K.seed] ?: 0,
        streakFreeze = this[K.freeze] ?: true,
        bedtimeEpisodes = this[K.bedEps] ?: 2,
        windDown = this[K.windDown] ?: true,
        windDownDnd = this[K.windDnd] ?: false,
        dndByUs = this[K.dndByUs] ?: false,
        driveStart = this[K.driveStart] ?: 0,
        scrollApps = this[K.scrollApps] ?: emptySet(),
        snoozeUntil = this[K.snooze] ?: 0,
        dealItem = this[K.dealItem] ?: 0,
        dealAt = this[K.dealAt] ?: 0,
        caught = this[K.caught] ?: 0,
        choseHobby = this[K.chose] ?: 0,
        pauseDays = this[K.pauseDays] ?: "",
        pausedSince = this[K.pausedSince] ?: "",
        caughtWeek = this[K.caughtWeek] ?: "",
        caughtPrevWeek = this[K.caughtPrevWeek] ?: "",
        weeklyRecap = this[K.weeklyRecap] ?: true,
        shortsBlock = this[K.shortsBlock] ?: true,
        shortsPassUntil = this[K.shortsPass] ?: 0,
        blockCount = this[K.blockCount] ?: 0,
        undoJson = this[K.undoJson],
        undoAt = this[K.undoAt] ?: 0,
        undoLabel = this[K.undoLabel],
        milestones = this[K.milestones] ?: emptySet(),
        anilistUser = this[K.anilist] ?: "",
        steamId = this[K.steamId] ?: "",
        listenSync = this[K.listenSync] ?: true,
        // P7-09c F03: hidden and cut at the one read boundary, so Settings, the status upload and every other reader get safe
        // text, also for lines saved before redaction-on-write (P7-09a). The stored lines are not rewritten.
        syncInfo = com.hobbies.tracker.system.Redact.lines(asMap().entries.filter { it.key.name.startsWith("sync_") }.associate { it.key.name.removePrefix("sync_") to it.value.toString() }),
        lastAutoSync = this[K.lastAutoSync] ?: 0,
        widgetTick = this[K.widgetTick] ?: 0,
        ui = UiPrefs.decode(this[K.ui]),
        bar = BarPrefs.decode(this[K.bar]),
        reward = RewardBarPrefs.decode(this[K.reward]),
        gameMaster = this[K.gameMaster] ?: true,
        ranks = this[K.ranks] ?: false,
        characterTalk = this[K.characterTalk] ?: false,
    )

    suspend fun setCar(address: String?, name: String?) = context.store.edit {
        if (address == null) { it.remove(K.carAddr); it.remove(K.carName) } else { it[K.carAddr] = address; it[K.carName] = name ?: address }
    }
    suspend fun setAutoOpen(v: Boolean) = context.store.edit { it[K.autoOpen] = v }
    suspend fun setDriveEnd(v: Boolean) = context.store.edit { it[K.driveEnd] = v }
    suspend fun setBedtime(enabled: Boolean, hour: Int, minute: Int) = context.store.edit {
        it[K.bedOn] = enabled; it[K.bedH] = hour; it[K.bedM] = minute
    }
    suspend fun setGoal(v: Int) = context.store.edit { it[K.goal] = v.coerceIn(1, 10) }
    suspend fun setPackages(listen: String, mihon: String) = context.store.edit { it[K.listen] = listen.trim(); it[K.mihon] = mihon.trim() }
    suspend fun setRawg(v: String) = secrets.setRawgKey(v)

    /**
     * B05a: moves a RAWG key saved by an older version from the settings (which Google's device backup copies)
     * into the secrets store (left out of every backup). Safe to run on every start: the key is written to the
     * secrets first and only then removed from the settings, so a crash in between loses nothing.
     */
    suspend fun moveRawgKeyToSecrets() {
        val old = context.store.data.first()[K.rawg]
        val plan = SecretMove.plan(old, secrets.get().rawgKey)
        plan.toSecrets?.let { secrets.setRawgKey(it) }
        if (plan.clearOld) context.store.edit { it.remove(K.rawg) }
    }

    /** Hobbies Test only (B05a emulator check): puts a key where versions before B05a saved it / reads that place. */
    suspend fun testPlantLegacyRawg(v: String) {
        if (!com.hobbies.tracker.BuildConfig.IS_TEST) return
        context.store.edit { it[K.rawg] = v }
        secrets.setRawgKey("")
    }
    suspend fun testLegacyRawg(): String? = if (com.hobbies.tracker.BuildConfig.IS_TEST) context.store.data.first()[K.rawg] else null
    suspend fun addUnlocked(ids: Set<String>) = context.store.edit { it[K.unlocked] = (it[K.unlocked] ?: emptySet()) + ids }
    suspend fun setTimer(itemId: Long, start: Long) = context.store.edit { it[K.timerItem] = itemId; it[K.timerStart] = start }
    /**
     * B04a closeout: the running timer as a note that is cleared only after its session is saved
     * ([com.hobbies.tracker.data.ProgressOps.stopTimer]); a failed or interrupted save keeps it.
     */
    val timerNote = object : PendingNote<TimerNote> {
        override suspend fun peek(): TimerNote? = get().let { if (it.timerItemId > 0) TimerNote(it.timerItemId, it.timerStart) else null }
        override suspend fun clearIf(expected: TimerNote) { context.store.edit {
            if (it[K.timerItem] == expected.itemId && (it[K.timerStart] ?: 0L) == expected.start) { it.remove(K.timerItem); it.remove(K.timerStart) }
        } }
    }
    suspend fun clearTimer() = context.store.edit { it.remove(K.timerItem); it.remove(K.timerStart) }
    suspend fun setBackupUri(v: String?) = context.store.edit { if (v == null) it.remove(K.backupUri) else it[K.backupUri] = v }
    suspend fun setLastBackup(v: Long) = context.store.edit { it[K.lastBackup] = v; it.remove(K.backupError); it.remove(K.backupErrorAt) }
    suspend fun setBackupFolder(v: String?) = context.store.edit {
        if (v == null) it.remove(K.backupFolder) else it[K.backupFolder] = v
        // A new or removed folder starts with a clean slate for its own status.
        it.remove(K.lastFolderBackup); it.remove(K.folderError); it.remove(K.folderErrorAt)
    }
    suspend fun setLastFolderBackup(v: Long) = context.store.edit { it[K.lastFolderBackup] = v; it.remove(K.folderError); it.remove(K.folderErrorAt) }
    suspend fun setFolderError(why: String) = context.store.edit { it[K.folderError] = why.take(300); it[K.folderErrorAt] = System.currentTimeMillis() }
    suspend fun setBackupError(why: String) = context.store.edit { it[K.backupError] = why.take(300); it[K.backupErrorAt] = System.currentTimeMillis() }
    /** B03b: remembers once when the one day rule arrived on this phone (for the streak of saves without a hero). */
    /** B04a: restore puts back the switch-over moment of the backup (exact restore). */
    suspend fun setDayRuleAt(at: Long) = context.store.edit { it[K.dayRuleAt] = at }
    suspend fun markDayRule(now: Long) = context.store.edit { if ((it[K.dayRuleAt] ?: 0L) <= 0L) it[K.dayRuleAt] = now }
    suspend fun setCloudHold(since: Long) = context.store.edit { if (since <= 0) it.remove(K.cloudHold) else it[K.cloudHold] = since }

    /** B02b: sets exactly the portable settings of a backup, all in one DataStore edit (null = leave as is). */
    suspend fun applyPortable(p: com.hobbies.tracker.backup.PortableSettings) = context.store.edit {
        p.dailyGoal?.let { v -> it[K.goal] = v }
        p.bedtimeEnabled?.let { v -> it[K.bedOn] = v }
        p.bedtimeHour?.let { v -> it[K.bedH] = v }
        p.bedtimeMinute?.let { v -> it[K.bedM] = v }
        p.bedtimeEpisodes?.let { v -> it[K.bedEps] = v }
        p.streakFreeze?.let { v -> it[K.freeze] = v }
        p.windDown?.let { v -> it[K.windDown] = v }
        p.windDownDnd?.let { v -> it[K.windDnd] = v }
        p.autoOpenListen?.let { v -> it[K.autoOpen] = v }
        p.driveEndPrompt?.let { v -> it[K.driveEnd] = v }
        p.listenPackage?.let { v -> it[K.listen] = v }
        p.mihonPackage?.let { v -> it[K.mihon] = v }
        p.anilistUser?.let { v -> it[K.anilist] = v }
        p.steamId?.let { v -> it[K.steamId] = v }
        p.listenSync?.let { v -> it[K.listenSync] = v }
        p.shortsBlock?.let { v -> it[K.shortsBlock] = v }
        p.weeklyRecap?.let { v -> it[K.weeklyRecap] = v }
        p.scrollApps?.let { v -> it[K.scrollApps] = v.toSet() }
        p.achievements?.let { v -> it[K.unlocked] = v.toSet() }
        p.milestones?.let { v -> it[K.milestones] = v.toSet() }
        p.pauseDays?.let { v -> it[K.pauseDays] = v }
        p.pausedSince?.let { v -> if (v.isEmpty()) it.remove(K.pausedSince) else it[K.pausedSince] = v }
        p.caught?.let { v -> it[K.caught] = v }
        p.caughtWeek?.let { v -> it[K.caughtWeek] = v }
        p.caughtPrevWeek?.let { v -> it[K.caughtPrevWeek] = v }
        p.choseHobby?.let { v -> it[K.chose] = v }
        p.blockCount?.let { v -> it[K.blockCount] = v }
    }
    /** B12: saves the appearance (and, later, Home) preferences. Default values are left out of the stored text. */
    suspend fun setUi(v: UiPrefs) = context.store.edit { it[K.ui] = UiPrefs.encode(v) }
    /** B12: changes the stored preferences in one edit (reads the newest value, so two quick taps never undo each other). */
    suspend fun updateUi(change: (UiPrefs) -> UiPrefs) = context.store.edit { it[K.ui] = UiPrefs.encode(change(UiPrefs.decode(it[K.ui]))) }
    /** B12: the stored text as is (for the backup and its check). */
    /** B14: the Continue bar's choices (this phone only). */
    suspend fun updateBar(change: (BarPrefs) -> BarPrefs) = context.store.edit { it[K.bar] = BarPrefs.encode(change(BarPrefs.decode(it[K.bar]))) }

    /** P5-02c: the game master switch (this phone only). */
    suspend fun setGameMaster(on: Boolean) = context.store.edit { it[K.gameMaster] = on }
    suspend fun setCharacterTalk(on: Boolean) = context.store.edit { it[K.characterTalk] = on }

    /** P6-11: the endgame ranks switch (this phone only). */
    suspend fun setRanks(on: Boolean) = context.store.edit { it[K.ranks] = on }

    /** P5-02a: the next reward bar's choices (this phone only). */
    suspend fun updateReward(change: (RewardBarPrefs) -> RewardBarPrefs) = context.store.edit { it[K.reward] = RewardBarPrefs.encode(change(RewardBarPrefs.decode(it[K.reward]))) }

    suspend fun uiText(): String = UiPrefs.encode(get().ui)

    suspend fun setSeedVersion(v: Int) = context.store.edit { it[K.seed] = v }
    suspend fun setEnriched() = context.store.edit { it[K.enriched] = true }

    suspend fun setStreakFreeze(v: Boolean) = context.store.edit { it[K.freeze] = v }
    suspend fun setBedtimeEpisodes(v: Int) = context.store.edit { it[K.bedEps] = v.coerceIn(1, 6) }
    suspend fun setWindDown(v: Boolean) = context.store.edit { it[K.windDown] = v }
    suspend fun setWindDownDnd(v: Boolean) = context.store.edit { it[K.windDnd] = v }
    suspend fun setDndByUs(v: Boolean) = context.store.edit { it[K.dndByUs] = v }
    suspend fun setDriveStart(v: Long) = context.store.edit { it[K.driveStart] = v }
    suspend fun setScrollApps(v: Set<String>) = context.store.edit { it[K.scrollApps] = v }
    suspend fun setSnooze(v: Long) = context.store.edit { it[K.snooze] = v }
    /** Pop-up deal (D1000): open a deal on [itemId] (0 ends it). */
    suspend fun setDeal(itemId: Long, at: Long) = context.store.edit { it[K.dealItem] = itemId; it[K.dealAt] = at }
    /** Pop-up deal kept: the free minutes start and the deal ends, in one step. */
    suspend fun grantDeal(until: Long) = context.store.edit { it[K.snooze] = until; it[K.dealItem] = 0; it[K.dealAt] = 0 }
    suspend fun addCaught() = context.store.edit {
        it[K.caught] = (it[K.caught] ?: 0) + 1
        // Also count this week's catches for the weekly recap.
        val week = WeekCount.currentWeek()
        val cur = WeekCount.parse(it[K.caughtWeek])
        if (cur != null && cur.first != week) it[K.caughtPrevWeek] = it[K.caughtWeek]!!
        val n = if (cur?.first == week) cur.second + 1 else 1
        it[K.caughtWeek] = "$week:$n"
    }
    suspend fun setWeeklyRecap(v: Boolean) = context.store.edit { it[K.weeklyRecap] = v }
    suspend fun setShortsBlock(v: Boolean) = context.store.edit { it[K.shortsBlock] = v }
    suspend fun setShortsPass(until: Long) = context.store.edit { it[K.shortsPass] = until }
    /** Counts one block and returns the new total (it decides which hobby the card recommends). */
    suspend fun addBlock(): Int {
        var n = 0
        context.store.edit { n = (it[K.blockCount] ?: 0) + 1; it[K.blockCount] = n }
        return n
    }
    /** Starts a break today. */
    suspend fun startPause(today: java.time.LocalDate) = context.store.edit { if ((it[K.pausedSince] ?: "").isEmpty()) it[K.pausedSince] = today.toString() }

    /** Ends the break: the days from its start until yesterday are kept as break days. Today counts normally again. */
    suspend fun endPause(today: java.time.LocalDate) = context.store.edit {
        val since = (it[K.pausedSince] ?: "").let { v -> runCatching { java.time.LocalDate.parse(v) }.getOrNull() }
        if (since != null) {
            val days = PauseDays.parse(it[K.pauseDays] ?: "") + PauseDays.range(since, today.minusDays(1))
            it[K.pauseDays] = PauseDays.format(days)
        }
        it.remove(K.pausedSince)
    }

    suspend fun addChoseHobby() = context.store.edit { it[K.chose] = (it[K.chose] ?: 0) + 1 }
    /** B04a closeout: the stored undo text and when it was made; cleared by [clearUndoIf] only after Undo is settled. */
    suspend fun peekUndo(): Pair<String, Long>? = get().let { p -> p.undoJson?.let { it to p.undoAt } }
    /** Clears the undo note only if it is still [json] made at [at] (a newer +1's note stays). */
    suspend fun clearUndoIf(json: String, at: Long) = context.store.edit {
        if (it[K.undoJson] == json && (it[K.undoAt] ?: 0L) == at) { it.remove(K.undoJson); it.remove(K.undoAt); it.remove(K.undoLabel) }
    }
    suspend fun setUndo(json: String?, label: String?) = context.store.edit {
        if (json == null) { it.remove(K.undoJson); it.remove(K.undoAt); it.remove(K.undoLabel) }
        else { it[K.undoJson] = json; it[K.undoAt] = System.currentTimeMillis(); it[K.undoLabel] = label ?: "" }
    }
    suspend fun addMilestone(emoji: String, text: String) = context.store.edit {
        val entry = "${System.currentTimeMillis()}|$emoji|$text"
        it[K.milestones] = ((it[K.milestones] ?: emptySet()) + entry).sortedByDescending { e -> e.substringBefore('|').toLongOrNull() ?: 0L }.take(40).toSet()
    }
    suspend fun setAnilistUser(v: String) = context.store.edit { it[K.anilist] = v.trim() }
    suspend fun setSteamId(v: String) = context.store.edit { it[K.steamId] = v.trim() }
    suspend fun setListenSync(v: Boolean) = context.store.edit { it[K.listenSync] = v }
    /** P7-09 PRIV-3: redacted at the one place it is written (this store is in every game backup). */
    suspend fun setSyncInfo(source: String, text: String) = context.store.edit { it[K.sync(source)] = com.hobbies.tracker.system.Redact.text(text) }
    suspend fun setLastAutoSync(v: Long) = context.store.edit { it[K.lastAutoSync] = v }
    /** Nudges widgets to redraw (e.g. when the Undo button should disappear). */
    suspend fun touchWidget() = context.store.edit { it[K.widgetTick] = System.currentTimeMillis() }

    suspend fun widgetMoment(appWidgetId: Int): Moment? =
        context.store.data.first()[K.widgetMoment(appWidgetId)]?.let { n -> runCatching { Moment.valueOf(n) }.getOrNull() }
    suspend fun setWidgetMoment(appWidgetId: Int, m: Moment) = context.store.edit { it[K.widgetMoment(appWidgetId)] = m.name }

    /** Keys, tokens and passwords live apart, and are left out of Google backups. */
    val secrets = Secrets(context)
}

private val Context.secretStore by preferencesDataStore("secrets")

data class SecretValues(
    val steamKey: String = "",
    val traktClientId: String = "",
    val traktSecret: String = "",
    val traktAccess: String = "",
    val traktRefresh: String = "",
    val traktExpires: Long = 0,
    /** Public Trakt profile to read instead of signing in (no app connection used). */
    val traktUser: String = "",
    val psnNpsso: String = "",
    val psnAccess: String = "",
    val psnRefresh: String = "",
    val psnAccessExp: Long = 0,
    /** When the PlayStation sign-in stops working (0 = not known yet). */
    val psnRefreshExp: Long = 0,
    /** Day number (days since 1970) of the last "PlayStation runs out soon" reminder. */
    val psnWarnedDay: Long = 0,
    /** B05a: the optional RAWG key (game info) lives here now, left out of every backup. */
    val rawgKey: String = "",
    /** B20: the optional IGDB (Twitch developer) app id and secret for game lengths ("time to beat"); never in a backup. */
    val igdbId: String = "",
    val igdbSecret: String = "",
)

/** B05a: what to do with a key found in the old (backed-up) settings. Pure, so it is unit-tested. */
object SecretMove {
    data class Plan(val toSecrets: String?, val clearOld: Boolean)
    fun plan(oldValue: String?, secretValue: String): Plan = when {
        oldValue == null -> Plan(null, false)
        oldValue.isBlank() -> Plan(null, true)
        // A key saved in the secrets already wins (it was set after the move); the old copy is just removed.
        secretValue.isNotBlank() -> Plan(null, true)
        else -> Plan(oldValue.trim(), true)
    }
}

class Secrets(private val context: Context) {
    private object S {
        val steamKey = stringPreferencesKey("steam_key")
        val tId = stringPreferencesKey("trakt_client_id")
        val tSecret = stringPreferencesKey("trakt_secret")
        val tAccess = stringPreferencesKey("trakt_access")
        val tRefresh = stringPreferencesKey("trakt_refresh")
        val tExp = longPreferencesKey("trakt_expires")
        val tUser = stringPreferencesKey("trakt_user")
        val npsso = stringPreferencesKey("psn_npsso")
        val pAccess = stringPreferencesKey("psn_access")
        val pRefresh = stringPreferencesKey("psn_refresh")
        val pExp = longPreferencesKey("psn_access_exp")
        val pRefreshExp = longPreferencesKey("psn_refresh_exp")
        val pWarned = longPreferencesKey("psn_warned_day")
        val rawg = stringPreferencesKey("rawg_key")
        val igdbId = stringPreferencesKey("igdb_id")
        val igdbSecret = stringPreferencesKey("igdb_secret")
    }

    val flow: Flow<SecretValues> = context.secretStore.data.map { p ->
        SecretValues(
            steamKey = p[S.steamKey] ?: "",
            traktClientId = p[S.tId] ?: "", traktSecret = p[S.tSecret] ?: "",
            traktAccess = p[S.tAccess] ?: "", traktRefresh = p[S.tRefresh] ?: "", traktExpires = p[S.tExp] ?: 0, traktUser = p[S.tUser] ?: "",
            psnNpsso = p[S.npsso] ?: "", psnAccess = p[S.pAccess] ?: "", psnRefresh = p[S.pRefresh] ?: "", psnAccessExp = p[S.pExp] ?: 0,
            psnRefreshExp = p[S.pRefreshExp] ?: 0, psnWarnedDay = p[S.pWarned] ?: 0, rawgKey = p[S.rawg] ?: "",
            igdbId = p[S.igdbId] ?: "", igdbSecret = p[S.igdbSecret] ?: "",
        )
    }

    suspend fun get(): SecretValues = flow.first()

    suspend fun setSteamKey(v: String) = context.secretStore.edit { it[S.steamKey] = v.trim() }
    suspend fun setIgdb(id: String, secret: String) = context.secretStore.edit {
        if (id.isBlank() || secret.isBlank()) { it.remove(S.igdbId); it.remove(S.igdbSecret) } else { it[S.igdbId] = id.trim(); it[S.igdbSecret] = secret.trim() }
    }
    suspend fun setRawgKey(v: String) = context.secretStore.edit { if (v.isBlank()) { it.remove(S.rawg) } else { it[S.rawg] = v.trim() } }
    suspend fun setTraktApp(id: String, secret: String) = context.secretStore.edit { it[S.tId] = id.trim(); it[S.tSecret] = secret.trim() }
    suspend fun setTraktTokens(access: String, refresh: String, expires: Long) = context.secretStore.edit {
        it[S.tAccess] = access; it[S.tRefresh] = refresh; it[S.tExp] = expires
    }
    suspend fun setTraktUser(v: String) = context.secretStore.edit {
        it[S.tUser] = v.trim().substringAfterLast("/users/").substringBefore("/").trim('@', ' ', '/')
    }
    suspend fun clearTrakt() = context.secretStore.edit { it.remove(S.tAccess); it.remove(S.tRefresh); it.remove(S.tExp) }
    suspend fun setNpsso(v: String) = context.secretStore.edit {
        it[S.npsso] = v.trim(); it.remove(S.pAccess); it.remove(S.pRefresh); it.remove(S.pExp)
        it.remove(S.pRefreshExp); it.remove(S.pWarned)
    }
    suspend fun setPsnTokens(access: String, refresh: String, accessExp: Long, refreshExp: Long?) = context.secretStore.edit {
        it[S.pAccess] = access; it[S.pRefresh] = refresh; it[S.pExp] = accessExp
        if (refreshExp != null) it[S.pRefreshExp] = refreshExp
    }
    /** The saved sign-in no longer works: forget the tokens so the app stops calling it "connected". */
    suspend fun dropPsnTokens() = context.secretStore.edit { it.remove(S.pAccess); it.remove(S.pRefresh); it.remove(S.pExp); it.remove(S.pRefreshExp) }
    suspend fun setPsnWarnedDay(day: Long) = context.secretStore.edit { it[S.pWarned] = day }
    suspend fun clearPsn() = context.secretStore.edit {
        it.remove(S.npsso); it.remove(S.pAccess); it.remove(S.pRefresh); it.remove(S.pExp); it.remove(S.pRefreshExp); it.remove(S.pWarned)
    }
}

/** Small helper for "weekId:count" strings. A week id looks like 202648 (year + ISO week). */
object WeekCount {
    fun weekOf(d: java.time.LocalDate): Int =
        d.get(java.time.temporal.IsoFields.WEEK_BASED_YEAR) * 100 + d.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR)
    fun currentWeek(): Int = weekOf(java.time.LocalDate.now())
    fun parse(v: String?): Pair<Int, Int>? {
        val parts = v?.split(':') ?: return null
        if (parts.size != 2) return null
        val w = parts[0].toIntOrNull() ?: return null
        val n = parts[1].toIntOrNull() ?: return null
        return w to n
    }
    /** Catches in the given week, from the two stored counters. */
    fun caughtIn(week: Int, s: Settings): Int =
        listOf(s.caughtWeek, s.caughtPrevWeek).mapNotNull { parse(it) }.firstOrNull { it.first == week }?.second ?: 0
}

/** Break days: stored as ISO dates; an ongoing break covers every day from its start until today. */
object PauseDays {
    fun parse(v: String): Set<java.time.LocalDate> = v.split(',').mapNotNull { runCatching { java.time.LocalDate.parse(it.trim()) }.getOrNull() }.toSet()
    fun format(days: Set<java.time.LocalDate>): String = days.sorted().joinToString(",")
    fun range(from: java.time.LocalDate, to: java.time.LocalDate): Set<java.time.LocalDate> =
        if (to.isBefore(from)) emptySet() else generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.toSet()
    /** B03b: "today" is the current game day (a break started at 01:00 covers the evening before it, as the streak does). */
    fun of(s: Settings, today: java.time.LocalDate = DayRules.gameDay(System.currentTimeMillis(), java.time.ZoneId.systemDefault())): Set<java.time.LocalDate> {
        val since = runCatching { java.time.LocalDate.parse(s.pausedSince) }.getOrNull()
        return parse(s.pauseDays) + (since?.let { range(it, today) } ?: emptySet())
    }
}
