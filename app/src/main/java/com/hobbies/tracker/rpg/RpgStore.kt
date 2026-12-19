package com.hobbies.tracker.rpg

import android.content.Context
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.repo
import com.hobbies.tracker.system.CrashLog
import com.hobbies.tracker.system.Notifier
import com.hobbies.tracker.widget.WidgetUpdater
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/**
 * Keeps the hero's saved state (class, gold, stickers, home, perks, …) in a small file,
 * and hands out rewards for new loot drops, kills, quests, raids and level-ups.
 */
class RpgStore(private val context: Context) {
    companion object {
        /**
         * P7-06 C1: today's row from ONE read: the settings ([readPrefs], once), the snapshot made with exactly those
         * settings ([readSnapshot] gets them: ChatGPT closeout F02-R), the hero after that read ([state]), and the key
         * text of those same settings (ChatGPT closeout F02). Settings that moved during the build = no key text.
         */
        internal suspend fun todayBuild(now: Long, zone: java.time.ZoneId, readPrefs: suspend () -> com.hobbies.tracker.data.Settings,
            readSnapshot: suspend (com.hobbies.tracker.data.Settings) -> Pair<Set<com.hobbies.tracker.data.Moment>, com.hobbies.tracker.data.Snapshot>?,
            state: () -> RpgState, rowOf: suspend (RpgState) -> Pair<kotlinx.serialization.json.JsonElement, Int>,
            onError: (Throwable) -> Unit = {}): com.hobbies.tracker.cloud.TodayBuild {
            val prefs = readPrefs()
            val read = readSnapshot(prefs)
            val st = state()
            val (row, fp) = rowOf(st)
            if (read == null || st.cls == null) return com.hobbies.tracker.cloud.TodayBuild(row, fp, null, emptyList(), emptyList(), null)
            val (off, snap) = read
            val content = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                runCatching { com.hobbies.tracker.cloud.HeroToday.content(st, snap, com.hobbies.tracker.cloud.HeroToday.Inputs(prefs.unlocked, prefs.streakFreeze, prefs.reward.pinned, off, now, zone)) }
                    .onFailure(onError).getOrNull()
            }
            val after = readPrefs()
            val keyText = if (after != prefs || off != prefs.ui.offMoments) null else com.hobbies.tracker.cloud.HeroToday.keyText(prefs.streakFreeze,
                com.hobbies.tracker.data.PauseDays.format(com.hobbies.tracker.data.PauseDays.of(prefs)), prefs.dayRuleAt, off, prefs.reward.pinned,
                prefs.unlocked, snap.replays.toList(), zone, Stable.clockOf(st, zone).gameDay(now).toString())
            return com.hobbies.tracker.cloud.TodayBuild(row, fp, content, snap.items, snap.logs, keyText)
        }

        /**
         * B03b: what a bought freeze covers. It can protect the current game day (which ends at 04:00) or a later one,
         * never a day that had already ended when it was bought.
         */
        const val FREEZE_READY = Stable.FREEZE_READY
        const val SAVE_FAILED = "Couldn't save. Nothing was spent."
        /** P4-14b: the safety copy written before the hero's first favourite, look or Cozy mark. */
        const val SAFETY_TAG = "p414b"
        /** P5-02b: the safety copy made once before the switch-over to saved quests and raids. */
        const val SWITCH_TAG = "p502b"
        /** P5-03a: the safety copy before first wins and combos are switched on (when the quests already switched). */
        const val WINS_TAG = "p503a"
        /** P5-03b: the safety copy before the one-time move of the night stash and big-moment queue into the vault. */
        const val VAULT_TAG = "p503b"
        /** P5-04a: the safety copy before the first hero identity is written. */
        const val IDENTITY_TAG = "p504a"
        /** P5-05a: the safety copy before the wardrobe is started (the first wardrobe write, D158 pattern). */
        const val WARDROBE_TAG = "p505a"
        /** P5-08a: the safety copy before the companions' rollout (the first companion write). */
        const val COMPANION_TAG = "p508a"
        /** P5-11: the safety copy before the card book's rollout (the card migration, D226). */
        const val CARDS_TAG = "p511"
        /** P5-06b: the safety copy before boss fights are switched on (`encountersFrom` stamped once, D209). */
        const val ENCOUNTERS_TAG = "p506b"
        /** P6-09: the safety copy before collection rewards are switched on (`collectionsFrom` stamped once, D262). */
        const val COLLECTIONS_TAG = "p609"
        /** P6-11b: the safety copy before the hero's first ascension mark ever (D686). */
        const val ASCEND_TAG = "p611"
        /** P4-14b: what an in-flight mark is tied to (restore generation + online hero replacements). */
        internal val markGuard = MarkGuard(com.hobbies.tracker.backup.RestoreGuard.epoch)
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /**
     * B04b: true while another device is the hero's writer (after you recovered your profile on a new phone). The hero
     * is then shown here exactly as it is online, and nothing here changes it: no rewards, shop, gear or renames.
     */
    private val _readOnly = MutableStateFlow(false)
    val readOnly: StateFlow<Boolean> = _readOnly
    fun setReadOnly(on: Boolean) { _readOnly.value = on }

    /**
     * P4-07 closeout: the hero file, its lock, the ledger guard and the restore mark ([HeroBook], unit-tested). B02b: no
     * hero changes at all while a backup is restored or recovered; B04b: only the hero's writer device changes it.
     */
    private val book = HeroBook(
        context.filesDir,
        blocked = { com.hobbies.tracker.backup.RestoreGuard.active || _readOnly.value },
        report = { what, e -> runCatching { CrashLog.error(context, what, e) } },
    )
    private val lock get() = book.lock
    private val _state get() = book.state
    val state: StateFlow<RpgState> = book.state

    /** Hobbies Test only (debug hooks in this module): a change through the same guarded, ledger-checked update. */
    internal suspend fun updateForTest(f: (RpgState) -> RpgState): RpgState = book.update(f).state

    /** P4-07: the pending restore mark (time, reason), or null. Read by the Hobbies Test restore check. */
    fun restoreMark(): Pair<Long, String>? = book.restoreMark()?.let { it.at to it.why }

    /** P4-07 closeout: a rolled-back restore put the phone's own hero back; its celebrations are not dropped. */
    fun clearRestoreMark() = book.dropMark()

    /** Hobbies Test only: the kept full copies of heroes replaced by the online profile's (P4-07 closeout). */
    fun keptLedgers(): List<java.io.File> = book.keptLedgers()

    /**
     * P4-07 closeout: [onFail] runs when the hero file can't be written (full storage, rename refused). The old file and
     * the state on screen then stay exactly as they were, nothing is claimed, and the app doesn't crash.
     */
    private suspend fun update(onFail: () -> Unit = {}, f: (RpgState) -> RpgState): RpgState {
        val c = book.update(f)
        if (c.outcome == HeroBook.Outcome.FAILED) onFail()
        return c.state
    }

    suspend fun hero(st: RpgState = _state.value): Hero {
        val repo = context.repo
        val snap = repo.snapshotNow()
        val p = repo.prefs.get()
        return Rpg.hero(snap, st, p.unlocked, p.streakFreeze)
    }

    // ------------------------------------------------------------------ setup

    /** Makes the hero. Past progress is counted, so the hero starts at a fitting level with the loot already earned. */
    suspend fun create(cls: HeroClass, name: String, favourite: Moment? = null) {
        update { it.copy(heroClass = cls.name, name = name.trim().ifBlank { "Hero" }, startedAt = if (it.startedAt > 0) it.startedAt else System.currentTimeMillis(), seed = if (it.seed != 0L) it.seed else System.nanoTime()) }
        // P4-14b: the first round books the past progress at the class rule (as before) and finishes the hero's set-up;
        // the favourite is written at the end of that same round, so the set-up can never erase it. (A brand-new hero has
        // nothing to protect yet, so no safety copy is made here.)
        val then: ((RpgState) -> RpgState)? = favourite?.let { m -> { st -> Stable.withFavourite(st, m, System.currentTimeMillis()) } }
        runCatching { process(firstTime = true, then = then) }.onFailure { com.hobbies.tracker.system.CrashLog.error(context, "first rewards", it) }
    }

    // ------------------------------------------------------------------ P4-14b: favourite hobby, look and Cozy (D157, D158)

    enum class MarkResult { DONE, BLOCKED, NO_BACKUP, FAILED }

    /** Hobbies Test only (P414bHooks): the next safety copy fails, to prove the fail-closed path on a device. */
    @Volatile internal var failNextCopyForTest = false

    /**
     * P5-02b: the save (restore generation + hero replacement generation) the switch-over safety copy was made for in this
     * app run, so a round that fails to save doesn't copy again. Closeout F04: bound to that save: after a restore or an
     * online replacement the restored hero needs its own checked copy before it can switch.
     */
    @Volatile internal var switchCopyFor: MarkGuard.Token? = null

    /** P5-03b: the same for the vault move's safety copy (bound to the save it was made of, like [switchCopyFor]). */
    @Volatile internal var vaultCopyFor: MarkGuard.Token? = null
    /** Hobbies Test only (P503bHooks): the next vault-move safety copy fails (its own flag: other copies in the round stay). */
    @Volatile internal var failNextVaultCopyForTest = false
    /** Hobbies Test only (P503bHooks): the screen's own vault hand-over waits, so device checks can't race it. */
    @Volatile var screenHandOverPausedForTest = false

    /** True while the favourite picker and the Cozy switch can be used (not during a restore or on a read-only hero). */
    fun canMark(): Boolean = !com.hobbies.tracker.backup.RestoreGuard.active && !_readOnly.value && Stable.canMark(_state.value)

