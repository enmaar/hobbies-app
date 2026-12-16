package com.hobbies.tracker.story

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.Companions
import com.hobbies.tracker.rpg.Encounter
import com.hobbies.tracker.rpg.EncounterBoss
import com.hobbies.tracker.rpg.Encounters
import com.hobbies.tracker.rpg.HeroIdentity
import com.hobbies.tracker.rpg.Identity
import com.hobbies.tracker.rpg.IdentityVersion
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.StableRewards
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** P6-04a save-free part (design §3.2, AC7, AC9): the real Hero screen's local talk, from made-up heroes and titles only. */
class TalkLiveTest {
    private val zone = ZoneOffset.UTC
    private val noon = 1_800_000_000_000L - 1_800_000_000_000L % 86_400_000L + 12 * 3_600_000L
    private val day = LocalDate.of(2027, 1, 15)
    private val t0 = 1_800_000_000_000L

    private fun item(id: Long, title: String, moment: Moment = Moment.QUICK) =
        Item(id, title, if (moment == Moment.CAR) MediaType.AUDIOBOOK else MediaType.MANGA, moment, Status.ACTIVE, totalChapters = 100)
    private fun log(id: Long, item: Long, at: Long, moment: Moment = Moment.QUICK, kind: String = "PLUS") =
        LogEntry(id = id, itemId = item, moment = moment, type = MediaType.MANGA, at = at, minutes = 6, units = 1.0, kind = kind)

    private val nine = item(1, "Nine Bells: The Lantern Road")
    private val car = item(2, "Made-up Audiobook", Moment.CAR)

    private fun hero(temper: String = "curious", role: String = "companion", companion: Boolean = true, fight: Boolean = true): RpgState {
        var sr = StableRewards()
        if (companion) sr = sr.copy(companionsFrom = 1, companions = mapOf("1" to Companions.born(nine, 42L, 1, t0)))
        if (fight) sr = sr.copy(encountersFrom = 1, encounters = mapOf("1" to listOf(Encounter(id = "enc:1:s1", item = 1, boss = EncounterBoss(name = "the Lantern Warden")))))
        val id = HeroIdentity(id = "hid_" + "a".repeat(32), versions = listOf(IdentityVersion(1, t0, Identity.APPROVED, personality = temper, relationship = role)))
        return RpgState(name = "Ilse", identity = id, stable = sr)
    }

    private fun scene(logs: List<LogEntry>, now: Long = noon, silent: Boolean = false, won: (Long) -> Long = { 0L }) = TalkLive.scene(logs, now, silent, zone, won)
    private fun view() = StoryRules.view(StoryState())

    @Test fun `scene - silent now, greetings, right after a log, back, finish, boss, and calm after car or bedtime`() {
        assertEquals(Talk.Moment.SILENT, scene(listOf(log(1, 1, noon - 1000)), silent = true).moment)
        assertEquals("open.day", scene(emptyList()).context)
        assertEquals("open.night", scene(emptyList(), now = noon + 7 * 3_600_000L).context)
        // Long ago: a plain greeting about that title.
        scene(listOf(log(1, 1, noon - 86_400_000L))).let { assertEquals("open.day", it.context); assertEquals(Talk.Moment.NORMAL, it.moment); assertEquals(1L, it.item) }
        // Right after a +1; the first log ever is progress, not a "welcome back".
        assertEquals("progress", scene(listOf(log(1, 1, noon - 5_000))).context)
        assertEquals("progress", scene(listOf(log(1, 1, noon - 86_400_000L), log(2, 1, noon - 5_000))).context)
        // After 7+ days without a log: a welcome back (never guilt); 6 days is plain progress.
        assertEquals("back", scene(listOf(log(1, 1, noon - 8 * 86_400_000L), log(2, 1, noon - 5_000))).context)
        assertEquals("progress", scene(listOf(log(1, 1, noon - 6 * 86_400_000L), log(2, 1, noon - 5_000))).context)
        assertEquals("finish", scene(listOf(log(1, 1, noon - 5_000, kind = "FINISH"))).context)
        // A boss fell in the last minute: the boss gets its last words; a win long ago does not count.
        scene(listOf(log(1, 1, noon - 5_000)), won = { noon - 5_000 }).let { assertEquals("boss", it.context); assertTrue(it.bossFell) }
        assertFalse(scene(listOf(log(1, 1, noon - 5_000)), won = { noon - 3_600_000L }).bossFell)
        // A car or bedtime event: quiet lines, also at the next open within 12 hours; later a normal greeting.
        assertEquals(Talk.Moment.CALM, scene(listOf(log(1, 2, noon - 5_000, Moment.CAR))).moment)
        assertFalse(scene(listOf(log(1, 2, noon - 5_000, Moment.CAR)), won = { noon - 5_000 }).bossFell)
        assertEquals(Talk.Moment.CALM, scene(listOf(log(1, 2, noon - 3 * 3_600_000L, Moment.BEDTIME))).moment)
        assertEquals(Talk.Moment.NORMAL, scene(listOf(log(1, 2, noon - 13 * 3_600_000L, Moment.BEDTIME))).moment)
        // A log "in the future" (a clock change) is ignored, not crashed on.
        assertEquals("open.day", scene(listOf(log(1, 1, noon + 86_400_000L))).context)
    }

