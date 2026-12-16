package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.generation.Generation
import com.hobbies.tracker.generation.HeroCreator
import com.hobbies.tracker.generation.WardrobeJobs
import com.hobbies.tracker.fitness.FitnessLooks
import com.hobbies.tracker.habit.Habits
import com.hobbies.tracker.rpg.Identity
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.RpgStore
import com.hobbies.tracker.rpg.Wardrobe
import com.hobbies.tracker.rpg.WardrobeState
import com.hobbies.tracker.rpgStore
import kotlinx.serialization.json.JsonObject
import java.io.File

/**
 * P5-05a (D200–D203), Hobbies Test only: the wardrobe on the real hero, queue (mock gateway), library and backup.
 * KEY=value lines. Commands, comma-separated, in order:
 *   reset          TEST ONLY: the hero without a wardrobe (a repeatable start)
 *   fault:copy     the next wardrobe safety copy fails (fail closed: the wardrobe does not start)
 *   round          one real reward round (starts the wardrobe with its checked copy; peaks move up)
 *   gold / shards  TEST ONLY: +3000 gold / +30 gear pieces, booked in the ledger as a `fix:` line (audit stays true)
 *   buy / undo     the real home purchase / its 2-minute Undo: BUY=<text>, UNDO=<text>
 *   age:buy        TEST ONLY: the last purchase becomes 3 minutes old (its Undo must be refused)
 *   pack           the real sticker pack purchase (gold spent since: Undo must be refused)
 *   wear:<slot>:<value|follow>   the real wear action: WEAR=<result>
 *   look:first / look:newest   wears that READY evolution look
 *   pump / pump:stop   plans + attaches evolution looks (stop = stops after planning, nothing attached)
 *   backup / touch / restore   a real backup (FILE_VERSION, FILE_SAME, OLDER_APP_REFUSES format 20) / the wardrobe emptied
 *                  locally / the newest backup restored through the real engine (RESTORE, RESTORED_SAME)
 *   strip          the looks removed from the save (as an older backup would), so a pump must re-attach them
 *   merge          P7-04a: an online copy WITHOUT the wardrobe replaces the hero (replaceFromCloud): MERGE_KEEPS
 *   fit:stage:<n>  TEST ONLY: a SYNTHETIC strength-stage claim <n> in the private box (box and fitness must be on:
 *                  test_p412b "reset,on", test_p416 "clock:0,on"); a pump then makes its look in the box only
 *   fit:wear       the real wear action on the newest READY fitness look (by its opaque id): WEAR=<result>
 * Always printed last: ACTIVE, PEAK, SHOWN, LOOKS, READY, EVO_JOBS, EVO_KEYS, HOME, GOLD, EARNED, CLAIMS, AUDIT,
 * LEDGER_LAST, SAFETY_N, WORN, CLOUD_WORN, CLOUD_FIT, FIGURE, FIT_LOOKS, FIT_READY, FIT_KEY, EVO_OPAQUE, FIT_IN_HERO.
 */