    suspend fun setFavourite(m: Moment): MarkResult = mark { st, now -> Stable.withFavourite(st, m, now) }
    suspend fun setCozy(on: Boolean): MarkResult = mark { st, now -> Stable.withCozy(st, on, now) }

    /**
     * One mark, written safely ([MarkFlow]): before the hero's first mark ever, a checked safety copy of everything (fail
     * closed: no copy, no change). Then, with progress paused, one reward round that first books every minute already
     * logged at the rate valid until now and adds the mark in the same locked save, so minutes from before a pick never
     * get the new rate. The whole mark is bound to the restore generation it started on.
     */
    private suspend fun mark(f: (RpgState, Long) -> RpgState): MarkResult {
        val r = MarkFlow.run(
            allowed = ::canMark,
            generation = { markGuard.current() },
            hasMarks = { _state.value.stable.let { it.favs.isNotEmpty() || it.looks.isNotEmpty() || it.modes.isNotEmpty() } },
            safetyCopy = {
                if (failNextCopyForTest) { failNextCopyForTest = false; error("safety copy refused (Hobbies Test fault)") }
                com.hobbies.tracker.backup.Backups.safetyCopy(context, SAFETY_TAG)
            },
            progressPaused = { block -> context.repo.withProgressPaused { block() } },
            round = { gen, then -> process(expectGen = gen, then = then) },
            apply = { st -> if (Stable.canMark(st)) f(st, System.currentTimeMillis()) else st },
            onCopyFailed = { CrashLog.error(context, "P4-14b safety copy", it) },
        )
        WidgetUpdater.update(context)
        return r
    }

    // ------------------------------------------------------------------ P5-02b: replace / skip a quest, personal goals

    /**
     * Replaces (once) or skips today's open quest [key]. Nothing is paid or taken: no gold, XP, streak or HP change.
     * Checked again on the saved hero under the lock (a done slot is locked). True when saved.
     */
    suspend fun questAction(key: String, replace: Boolean, busy: Boolean = false): Boolean {
        if (!canMark()) return false
        // Closeout F03: bound to the save it starts on BEFORE anything is read; a restore or online replacement after this
        // point makes the whole action a no-op (checked again in the locked save).
        val gen = markGuard.current() ?: return false
        runCatching { process(expectGen = gen) }
        val repo = context.repo
        val prefs = repo.prefs.get()
        val snap = repo.snapshotNow().let { it.copy(items = com.hobbies.tracker.data.MomentSwitch.settledView(it.items, prefs.ui.offMoments)) }
        if (!markGuard.still(gen)) return false
        var ok = false
        val c = book.update { st ->
            if (!Stable.canMark(st) || com.hobbies.tracker.backup.RestoreGuard.active || !markGuard.still(gen)) return@update st
            val now = System.currentTimeMillis()
            // Review F1/F4: only today's saved slots change. The hero is worked out only to know which quests are done;
            // nothing else it computes (surprise rolls, XP book, bosses) is saved here: that is the reward round's job.
            val h = Rpg.hero(snap, st, prefs.unlocked, prefs.streakFreeze, now)
            val today = h.clock.gameDay(now)
            val day = Stable.dayKey(today)
            if (st.stable.assign[day] == null) return@update st
            val locked = QuestBook.lockedKeys(today, h.quests.filter { it.done }.map { it.key }.toSet(), st.claimed)
            val active = snap.items.filter { it.status == com.hobbies.tracker.data.Status.ACTIVE }.map { it.moment }.toSet()
            // D291: a sized replacement or busy-day slot is measured on the hobby's typical day before today.
            val typ = { m: com.hobbies.tracker.data.Moment -> QuestBook.typical(m, today, snap.logs, h.clock::gameDay) }
            val n = when {
                busy -> QuestBook.busyDay(st.stable, today, locked, now, typ)
                replace -> QuestBook.replace(st.stable, today, key, active, locked, now, typ)
                else -> QuestBook.skip(st.stable, today, key, locked)
            }
            val a = n?.assign?.get(day)
            if (a == null) st else { ok = true; st.copy(stable = st.stable.copy(assign = st.stable.assign + (day to a))) }
        }
        WidgetUpdater.update(context)
        return ok && c.outcome == HeroBook.Outcome.SAVED
    }

    /** Adds a personal goal (D180). True when saved. */
    suspend fun addGoal(g: PersonalGoal): Boolean = goalWrite { st -> if (st.stable.goals.any { it.id == g.id }) null else st.copy(stable = st.stable.copy(goals = st.stable.goals + g)) }

    /** Changes one goal ([GoalBook.pause], [GoalBook.skip], [GoalBook.edit]…). True when saved. */
    suspend fun changeGoal(id: String, f: (PersonalGoal) -> PersonalGoal?): Boolean = goalWrite { st -> GoalBook.update(st, id, f) }

    private suspend fun goalWrite(f: (RpgState) -> RpgState?): Boolean {
        if (!canMark()) return false
        // Closeout F03: bound to the save it started on; a restore or online replacement in between changes nothing.
        val gen = markGuard.current() ?: return false
        var ok = false
        val c = book.update { st ->
            if (!Stable.canMark(st) || com.hobbies.tracker.backup.RestoreGuard.active || !markGuard.still(gen)) st
            else f(st)?.also { ok = true } ?: st
        }
        return ok && c.outcome == HeroBook.Outcome.SAVED
    }

    // ------------------------------------------------------------------ rewards

