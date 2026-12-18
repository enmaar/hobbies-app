package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.Cards
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.MediaBook
import com.hobbies.tracker.rpg.MediaCard
import com.hobbies.tracker.rpg.MediaCards
import com.hobbies.tracker.rpg.MediaShelf
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.RpgStore
import com.hobbies.tracker.rpgStore
import java.io.File

/**
 * Media cards A (D630–D634, backup format 30), Hobbies Test only: the media block on the real hero, store and backup.
 * KEY=value lines; made-up titles ("MCA Saga", "MCA Tale") and cards ("MCA card n") only, never real media; never prints
 * names. Grants are switched off in the real app (D634) and on in Hobbies Test, where only this hook installs lists;
 * `reset` removes the made-up titles and the block again. Commands, in order:
 *   reset    ChatGPT F10: takes back the cards of the titles this hook made (by their saved ids, never by name), removes
 *            those titles and their lists; other titles stay untouched
 *   add      adds the two made-up manga (100 chapters, not started) and installs a 30-card list for each: SETS
 *   start    Saga at chapter 1, Tale at chapter 25 (both started), then one reward round
 *   step     Saga at chapter 41, then one round
 *   undo     Saga back at chapter 15 (inside the Undo window), then one round
 *   redo     Saga at chapter 41 again, then one round
 *   again    two more rounds: SAME = media block, claims and counts didn't change
 *   buy      buys the next card of Tale's pack through the real store path: BUY (ok|why), GOLD_SPENT
 *   backup   a real backup now: FILE_VERSION, FILE_SAME (media block + claims), OLDER_APP_REFUSES (format 29)
 *   touch    takes every media card back (copy, claim, ledger correction) and clears the block (the restore brings it back)
 *   restore  restores the newest backup through the real restore engine: RESTORE, RESTORED_SAME
 *   decoy    adds a title "MCA Decoy" this hook does NOT remember (ChatGPT F10: `reset` must leave it alone)
 *   undecoy  removes that decoy title again
 * Always printed last: ON, SETS, EARNED, DROPS, BUYS, REVOKED, OWNED (media cards with a copy), SHELF (shelf titles fed
 * from the save), CLOUD_CLEAN (the online row carries no media block and no card name), PROBLEM, INVARIANT, AUDIT (ChatGPT F08:
 * balances, nothing paid twice or unclaimed, no new ledger issue or drift since `reset`), FORMAT.
 */
object MediaAHooks {
    private const val PREFIX = "MCA "
    private var mark: String? = null
    private var gold0 = 0
    private var issues0: List<String>? = null
    // Review A F1: the titles `reset` just removed stay counted, so "removed again" still checks that their lists are gone.
    private var lastOwn: Set<Long> = emptySet()
    private var drift0 = 0

    /** ChatGPT F10: the ids of the titles this hook made (a small file in the app's own folder). */
    private fun idsFile(c: Context) = File(c.filesDir, "test-mediaa-ids.txt")
    private fun made(c: Context): Set<Long> = runCatching { idsFile(c).readLines().mapNotNull { it.trim().toLongOrNull() }.toSet() }.getOrDefault(emptySet())
    private fun remember(c: Context, ids: Set<Long>) { idsFile(c).writeText(ids.sorted().joinToString("\n")) }

    private fun list(): List<MediaCard> {
        val tiers = listOf("COMMON", "RARE", "VERY_RARE", "EPIC", "VERY_RARE")
        return MediaCards.STEPS.flatMapIndexed { si, step ->
            (0 until 5).map { k -> MediaCard(si * 5 + k + 1, "MCA card ${si * 5 + k + 1}", if (step == 100 && k == 4) "DEITY" else tiers[k], step, MediaCards.EARNED, spoiler = step == 80 && k == 0) }
        }
    }

