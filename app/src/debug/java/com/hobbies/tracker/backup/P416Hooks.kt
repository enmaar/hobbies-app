package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.fitness.FitnessApp
import com.hobbies.tracker.fitness.FitnessIds
import com.hobbies.tracker.fitness.FitnessRules
import com.hobbies.tracker.habit.Habits
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpgStore
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

/**
 * P4-16 (D162), Hobbies Test only. Gym visits through the real fitness store on the real private box (switch the box on
 * with test_p412b first). A SYNTHETIC public sample spot only, never a real gym. KEY=value lines; never prints spots,
 * places, readings, times or dates. Commands, comma-separated, in order:
 *   on / off              : fitness on (adds the sample spot when none is saved) / off.
 *   clock:<minutes>       : the fitness clock = real time + <minutes> (0 = real time). Moves "today" and the stay timers.
 *   fix:in|far|vague|mock|none : what the next location readings return (in = inside the sample spot's circle).
 *   checkin               : "I'm at the gym" (the one-tap check) for today.
 *   visit:<d>:<method>    : marks the visit of the game day <d> days before today (auto | checked | tap).
 *   unvisit:<d>           : unmarks it.
 *   rest:<w>:on|off       : the rest mark of the week <w> weeks before this one.
 *   auto:on|off           : automatic check on (Hobbies Test: 14-day window) / off (kill switch, cleanup).
 *   event:enter|exit|alarm: one detection event for the sample spot, decided on the current fix.
 *   reconcile, daychange, delete, leakcheck, get (always printed last).
 */
object P416Hooks {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private const val SAMPLE_LAT = 51.5033 // a public London landmark, far from anyone's gym on purpose
    private const val SAMPLE_LNG = -0.1196
    @Volatile private var fix: FitnessApp.Fix? = null

    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        fun heroHash() = sha(json.encodeToString(RpgState.serializer(), app.rpgStore.state.value.copy(pending = emptyList())))
        line("HERO_HASH_BEFORE", heroHash())
        FitnessApp.testReading = { fix }
        Habits.refresh(app)
        fun gen() = Habits.view.value.gen
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            val p = cmd.split(':')
            when (p[0]) {
                "on" -> {
                    line("ON", FitnessApp.setOn(app, true, gen()).code)
                    if (FitnessApp.view().settings.spots.isEmpty()) line("SPOT", FitnessApp.addSpot(app, "Sample", SAMPLE_LAT, SAMPLE_LNG, gen()).code)
                }
                "off" -> line("OFF", FitnessApp.setOn(app, false, gen()).code)
                "clock" -> { val off = (p.getOrNull(1)?.toLongOrNull() ?: 0L) * 60_000L; FitnessApp.clock = { System.currentTimeMillis() + off } }
                "fix" -> fix = when (p.getOrNull(1)) {
                    "in" -> FitnessApp.Fix(SAMPLE_LAT + 0.0003, SAMPLE_LNG, 15f, false)
                    "far" -> FitnessApp.Fix(SAMPLE_LAT + 0.02, SAMPLE_LNG, 15f, false)
                    "vague" -> FitnessApp.Fix(SAMPLE_LAT, SAMPLE_LNG, 900f, false)
                    "mock" -> FitnessApp.Fix(SAMPLE_LAT, SAMPLE_LNG, 5f, true)
                    else -> null
                }
                "checkin" -> line("CHECKIN", FitnessApp.checkIn(app, gen()).code)
                "visit" -> line("VISIT", FitnessApp.visit(app, FitnessApp.today().minusDays(p.getOrNull(1)?.toLongOrNull() ?: 0), p.getOrNull(2) ?: "tap", gen()).code)
                "unvisit" -> line("UNVISIT", FitnessApp.unvisit(app, FitnessApp.today().minusDays(p.getOrNull(1)?.toLongOrNull() ?: 0), gen()).code)
                "rest" -> line("REST", FitnessApp.rest(app, FitnessRules.monday(FitnessApp.today()).minusWeeks(p.getOrNull(1)?.toLongOrNull() ?: 0), p.getOrNull(2) == "on", gen()).code)
                "auto" -> line("AUTO", FitnessApp.setAuto(app, p.getOrNull(1) == "on", gen()).code)
                "event" -> {
                    val spot = FitnessApp.view().settings.spots.firstOrNull()?.id
                    line("EVENT", if (spot == null) "nospot" else FitnessApp.onEvent(app, spot, p.getOrNull(1) ?: "alarm"))
                }
                "reconcile" -> line("RECONCILE", FitnessApp.reconcile(app).code)
                "daychange" -> { FitnessApp.onDayChange(app); line("DAYCHANGE", "ok") }
                "delete" -> line("DELETE", FitnessApp.delete(app, gen()).code)
                "leakcheck" -> {
                    val roots = listOf(Backups.dir(app), File(app.filesDir.parentFile, "shared_prefs"), File(app.filesDir.parentFile, "databases"), app.filesDir)
                    val needles = listOf("habit:fitness", FitnessIds.KIND_REST, FitnessIds.KIND_PRESENCE, "spot_", "51.5033", "\"testUntil\"")
                    var leaks = 0
                    roots.forEach { r -> r.walkTopDown().filter { it.isFile && it.length() < 50L * 1024 * 1024 && !it.path.contains("/no_backup/") }.forEach { f ->
                        val t = runCatching { String(f.readBytes(), Charsets.ISO_8859_1) }.getOrDefault("")
                        if (needles.any { t.contains(it) }) { leaks++; line("LEAK_FILE", f.name) }
                    } }
                    line("LEAKS", leaks)
                }
                "get" -> {}
                else -> line("UNKNOWN", cmd)
            }
        }
        Habits.refresh(app)
        val v = Habits.view.value
        val fv = FitnessApp.view()
        val today = FitnessApp.today()
        line("FITNESS_ON", fv.settings.on)
        line("GYM_XP", fv.xp)
        line("PRIVATE_XP", v.privateXp(today))
        line("LIVE_VISITS", fv.visits.size)
        line("VISIT_CLAIMS", v.claims.keys.count { it.startsWith("habit:fitness:") && it.endsWith(":visit") })
        line("WEEK_VISITS", fv.result.week(FitnessRules.monday(today))?.visits ?: 0)
        line("STREAK", fv.result.streak)
        line("STAGE", fv.stage)
        line("SPOTS", fv.settings.spots.size)
        line("PRESENCE", fv.presence.size)
        line("AUTO_ACTIVE", FitnessApp.autoActive(app, fv.settings))
        line("AUTO_METHODS", fv.visits.values.count { it == "auto" })
        line("HERO_HASH", heroHash())
    }
}
