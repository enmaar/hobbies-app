package com.hobbies.tracker.rpg

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.io.File

/**
 * P4-07 closeout: the hero file and its one lock, without Android, so the unit tests run exactly the code the phone
 * runs ([RpgStore] adds the screens, sounds, notifications and widgets around it).
 *
 * - Every change goes through [update]: the ledger guard (D139), one fail-closed write (D141), and only then is the new
 *   hero shown. The answer ([Commit]) says whether it was saved, so callers report success only on a real save.
 * - The restore mark (D142, DEF-20) belongs to one imported hero: it holds that hero's hash, so it only acts while the
 *   hero is still exactly the one imported (never on the phone's own hero after a rollback, a hero-less restore, or when
 *   deleting the mark failed).
 * - Before a hero from the online profile replaces this one, its full ledger is kept in a checked local copy (D141).
 *
 * [blocked] is true while a restore runs or another device writes the hero (nothing changes then). [report] logs a
 * failure (no personal data).
 */
class HeroBook(
    private val dir: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val blocked: () -> Boolean = { false },
    private val report: (String, Throwable) -> Unit = { _, _ -> },
    /** The sticker clean-up (tests pass their own sticker lists: the JVM has no sticker assets). */
    private val migrate: (RpgState, Long) -> StickerMigration.Result = { st, now -> StickerMigration.migrate(st, now = now) },
) {
    enum class Outcome { SAVED, UNCHANGED, BLOCKED, FAILED }

    /** What [update] did. [ok]: the change is on disk (or nothing had to change). */
    class Commit(val state: RpgState, val outcome: Outcome) {
        val ok get() = outcome == Outcome.SAVED || outcome == Outcome.UNCHANGED
        val saved get() = outcome == Outcome.SAVED
    }

    class Mark(val at: Long, val why: String, val hash: String)

    companion object {
        const val PAID_KEEP = 500
        /** What a mark that couldn't be deleted is overwritten with: it never acts. */
        const val VOID_MARK = "0 void -"
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    val file = File(dir, "rpg_state.json")
    val markFile = File(dir, "rpg_restore_mark.txt")
    /** Full copies (ledger included) of heroes replaced by the online profile's one. */
    val keepDir = File(dir, "hero-ledgers")
    val lock = Mutex()
    private val _state = MutableStateFlow(load())
    val state: StateFlow<RpgState> = _state

    // ------------------------------------------------------------------ order of payments (final verification 1)

    // A reward round that read the history before another round paid a surprise must not take that surprise back. Which
    // came first is kept here as a per-app-run counter, never the wall clock (which can be set back or jump). Nothing is
    // saved: after a restart no round from before it can still be running.
    private val ticks = java.util.concurrent.atomic.AtomicLong()
    private val paidTick = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** A new, increasing read-order number. A reward round takes it only through [readOrdered] (inside its read transaction). */
    fun readTick(): Long = ticks.incrementAndGet()

    /**
     * P5-15 ChatGPT F01-R: a history read with its read tick bound to the snapshot. [read] gets a callback to run as the
     * first step INSIDE its snapshot transaction (where no write can land); the tick is taken there, so a round with a
     * higher tick never holds an older snapshot. On a repeated read (the Kobo switch moved), the last read's tick counts.
     */
    suspend fun <T> readOrdered(read: suspend (inTransaction: () -> Unit) -> T): Pair<Long, T> {
        var tick = 0L
        val v = read { tick = readTick() }
        check(tick > 0L) { "the history read did not take its tick inside its transaction" }
        return tick to v
    }

    // P5-09+10 ChatGPT F03: when the last companion fall was written, on the same counter (under the lock, inside [update]).
    // A round whose [readTick] is older read the titles before that fall and leaves it to a later round.
    private val lifeTick = java.util.concurrent.atomic.AtomicLong()

    /** Called under the lock, inside [update], when a companion's life story is written by a confirm. */
    fun noteLife() { lifeTick.set(ticks.incrementAndGet()) }

    /** True when a round that read at [tick] may judge the companions' falls (no fall written since its read). */
    fun lifeReadAfter(tick: Long): Boolean = lifeTick.get() < tick

    /**
     * Called (under the lock, inside [update]) by a round for the surprises it pays, with ITS OWN [readTick]: what counts
     * is whose history read came first, not who paid first (internal review A-F1: a round that read the log before an
     * Undo and pays after it must not shield its surprise from the round that read after the Undo).
     */
    fun notePaid(ids: Collection<String>, payerReadTick: Long) {
        if (ids.isEmpty()) return
        ids.forEach { paidTick[it] = payerReadTick }
        if (paidTick.size > PAID_KEEP) paidTick.entries.sortedBy { it.value }.take(paidTick.size - PAID_KEEP).forEach { paidTick.remove(it.key, it.value) }
    }

    /** The surprises paid by a round that read its history after [tick]: a round that read at [tick] keeps them. */
    fun paidAfter(tick: Long): Set<String> = paidTick.filterValues { it > tick }.keys.toSet()

    // P5-15 ChatGPT F01 (D319 R7): the newest read tick of a round that judged the milestone cards. Every such round
    // judges ALL cards on its own read of the history, so a round that read BEFORE it has nothing right to add: it skips
    // the card step entirely (no grant, no take-back, no give-back, no vault line, no baseline). That rules out stale
    // take-backs and stale regrants in every order, also when the newer round changed nothing, after the Undo window and
    // for any number of cards. A round that reads later always judges (each change to the history starts one). Not saved:
    // after a restart no older round still runs. Set before the save is known to succeed (like [notePaid]): a failed save
    // only makes an older round wait for the next one.
    private val cardJudge = java.util.concurrent.atomic.AtomicLong(0)

    /**
     * One milestone-card step of a reward round that read its history at [readTick], under the lock (inside [update]):
     * [round] runs only when no round that read later has judged the cards; otherwise [st] comes back unchanged.
     */
    fun cardRound(readTick: Long, st: RpgState, round: () -> RpgState): RpgState {
        if (cardJudge.get() > readTick) return st
        return round().also { cardJudge.accumulateAndGet(readTick) { a, b -> maxOf(a, b) } }
    }

    /** True when a round that read at [tick] may still judge the milestone cards (for tests and checks). */
    fun cardsJudgeable(tick: Long): Boolean = cardJudge.get() <= tick

    fun encode(s: RpgState): String = json.encodeToString(RpgState.serializer(), s)
    fun decode(text: String): RpgState = json.decodeFromString(RpgState.serializer(), text)
    fun hashOf(s: RpgState): String = Ledger.sha256(encode(s))

    // ------------------------------------------------------------------ load (finding 3)

    private fun load(): RpgState {
        val st = runCatching { decode(file.readText()) }.getOrElse { e ->
            // Bug Check dry run (D380): a hero file that exists but can't be read is copied aside, byte for byte, before
            // anything can write a new hero over it, and reported (no contents), so it can still be recovered.
            if (file.exists()) runCatching {
                File(dir, "rpg_state.unreadable-${clock()}.json").let { aside -> if (!aside.exists()) file.copyTo(aside) }
            }.onFailure { report("hero load copy", it) }
            // Review fix: only the error's kind is reported (a decode message can quote part of the file).
            if (file.exists()) report("hero load", IllegalStateException("hero file unreadable (${e::class.simpleName})"))
            RpgState()
        }
        return cleanStickers(st)
    }

    /**
     * The picture sticker album clean-up (renamed stickers move, removed ones become gold), P4-07 closeout: the original
     * hero gets its checkpoint first, the trade is booked once (`fix:stickers:v1`) in the same write, and the cleaned hero
     * is used only once that write is on disk. If it fails, the hero stays exactly as on disk and the next start tries again.
     */
    private fun cleanStickers(st: RpgState): RpgState {
        val now = clock()
        val dry = runCatching { migrate(st, now) }.getOrNull() ?: return st
        // P5-11 ChatGPT F02: a rolled-out card book whose counts aren't explained (only a damaged or hand-edited file) is
        // reconciled in this same protected load write, so the published hero and every backup of it are consistent.
        if (!dry.changed) return if (Cards.invariant(st)) st else runCatching { Cards.note(st, now) }.getOrNull()?.let { n ->
            try { write(n); report("card records", IllegalStateException("reconciled on load: ${Cards.reconciled(st.cards, n.cards)}")); n } catch (e: Exception) { report("card records save", e); st }
        } ?: st
        // P5-11 ChatGPT F02: the album trade's card records (`used`, album) are booked in the same write as the trade.
        val m = runCatching { migrate(Ledger.ensure(st, now, "update"), now) }.getOrNull() ?: return st
        val n = runCatching { Cards.note(m.state, now) }.getOrNull() ?: return st
        return try { write(n); n } catch (e: Exception) { report("sticker clean-up save", e); st }
    }

    private fun write(s: RpgState) = HeroFile.write(file, encode(s))

    // ------------------------------------------------------------------ changes

    /** Every change of the hero. [f] gets the hero as it is now (under the lock) and returns the changed one. */
    suspend fun update(f: (RpgState) -> RpgState): Commit = lock.withLock { updateLocked(f) }

    private fun updateLocked(f: (RpgState) -> RpgState): Commit {
        val old = _state.value
        if (blocked()) return Commit(old, Outcome.BLOCKED)
        val now = clock()
        val m = readMark()
        // D142 (DEF-20): only while the hero is still exactly the one that was imported.
        val start = if (m != null && m.hash == hashOf(old)) Ledger.afterRestore(old, m.at, m.why) else old
        // P5-11 (D228): every sticker change the ledger booked becomes a card record in this same write.
        val n = Cards.note(Ledger.guard(start, f(start), now), now)
        if (n != old) {
            try { write(n) } catch (e: Exception) {
                report("hero save", e)
                return Commit(old, Outcome.FAILED)
            }
            _state.value = n
        }
        if (m != null || markVoid) dropMark()
        // D139: an unexplained change or a broken check is logged (counts only, no personal data).
        // P5-11 review F4: card counts the ledger didn't explain were reconciled: logged (counts only), never silent.
        Cards.reconciled(start.cards, n.cards).takeIf { it > 0L && Cards.active(start.cards) }?.let { report("card records", IllegalStateException("reconciled: $it")) }
        if (n.ledger.drift > start.ledger.drift) report("reward ledger", IllegalStateException("drift entries: ${n.ledger.drift - start.ledger.drift}"))
        if (n.ledger.issues.size > start.ledger.issues.size || n.ledger.issues != start.ledger.issues) report("reward ledger", IllegalStateException("checks to look at: ${n.ledger.issues.size}"))
        return Commit(n, if (n != old) Outcome.SAVED else Outcome.UNCHANGED)
    }

    /**
     * B17: the recap of [itemId] was acknowledged: its tagged reward leaves the list (it was paid before). P4-07 closeout
     * (finding 4): true only when it is off the list on disk, or wasn't there while the save is still the recap's
     * ([current]: no restore replaced it). A failed save, a restore or another writer keeps it, and the recap is then not
     * acknowledged (it comes back quietly).
     */
    suspend fun takeRecapReward(itemId: Long, current: () -> Boolean): Boolean {
        if (_state.value.pending.none { it.item == itemId }) return current()
        // Round 2 (A-F3): while another phone writes the hero, this one can't change it (its hero is replaced by the online
        // one); the recap is acknowledged as before, so it doesn't come back again and again.
        if (blocked() && current()) return true
        var ok = true
        val c = update { st ->
            if (!current()) { ok = false; st }
            else if (st.pending.none { it.item == itemId }) st
            else st.copy(pending = st.pending.filterNot { it.item == itemId })
        }
        return ok && c.ok
    }

    // ------------------------------------------------------------------ restore and recovery (finding 6)

    /**
     * B02b exact restore: the hero becomes exactly [s]. [imported]: [s] came from the backup or the online profile (it gets
     * the D142 mark, written durably BEFORE the hero, so a hero is never imported without it: a failed mark write fails the
     * restore, which then puts the phone's own save back). Not imported (a hero-less backup keeps the phone's hero, a
     * rollback puts it back): no mark, and an old one is removed.
     */
    suspend fun replaceExact(s: RpgState, why: String, imported: Boolean) = lock.withLock { replaceLocked(s, why, imported) }

    private fun replaceLocked(s: RpgState, why: String, imported: Boolean) {
        if (imported) { HeroFile.write(markFile, "${clock()} $why ${hashOf(s)}"); markVoid = false } else dropMark()
        write(s)
        _state.value = s
    }

    fun restoreMark(): Mark? = readMark()

    /**
     * Removes the mark. Final verification 4: the hero put back (a rollback) can be byte-identical to the imported one, so
     * a mark that stays could still act on the phone's own hero. If deleting fails, the mark is overwritten with
     * [VOID_MARK]; whatever happens, it no longer acts in this app run ([markVoid]). (Only if both the delete and the
     * overwrite fail AND the app restarts before the next save removes it, it could act once: logged.)
     */
    fun dropMark() {
        if (!markFile.exists()) return
        markVoid = true
        val gone = runCatching { HeroFile.delete(markFile) }.getOrElse { report("restore mark", it); false }
        if (gone) return
        report("restore mark", java.io.IOException("mark not removed"))
        runCatching { HeroFile.write(markFile, VOID_MARK) }.onFailure { report("restore mark void", it) }
    }

    /** Set when a mark is removed (or should have been); a new import clears it. */
    @Volatile private var markVoid = false

    private fun readMark(): Mark? = if (markVoid) null else runCatching {
        if (!markFile.exists()) null else markFile.readText().trim().split(' ').let { Mark(it[0].toLong(), it.getOrElse(1) { "restore" }, it.getOrElse(2) { "" }) }
    }.getOrNull()?.takeIf { it.why != "void" }

    // ------------------------------------------------------------------ the online profile's hero (finding 2)

    /**
     * B04b: the hero exactly as it is online replaces this one (another device writes it now, or a profile recovery).
     * P4-07 closeout: this phone's ledger never goes online, so before it is replaced the whole hero (ledger included) is
     * kept in a local copy that is read back and checked, also when nothing waited to be sent. If that copy can't be made,
     * nothing is replaced (false).
     */
    suspend fun replaceFromCloud(s: RpgState): Boolean = lock.withLock {
        val cur = _state.value
        // P5-04a: also a hero with an identity gets its checked copy first (design-check F1: "with a checked copy first").
        if (cur.ledger.version >= Ledger.VERSION || !cur.identity.empty || !cur.wardrobe.empty || !cur.cards.empty) {
            try { keepLedger(cur) } catch (e: Exception) {
                report("hero ledger copy", e)
                return@withLock false
            }
        }
        // P5-03b: the online row never carries the vault; this phone's vault stays (it was in the checked copy above).
        // P5-04a: the online identity never wipes or silently replaces this phone's (Identity.forReplace).
        val kept = Identity.forReplace(cur.identity, s.identity)
        // P5-04b (DEFERRED "P5-04a" (a)): the online copy's higher rounds of the same hero are reserved in the anchor
        // AHEAD of the replace (like every identity change); when that can't be written, nothing is replaced.
        IdentityAnchor.reservedFrom(kept, s.identity, clock())?.let { r ->
            try { IdentityAnchor.keep(dir, r, clock()) { report("hero anchor", java.io.IOException(it)) } } catch (e: Exception) {
                report("hero anchor reserve", e)
                return@withLock false
            }
        }
        // P5-05a: the local wardrobe looks are never lost (append-only); the online pointers and higher peak are taken.
        // P5-08a ChatGPT F02: online companions only when they pass the backup check; the phone's own stay (Companions.forReplace).
        // P5-11 (D336): the phone's card book stays (the online row has no provenance); counts are reconciled on the next write.
        // P5-11 ChatGPT F02: the count difference is reconciled HERE, in the same protected write (before it is published).
        // D338 review F1: the phone's milestone entitlements follow the online claims (Cards.alignEnts), in this write
        // (the explicit D45 replacement: the online copy wins; an ordinary merge keeps the phone's decisions, F01).
        val composed = Cards.alignEnts(s.copy(vault = cur.vault, identity = kept, cards = Cards.forReplace(cur.cards, s.cards), stable = Companions.forReplace(cur.stable, s.stable, sameHero = s.identity.empty || kept.id == s.identity.id), wardrobe = Wardrobe.forReplace(cur.wardrobe, s.wardrobe, sameHero = s.identity.empty || kept.id == s.identity.id)))
        val noted = Cards.note(composed, clock())
        Cards.reconciled(composed.cards, noted.cards).takeIf { it > 0L }?.let { report("card records", IllegalStateException("reconciled on replace: $it")) }
        try { replaceLocked(noted, "recovery", imported = true) } catch (e: Exception) {
            report("hero replace", e)
            // Internal review A-F2: the mark was written for a hero that never arrived.
            dropMark()
            return@withLock false
        }
        true
    }

    /** The kept copy of [st] (its file), written and checked. Again for the same hero: the same file. */
    fun keepLedger(st: RpgState): File {
        val text = encode(st)
        keepDir.mkdirs()
        val f = File(keepDir, "hero-${st.ledger.seq}-${Ledger.sha256(text).take(16)}.json")
        if (!(f.exists() && runCatching { f.readText() == text }.getOrDefault(false))) HeroFile.write(f, text)
        val back = decode(f.readText())
        if (back.ledger != st.ledger || back != st) throw java.io.IOException("The hero's reward records copy didn't check out.")
        return f
    }

    fun keptLedgers(): List<File> = keepDir.listFiles()?.filter { it.name.endsWith(".json") }?.sortedBy { it.name }.orEmpty()
}