    /**
     * Gives every reward that hasn't been given yet. Call after any change to progress. P4-07 closeout (finding 4): true
     * when the round's result is on disk (or there was nothing to pay); false when it couldn't run or its save failed, so
     * a Boss defeated recap waiting on it is not opened (it is tried again later).
     */
    suspend fun process(firstTime: Boolean = false, then: ((RpgState) -> RpgState)? = null, expectGen: MarkGuard.Token? = null): Boolean {
        // No rewards are worked out while a backup is being restored (B02b).
        if (com.hobbies.tracker.backup.RestoreGuard.active) return false
        val restoreGen = com.hobbies.tracker.backup.RestoreGuard.generation
        // P4-14b closeout F01: a mark's round runs only on the save the mark started on (checked again in the locked save).
        if (expectGen != null && (restoreGen != expectGen.restore || !markGuard.still(expectGen))) return false
        // Media cards A, ChatGPT F07: the media judgement of this round is bound to the save and online hero it read (also
        // without [expectGen]); a restore or an online replacement since then makes it skip (the next round judges).
        val mediaSave = markGuard.current()
        if (_state.value.cls == null) return true
        val repo = context.repo
        val prefs = repo.prefs.get()
        // P4-03 closeout F05: the history as the Kobo switch says it is (a pick still settling never counts as going).
        // Final F05-R: the switch used is the one in force during the whole history read (a toggle landing between the two
        // reads makes it read again; no lock is taken). If the switch keeps flipping, this round is skipped: nothing is lost.
        // P4-07 closeout (finding 1, final verification 1) + P5-15 ChatGPT F01-R: the round's read tick (the order of reads,
        // never the wall clock) is taken INSIDE the snapshot's transaction, so tick order = snapshot order (also on a re-read).
        val (off, read) = com.hobbies.tracker.data.MomentSwitch.readSettled({ repo.prefs.get().ui.offMoments }, { book.readOrdered { inTx -> repo.snapshotNow(inTx) } }) ?: return false
        val (readTick, raw) = read
        // P7-08 (D351/D720): dormant imported titles take no part in this round (companions, cards, collections, recaps...).
        val snap = com.hobbies.tracker.importx.Imports.rewardView(raw.copy(items = com.hobbies.tracker.data.MomentSwitch.settledView(raw.items, off), offMoments = off))
        // B17: new completions get their recap first, so this round can hand their boss rewards to it.
        val inbox = runCatching { (context.applicationContext as com.hobbies.tracker.HobbiesApp).completions }.getOrNull()
        runCatching { inbox?.reconcile(snap.items) }
        val held = inbox?.heldItems().orEmpty()
        val moments = mutableListOf<BigMoment>()
        // P5-03b: the vault line id (and paid reward id) of each big moment, same order as [moments].
        val momentIds = mutableListOf<Pair<String, String?>>()
        val notify = mutableListOf<BigMoment>()
        var loot: com.hobbies.tracker.ui.fx.FxEvent.Loot? = null
        val surpriseBanners = mutableListOf<com.hobbies.tracker.ui.fx.FxEvent.Surprise>()
        // Surprises wait quietly at night and while driving; they're shown together later.
        val calm = com.hobbies.tracker.system.QuietHours.isQuiet() || com.hobbies.tracker.ui.fx.Motion.driving(prefs)
        val now = System.currentTimeMillis()
        // P5-02b (D182): before the switch-over to saved quests and raids, one checked safety copy (fail closed).
        // Closeout F04: the copy counts only for the save it was made of (restore + replacement generation); the locked save
        // below refuses a round whose restore generation moved, and [switchSave] refuses one whose hero was replaced.
        val switchSave = markGuard.current()
        val switchOk = switchSave != null && switchSave.restore == restoreGen && (switchCopyFor == switchSave || ((!QuestBook.switched(_state.value.stable) || _state.value.stable.winsFrom == 0L) && Stable.canMark(_state.value) && !_readOnly.value && runCatching {
            if (failNextCopyForTest) { failNextCopyForTest = false; error("safety copy refused (Hobbies Test fault)") }
            com.hobbies.tracker.backup.Backups.safetyCopy(context, if (!QuestBook.switched(_state.value.stable)) SWITCH_TAG else WINS_TAG)
        }.onFailure { CrashLog.error(context, "P5-02b safety copy", it) }.isSuccess).also { if (it) switchCopyFor = switchSave })
        // P5-03b (D189): before the one-time move of the old night stash and big-moment queue into the vault, one checked
        // safety copy (fail closed: without it nothing moves and the old lines keep working as before). Bound to the save.
        val vaultSave = markGuard.current()
        val vaultOk = vaultSave != null && vaultSave.restore == restoreGen && (vaultCopyFor == vaultSave || (Vault.needsMove(_state.value) && Stable.canMark(_state.value) && !_readOnly.value && runCatching {
            if (failNextVaultCopyForTest) { failNextVaultCopyForTest = false; error("safety copy refused (Hobbies Test fault)") }
            com.hobbies.tracker.backup.Backups.safetyCopy(context, VAULT_TAG)
        }.onFailure { CrashLog.error(context, "P5-03b safety copy", it) }.isSuccess).also { if (it) vaultCopyFor = vaultSave })
        // P5-05a (design §3.8): before the wardrobe is started, one checked safety copy (fail closed: without it the
        // wardrobe is not started and everything works as before). Bound to the save it was made of.
        val wardSave = markGuard.current()
        val wardOk = wardSave != null && wardSave.restore == restoreGen && (wardrobeCopyFor == wardSave || (!Wardrobe.active(_state.value) && Stable.canMark(_state.value) && !_readOnly.value && runCatching {
            if (failNextWardrobeCopyForTest) { failNextWardrobeCopyForTest = false; error("safety copy refused (Hobbies Test fault)") }
            com.hobbies.tracker.backup.Backups.safetyCopy(context, WARDROBE_TAG)
        }.onFailure { CrashLog.error(context, "P5-05a safety copy", it) }.isSuccess).also { if (it) wardrobeCopyFor = wardSave })
        // P5-08a: before the companions' rollout, one checked safety copy (fail closed: without it no companion is made and
        // everything works as before). Bound to the save it was made of. P5-10: the same copy (taken again if needed) before
        // expedition gifts are switched on (`giftsFrom` stamped once).
        val compSave = markGuard.current()
        val compOk = compSave != null && compSave.restore == restoreGen && (companionCopyFor == compSave || ((!Companions.active(_state.value.stable) || _state.value.stable.giftsFrom == 0L) && Stable.canMark(_state.value) && !_readOnly.value && runCatching {
            if (failNextCompanionCopyForTest) { failNextCompanionCopyForTest = false; error("safety copy refused (Hobbies Test fault)") }
            com.hobbies.tracker.backup.Backups.safetyCopy(context, COMPANION_TAG)
        }.onFailure { CrashLog.error(context, "P5-08a safety copy", it) }.isSuccess).also { if (it) companionCopyFor = compSave })
        // P5-06b (D209): before boss fights are switched on (`encountersFrom` stamped once), one checked safety copy (fail
        // closed: without it nothing is stamped and everything works as before). Bound to the save it was made of.
        val encSave = markGuard.current()
        val encOk = encSave != null && encSave.restore == restoreGen && (encCopyFor == encSave || (_state.value.stable.encountersFrom <= 0L && Stable.canMark(_state.value) && !_readOnly.value && runCatching {
            if (failEncounterCopyForTest) error("safety copy refused (Hobbies Test fault)")
            com.hobbies.tracker.backup.Backups.safetyCopy(context, ENCOUNTERS_TAG)
        }.onFailure { CrashLog.error(context, "P5-06b safety copy", it) }.isSuccess).also { if (it) encCopyFor = encSave })
        // P6-09 (D262): before collection rewards are switched on (`collectionsFrom` stamped once), one checked safety copy
        // (fail closed: without it nothing is stamped and nothing pays). Bound to the save it was made of.
        val colSave = markGuard.current()
        val colOk = colSave != null && colSave.restore == restoreGen && (colCopyFor == colSave || (CollectionBook.needsStart(_state.value) && Stable.canMark(_state.value) && !_readOnly.value && runCatching {
            if (failCollectionsCopyForTest) error("safety copy refused (Hobbies Test fault)")
            com.hobbies.tracker.backup.Backups.safetyCopy(context, COLLECTIONS_TAG)
        }.onFailure { CrashLog.error(context, "P6-09 safety copy", it) }.isSuccess).also { if (it) colCopyFor = colSave })
        // P5-11 (rule 21): before the card migration (the book's rollout) and before milestone cards start (D338), one
        // checked safety copy (fail closed: without it nothing changes and everything works as before). Bound to its save.
        val cardSave = markGuard.current()
        val cardOk = cardSave != null && cardSave.restore == restoreGen && (cardsCopyFor == cardSave || (((!Cards.active(_state.value.cards) && Cards.countsOk(_state.value)) || Cards.needsStart(_state.value)) && Stable.canMark(_state.value) && !_readOnly.value && runCatching {
            if (failNextCardsCopyForTest) { failNextCardsCopyForTest = false; error("safety copy refused (Hobbies Test fault)") }
            com.hobbies.tracker.backup.Backups.safetyCopy(context, CARDS_TAG)
        }.onFailure { CrashLog.error(context, "P5-11 safety copy", it) }.isSuccess).also { if (it) cardsCopyFor = cardSave })
        var stale = false
        val commit = book.update { start ->
            // A restore started after this round read the history: its numbers are stale, so it pays nothing.
            if (com.hobbies.tracker.backup.RestoreGuard.active || com.hobbies.tracker.backup.RestoreGuard.generation != restoreGen) { stale = true; return@update start }
            // P4-14b closeout F01-R: a mark's round saves nothing once its save is gone (restore, or the hero replaced online).
            if (expectGen != null && !markGuard.still(expectGen)) { stale = true; return@update start }
            // Closeout F04: a switch-over copy made of another save (hero replaced online since) never switches this one.
            val switchOk = switchOk && markGuard.still(switchSave!!)
            // B03a: the hero comes back migrated (once) and with its stable inputs brought up to date; that is saved too.
            val (hero, events0) = RewardRound.prepare(start, snap, prefs.unlocked, prefs.streakFreeze, now, protect = book.paidAfter(readTick), switchOk = switchOk)
            // P4-07 closeout (finding 5): an event id is paid (and celebrated) once, also if it came twice.
            val events = events0.distinctBy { it.id }
            // P5-03b: rewards Undo took back in this round turn their vault lines to "revoked" (a redo brings the same line
            // back); the one-time move runs here (nothing to move needs no copy; otherwise only with this save's copy);
            // old revealed lines fold. All in this same save.
            val base0 = Vault.prepare(start, hero.state, now, moveOk = vaultOk && markGuard.still(vaultSave!!))
            // P5-11: the card book rolls out (with this save's copy) BEFORE this round pays, so the round's own cards get
            // full records (review F2); all in this same save.
            val base = if (!Cards.active(base0.cards) && cardOk && markGuard.still(cardSave!!) && base0.ledger.version >= Ledger.VERSION) Cards.activate(base0, now) else base0
            // P4-14b: [then] (a favourite, look or Cozy mark) is added after this round's XP is booked, in the same save.
            // P5-05a: the wardrobe starts (with this save's copy) and its owned peaks / earned auras move up, in this save.
            fun ward0(x0: RpgState): RpgState {
                // P5-06b: boss fights switch on in this save (with this save's copy), on a hero already on the reward rules.
                val x = Encounters.switchOn(x0, now, if (encOk) encSave else null, markGuard)
                val on = if (!Wardrobe.active(x) && wardOk && markGuard.still(wardSave!!)) Wardrobe.activate(x, hero.level, now) else x
                return Wardrobe.advance(on, hero.level, hero.streak, now, shownV = Identity.shown(on.identity)?.v)
            }
            // P5-08a: the companions' rollout (with this save's copy) and their forms, in this same save. Display only.
            // ChatGPT F03 (P5-09+10): falls are judged only by a round that read the titles after the last fall (tick order).
            fun ward1(x: RpgState): RpgState = Companions.round(ward0(x), snap.items, now, compOk && markGuard.still(compSave!!), settle = book.lifeReadAfter(readTick))
            // P5-11 + D338: milestone cards start (with this save's copy) and are granted, each with its vault line (played
            // now, or waiting in the car / at night), in this same save. HeroBook books every sticker change as a card record.
            // P5-15 ChatGPT F01 (D319 R7): like surprises and companion falls, a round that read the history before a
            // newer round judged the milestone cards leaves them as they are (no stale take-back, no stale regrant).
            fun ward2(x0: RpgState): RpgState = ward1(x0).let { inp ->
                book.cardRound(readTick, inp) {
                    // Media cards A (D630): after the milestone cards, in the same guarded round (off until D634 lifts).
                    val cards = Cards.round(inp, hero.bosses, snap.items, now, hero.clock.gameDay(now).toString(), calm,
                        startOk = cardOk && markGuard.still(cardSave!!))
                    if (MediaCards.mayJudge(mediaSave, restoreGen, markGuard)) MediaCards.round(cards, snap.items, now, hero.clock.gameDay(now).toString(), calm) else cards
                }
            }
            // P6-09: collection rewards switch on (with this save's copy); then (ChatGPT F01) the milestones are paid and the
            // completed sets get their marks on the SETTLED hero, after the companions and cards, so a card or final form
            // this round brought counts, and a mark says "paid" only with its claim. All in this same save.
            fun ward(x0: RpgState): RpgState {
                val sets = com.hobbies.tracker.museum.Collections.shipped
                val x = CollectionBook.switchOn(ward2(x0), now, if (colOk) colSave else null, markGuard)
                return CollectionBook.settle(x, snap.items, sets, now, firstTime)
            }
            if (events.isEmpty() && hero.level == base.lastLevel) return@update ward(then?.invoke(base) ?: base)
            val payout = RewardRound.pay(base, events, now, firstTime) { pull, id ->
                // P5-14b (D238, D478 amended by ChatGPT F07): a redo gives the card its first payment gave (from the ledger);
                // other pulls use the pack pool committed now (set-up round: built-in cards only).
                PackCatalog.pull(base.ledger, id, firstTime) { extra ->
                    Rpg.roll(pull, base.perk(Perk.LUCKY), java.util.Random((base.seed xor id.hashCode().toLong()) * 31 + id.length), extra)
                }
            }
            book.notePaid(payout.got.map { it.first.id }.filter { Surprises.isSurprise(it) }, readTick)
            val pulled = payout.got.mapNotNull { it.second }
            val kills = events.filter { it.kind == "kill" }
            // P5-03b (D187, D188): every surprise, first win and combo gets its vault line in this same save: shown now as
            // a banner (revealed), or at night / in the car kept waiting until the next lively moment. Nothing is dropped.
            var vault = payout.state.vault
            for ((e, got) in payout.got) {
                if (Surprises.isSurprise(e.id) && !firstTime) {
                    val line = surpriseLine(e, got).first
                    if (!calm) surpriseBanners += line
                    vault = Vault.surprise(vault, e.id, e.kind, line.title, line.sub, calm, now)
                }
            }
            var st = payout.state.copy(vault = vault)
            // B21 (D67): each run's completion record lists its boss rewards (RewardRound.prepare and pay, closeout F03).
            val gold = st.gold
            val st0 = base

            // B17: a boss whose title has a Boss defeated recap waiting: its gold, stickers, gear (and a level-up in
            // the same round) are listed in that recap, which is the only celebration of that completion.
            val split = if (firstTime) RecapRewards.Split(emptyList(), emptySet(), false)
                else RecapRewards.split(payout.got, kills, held, if (hero.level > st0.lastLevel && st0.lastLevel > 0) hero.level else null, refunds = payout.refunds)
            val tagged = split.tagged
            val recapped = split.recapped
            val otherKills = kills.filter { it.id !in recapped }
            // P5-03b review A-1/B-1/B-2: the big moments and their vault line ids come from one pure, tested function.
            Vault.roundMoments(
                firstTime = firstTime, level = hero.level, clsLabel = st.cls!!.label,
                levelUp = hero.level > st0.lastLevel && st0.lastLevel > 0 && !split.levelFolded,
                startText = "Your past progress counts: ${events.count { it.kind == "kill" }} bosses defeated, ${pulled.size} stickers and ${gold} gold to start with.",
                // P5-06b: a catch-up win gets its big moment like a boss kill ("Fight won!").
                kills = otherKills + events.filter { it.kind == Encounters.WIN_KIND }, comp = events.firstOrNull { it.kind == "comp" },
                rare = payout.got.filter { (e, stk) -> e.id !in recapped && stk != null && stk.rarity.ordinal >= Rarity.EPIC.ordinal }.map { it.first to it.second!! },
            ).forEach { (ids, m) -> moments += m; momentIds += ids }
            if (!firstTime) {
                notify += moments
                // Loot drops (every 10%) get a small chest banner. A kill has its own big moment, so not then.
                val drops = events.filter { it.kind == "drop" && it.id !in recapped }
                if (drops.isNotEmpty() && otherKills.isEmpty() && tagged.isEmpty()) {
                    val last = drops.last()
                    loot = com.hobbies.tracker.ui.fx.FxEvent.Loot(
                        title = last.label.substringAfter(" loot from "),
                        percent = last.label.substringBefore("%").toIntOrNull() ?: 0,
                        gold = drops.sumOf { it.gold }, count = drops.size,
                    )
                }
            }
            // Tagged recap rewards are kept apart from the 12-moment cap, so a recap never loses its rewards.
            val keptTagged = st.pending.filter { it.item != null }
            // P5-03b: big moments go to the vault (waiting at night / in the car, ready otherwise); played by [takePending].
            // Untagged lines still in `pending` (only before the one-time move) are left as they were.
            moments.forEachIndexed { i, m ->
                val (vid, rid) = momentIds[i]
                vault = Vault.big(vault, vid, rid, m, calm, now)
            }
            val done = st.copy(lastLevel = hero.level, vault = vault, pending = keptTagged + tagged + st.pending.filter { it.item == null }.takeLast(12))
            ward(then?.invoke(done) ?: done)
        }
        // P4-07 closeout: nothing was saved (so nothing was paid): no banner or notification; the next round pays it.
        if (!commit.ok || stale) return false
        // Media cards A: the card book's media shelves follow the saved lists (display only).
        MediaCards.publish(commit.state, snap.items)
        loot?.let { com.hobbies.tracker.ui.fx.FxBus.emit(it) }
        surpriseBanners.take(3).forEach { com.hobbies.tracker.ui.fx.FxBus.emit(it) }
        // (B17: boss rewards kept for a recap are not in [notify]: the recap is that completion's one celebration.)
        // D380: in the car (or at night) the vault keeps these moments; no sound (rule 10). [calm] is this round's own check.
        if (!calm) notify.forEach { m -> runCatching { Notifier.milestone(context, if (m.kind == "level") "⬆️" else if (m.kind == "kill") "💀" else "🌟", m.title, Moment.DECK, m.text) } }
        WidgetUpdater.update(context)
        return true
    }

