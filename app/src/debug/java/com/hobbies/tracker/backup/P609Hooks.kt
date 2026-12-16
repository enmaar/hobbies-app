package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.museum.Collections
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.CollectionBook
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpgStore
import java.io.File

/**
 * P6-08+09 save part (D262, D263, D265, D430, D443; backup format 29), Hobbies Test only: collection rewards on the real
 * hero, store and backup. KEY=value lines; never prints titles. Uses made-up finished manga ("P609 Manga <time>") and a
 * TEST catalog set `p609-test` (finish manga; milestones = today's finished manga count + 1 and + 2, so the next two
 * finishes cross them whatever earlier sections left on the device; its completion gold follows the size rule: TEST_GOLD_WANT). Commands, in order:
 *   reset     removes the made-up manga, clears `collectionsFrom`, `colDone`, `collectionsOff` and the `col:p609-test:*`
 *             claims (TEST ONLY), puts the shipped catalog back, safety copies work again
 *   testset   adds the TEST set to the catalog the reward round reads (TEST ONLY; `reset` removes it)
 *   failcopy  the activation's safety copy fails until `okcopy` or `reset` (fail closed: nothing stamped)
 *   okcopy    safety copies work again
 *   finish    adds one made-up manga, finished now
 *   round     one reward round
 *   again     two more rounds; SAME = claims, marks and gold didn't change (idempotent)
 *   off / on  the opt-out switch (the screen's path: RpgStore.setCollectionsOff)
 *   backup    a real backup now: FILE_VERSION, FILE_SAME (collection fields + claims), OLDER_APP_REFUSES (format 28)
 *   touch     clears the collection fields and the test set's claims locally (the restore must bring them back)
 *   (any other word, e.g. `get`, only prints)
 *   restore   restores the newest backup through the real restore engine: RESTORE, RESTORED_SAME
 * Always printed last: HERO (the hero has a class), DIAG, ACTIVE, FROM_SET (collectionsFrom > 0), OFF, COPY_AT (newest p609 safety copy time, 0 = none),
 * TEST_CLAIMS (the test set's claims, sorted keys), TEST_DONE (its mark: paid|unpaid|none), TEST_GOLD (gold on its
 * completion ledger line, -1 = none), TEST_GOLD_WANT (what D430 says it must be), TEST_TITLE (its title is in the hero's list), MARKS (all marks), PROBLEM (none =
 * the saved fields are valid), AUDIT (ledger clean), FORMAT (BackupFormat.CURRENT), SHIPPED (sets in the real catalog).
 */