    @Test fun `context - real names and creator words, companion and open boss only, safe names`() {
        val c = TalkLive.context(view(), hero(), listOf(nine, car), 1L, emptyList(), 0)
        assertEquals("Ilse", c.hero); assertEquals("curious", c.temperament); assertEquals("companion", c.role)
        assertEquals("Nine Bells", c.title); assertEquals("the Lantern Warden", c.boss)
        assertTrue(c.companion.isNotBlank()); assertEquals(2, c.companionForm)
        // Another title: no companion of its own, no boss named.
        TalkLive.context(view(), hero(), listOf(nine, car), 2L, emptyList(), 0).let { assertEquals("", it.companion); assertNull(it.boss) }
        // Companions or encounters off: nobody extra speaks.
        TalkLive.context(view(), hero(companion = false, fight = false), listOf(nine), 1L, emptyList(), 0).let { assertEquals("", it.companion); assertNull(it.boss) }
        // A won fight is no longer named (never a future stage either).
        val won = hero().let { h -> h.copy(stable = h.stable.copy(encounters = mapOf("1" to listOf(Encounter(id = "enc:1:s1", item = 1, state = Encounters.WON, wonAt = noon, boss = EncounterBoss(name = "the Lantern Warden")))))) }
        assertNull(TalkLive.context(view(), won, listOf(nine), 1L, emptyList(), 0).boss)
        assertEquals(noon, TalkLive.wonAt(won, 1))
        // Unknown or missing creator words fall back to calm / companion.
        assertEquals("calm" to "companion", TalkLive.words(RpgState()))
        assertEquals("calm" to "companion", TalkLive.words(hero(temper = "{x} gold", role = "boss")))
        // A title or name with a reward word or braces is left out, not shown.
        assertNull(TalkLive.context(view(), hero(), listOf(item(1, "Gold Rush")), 1L, emptyList(), 0).title)
        assertEquals("Hero", TalkLive.context(view(), RpgState(name = "{}"), emptyList(), null, emptyList(), 0).hero)
        assertEquals("Nine Bells", TalkLive.safeName("{Nine} Bells"))
        // Legends: told by title name, at most 3.
        val legends = (1..5).map { Legend(it.toLong(), 1, "Old Tale $it", t0) }
        TalkLive.context(view(), hero(), listOf(nine), 1L, legends, 0).legends.let { assertEquals(3, it.size); assertTrue(it[0].startsWith("It is told that Ilse")) }
    }

    @Test fun `lines - hero, companion and a fallen boss, all checked, nothing in silent, quiet only when calm`() {
        val c = TalkLive.context(view(), hero(), listOf(nine), 1L, emptyList(), 3)
        val open = TalkLive.lines(c, TalkLive.Scene("open.day", Talk.Moment.NORMAL, 1), day, emptyList())
        assertEquals(2, open.size)
        assertEquals(listOf("hero", "companion"), open.map { it.speaker.kind })
        assertTrue(open[1].key.startsWith("cmp.f2.open."))
        val fell = TalkLive.lines(c, TalkLive.Scene("boss", Talk.Moment.NORMAL, 1, bossFell = true), day, emptyList())
        assertEquals(listOf("hero", "companion", "boss"), fell.map { it.speaker.kind })
        assertTrue(fell[2].key.startsWith("boss.fall."))
        assertTrue(TalkLive.lines(c, TalkLive.Scene("finish", Talk.Moment.SILENT, 1), day, emptyList()).isEmpty())
        TalkLive.lines(c, TalkLive.Scene("finish", Talk.Moment.CALM, 1), day, emptyList()).forEach { assertTrue(it.key, it.key.contains(".quiet.")) }
        // No companion: only the hero.
        assertEquals(1, TalkLive.lines(TalkLive.context(view(), hero(companion = false), listOf(nine), 1L, emptyList(), 0), TalkLive.Scene("progress", Talk.Moment.NORMAL, 1), day, emptyList()).size)
        // Every temperament, role, context and form: every shown line passes the check, no placeholder left.
        for (t in Identity.TEMPERAMENTS) for (r in Identity.ROLES) for (form in 0..3) for (ctx in listOf("open.day", "open.night", "progress", "finish", "boss", "back")) {
            val h = hero(t, r).let { s -> s.copy(stable = s.stable.copy(companions = mapOf("1" to Companions.born(nine, 42L, form, t0)))) }
            val cc = TalkLive.context(view(), h, listOf(nine), 1L, emptyList(), 0)
            for (s in TalkLive.lines(cc, TalkLive.Scene(ctx, Talk.Moment.NORMAL, 1, bossFell = ctx == "boss"), day, emptyList())) {
                assertFalse(s.text, s.text.contains('{')); assertTrue(s.text.length <= Talk.MAX_LINE)
                assertTrue(s.key != "talk.rejected")
            }
        }
    }

