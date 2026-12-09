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
         * B03b: what a bought freeze covers. It can protect the current game day (which ends at 04:00) or a later one,
         * never a day that had already ended when it was bought.
         */
        const val FREEZE_READY = Stable.FREEZE_READY
        const val SAVE_FAILED = "Couldn't save. Nothing was spent."
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val file = File(context.filesDir, "rpg_state.json")
    private val lock = Mutex()
    private val _state = MutableStateFlow(load())
    val state: StateFlow<RpgState> = _state

    /**
     * B04b: true while another device is the hero's writer (after you recovered your profile on a new phone). The hero
     * is then shown here exactly as it is online, and nothing here changes it: no rewards, shop, gear or renames.
     */
    private val _readOnly = MutableStateFlow(false)
    val readOnly: StateFlow<Boolean> = _readOnly
    fun setReadOnly(on: Boolean) { _readOnly.value = on }

    private fun load(): RpgState {
        val st = runCatching { json.decodeFromString(RpgState.serializer(), file.readText()) }.getOrDefault(RpgState())
        // One-time clean-up for the picture sticker album: renamed stickers move, removed ones become gold.
        val m = runCatching { StickerMigration.migrate(st) }.getOrNull() ?: return st
        if (m.changed) runCatching { write(m.state) }
        return m.state
    }

    /** P4-07 (D141): fails closed. If the file can't be replaced, the old one stays and nothing is shown or claimed. */
    private fun write(s: RpgState) = HeroFile.write(file, json.encodeToString(RpgState.serializer(), s))

    /**
     * P4-07 (D142, DEF-20): set by an exact restore or a profile recovery; the first hero change after it (when no restore
     * runs any more) drops the old file's untagged celebrations and makes the ledger checkpoint with that reason.
     */
    private val mark = File(context.filesDir, "rpg_restore_mark.txt")
    private fun writeMark(at: Long, why: String) = runCatching { mark.writeText("$at $why") }
    /** Hobbies Test only (debug hooks in this module): a change through the same guarded, ledger-checked update. */
    internal suspend fun updateForTest(f: (RpgState) -> RpgState): RpgState = update(f = f)

    /** P4-07: the pending restore mark (time, reason), or null. Read by the Hobbies Test restore check. */
    fun restoreMark(): Pair<Long, String>? = readMark()

    /** P4-07 closeout: a rolled-back restore put the phone's own hero back; its celebrations are not dropped. */
    fun clearRestoreMark() { runCatching { mark.delete() } }

    private fun readMark(): Pair<Long, String>? = runCatching {
        if (!mark.exists()) null else mark.readText().trim().split(' ', limit = 2).let { it[0].toLong() to it.getOrElse(1) { "restore" } }
    }.getOrNull()

    private fun save(s: RpgState) {
        write(s)
        _state.value = s
    }

    /**
     * P4-07 closeout: [onFail] runs when the hero file can't be written (full storage, rename refused). The old file and
     * the state on screen then stay exactly as they were, nothing is claimed, and the app doesn't crash.
     */
    private suspend fun update(onFail: () -> Unit = {}, f: (RpgState) -> RpgState): RpgState = lock.withLock {
        // B02b: no hero changes at all (shop, gear, perks, rewards, renames) while a backup is restored or recovered.
        if (com.hobbies.tracker.backup.RestoreGuard.active) return@withLock _state.value
        // B04b: only the hero's writer device changes it.
        if (_readOnly.value) return@withLock _state.value
        val now = System.currentTimeMillis()
        val m = readMark()
        val old = _state.value
        val start = m?.let { Ledger.afterRestore(old, it.first, it.second) } ?: old
        // P4-07 (D139): every change passes the ledger guard (checkpoint first, unexplained changes booked as drift).
        val n = Ledger.guard(start, f(start), now)
        if (n != old) {
            try { save(n) } catch (e: Exception) {
                runCatching { CrashLog.error(context, "hero save", e) }
                onFail()
                return@withLock old
            }
        }
        if (m != null) runCatching { mark.delete() }
        // D139: an unexplained change is logged (counts only, no personal data).
        if (n.ledger.drift > start.ledger.drift) {
            runCatching { CrashLog.error(context, "reward ledger", IllegalStateException("drift entries: ${n.ledger.drift - start.ledger.drift}")) }
        }
        n
    }

    suspend fun hero(st: RpgState = _state.value): Hero {
        val repo = context.repo
        val snap = repo.snapshotNow()
        val p = repo.prefs.get()
        return Rpg.hero(snap, st, p.unlocked, p.streakFreeze)
    }

    // ------------------------------------------------------------------ setup

    /** Makes the hero. Past progress is counted, so the hero starts at a fitting level with the loot already earned. */
    suspend fun create(cls: HeroClass, name: String) {
        update { it.copy(heroClass = cls.name, name = name.trim().ifBlank { "Hero" }, startedAt = if (it.startedAt > 0) it.startedAt else System.currentTimeMillis(), seed = if (it.seed != 0L) it.seed else System.nanoTime()) }
        runCatching { process(firstTime = true) }.onFailure { com.hobbies.tracker.system.CrashLog.error(context, "first rewards", it) }
    }

    // ------------------------------------------------------------------ rewards

    /** Gives every reward that hasn't been given yet. Call after any change to progress. */
    suspend fun process(firstTime: Boolean = false) {
        // No rewards are worked out while a backup is being restored (B02b).
        if (com.hobbies.tracker.backup.RestoreGuard.active) return
        val restoreGen = com.hobbies.tracker.backup.RestoreGuard.generation
        if (_state.value.cls == null) return
        val repo = context.repo
        val prefs = repo.prefs.get()
        // P4-03 closeout F05: the history as the Kobo switch says it is (a pick still settling never counts as going).
        // Final F05-R: the switch used is the one in force during the whole history read (a toggle landing between the two
        // reads makes it read again; no lock is taken). If the switch keeps flipping, this round is skipped: nothing is lost.
        val (off, raw) = com.hobbies.tracker.data.MomentSwitch.readSettled({ repo.prefs.get().ui.offMoments }, { repo.snapshotNow() }) ?: return
        val snap = raw.copy(items = com.hobbies.tracker.data.MomentSwitch.settledView(raw.items, off))
        // B17: new completions get their recap first, so this round can hand their boss rewards to it.
        val inbox = runCatching { (context.applicationContext as com.hobbies.tracker.HobbiesApp).completions }.getOrNull()
        runCatching { inbox?.reconcile(snap.items) }
        val held = inbox?.heldItems().orEmpty()
        val moments = mutableListOf<BigMoment>()
        val notify = mutableListOf<BigMoment>()
        var loot: com.hobbies.tracker.ui.fx.FxEvent.Loot? = null
        val surpriseBanners = mutableListOf<com.hobbies.tracker.ui.fx.FxEvent.Surprise>()
        // Surprises wait quietly at night and while driving; they're shown together later.
        val calm = com.hobbies.tracker.system.QuietHours.isQuiet() || com.hobbies.tracker.ui.fx.Motion.driving(prefs)
        val now = System.currentTimeMillis()
        var saved = true
        update(onFail = { saved = false }) { start ->
            // A restore started after this round read the history: its numbers are stale, so it pays nothing.
            if (com.hobbies.tracker.backup.RestoreGuard.active || com.hobbies.tracker.backup.RestoreGuard.generation != restoreGen) return@update start
            // B03a: the hero comes back migrated (once) and with its stable inputs brought up to date; that is saved too.
            val (hero, events) = RewardRound.prepare(start, snap, prefs.unlocked, prefs.streakFreeze, now)
            val base = hero.state
            if (events.isEmpty() && hero.level == base.lastLevel) return@update base
            val payout = RewardRound.pay(base, events, now, firstTime) { pull, id ->
                Rpg.roll(pull, base.perk(Perk.LUCKY), java.util.Random((base.seed xor id.hashCode().toLong()) * 31 + id.length))
            }
            val pulled = payout.got.mapNotNull { it.second }
            val kills = events.filter { it.kind == "kill" }
            val stash = base.stash.toMutableList()
            for ((e, got) in payout.got) {
                if (Surprises.isSurprise(e.id) && !firstTime) {
                    val line = surpriseLine(e, got)
                    if (calm) stash += line.second else surpriseBanners += line.first
                }
            }
            var st = payout.state.copy(stash = stash.takeLast(10))
            // B21 (D67): each run's completion record lists its boss rewards (RewardRound.prepare and pay, closeout F03).
            val gold = st.gold
            val st0 = base

            // B17: a boss whose title has a Boss defeated recap waiting: its gold, stickers, gear (and a level-up in
            // the same round) are listed in that recap, which is the only celebration of that completion.
            val split = if (firstTime) RecapRewards.Split(emptyList(), emptySet(), false)
                else RecapRewards.split(payout.got, kills, held, if (hero.level > st0.lastLevel && st0.lastLevel > 0) hero.level else null, refunds = payout.refunds)
            val tagged = split.tagged
            val recapped = split.recapped
            if (firstTime) {
                moments += BigMoment("level", "Level ${hero.level} ${st.cls!!.label}", "Your past progress counts: ${events.count { it.kind == "kill" }} bosses defeated, ${pulled.size} stickers and ${gold} gold to start with.")
            } else {
                if (hero.level > st0.lastLevel && st0.lastLevel > 0 && !split.levelFolded) moments += BigMoment("level", "Level ${hero.level}!", "You reached level ${hero.level}. +1 skill point.")
                val otherKills = kills.filter { it.id !in recapped }
                if (otherKills.size > 3) moments += BigMoment("kill", "${otherKills.size} bosses defeated!", "Big loot drop: ${otherKills.sumOf { it.gold }} gold.")
                else otherKills.forEach { moments += BigMoment("kill", "Boss defeated!", "${it.label.removePrefix("Defeated ")} · ${Rpg.tierNames[it.tier - 1]} · +${it.gold} gold") }
                events.firstOrNull { it.kind == "comp" }?.let {
                    moments += BigMoment("freeze", "${it.label.replaceFirstChar { c -> c.uppercase() }} ❄️", "A fix in the app: freezes that an old bug spent on days before you bought them are yours again. They protect missed days from today on.")
                }
                payout.got.filter { (e, stk) -> e.id !in recapped && stk != null && stk.rarity.ordinal >= Rarity.EPIC.ordinal }.mapNotNull { it.second }.forEach {
                    moments += BigMoment("sticker", "${it.rarity.label} sticker!", "${it.name} · ${it.set.short}", it.rarity.name, sticker = it.id)
                }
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
            st.copy(lastLevel = hero.level, pending = keptTagged + tagged + (st.pending.filter { it.item == null } + moments).takeLast(12))
        }
        // P4-07 closeout: nothing was saved (so nothing was paid): no banner or notification; the next round pays it.
        if (!saved) return
        loot?.let { com.hobbies.tracker.ui.fx.FxBus.emit(it) }
        surpriseBanners.take(3).forEach { com.hobbies.tracker.ui.fx.FxBus.emit(it) }
        // (B17: boss rewards kept for a recap are not in [notify]: the recap is that completion's one celebration.)
        notify.forEach { m -> runCatching { Notifier.milestone(context, if (m.kind == "level") "⬆️" else if (m.kind == "kill") "💀" else "🌟", m.title, Moment.DECK, m.text) } }
        WidgetUpdater.update(context)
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
            "crit" -> com.hobbies.tracker.ui.fx.FxEvent.Surprise("boss_kill", 0xFFFF5A7A, "Critical hit!", "${e.label.removePrefix("Critical hit on ")} · $what") to "Critical hit · $what"
            "lucky" -> com.hobbies.tracker.ui.fx.FxEvent.Surprise("level_up", s?.rarity?.color ?: 0xFF50A0FF, "Lucky find!", what) to "Lucky find · $what"
            else -> com.hobbies.tracker.ui.fx.FxEvent.Surprise("chest", 0xFFFFB454, "Mystery chest!", what) to "Mystery chest · $what"
        }
    }

    /** Surprises found at night or in the car, handed over once and cleared. */
    suspend fun takeStash(): List<String> {
        var out = emptyList<String>()
        // P4-07 round 2 (C-1): nothing is handed over when the save fails (it stays for the next time).
        update(onFail = { out = emptyList() }) { out = it.stash; it.copy(stash = emptyList()) }
        return out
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
            out = s.show
            st.copy(pending = s.keep)
        }
        return out
    }

    /** B17: the boss reward kept for the recap of [itemId] (or null), left in place until [takeRecapReward]. */
    fun recapReward(itemId: Long): BigMoment? = _state.value.pending.lastOrNull { it.item == itemId }

    /**
     * B17: the recap of [itemId] was acknowledged with its rewards: they leave the queue for good (paid before; never paid
     * twice). Closeout F03: only on the hero the recap read ([restoreGen]): never while a restore runs or after one
     * replaced the hero, and never while another phone is the hero's writer (read-only).
     */
    suspend fun takeRecapReward(itemId: Long, restoreGen: Long) {
        lock.withLock {
            if (com.hobbies.tracker.backup.RestoreGuard.active || com.hobbies.tracker.backup.RestoreGuard.generation != restoreGen || _readOnly.value) return@withLock
            val st = _state.value
            // P4-07 round 2 (D-F4): a failed save keeps the reward queued (shown again later), never a crash.
            if (st.pending.any { it.item == itemId }) runCatching { save(st.copy(pending = st.pending.filterNot { it.item == itemId })) }
                .onFailure { runCatching { CrashLog.error(context, "hero save", it) } }
        }
    }

    /** F03: whether a reward round can pay here now (a hero, this phone is its writer, no restore running). */
    fun canEarn(): Boolean = _state.value.cls != null && !_readOnly.value && !com.hobbies.tracker.backup.RestoreGuard.active

    // ------------------------------------------------------------------ shop, skills, titles

    sealed interface Buy { data class Ok(val text: String, val stickers: List<Sticker> = emptyList()) : Buy; data class No(val why: String) : Buy }

    suspend fun buyHome(): Buy {
        var r: Buy = Buy.No("")
        update(onFail = { r = Buy.No(SAVE_FAILED) }) { st ->
            val cost = Gear.homeCost.getOrNull(st.home)
            val bought = Shop.home(st, System.currentTimeMillis())
            when {
                cost == null -> { r = Buy.No("Your home is already the biggest castle."); st }
                bought == null -> { r = Buy.No("You need $cost gold."); st }
                else -> {
                    r = Buy.Ok("Upgraded to ${Gear.homes[st.home + 1]}!")
                    bought.copy(pending = bought.pending + BigMoment("home", "New home!", "You moved into your ${Gear.homes[st.home + 1]}."))
                }
            }
        }
        WidgetUpdater.update(context)
        return r
    }

    /** A sticker pack: three stickers, common to very rare. */
    suspend fun buyPack(): Buy {
        var r: Buy = Buy.No("")
        update(onFail = { r = Buy.No(SAVE_FAILED) }) { st ->
            val rnd = java.util.Random(st.seed * 17 + st.packsOpened * 7919L + 3)
            // P4-07: the same rolls as before, as one `spend` entry ([Shop.pack]).
            val (bought, got) = Shop.pack(st, System.currentTimeMillis()) { Rpg.roll("pack", st.perk(Perk.LUCKY), rnd) }
                ?: run { r = Buy.No("You need ${Gear.PACK_COST} gold."); return@update st }
            val refund = bought.ledger.entries.lastOrNull()?.takeIf { it.ref == "shop:pack:${st.packsOpened + 1}" }?.refund ?: 0
            val big = got.filter { it.rarity == Rarity.VERY_RARE }.map { BigMoment("sticker", "Very rare sticker!", "${it.name} · ${it.set.short}", it.rarity.name, sticker = it.id) }
            r = Buy.Ok(if (refund > 0) "Duplicates gave back $refund gold." else "New stickers!", got)
            bought.copy(pending = bought.pending + big)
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
        val h = hero()
        if (h.skillPoints <= 0 || h.state.perk(p) >= p.max) return false
        var saved = true
        update(onFail = { saved = false }) { Shop.perk(it, p, System.currentTimeMillis()) }
        if (!saved) return false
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
        if (com.hobbies.tracker.backup.RestoreGuard.active || _readOnly.value) return@withLock Runs.Open.No(Runs.Refusal.BUSY)
        val st = _state.value
        // B21 closeout F03: a hero that has no class yet keeps no history, so the title is not reset (its finish would be
        // lost); one not migrated yet (before its first reward round) is asked again in a moment.
        Runs.notReady(st)?.let { return@withLock Runs.Open.No(it) }
        val k = i.id.toString()
        val clock = Stable.clockOf(st, java.time.ZoneId.systemDefault())
        val r = Runs.open(st.stable.runs[k], i, logs, opId, now, clock::gameDay)
        if (r is Runs.Open.Ok) {
            // P4-07 round 2 (D-F4): a hero that can't be saved refuses the replay, so the title is never reset unrecorded.
            try { save(st.copy(stable = st.stable.copy(runs = st.stable.runs + (k to r.runs)))) } catch (e: Exception) {
                runCatching { CrashLog.error(context, "hero save", e) }
                return@withLock Runs.Open.No(Runs.Refusal.BUSY)
            }
        }
        r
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
    suspend fun rename(name: String) { update { it.copy(name = name.trim().ifBlank { "Hero" }) }; WidgetUpdater.update(context) }
    suspend fun changeClass(cls: HeroClass) { update { it.copy(heroClass = cls.name) }; WidgetUpdater.update(context) }

    // ------------------------------------------------------------------ online profile

    /** The saved state plus a short summary that the web version and Claude can read. */
    suspend fun cloudJson(): JsonElement {
        val st = _state.value
        // P4-07 (D141): the ledger is phone only; the online hero row never carries it.
        val base = json.encodeToJsonElement(RpgState.serializer(), Ledger.forCloud(st).copy(pending = emptyList())) as JsonObject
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
            put("title", h.titleText ?: "")
            put("stickersOwned", st.stickers.size)
            put("stickersTotal", Stickers.all.size)
            put("missedDays", h.missedDays.size)
            Stat.entries.forEach { put(it.label.lowercase(), h.stats[it] ?: 0) }
        }))
    }

    /** A change made online (web version, Claude). The summary is ignored; the saved fields replace what's here. */
    suspend fun applyRemote(e: JsonElement) {
        val o = e as? JsonObject ?: return
        val decoded = runCatching { json.decodeFromJsonElement(RpgState.serializer(), JsonObject(o - "summary")) }.getOrNull() ?: return
        // An old backup or an older device may still hold removed stickers: clean them up the same way.
        val remote = runCatching { StickerMigration.migrate(decoded).state }.getOrDefault(decoded)
        // Phone-only bookkeeping (surprises, the B03a stable reward data) stays as it is here; see RewardRound.mergeRemote.
        update { local -> RewardRound.mergeRemote(local, remote) }
        WidgetUpdater.update(context)
    }

    /**
     * B04b: the hero exactly as it is online (when another device is its writer, or when recovering the profile).
     * Never merged. False when the online hero can't be read (nothing changes then).
     */
    fun canRead(e: JsonElement): Boolean = (e as? JsonObject)?.let { o -> runCatching { json.decodeFromJsonElement(RpgState.serializer(), JsonObject(o - "summary")) }.isSuccess } ?: false

    suspend fun replaceFromCloud(e: JsonElement): Boolean {
        val o = e as? JsonObject ?: return false
        val decoded = runCatching { json.decodeFromJsonElement(RpgState.serializer(), JsonObject(o - "summary")) }.getOrNull() ?: return false
        replaceExact(normalize(decoded), why = "recovery")
        return true
    }

    /** B02b exact restore: the saved hero becomes exactly [s]. Nothing is merged (unlike [applyRemote]). */
    suspend fun replaceExact(s: RpgState, why: String = "restore") {
        // P4-07 (D142): written exactly (the restore check compares it); the mark makes the first change afterwards drop
        // the old celebrations and start the ledger with this reason.
        // The mark is written only after the hero file is saved (a failed save leaves no mark behind).
        lock.withLock { val at = System.currentTimeMillis(); save(s); writeMark(at, why) }
        WidgetUpdater.update(context)
    }

    /** The sticker clean-up that every load applies, for a hero coming from a backup. */
    fun normalize(s: RpgState): RpgState = runCatching { StickerMigration.migrate(s).state }.getOrDefault(s)

    /** The full saved state for a backup file (pending celebrations included). */
    fun backupJson(): JsonElement = json.encodeToJsonElement(RpgState.serializer(), _state.value)

    fun fingerprintSource(): String = json.encodeToString(RpgState.serializer(), Ledger.forCloud(_state.value).copy(pending = emptyList()))

    /** P4-07: the read-only line for Settings › Backup & recovery ("Reward records: N · books balance"), or null. */
    fun ledgerSummary(): String? = Ledger.summary(_state.value)
}