    /** The banner (day) and the stash line (night) for one surprise. */
    private fun surpriseLine(e: RpgEvent, s: Sticker?): Pair<com.hobbies.tracker.ui.fx.FxEvent.Surprise, String> {
        val what = when {
            s != null -> "${s.rarity.label} sticker: ${s.name}"
            e.freezes > 0 -> "a streak freeze ❄️"
            e.shards > 0 && e.gold == 0 -> "${e.shards} gear pieces"
            else -> "+${e.gold} gold"
        }
        return when (e.kind) {
            // P5-03a: quiet lines (no nudge, D185); at night or in the car they wait like every surprise (D187, D188).
            DayWins.FIRST -> com.hobbies.tracker.ui.fx.FxEvent.Surprise("chest", 0xFFFFB454, "First win of the day!", what) to "First win · $what"
            DayWins.COMBO -> com.hobbies.tracker.ui.fx.FxEvent.Surprise("chest", 0xFF7BE495, e.label, what) to "${e.label} · $what"
            "crit" -> com.hobbies.tracker.ui.fx.FxEvent.Surprise("boss_kill", 0xFFFF5A7A, "Critical hit!", "${e.label.removePrefix("Critical hit on ")} · $what") to "Critical hit · $what"
            "lucky" -> com.hobbies.tracker.ui.fx.FxEvent.Surprise("level_up", s?.rarity?.color ?: 0xFF50A0FF, "Lucky find!", what) to "Lucky find · $what"
            // P5-10: a calm line (a companion came back); at night or in the car it waits like every surprise.
            Expeditions.KIND -> com.hobbies.tracker.ui.fx.FxEvent.Surprise("chest", 0xFF7BE495, "Back from an expedition", e.label) to e.label
            else -> com.hobbies.tracker.ui.fx.FxEvent.Surprise("chest", 0xFFFFB454, "Mystery chest!", what) to "Mystery chest · $what"
        }
    }

    /**
     * P5-03b (D187, D188): the vault's unseen small lines (night / car surprises, first wins, combos), revealed and handed
     * over once, plus any old stash lines not moved yet. Nothing on a failed save (they stay for the next time).
     */
    suspend fun takeQuiet(): List<Pair<String, String>> {
        var out = emptyList<Pair<String, String>>()
        update(onFail = { out = emptyList() }) { st ->
            val (v, lines) = Vault.takeQuiet(Vault.wake(st.vault))
            out = st.stash.map { it.substringBefore(" · ") to it.substringAfter(" · ", "") } + lines.map { Vault.shown(it.copy(state = Vault.READY)) }
            st.copy(stash = emptyList(), vault = v)
        }
        return out
    }

    /**
     * ChatGPT F02: the unseen small lines a banner may show now (vault ids, plus old stash lines not moved yet as
     * (null, text)), read only. The screen shows the banner first and then calls [markQuiet] with exactly these.
     */
    fun peekQuiet(): List<Pair<String?, Pair<String, String>>> {
        // Closeout review (A-1/B-M2): nothing while this phone can't mark lines shown (read-only, a restore or a hero
        // replacement running), or they would replay at every start.
        if (!canMarkShown()) return emptyList()
        val st = _state.value
        return st.stash.map { null to (it.substringBefore(" · ") to it.substringAfter(" · ", "")) } +
            Vault.peekQuiet(st.vault).map { it.id to Vault.shown(it.copy(state = Vault.READY)) }
    }

    /**
     * ChatGPT F02: the banner for [lines] (from [peekQuiet]) was shown: their vault lines become revealed and those stash
     * lines leave, in one save bound to [token] (a restore or an online replacement in between changes nothing).
     */
    suspend fun markQuiet(lines: List<Pair<String?, Pair<String, String>>>, token: MarkGuard.Token?): Boolean {
        if (token == null || _readOnly.value || lines.isEmpty()) return false
        val ids = lines.mapNotNull { it.first }.toSet()
        val stashShown = lines.filter { it.first == null }.map { if (it.second.second.isEmpty()) it.second.first else "${it.second.first} · ${it.second.second}" }
        var ok = false
        val c = book.update { st ->
            if (com.hobbies.tracker.backup.RestoreGuard.active || !markGuard.still(token)) st
            else {
                ok = true
                val left = st.stash.toMutableList(); stashShown.forEach { left.remove(it) }
                st.copy(stash = left, vault = Vault.reveal(Vault.wake(st.vault), ids))
            }
        }
        return ok && c.ok
    }