object P505aHooks {
    private var mark: WardrobeState? = null

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val store = app.rpgStore
        fun tok() = store.identityToken()
        fun newest() = File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }
        suspend fun level() = runCatching { store.hero(store.state.value).level }.getOrDefault(1)
        suspend fun grant(gold: Int, shards: Int) = store.updateForTest { st ->
            Ledger.record(st, st.copy(gold = st.gold + gold, goldEarned = st.goldEarned + gold, shards = st.shards + shards), "fix:p505a-smoke:${System.currentTimeMillis()}", Ledger.COMP, System.currentTimeMillis(), note = "Hobbies Test")
        }
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when {
            cmd == "reset" -> { store.wardrobeCopyFor = null; store.updateForTest { it.copy(wardrobe = WardrobeState()) } }
            cmd == "fault:copy" -> { store.wardrobeCopyFor = null; store.failNextWardrobeCopyForTest = true }
            cmd == "round" -> line("ROUND", store.process())
            cmd == "gold" -> grant(3000, 0)
            cmd == "shards" -> grant(0, 30)
            cmd == "buy" -> line("BUY", store.buyHome().let { if (it is RpgStore.Buy.Ok) "ok" else (it as RpgStore.Buy.No).why })
            cmd == "undo" -> line("UNDO", store.undoHome().let { if (it is RpgStore.Buy.Ok) "ok" else "refused" })
            cmd == "age:buy" -> store.updateForTest { st -> st.wardrobe.buy?.let { b -> st.copy(wardrobe = st.wardrobe.copy(buy = b.copy(at = b.at - 3 * 60_000L))) } ?: st }
            cmd == "pack" -> line("PACK", if (store.buyPack() is RpgStore.Buy.Ok) "ok" else "no")
            cmd.startsWith("look:") -> {
                val ver = Identity.shown(store.state.value.identity)
                val looks = store.state.value.wardrobe.looks.filter { it.identityV == ver?.v && it.state == Wardrobe.READY }
                val pick = if (cmd.endsWith("first")) looks.minByOrNull { it.at } else looks.maxByOrNull { it.at }
                line("WEAR", pick?.let { p -> store.changeWardrobe(tok()) { Wardrobe.wear(it, Wardrobe.LOOK, p.id, Wardrobe.tiers(it, 1)) } } ?: "none")
            }
            cmd.startsWith("wear:") -> {
                val (slot, value) = cmd.removePrefix("wear:").split(':').let { it[0] to it.getOrNull(1) }
                val lv = level()
                line("WEAR", store.changeWardrobe(tok()) { Wardrobe.wear(it, slot, value?.takeIf { v -> v != "follow" }, Wardrobe.tiers(it, lv)) })
            }
            cmd == "pump" -> line("PUMP", WardrobeJobs.pump(app, FitnessLooks.bridge(app)))
            cmd == "pump:stop" -> { WardrobeJobs.stopAfterPlanForTest = true; line("PUMP", WardrobeJobs.pump(app, FitnessLooks.bridge(app))) }
            cmd == "strip" -> store.updateForTest { it.copy(wardrobe = it.wardrobe.copy(looks = emptyList(), shown = it.wardrobe.shown - Wardrobe.LOOK)) }
            cmd == "backup" -> {
                line("BACKUP", if (Backups.backupNow(app).isSuccess) "ok" else "failed")
                val f = newest()
                val i = f?.let { Backups.inspectFile(it) } as? Inspection.Ok
                line("FILE_VERSION", i?.data?.version)
                mark = i?.data?.rpg?.let { runCatching { BackupFormat.decodeHero(it) }.getOrNull() }?.wardrobe
                line("FILE_SAME", mark != null && mark == store.state.value.wardrobe)
                line("OLDER_APP_REFUSES", f != null && runCatching { BackupCheck.inspect(f.readText(), true, current = 20) !is Inspection.Ok }.getOrDefault(false))
            }
            cmd == "touch" -> store.updateForTest { it.copy(wardrobe = WardrobeState()) }
            cmd == "restore" -> {
                val i = newest()?.let { Backups.inspectFile(it) }
                line("RESTORE", if (i is Inspection.Ok) P402Hooks.restoreExact(app, i.data, StringBuilder()).javaClass.simpleName else "no-file")
                line("RESTORED_SAME", mark != null && store.state.value.wardrobe == mark)
            }
            cmd.startsWith("fit:stage:") -> {
                val n = cmd.removePrefix("fit:stage:").toInt()
                com.hobbies.tracker.privatebox.PrivateBox.engine(app).change(null, com.hobbies.tracker.habit.HabitIds::isValid) { c ->
                    val id = com.hobbies.tracker.fitness.FitnessIds.muscle(n)
                    if (c.claims.any { it.eventId == id }) null else com.hobbies.tracker.privatebox.BoxChange(emptyList(), listOf(com.hobbies.tracker.privatebox.PrivateClaim(id, System.currentTimeMillis(), 0)))
                }
                Habits.refresh(app)
            }
            cmd == "fit:wear" -> {
                val v = Habits.view.value
                val pick = FitnessLooks.list(v, store.state.value.identity.id).filter { it.state == Wardrobe.READY }.maxByOrNull { it.at }
                val lv = level()
                line("WEAR", pick?.let { p -> store.changeWardrobe(tok()) { Wardrobe.wear(it, Wardrobe.LOOK, p.wlk, Wardrobe.tiers(it, lv), FitnessLooks.privateIds(v, store.state.value.identity.id)) } } ?: "none")
            }
            cmd == "merge" -> {
                val before = store.state.value.wardrobe
                val o = store.cloudJson() as JsonObject
                // P7-04a (D532): the only way an online hero arrives is the contract's replace (Wardrobe.forReplace keeps
                // the phone's whole wardrobe when the online one is empty; only the Undo record is dropped).
                val ok = store.replaceFromCloud(JsonObject(o - "wardrobe"))
                line("MERGE_KEEPS", ok && store.state.value.wardrobe == before.copy(buy = null))
            }
        }
        val st = store.state.value
        val w = st.wardrobe
        val ver = Identity.shown(st.identity)
        line("ACTIVE", Wardrobe.active(st))
        line("PEAK", "${w.peak.weapon}/${w.peak.armor}/${w.peak.home}")
        line("SHOWN", w.shown.toSortedMap().entries.joinToString("|") { "${it.key}:${if (Wardrobe.ID.matches(it.value)) "wlk" else it.value}" }.ifEmpty { "none" })
        line("LOOKS", w.looks.size)
        line("READY", w.looks.count { it.state == Wardrobe.READY })
        line("LOOK_LIST", w.looks.joinToString("|") { "v${it.identityV}:${it.trigger}:${it.state}" }.ifEmpty { "none" })
        line("TRIGGERS", ver?.let { Wardrobe.triggers(w, it.v).joinToString("|") }?.ifEmpty { "none" } ?: "nohero")
        val jobs = Generation.get(app)?.jobs().orEmpty().filter { st.identity.id.isNotEmpty() && it.targetAsset.startsWith("evo.${st.identity.id}.") }
        line("EVO_JOBS", jobs.size)
        line("EVO_KEYS", jobs.map { it.requestKey }.toSet().size)
        // Closeout diagnosis: which look and which key class each evolution job belongs to (save / kept / legacy / ?).
        val kept = com.hobbies.tracker.rpg.WardrobeKeys.keys(app.filesDir, st.identity.id)
        val ks = Wardrobe.keys(st, kept)
        line("EVO_JOB_LIST", jobs.joinToString("|") { j ->
            val hit = ks.firstNotNullOfOrNull { k -> (1..9).firstNotNullOfOrNull { v -> Wardrobe.ALL_TRIGGERS.firstOrNull { t -> Wardrobe.target(st.identity.id, v, Wardrobe.jobTrigger(k, st.identity.id, v, t)) == j.targetAsset }?.let { t -> "v$v:$t:" + when { k == Wardrobe.legacyKey(st) -> "legacy"; k == "wardrobe-k:${w.key}" -> "save"; else -> "kept${kept.indexOf(k.removePrefix("wardrobe-k:"))}" } } } }
            (hit ?: "?") + ":" + j.state
        }.ifEmpty { "none" })
        line("HOME", st.home)
        line("GOLD", st.gold)
        line("EARNED_GOLD", st.goldEarned)
        line("EARNED", w.earned.size)
        line("CLAIMS", st.claimed.size)
        line("AUDIT", Ledger.audit(st).let { it.ok && it.overPaid.isEmpty() })
        line("LEDGER_LAST", st.ledger.entries.lastOrNull()?.let { "${it.cls}:${it.ref.replace(Regex(":[0-9]{10,}$"), "")}" + (it.link?.let { l -> ">$l" } ?: "") } ?: "none")
        line("SAFETY_N", File(app.filesDir, "backups").listFiles()?.count { it.name.startsWith("before-${RpgStore.WARDROBE_TAG}-") } ?: 0)
        val lv = level()
        Habits.refresh(app)
        val hv = Habits.view.value
        val fit = FitnessLooks.list(hv, st.identity.id)
        val worn = Wardrobe.worn(st, Wardrobe.tiers(st, lv), FitnessLooks.privateIds(hv, st.identity.id))
        line("WORN", "${worn.weapon}/${worn.armor}/${worn.home}/${if (worn.look != null) "look" else "power"}")
        val cloud = store.cloudJson(st).toString()
        line("CLOUD_WORN", cloud.contains("\"wornHome\""))
        line("CLOUD_FIT", cloud.contains("fitlook") || cloud.contains("muscle") || fit.any { cloud.contains(it.token) })
        line("FIGURE", HeroCreator.figure(app, st, fit) != null)
        line("FIT_LOOKS", fit.size)
        line("FIT_READY", fit.count { it.state == Wardrobe.READY })
        line("FIT_KEY", FitnessLooks.boxKey(hv) != null)
        // Review r1: every evolution job's trigger is the same opaque shape (no stage, kind or date readable in a job).
        line("EVO_OPAQUE", jobs.all { it.targetAsset.substringAfterLast('.').matches(Regex("^t[0-9a-f]{16}$")) && !it.entitlementRef.contains("fit") })
        // The hero file never holds a fitness look (only, when worn, its opaque id as a pointer).
        val heroText = kotlinx.serialization.json.Json.encodeToString(com.hobbies.tracker.rpg.RpgState.serializer(), st)
        line("FIT_IN_HERO", fit.any { heroText.contains(it.token) } || heroText.contains("fitlook"))
    }
}