    @Test fun `the check refuses placeholders and locked phrases, and bubbles only in a normal moment`() {
        val c = TalkLive.context(view(), hero(), listOf(nine), 1L, emptyList(), 0)
        assertNull(Talk.check(Talk.Said(Talk.Speaker.HERO, "x", "Where is {place}?"), c.view, emptyList()))
        assertNull(Talk.check(Talk.Said(Talk.Speaker.HERO, "x", "The Sealed Gate waits."), c.view, listOf("sealed gate")))
        // A locked phrase in a name never shows: the cached quiet line instead.
        val leaky = c.copy(title = "Sealed Gate")
        val shown = TalkLive.lines(leaky, TalkLive.Scene("finish", Talk.Moment.NORMAL, 1), day, listOf("Sealed Gate"))
        assertTrue(shown.isNotEmpty())
        assertTrue(shown.none { it.text.contains("Sealed Gate", ignoreCase = true) })
        // Review B-F2: a hero name holding a locked phrase never shows, not even in the cached line.
        val named = TalkLive.context(view(), hero().copy(name = "Sealed Gate"), listOf(nine), 1L, emptyList(), 0)
        for (ctx in listOf("open.day", "progress", "finish", "boss"))
            assertTrue(TalkLive.lines(named, TalkLive.Scene(ctx, Talk.Moment.NORMAL, 1, bossFell = true), day, listOf("Sealed Gate")).none { it.text.contains("Sealed Gate", ignoreCase = true) })
        // Fix-check N1: the finish line is refused (locked title), so the fallback runs; it names the hero and is refused too.
        val both = named.copy(title = "Sealed Gate")
        val fin = TalkLive.lines(both, TalkLive.Scene("finish", Talk.Moment.NORMAL, 1), day, listOf("Sealed Gate"))
        assertTrue(fin.none { it.speaker.kind == "hero" })
        assertTrue(fin.none { it.text.contains("Sealed Gate", ignoreCase = true) })
        // Screen and hook count growth's victories the same way (won, not rollout fights).
        assertEquals(0, TalkLive.victories(hero()))
        val normal = TalkLive.Scene("open.day", Talk.Moment.NORMAL, 1)
        assertTrue("ask.next" in TalkLive.bubbles(c, normal))
        assertTrue("ask.who.companion" in TalkLive.bubbles(c, normal))
        assertTrue(TalkLive.bubbles(c, normal.copy(moment = Talk.Moment.CALM)).isEmpty())
        assertEquals("ask.next", TalkLive.answer(c, normal, "ask.next", emptyList())!!.key)
        assertNull(TalkLive.answer(c, normal.copy(moment = Talk.Moment.SILENT), "ask.next", emptyList()))
        assertNull(TalkLive.answer(c, normal, "ask.unknown", emptyList()))
        // No companion: no "Who is ...?" bubble with an empty name.
        val alone = TalkLive.context(view(), hero(companion = false), listOf(nine), 1L, emptyList(), 0)
        assertFalse("ask.who.companion" in TalkLive.bubbles(alone, normal))
    }

    @Test fun `talk can write nothing and holds no private field (field names)`() {
        val forbidden = Regex("(?i)(xp|gold|reward|claim|unlock|choice|save|prayer|salat|fitness|gym|place|location|note|rating|minutes|log)")
        for (k in listOf(TalkLive.Scene::class.java, Talk.Context::class.java, Talk.Said::class.java))
            for (f in k.declaredFields.filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) })
                assertFalse("${k.simpleName}.${f.name}", forbidden.containsMatchIn(f.name))
    }
}