    /** ChatGPT F02: the vault's unseen big moments (vault id, moment), oldest first, read only. */
    fun peekBig(): List<Pair<String, BigMoment>> = if (!canMarkShown()) emptyList() else Vault.peekBig(_state.value.vault).map { it.id to Vault.toMoment(it) }

    /** Whether a line shown now could be saved as shown (this phone writes the hero; no restore or replacement runs). */
    private fun canMarkShown(): Boolean = !_readOnly.value && !com.hobbies.tracker.backup.RestoreGuard.active && markGuard.current() != null

    /** ChatGPT F02: the big moment [id] has played on screen: its line becomes revealed (bound to [token]). */
    suspend fun markShown(id: String, token: MarkGuard.Token?): Boolean = revealVault(setOf(id), token)

    /** P5-03b: waiting lines become ready (the app is lively again but plays no banner: reduced motion). */
    suspend fun wakeVault() { if (_state.value.vault.entries.any { it.state == Vault.WAITING }) update { st -> st.copy(vault = Vault.wake(st.vault)) } }

    /** P5-03b: the save a vault reveal belongs to (null while a restore or a hero replacement runs). */
    fun vaultToken(): MarkGuard.Token? = markGuard.current()

    /**
     * P5-03b: reveals [ids] (all unseen lines when null) from the vault card. Bound to the save it was read from ([token],
     * the MarkGuard pattern): a reveal from before a restore or an online replacement changes nothing. Never pays.
     */
    suspend fun revealVault(ids: Set<String>?, token: MarkGuard.Token?): Boolean {
        if (token == null || _readOnly.value) return false
        var ok = false
        val c = book.update { st ->
            if (com.hobbies.tracker.backup.RestoreGuard.active || !markGuard.still(token)) st
            else Vault.reveal(st.vault, ids).let { v -> ok = true; if (v === st.vault) st else st.copy(vault = v) }
        }
        return ok && c.ok
    }

    /**
     * The big moments to play now. B17: a boss reward kept for a recap that is still waiting ([held]) stays. Closeout F03:
     * one whose recap is gone (acknowledged, the title started again before it showed, or a restore replaced the save)
     * is removed quietly: its gold, gear and stickers were paid and stay in the hero, but it is never shown as a second,
     * separate Boss defeated moment ([RecapRewards.settle]).
     */
    suspend fun takePending(held: Set<Long> = emptySet()): List<BigMoment> {
        var out = emptyList<BigMoment>()
        update(onFail = { out = emptyList() }) { st ->
            val s = RecapRewards.settle(st.pending, held)
            // P5-03b, ChatGPT F02: the vault's big moments are NOT taken here; the screen reads them with [peekBig] and marks
            // each one shown ([markShown]) only after it has played, so quiet hours or a drive start never use one up.
            out = s.show
            st.copy(pending = s.keep)
        }
        // P4-07 closeout (finding 7): every hand-over is noted (the whole moment, last 50, in memory only) for the Hobbies
        // Test check. P4-17a (DEFERRED P4-07 final B-F6): kept whole, so the check compares moments, not only titles.
        if (out.isNotEmpty()) synchronized(delivered) { out.forEach { delivered += (++deliveredSeq) to it }; while (delivered.size > 50) delivered.removeAt(0) }
        return out
    }

    private val delivered = mutableListOf<Pair<Long, BigMoment>>()
    private var deliveredSeq = 0L
    /** Hobbies Test only: (number, moment) of the big moments handed out to be played, oldest first (any caller). */
    internal fun deliveredForTest(): List<Pair<Long, BigMoment>> = synchronized(delivered) { delivered.toList() }
    internal fun deliveredSeqForTest(): Long = synchronized(delivered) { deliveredSeq }

    /** B17: the boss reward kept for the recap of [itemId] (or null), left in place until [takeRecapReward]. */
    fun recapReward(itemId: Long): BigMoment? = _state.value.pending.lastOrNull { it.item == itemId }

    /**
     * B17: the recap of [itemId] was acknowledged with its rewards: they leave the queue for good (paid before; never paid
     * twice). Closeout F03: only on the hero the recap read ([restoreGen]): never while a restore runs or after one
     * replaced the hero, and never while another phone is the hero's writer (read-only).
     */
    suspend fun takeRecapReward(itemId: Long, restoreGen: Long): Boolean {
        // P4-07 closeout (finding 4): true only when the reward is off the list on disk (or was not there). A failed save,
        // a restore or another writer keeps it queued, and the recap is then not acknowledged (shown again later).
        return book.takeRecapReward(itemId) { com.hobbies.tracker.backup.RestoreGuard.generation == restoreGen && !com.hobbies.tracker.backup.RestoreGuard.active }
    }

    /** F03: whether a reward round can pay here now (a hero, this phone is its writer, no restore running). */
    fun canEarn(): Boolean = _state.value.cls != null && !_readOnly.value && !com.hobbies.tracker.backup.RestoreGuard.active

    // ------------------------------------------------------------------ shop, skills, titles

    sealed interface Buy { data class Ok(val text: String, val stickers: List<Sticker> = emptyList()) : Buy; data class No(val why: String) : Buy }

    /** Review r1: [expectHome] = the home the button showed; a second tap (the home already changed) buys nothing. */
    suspend fun buyHome(expectHome: Int? = null): Buy {
        var r: Buy = Buy.No("")
        // P5-05a: one purchase per write (a double tap sees the new home and its price); one time for ledger, Undo and vault.
        val now = System.currentTimeMillis()
        update(onFail = { r = Buy.No(SAVE_FAILED) }) { st ->
            val cost = Gear.homeCost.getOrNull(st.home)
            val bought = Shop.home(st, now)
            when {
                expectHome != null && st.home != expectHome -> { r = Buy.No("Your home already changed."); st }
                cost == null -> { r = Buy.No("Your home is already the biggest castle."); st }
                bought == null -> { r = Buy.No("You need $cost gold."); st }
                else -> {
                    r = Buy.Ok("Upgraded to ${Gear.homes[st.home + 1]}!")
                    // P5-03b: shown through the vault (one line per new home). P5-05a: Undo removes it while unseen.
                    bought.copy(vault = Vault.put(bought.vault, VaultEntry("vault:shop:home:${st.home + 1}:$now", null, "home", now, Vault.READY, Vault.PREVIEW, "New home!", "You moved into your ${Gear.homes[st.home + 1]}.", big = true)))
                }
            }
        }
        WidgetUpdater.update(context)
        return r
    }

    // ------------------------------------------------------------------ P5-05a: the wardrobe (D200–D203)

    /** Hobbies Test only (P505aHooks): the next wardrobe safety copy fails (fail closed: the wardrobe is not started). */
    @Volatile internal var failNextWardrobeCopyForTest = false
    @Volatile internal var wardrobeCopyFor: MarkGuard.Token? = null
    /** Hobbies Test only (P506aHooks `failcopy` / `okcopy`): boss-fight safety copies fail until cleared (fail closed). */
    @Volatile internal var failEncounterCopyForTest = false
    @Volatile internal var encCopyFor: MarkGuard.Token? = null
    @Volatile internal var failCollectionsCopyForTest = false
    @Volatile internal var colCopyFor: MarkGuard.Token? = null

    /** Design §3.4: the home bought in the last 2 minutes goes back (gold back, linked ledger CORRECTION). */
    suspend fun undoHome(): Buy {
        var r: Buy = Buy.No("")
        if (!canChangeIdentity()) return Buy.No("Your hero can't change right now (a restore or another phone). Nothing is lost.")
        val now = System.currentTimeMillis()
        update(onFail = { r = Buy.No(SAVE_FAILED) }) { st ->
            when (val u = Wardrobe.undoHome(st, now)) {
                is Wardrobe.Undo.No -> { r = Buy.No(u.why); st }
                is Wardrobe.Undo.Ok -> { r = Buy.Ok("Back in your ${Gear.homes[u.st.home]}. Your gold is back."); u.st }
            }
        }
        WidgetUpdater.update(context)
        return r
    }

    /**
     * Every other wardrobe change (wear a look, evolution looks): bound to [token] (a restore or an online replacement
     * voids it); [f] returns null = refused. Only `wardrobe` may change (B27-T02: no number, claim, class or ledger).
     */
    suspend fun changeWardrobe(token: MarkGuard.Token?, f: (RpgState) -> RpgState?): IdentityResult {
        if (token == null || !markGuard.still(token) || !canChangeIdentity()) return IdentityResult.BLOCKED
        var refused = false
        var blocked = false
        val c = book.update { st ->
            if (!markGuard.still(token)) { blocked = true; return@update st }
            val n = f(st) ?: run { refused = true; return@update st }
            if (n.copy(wardrobe = st.wardrobe) != st) { refused = true; return@update st }
            n
        }
        WidgetUpdater.update(context)
        return when {
            c.outcome == HeroBook.Outcome.BLOCKED || blocked -> IdentityResult.BLOCKED
            c.outcome == HeroBook.Outcome.FAILED -> IdentityResult.FAILED
            refused -> IdentityResult.REFUSED
            c.saved -> IdentityResult.SAVED
            else -> IdentityResult.UNCHANGED
        }
    }

    // ------------------------------------------------------------------ P5-11: card book (D225–D228)

    /** Hobbies Test only (P511Hooks): the next card safety copy fails (fail closed: no rollout). */
    @Volatile internal var failNextCardsCopyForTest = false
    @Volatile internal var cardsCopyFor: MarkGuard.Token? = null

    // ------------------------------------------------------------------ P5-08a: companions (D215–D217, D322)