    private fun fp(st: RpgState) = listOf(st.cards.media.toString(), st.claimed.filter { it.startsWith("ent:card:media") }.sorted(),
        st.cards.media.ents.values.map { st.stickers[it.card] ?: 0 }).hashCode().toString()

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val store = app.rpgStore
        val repo = app.repo
        suspend fun mine() = made(app).let { ids -> repo.allItemsOnce().filter { it.id in ids }.sortedBy { it.title } }
        suspend fun at(name: String, ch: Int) {
            val i = mine().firstOrNull { it.title == PREFIX + name } ?: return
            val now = System.currentTimeMillis()
            repo.save(i.copy(chapter = ch, status = Status.ACTIVE, startedAt = i.startedAt ?: now, lastActivityAt = now))
        }
        fun newest() = File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when (cmd) {
            "reset" -> {
                val ids = made(app)
                lastOwn = ids
                store.updateForTest { st -> MediaCards.wipe(st, System.currentTimeMillis(), ids) }
                ids.forEach { id -> repo.get(id)?.let { repo.delete(id) } }
                remember(app, emptySet())
                MediaCards.publish(store.state.value, repo.allItemsOnce())
                issues0 = store.state.value.ledger.issues; drift0 = store.state.value.ledger.drift
            }
            "add" -> {
                for (n in listOf("Saga", "Tale")) if (mine().none { it.title == PREFIX + n }) {
                    val id = repo.add(PREFIX + n, MediaType.MANGA, Moment.QUICK, someday = true)
                    remember(app, made(app) + id)
                    repo.save(repo.get(id)!!.copy(totalChapters = 100, chapter = 0, startedAt = null))
                }
                val now = System.currentTimeMillis()
                val ids = mine().map { it.id }
                store.updateForTest { st -> ids.fold(st) { s, id -> if (id in s.cards.media.sets) s else MediaCards.install(s, id, list(), now) ?: s } }
            }
            "start" -> { at("Saga", 1); at("Tale", 25); line("ROUND", store.process()) }
            "step", "redo" -> { at("Saga", 41); line("ROUND", store.process()) }
            "undo" -> { at("Saga", 15); line("ROUND", store.process()) }
            "again" -> {
                val before = fp(store.state.value)
                store.process(); store.process()
                line("SAME", fp(store.state.value) == before)
            }
            "buy" -> {
                val tale = mine().firstOrNull { it.title == PREFIX + "Tale" }
                val st = store.state.value
                val offer = tale?.let { MediaCards.offer(st, it.id, MediaCards.stepOf(it)) }
                // TEST ONLY: enough gold for the price, booked as a ledger line (so the audit stays clean).
                if (offer != null && st.gold < offer.gold) store.updateForTest { h ->
                    val now = System.currentTimeMillis()
                    Ledger.record(h, h.copy(gold = h.gold + offer.gold), "test:mca-gold:$now", Ledger.CORRECTION, now)
                }
                gold0 = store.state.value.gold
                val r = if (offer == null) "nothing" else when (val x = store.buyMediaCard(store.identityToken(), offer)) {
                    is RpgStore.Buy.Ok -> "ok"
                    is RpgStore.Buy.No -> x.why.take(40)
                }
                line("BUY", r)
                line("GOLD_SPENT", gold0 - store.state.value.gold == (offer?.gold ?: -1))
            }
            "backup" -> {
                line("BACKUP", if (Backups.backupNow(app).isSuccess) "ok" else "failed")
                val f = newest()
                val i = f?.let { Backups.inspectFile(it) } as? Inspection.Ok
                line("FILE_VERSION", i?.data?.version)
                val h = i?.data?.rpg?.let { runCatching { BackupFormat.decodeHero(it) }.getOrNull() }
                mark = h?.let { fp(it) }
                line("FILE_SAME", h != null && mark == fp(store.state.value))
                line("OLDER_APP_REFUSES", f != null && runCatching { BackupCheck.inspect(f.readText(), true, current = 29) !is Inspection.Ok }.getOrDefault(false))
            }
            "decoy" -> if (repo.allItemsOnce().none { it.title == PREFIX + "Decoy" }) repo.add(PREFIX + "Decoy", MediaType.MANGA, Moment.QUICK, someday = true)
            "undecoy" -> repo.allItemsOnce().filter { it.title == PREFIX + "Decoy" && it.id !in made(app) }.forEach { repo.delete(it.id) }
            "touch" -> store.updateForTest { st -> MediaCards.wipe(st, System.currentTimeMillis()) }
            "restore" -> {
                val i = newest()?.let { Backups.inspectFile(it) }
                line("RESTORE", if (i is Inspection.Ok) P402Hooks.restoreExact(app, i.data, StringBuilder()).javaClass.simpleName else "no-file")
                line("RESTORED_SAME", mark != null && fp(store.state.value) == mark)
            }
            else -> {}
        }
        val st = store.state.value
        val m = st.cards.media
        // P6-12b full run: other titles can hold lists too (the Hero screen's free mock list pass drafts them for the
        // shard's earlier titles), so every count is scoped to this hook's own made-up titles.
        val own = made(app) + lastOwn
        val ownEnts = m.ents.values.filter { it.item in own || it.ev in own }
        val live = ownEnts.filter { !it.revoked }
        line("ON", MediaCards.approved)
        line("SETS", m.sets.keys.count { it in own })
        line("EARNED", live.count { it.how == "earn" })
        line("DROPS", live.count { it.how == "drop" })
        line("BUYS", live.count { it.how == "buy" })
        line("REVOKED", ownEnts.count { it.revoked })
        line("OWNED", ownEnts.map { it.card }.distinct().count { (st.stickers[it] ?: 0) > 0 })
        line("SHELF", MediaShelf.sets.count { MediaCards.itemOf(it.key)?.let { id -> id in own } == true })
        val cloud = kotlinx.serialization.json.Json.encodeToString(com.hobbies.tracker.rpg.CardBook.serializer(), Cards.forCloud(st.cards))
        line("CLOUD_CLEAN", Cards.forCloud(st.cards).media.empty && !cloud.contains("MCA card"))
        line("PROBLEM", Cards.problem(st) ?: "none")
        line("INVARIANT", Cards.invariant(st))
        val a = Ledger.audit(st)
        line("AUDIT", a.ok && a.overPaid.isEmpty() && a.unclaimed.isEmpty() && (issues0 == null || (st.ledger.issues == issues0 && st.ledger.drift == drift0)))
        line("MADE", made(app).size)
        line("DECOY", repo.allItemsOnce().count { it.title == PREFIX + "Decoy" })
        line("FORMAT", BackupFormat.CURRENT)
    }
}