object P609Hooks {
    private const val PREFIX = "P609 Manga"
    private const val SLUG = "p609-test"
    private var mark: String? = null

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val store = app.rpgStore
        val repo = app.repo
        fun newest() = File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }
        fun fp(st: com.hobbies.tracker.rpg.RpgState) = listOf(st.stable.collectionsFrom, st.stable.colDone.toString(), st.stable.collectionsOff,
            st.claimed.filter { it.startsWith("col:") }.sorted()).hashCode().toString()
        fun real() = Collections.sets(Collections.parse(app.assets.open(Collections.ASSET).bufferedReader().use { it.readText() }))
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when (cmd) {
            "reset" -> {
                repo.allItemsOnce().filter { it.title.startsWith(PREFIX) }.forEach { repo.delete(it.id) }
                store.updateForTest { st ->
                    st.copy(claimed = st.claimed.filterNot { it.startsWith("col:$SLUG:") }.toSet(),
                        stable = st.stable.copy(collectionsFrom = 0, colDone = emptyList(), collectionsOff = false))
                }
                Collections.shipped = real()
                store.colCopyFor = null
                store.failCollectionsCopyForTest = false
            }
            "testset" -> {
                val have = Collections.progress(Collections.sets(Collections.parse(catalog(1, 2))), repo.allItemsOnce(), store.state.value).first().have
                Collections.shipped = real() + Collections.sets(Collections.parse(catalog(have + 1, have + 2)))
                line("TESTSET", Collections.shipped.any { it.def.slug == SLUG })
            }
            "failcopy" -> store.failCollectionsCopyForTest = true
            "okcopy" -> store.failCollectionsCopyForTest = false
            "finish" -> {
                val now = System.currentTimeMillis()
                val id = repo.add("$PREFIX $now", MediaType.MANGA, Moment.QUICK, someday = true)
                repo.save(repo.get(id)!!.copy(status = Status.FINISHED, finishedAt = now, lastActivityAt = now))
                line("FINISH", "ok")
            }
            "round" -> line("ROUND", store.process())
            "again" -> {
                // Review A-F9: only the collection fields, claims and collection ledger lines (other rewards may move gold).
                fun col(st: com.hobbies.tracker.rpg.RpgState) = fp(st) + st.ledger.entries.count { it.cls == Ledger.COLLECTION }
                val before = col(store.state.value)
                store.process(); store.process()
                line("SAME", col(store.state.value) == before)
            }
            "off" -> store.setCollectionsOff(true)
            "on" -> store.setCollectionsOff(false)
            "backup" -> {
                line("BACKUP", if (Backups.backupNow(app).isSuccess) "ok" else "failed")
                val f = newest()
                val i = f?.let { Backups.inspectFile(it) } as? Inspection.Ok
                line("FILE_VERSION", i?.data?.version)
                val h = i?.data?.rpg?.let { runCatching { BackupFormat.decodeHero(it) }.getOrNull() }
                mark = h?.let { fp(it) }
                line("FILE_SAME", h != null && mark == fp(store.state.value))
                line("OLDER_APP_REFUSES", f != null && runCatching { BackupCheck.inspect(f.readText(), true, current = 28) !is Inspection.Ok }.getOrDefault(false))
            }
            // Review B-F5: the test set's claims too, so the restore must bring them back.
            "touch" -> store.updateForTest { st -> st.copy(claimed = st.claimed.filterNot { it.startsWith("col:$SLUG:") }.toSet(),
                stable = st.stable.copy(collectionsFrom = 0, colDone = emptyList(), collectionsOff = false)) }
            "restore" -> {
                val i = newest()?.let { Backups.inspectFile(it) }
                line("RESTORE", if (i is Inspection.Ok) P402Hooks.restoreExact(app, i.data, StringBuilder()).javaClass.simpleName else "no-file")
                line("RESTORED_SAME", mark != null && fp(store.state.value) == mark)
            }
        }
        val st = store.state.value
        val sr = st.stable
        line("HERO", st.heroClass != null)
        line("DIAG", "v=${sr.version}/${com.hobbies.tracker.rpg.Stable.VERSION} off=${sr.collectionsOff} needs=${CollectionBook.needsStart(st)} copyFor=${store.colCopyFor != null} fail=${store.failCollectionsCopyForTest}")
        line("ACTIVE", CollectionBook.active(sr))
        line("FROM_SET", sr.collectionsFrom > 0)
        line("OFF", sr.collectionsOff)
        val tag = "before-${com.hobbies.tracker.rpg.RpgStore.COLLECTIONS_TAG}-"
        line("COPY_AT", File(app.filesDir, "backups").listFiles()?.filter { it.name.startsWith(tag) }
            ?.maxOfOrNull { it.name.removePrefix(tag).removeSuffix(".json").toLongOrNull() ?: 0L } ?: 0L)
        line("TEST_CLAIMS", st.claimed.filter { it.startsWith("col:$SLUG:") }.map { it.substringAfterLast(':') }.sorted().joinToString("|").ifEmpty { "none" })
        line("TEST_DONE", CollectionBook.done(sr, SLUG)?.let { if (it.paid) "paid" else "unpaid" } ?: "none")
        line("TEST_GOLD", st.ledger.entries.lastOrNull { it.ref == CollectionBook.claimId(SLUG, CollectionBook.DONE) }?.d?.gold ?: -1)
        // D430: what the completion must pay = the size rule through the gold rule (Treasure perk: +15 % per rank).
        val need = Collections.shipped.firstOrNull { it.def.slug == SLUG }?.milestones?.last()
        line("TEST_GOLD_WANT", need?.let { Math.round(CollectionBook.gold(it) * (1 + 0.15 * st.perk(com.hobbies.tracker.rpg.Perk.TREASURE))).toInt() } ?: -1)
        line("TEST_TITLE", runCatching { com.hobbies.tracker.rpg.Rpg.hero(repo.snapshotNow(), st, emptySet(), true).titles.any { it.id == "col:$SLUG" } }.getOrDefault(false))
        line("MARKS", sr.colDone.size)
        line("PROBLEM", CollectionBook.problem(sr) ?: "none")
        line("AUDIT", Ledger.audit(st).ok)
        line("FORMAT", BackupFormat.CURRENT)
        line("SHIPPED", Collections.shipped.count { it.def.slug != SLUG })
    }

    private fun catalog(a: Int, b: Int) = """{"version":1,"sets":[{"slug":"$SLUG","v":1,"name":"P609 test shelf","blurb":"test","rule":{"kind":"finish","type":"MANGA"},"milestones":[$a,$b],"monument":"TOWER"}]}"""
}