    /** Hobbies Test only (P508aHooks): the next companion safety copy fails (fail closed: no rollout). */
    @Volatile internal var failNextCompanionCopyForTest = false
    @Volatile internal var companionCopyFor: MarkGuard.Token? = null

    /**
     * A companion change (rename, clip shown): bound to [token] (a restore or an online replacement voids it); [f] returns
     * null = refused. Only `stable.companions` may change (no number, claim, class or ledger).
     */
    suspend fun changeCompanions(token: MarkGuard.Token?, f: (StableRewards) -> StableRewards?): IdentityResult {
        if (token == null || !markGuard.still(token) || !canChangeIdentity()) return IdentityResult.BLOCKED
        var refused = false
        var blocked = false
        val c = book.update { st ->
            if (!markGuard.still(token)) { blocked = true; return@update st }
            if (!Companions.active(st.stable)) { refused = true; return@update st }
            val n = f(st.stable) ?: run { refused = true; return@update st }
            if (n.copy(companions = st.stable.companions) != st.stable) { refused = true; return@update st }
            if (n.companions.keys != st.stable.companions.keys) { refused = true; return@update st }
            // ChatGPT F03: a life story written here (a confirmed fall) is ordered against the reward rounds' reads.
            if (Companions.lifeChanged(st.stable, n)) book.noteLife()
            st.copy(stable = n)
        }
        return when {
            c.outcome == HeroBook.Outcome.BLOCKED || blocked -> IdentityResult.BLOCKED
            c.outcome == HeroBook.Outcome.FAILED -> IdentityResult.FAILED
            refused -> IdentityResult.REFUSED
            c.saved -> IdentityResult.SAVED
            else -> IdentityResult.UNCHANGED
        }
    }

    /**
     * P5-12/13 (D346): a card book display change (favourites cabinet, revealed spoiler card, spoiler mode), bound to
     * [token] (a restore or an online replacement voids it). [f] returns null = refused. Only `cards.fav`, `cards.seen` and
     * `cards.spoil` may change: no count, record, claim or ledger entry; and only once the card book has rolled out.
     */
    suspend fun changeCards(token: MarkGuard.Token?, f: (RpgState) -> CardBook?): IdentityResult {
        if (token == null || !markGuard.still(token) || !canChangeIdentity()) return IdentityResult.BLOCKED
        var refused = false
        var blocked = false
        val c = book.update { st ->
            if (!markGuard.still(token)) { blocked = true; return@update st }
            if (!Cards.active(st.cards)) { refused = true; return@update st }
            val n = f(st) ?: run { refused = true; return@update st }
            if (!CardShelf.onlyDisplay(st.cards, n) || Cards.problem(n) != null) { refused = true; return@update st }
            st.copy(cards = n)
        }
        return when {
            c.outcome == HeroBook.Outcome.BLOCKED || blocked -> IdentityResult.BLOCKED
            c.outcome == HeroBook.Outcome.FAILED -> IdentityResult.FAILED
            refused -> IdentityResult.REFUSED
            c.saved -> IdentityResult.SAVED
            else -> IdentityResult.UNCHANGED
        }
    }

    /**
     * P5-14 (D229): crafts the card of [shown] (the quote the user confirmed), bound to [token] (a restore or an online
     * replacement voids it). Anything different under the lock (price, spares, gold, ownership) refuses it; nothing written.
     */
    suspend fun craftCard(token: MarkGuard.Token?, shown: Crafting.Quote): Buy = cardSpend(token) { st, now -> Crafting.craft(st, shown, now) }

    /**
     * P5-14 (D229): undoes the craft [ref] (the one its Undo button was shown for) within 5 minutes (gold and spares back,
     * one linked correction). ChatGPT F02: any other craft, or a token from before a restore or replacement, is refused.
     */
    suspend fun undoCraft(token: MarkGuard.Token?, ref: String): Buy = cardSpend(token) { st, now -> Crafting.undo(st, now, ref) }

    /**
     * Media cards A (D632): buys [shown] (the offer the user confirmed) from its title's shop pack, bound to [token]. The step
     * is read again here from the title as saved now; anything different under the lock refuses it; nothing written.
     */
    suspend fun buyMediaCard(token: MarkGuard.Token?, shown: MediaCards.Offer): Buy {
        // ChatGPT F04: [live] is only an upper bound; under the lock [MediaCards.buy] also takes the step the newest round
        // saved, so an Undo judged between this read and the purchase always counts.
        val item = context.repo.snapshotNow().items.firstOrNull { it.id == shown.item }
        val live = item?.let { MediaCards.stepOf(it) }
        return cardSpend(token) { st, now ->
            when (val x = MediaCards.buy(st, shown, live, now)) {
                is MediaCards.Result.No -> Crafting.Result.No(x.why)
                is MediaCards.Result.Ok -> Crafting.Result.Ok(x.st, x.text)
            }
        }
    }

    /**
     * Media cards C2 (design §8.5, M3): freezes a settled list for [item], bound to [token] (a restore or an online
     * replacement in between voids it) and to [ours] (re-checked under the lock: the list was asked for this hero).
     * SAVED only once the hero holding the list is written; anything else writes nothing.
     */
    suspend fun installMediaList(token: MarkGuard.Token?, item: Long, cards: List<MediaCard>, ours: (RpgState) -> Boolean): IdentityResult {
        if (token == null || !markGuard.still(token)) return IdentityResult.BLOCKED
        var refused = false
        var blocked = false
        val c = book.update { st ->
            if (!markGuard.still(token)) { blocked = true; return@update st }
            if (!ours(st)) { refused = true; return@update st }
            MediaCards.installNew(st, item, cards, System.currentTimeMillis()) ?: run { refused = true; st }   // ChatGPT F06
        }
        if (c.saved) publishMedia()
        return when {
            c.outcome == HeroBook.Outcome.BLOCKED || blocked -> IdentityResult.BLOCKED
            c.outcome == HeroBook.Outcome.FAILED -> IdentityResult.FAILED
            refused -> IdentityResult.REFUSED
            c.saved -> IdentityResult.SAVED
            else -> IdentityResult.UNCHANGED
        }
    }

    private suspend fun cardSpend(token: MarkGuard.Token?, f: (RpgState, Long) -> Crafting.Result): Buy {
        val blocked = Buy.No("Your hero can't change right now (a restore or another phone). Nothing is lost.")
        if (token == null || !markGuard.still(token) || !canChangeIdentity()) return blocked
        var r: Buy = Buy.No("")
        val now = System.currentTimeMillis()
        val c = book.update { st ->
            if (!markGuard.still(token)) { r = blocked; return@update st }
            when (val x = f(st, now)) {
                is Crafting.Result.No -> { r = Buy.No(x.why); st }
                is Crafting.Result.Ok -> { r = Buy.Ok(x.text); x.st }
            }
        }
        if (c.outcome == HeroBook.Outcome.BLOCKED) r = blocked
        if (c.outcome == HeroBook.Outcome.FAILED) r = Buy.No(SAVE_FAILED)
        if (c.ok) MediaCards.publish(c.state, context.repo.snapshotNow().items)
        WidgetUpdater.update(context)
        return r
    }

    /**
     * A sticker pack: three stickers, common to very rare. P5-14 (D230): retired from the shop (no screen sells it any
     * more; the kit forbids gold-bought random packs). Kept only for the Hobbies Test hooks of older smoke sections.
     */
    internal suspend fun buyPack(): Buy {
        var r: Buy = Buy.No("")
        update(onFail = { r = Buy.No(SAVE_FAILED) }) { st ->
            val rnd = java.util.Random(st.seed * 17 + st.packsOpened * 7919L + 3)
            // P4-07: the same rolls as before, as one `spend` entry ([Shop.pack]).
            val (bought, got) = Shop.pack(st, System.currentTimeMillis()) { Rpg.roll("pack", st.perk(Perk.LUCKY), rnd) }
                ?: run { r = Buy.No("You need ${Gear.PACK_COST} gold."); return@update st }
            val refund = bought.ledger.entries.lastOrNull()?.takeIf { it.ref == "shop:pack:${st.packsOpened + 1}" }?.refund ?: 0
            val big = got.filter { it.rarity == Rarity.VERY_RARE }.map { BigMoment("sticker", "Very rare sticker!", "${it.name} · ${it.short}", it.rarity.name, sticker = it.id) }
            r = Buy.Ok(if (refund > 0) "Duplicates gave back $refund gold." else "New stickers!", got)
            // P5-03b: shown through the vault (one line per sticker of this pack).
            val now = System.currentTimeMillis()
            bought.copy(vault = big.foldIndexed(bought.vault) { i, v, m -> Vault.put(v, VaultEntry("vault:shop:pack:${st.packsOpened + 1}:$now:$i", null, "sticker", now, Vault.READY, Vault.PREVIEW, m.title, m.text, m.rarity, m.sticker, big = true)) })
        }
        return r
    }

    suspend fun buyFreeze(): Buy {
        // B03a: make sure the hero is migrated first, so the new freeze is recorded with its purchase time.
        runCatching { process() }
        var r: Buy = Buy.No("")
        val now = System.currentTimeMillis()
        update(onFail = { r = Buy.No(SAVE_FAILED) }) { st ->
            val bought = RewardRound.buyFreeze(st, now)
            if (bought == null) { r = Buy.No("You need ${Gear.FREEZE_COST} gold."); st }
            else { r = Buy.Ok(FREEZE_READY); bought }
        }
        WidgetUpdater.update(context)
        return r
    }

    suspend fun addPerk(p: Perk): Boolean {
        // P4-07 closeout (finding 4): the skill points are checked again on the hero under the lock (two quick taps can't
        // both spend the last point), and it is a success only when the new rank is saved.
        val repo = context.repo
        val snap = repo.snapshotNow()
        val prefs = repo.prefs.get()
        var allowed = false
        val c = book.update { st ->
            val next = Shop.perkIfAllowed(st, p, System.currentTimeMillis()) { Rpg.hero(snap, it, prefs.unlocked, prefs.streakFreeze).skillPoints }
            allowed = next != null
            next ?: st
        }
        if (!(allowed && c.saved)) return false
        process()
        return true
    }

    // ------------------------------------------------------------------ B21 runs and history

    /** The runs of a title (null = never finished and never replayed). */
    fun runsOf(itemId: Long): TitleRuns? = _state.value.stable.runs[itemId.toString()]

    /** Every completion record, newest first (withdrawn ones left out). */
    fun history(): List<CompletionRecord> = Runs.history(_state.value.stable)

    /**
     * B21 (D67): asks for run n+1 of [i] (saved in the hero first; the title is reset afterwards and the next reward round
     * commits the run). Refused while a restore runs, when another device writes the hero, or by [Runs.open]'s rules.
     */
    suspend fun openReplay(i: com.hobbies.tracker.data.Item, logs: List<com.hobbies.tracker.data.LogEntry>, opId: String, now: Long): Runs.Open = lock.withLock {
        if (com.hobbies.tracker.backup.RestoreGuard.active || _readOnly.value) return@withLock null to Runs.Open.No(Runs.Refusal.BUSY)
        val st = _state.value
        // B21 closeout F03: a hero that has no class yet keeps no history, so the title is not reset (its finish would be
        // lost); one not migrated yet (before its first reward round) is asked again in a moment.
        Runs.notReady(st)?.let { return@withLock st to Runs.Open.No(it) }
        val k = i.id.toString()
        val clock = Stable.clockOf(st, java.time.ZoneId.systemDefault())
        st to Runs.open(st.stable.runs[k], i, logs, opId, now, clock::gameDay)
    }.let { (st, r) ->
        if (r !is Runs.Open.Ok) return r
        // P4-07 round 2 (D-F4) / closeout: saved through the guarded update; a hero that can't be saved (or that changed in
        // the meantime) refuses the replay, so the title is never reset unrecorded.
        var same = true
        val k = i.id.toString()
        val c = book.update { cur ->
            // (Only this title's runs matter: a restore mark's clean-up of old celebrations doesn't refuse it.)
            if (st == null || cur.stable.runs[k] != st.stable.runs[k] || Runs.notReady(cur) != null) { same = false; cur } else cur.copy(stable = cur.stable.copy(runs = cur.stable.runs + (k to r.runs)))
        }
        if (same && c.saved) r else Runs.Open.No(Runs.Refusal.BUSY)
    }

    /** D67: the sync gate opened (the linked app was reset for the new run). */
    /** B21 closeout F05: a lower linked-app report for run [run] behind gate [gate] was saved: the gate opens. */
    suspend fun openGate(itemId: Long, run: Int, gate: Double) {
        update { st ->
            val k = itemId.toString()
            val tr = st.stable.runs[k] ?: return@update st
            val n = Runs.opened(tr, run, gate)
            if (n == tr) st else st.copy(stable = st.stable.copy(runs = st.stable.runs + (k to n)))
        }
    }

    /** B21 closeout F01: the title reset of replay [opId] failed or was refused: its pending run is forgotten. */
    suspend fun cancelReplay(itemId: Long, opId: String) {
        update { st ->
            val k = itemId.toString()
            val tr = st.stable.runs[k] ?: return@update st
            val n = Runs.cancel(tr, opId)
            if (n == tr) st else st.copy(stable = st.stable.copy(runs = st.stable.runs + (k to n)))
        }
    }

    /** D69: "Also erase its history" when deleting a title: its completion records go (rewards already earned stay). */
    suspend fun eraseHistory(itemId: Long) {
        update { st -> if (st.stable.runs[itemId.toString()] == null) st else st.copy(stable = st.stable.copy(runs = st.stable.runs - itemId.toString())) }
    }

    suspend fun setTitle(id: String?) { update { it.copy(title = id) }; WidgetUpdater.update(context) }
    /** P6-09 (D265): the collections opt-out (pauses claims and marks; earned ones stay). Never while read-only. */
    suspend fun setCollectionsOff(off: Boolean) { update { CollectionBook.setOff(it, off) } }

    // ------------------------------------------------------------------ P6-11b: ascension marks (D269 A, D685–D687)

    /** Hobbies Test only (P611Hooks): the next ascension safety copy fails (fail closed: no mark is written). */
    @Volatile internal var failNextAscendCopyForTest = false
    /** The save the first-ascension safety copy was made for (like [identityCopyFor]). */
    @Volatile internal var ascendCopyFor: MarkGuard.Token? = null

    /** The owner's opt-in tap for [rank] (the rank the screen showed), bound to [token]. Looks only: nothing is paid. */
    suspend fun ascend(token: MarkGuard.Token?, rank: Int, seen: Ascension.Seen? = null): IdentityResult =
        ascensionWrite(token) { st, now -> if (Ascension.stillSeen(st, seen)) Ascension.ascend(st, rank, now) else null }

    /** Undo of [rank] inside the window (an append-only cancel mark), bound to [token]. */
    suspend fun cancelAscend(token: MarkGuard.Token?, rank: Int, seen: Ascension.Seen? = null): IdentityResult =
        ascensionWrite(token) { st, now -> if (Ascension.stillSeen(st, seen)) Ascension.cancel(st, rank, now) else null }

    /**
     * One ascension mark ([f] returns null = refused). Bound to [token] (a tap from before a restore or an online
     * replacement saves nothing). Before the hero's FIRST mark ever, one checked safety copy (fail closed: without it
     * nothing is written). Only `stable.ascend` may change (checked here): no number, claim, ledger line or other field.
     */
    private suspend fun ascensionWrite(token: MarkGuard.Token?, f: (RpgState, Long) -> RpgState?): IdentityResult {
        if (token == null || !markGuard.still(token) || !canChangeIdentity() || !Stable.canMark(_state.value)) return IdentityResult.BLOCKED
        if (_state.value.stable.ascend.isEmpty() && ascendCopyFor != token) {
            f(_state.value, System.currentTimeMillis()) ?: return IdentityResult.REFUSED
            val ok = runCatching {
                if (failNextAscendCopyForTest) { failNextAscendCopyForTest = false; error("safety copy refused (Hobbies Test fault)") }
                com.hobbies.tracker.backup.Backups.safetyCopy(context, ASCEND_TAG)
            }.onFailure { CrashLog.error(context, "P6-11b safety copy", it) }.isSuccess
            if (!ok) return IdentityResult.NO_BACKUP
            ascendCopyFor = token
        }
        var refused = false
        var blocked = false
        val c = book.update { st ->
            if (!markGuard.still(token)) { blocked = true; return@update st }
            val n = f(st, System.currentTimeMillis()) ?: run { refused = true; return@update st }
            if (n.copy(stable = n.stable.copy(ascend = st.stable.ascend)) != st || Ascension.problem(n) != null) { refused = true; return@update st }
            n
        }
        WidgetUpdater.update(context)
        return when {
            c.outcome == HeroBook.Outcome.BLOCKED || blocked -> IdentityResult.BLOCKED
            c.outcome == HeroBook.Outcome.FAILED -> IdentityResult.FAILED
            refused -> IdentityResult.REFUSED
            c.saved -> IdentityResult.SAVED
            else -> IdentityResult.UNCHANGED
        }
    }

    suspend fun rename(name: String) { update { it.copy(name = name.trim().ifBlank { "Hero" }) }; WidgetUpdater.update(context) }
    /**
     * A new look (class). P4-14b: on a set-up hero it is recorded in the class history and goes through [mark] (the class
     * rule still decides the XP until a favourite is picked, so pending minutes are booked first).
     */
    suspend fun changeClass(cls: HeroClass): MarkResult {
        if (!Stable.canMark(_state.value)) { update { it.copy(heroClass = cls.name) }; WidgetUpdater.update(context); return MarkResult.DONE }
        return mark { st, now -> Stable.withLook(st, cls, now) }
    }

    // ------------------------------------------------------------------ P5-04a: the universal hero (D191–D195)

    enum class IdentityResult { SAVED, UNCHANGED, REFUSED, BLOCKED, NO_BACKUP, FAILED }

    /** Hobbies Test only (P504aHooks): the next identity safety copy fails (fail closed: no hero id is made). */
    @Volatile internal var failNextIdentityCopyForTest = false
    /** The save the first-identity safety copy was made for (like [vaultCopyFor]). */
    @Volatile internal var identityCopyFor: MarkGuard.Token? = null

    /** What an identity change is bound to: read when the creator opens; a restore or an online replacement voids it. */
    fun identityToken(): MarkGuard.Token? = markGuard.current()

    /** P5-09+10 ChatGPT F02: the real steps of a companion's confirmed fall ([LifeConfirm]), for the app and the test hooks. */
    fun lifePorts(repo: com.hobbies.tracker.data.Repository, abandon: suspend (Long) -> Unit = { repo.moveTo(it, com.hobbies.tracker.data.Place.ABANDONED) }) = object : LifeConfirm.Ports {
        override fun still(token: MarkGuard.Token) = markGuard.still(token)
        override suspend fun <T> gate(skip: T, block: suspend () -> T): T = repo.edits.run(skip) { block() }
        override suspend fun abandon(itemId: Long) = abandon(itemId)
        override suspend fun <T> whileAbandoned(itemId: Long, block: suspend () -> T): T? = repo.whileAbandoned(itemId, block)
        override suspend fun fall(itemId: Long, token: MarkGuard.Token) = changeCompanions(token) { Companions.fall(it, itemId, System.currentTimeMillis()) }
    }

    /** True while the creator may change the identity (a hero exists, no restore, not read-only). */
    fun canChangeIdentity(): Boolean = !com.hobbies.tracker.backup.RestoreGuard.active && !_readOnly.value && _state.value.startedAt > 0

    /**
     * Every identity change ([f] returns null = refused). Bound to [token] (a change from before a restore or an online
     * replacement saves nothing). Before the FIRST identity is written to a hero, one checked safety copy is made (design
     * §3.2, D158 pattern; fail closed: without it nothing is written). Changes nothing but `identity` (checked here).
     */
    suspend fun changeIdentity(token: MarkGuard.Token?, keep: ((RpgState) -> Unit)? = null, f: (RpgState) -> RpgState?): IdentityResult {
        if (token == null || !markGuard.still(token) || !canChangeIdentity()) return IdentityResult.BLOCKED
        val probe = f(_state.value) ?: return IdentityResult.REFUSED
        if (_state.value.identity.empty && !probe.identity.empty && identityCopyFor != token) {
            val ok = runCatching {
                if (failNextIdentityCopyForTest) { failNextIdentityCopyForTest = false; error("safety copy refused (Hobbies Test fault)") }
                com.hobbies.tracker.backup.Backups.safetyCopy(context, IDENTITY_TAG)
            }.onFailure { CrashLog.error(context, "P5-04a safety copy", it) }.isSuccess
            if (!ok) return IdentityResult.NO_BACKUP
            identityCopyFor = token
        }
        var refused = false
        var blocked = false
        var unkept = false
        val c = book.update { st ->
            if (!markGuard.still(token)) { blocked = true; return@update st }
            val n = f(st) ?: run { refused = true; return@update st }
            // Only the identity may change here (no number, class, look, favourite or claim; AC 1, AC 2c).
            if (n.copy(identity = st.identity) != st) { refused = true; return@update st }
            // External review F02: the anchor outside the save is written AHEAD, inside this lock; when it can't be written
            // the change is refused, so the save is never ahead of the anchor (a crash after this leaves the anchor ahead,
            // which only reserves numbers).
            if (keep != null && n.identity != st.identity) {
                val ok = runCatching { keep(n) }.onFailure { CrashLog.error(context, "hero anchor", it) }.isSuccess
                if (!ok) { unkept = true; return@update st }
            }
            n
        }
        return when {
            c.outcome == HeroBook.Outcome.BLOCKED || blocked -> IdentityResult.BLOCKED
            c.outcome == HeroBook.Outcome.FAILED || unkept -> IdentityResult.FAILED
            refused -> IdentityResult.REFUSED
            c.saved -> IdentityResult.SAVED
            else -> IdentityResult.UNCHANGED
        }
    }

    // ------------------------------------------------------------------ online profile

    /** The saved state plus a short summary that the web version and Claude can read. */
    suspend fun cloudJson(st: RpgState = _state.value): JsonElement {
        // P4-07 (D141): the ledger is phone only; the online hero row never carries it.
        // P7-04a (D530): what goes online is decided by the section contract; the envelope carries the hero's format.
        val base = JsonObject((json.encodeToJsonElement(RpgState.serializer(), HeroSections.forCloud(st)) as JsonObject) + (HeroSections.FORMAT_KEY to JsonPrimitive(HeroSections.HERO_FORMAT)))
        if (st.cls == null) return base
        val h = hero(st)
        return JsonObject(base + ("summary" to buildJsonObject {
            put("class", st.cls!!.label)
            put("level", h.level)
            put("xp", h.xp)
            put("xpToNextLevel", h.xpForNext - h.xpThisLevel)
            put("hp", h.hp)
            put("gold", st.gold)
            put("home", h.homeName)
            put("weapon", h.weapon)
            put("armor", h.armor)
            put("title", PackCatalog.cloudTitle(st.title, h.titleText))
            put("stickersOwned", st.stickers.size)
            put("stickersTotal", Stickers.all.size + PackCatalog.current.size)
            put("missedDays", h.missedDays.size)
            Stat.entries.forEach { put(it.label.lowercase(), h.stats[it] ?: 0) }
            // P5-04a (D194): the shown (else newest approved) hero's words, read-only for web and Claude. Never pictures.
            Identity.summary(st.identity)?.forEach { (k, v) -> put(k, v) }
            // P5-05a (D202, I07): worn tiers, owned house tier and the worn look's opaque id, read-only for web and Claude.
            Wardrobe.summary(st, Tiers(h.weaponTier, h.armorTier, st.home))?.forEach { (k, v) -> put(k, v) }
        }))
    }

    /**
     * B04b: the hero exactly as it is online (when another device is its writer, or when recovering the profile).
     * Never merged. False when the online hero can't be read (nothing changes then).
     */
    fun canRead(e: JsonElement): Boolean = (e as? JsonObject)?.let { decodeOnline(it) } != null

    /** ChatGPT F02: the online hero as this phone reads it (one decoder for [canRead] and [replaceFromCloud]). */
    internal fun decodeOnline(o: JsonObject): RpgState? = HeroSections.decodeOnline(json, o)

    suspend fun replaceFromCloud(e: JsonElement): Boolean {
        val o = e as? JsonObject ?: return false
        // P7-04a (D531): a hero written by a newer app (or with a malformed format) never replaces this one (the sync engine
        // checks first; this is the second line).
        if (HeroSections.newerThanMe(o)) return false
        val decoded = decodeOnline(o) ?: return false
        // P4-14b closeout F01-R: a favourite, look or Cozy mark started on the hero being replaced never lands on this one.
        // P4-07 closeout (finding 2): this phone's full hero (its ledger never goes online) is kept in a checked local copy
        // first; if that fails, nothing is replaced.
        val ok = markGuard.replacing { book.replaceFromCloud(normalize(decoded, "recovery")) }
        if (ok) { publishMedia(); WidgetUpdater.update(context) }
        return ok
    }

    /** B02b exact restore: the saved hero becomes exactly [s]. Nothing is merged. */
    suspend fun replaceExact(s: RpgState, why: String = "restore", imported: Boolean = true) {
        // P4-07 (D142): written exactly (the restore check compares it). Closeout (finding 6): only an imported hero gets
        // the mark (written first, bound to this hero's hash); the phone's own hero put back gets none ([HeroBook]).
        book.replaceExact(s, why, imported)
        publishMedia()
        WidgetUpdater.update(context)
    }

    /** ChatGPT F09: the card book shelves follow the saved hero after it was replaced (restore, online copy). */
    private suspend fun publishMedia() {
        runCatching { MediaCards.publish(_state.value, context.repo.snapshotNow().items) }.onFailure { CrashLog.error(context, "media shelves", it) }
    }

    /**
     * The sticker clean-up that every load applies, for a hero coming from a backup or the online profile. P4-07 closeout
     * (finding 3): when it trades anything, the hero as it came gets its checkpoint first ([why]) and the trade is booked.
     */
    fun normalize(s: RpgState, why: String = "restore"): RpgState = runCatching {
        if (!StickerMigration.migrate(s).changed) s
        // P5-11 ChatGPT F02: a rolled-out card book books the trade (`used`, album) in the same hero that is written.
        else { val now = System.currentTimeMillis(); Cards.note(StickerMigration.migrate(Ledger.ensure(s, now, why), now = now).state, now) }
    }.getOrDefault(s)

    /** The full saved state for a backup file (pending celebrations included). */
    fun backupJson(): JsonElement = json.encodeToJsonElement(RpgState.serializer(), _state.value)

    fun fingerprintSource(st: RpgState = _state.value): String = json.encodeToString(RpgState.serializer(), HeroSections.forCloud(st))

    /** P4-14b re-review F03-R: the hero row and its fingerprint from ONE read of the hero (what is sent = what is acknowledged). */
    suspend fun cloudExact(): Pair<JsonElement, Int> { val st = _state.value; return cloudJson(st) to fingerprintSource(st).hashCode() }

    /**
     * P7-06 C1 (plan §3.3, D606): the hero row, its fingerprint and today's display row content from ONE hero state and ONE
     * history snapshot: the hero state is taken inside the snapshot's own transaction, through the hero book's ordered read
     * (as a reward round reads), with the moment switch in force during the whole read. One [now] and one [zone] for every
     * value. The content is null when the reward round still has something to pay on this snapshot (or the switch kept
     * moving): the today row then waits for a later sync.
     */
    suspend fun cloudToday(now: Long, zone: java.time.ZoneId): com.hobbies.tracker.cloud.TodayBuild {
        val repo = context.repo
        var held: RpgState? = null
        return todayBuild(now, zone, { repo.prefs.get() },
            { p -> com.hobbies.tracker.data.MomentSwitch.readSettled({ repo.prefs.get().ui.offMoments },
                { book.readOrdered { inTx -> repo.snapshotNow({ inTx(); held = _state.value }, settings = p) } })?.let { it.first to it.second.second } },
            { held ?: _state.value }, { st -> cloudJson(st) to fingerprintSource(st).hashCode() }) { CrashLog.error(context, "hero today", it) }
    }

    /** P7-06 C1: the game day of [now] on this hero's own clock (for today's change key). */
    fun gameDayOf(now: Long, zone: java.time.ZoneId): String? = _state.value.takeIf { it.cls != null }?.let { Stable.clockOf(it, zone).gameDay(now).toString() }

    /** P4-07: the read-only line for Settings › Backup & recovery ("Reward records: N · books balance"), or null. */
    fun ledgerSummary(): String? = Ledger.summary(_state.value)
}
