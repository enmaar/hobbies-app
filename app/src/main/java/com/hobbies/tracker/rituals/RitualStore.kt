package com.hobbies.tracker.rituals

import com.hobbies.tracker.data.Moment
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * P7-02 storage (D271): one phone-only atomic file `files/rituals.json`, like D78/D83/D90 and discovery.json. Not in the
 * Hobbies backup, not synced, not in Android's own backup (backup_rules.xml lists files one by one; this one is not
 * listed). Losing it only forgets the rituals and their nudge history: no title, log, hero or reward depends on it.
 * Read strictly: an entry with an unknown moment/day/outcome or a bad key is dropped, never guessed (R4); a file that
 * can't be read at all is kept aside as `rituals.json.bad` and the app starts with no rituals (nothing nudges).
 */
@Serializable
data class RitualFile(val v: Int = 1, val rituals: List<RitualRow> = emptyList(), val nudges: List<NudgeRow> = emptyList())

@Serializable
data class RitualRow(
    val key: String, val moment: String, val days: List<String>, val startMin: Int, val endMin: Int, val label: String,
    val on: Boolean = true, val ignores: Int = 0, val paused: Boolean = false, val createdDay: String? = null,
)

@Serializable
data class NudgeRow(val day: String, val key: String, val at: Long, val outcome: String, val shown: Boolean = true, val inApp: Boolean = false)

object RitualCodec {
    const val VERSION = 1

    fun toFile(s: Rituals.State) = RitualFile(
        VERSION,
        s.rituals.map { RitualRow(it.key, it.moment.name, DayOfWeek.entries.filter { d -> d in it.days }.map { d -> d.name }, it.startMin, it.endMin, it.label, it.on, it.ignores, it.paused, it.createdDay?.toString()) },
        s.nudges.map { NudgeRow(it.day.toString(), it.key, it.at, it.outcome.name, it.shown, it.inApp) },
    )

    /** Strict read (R4): bad rows are dropped; a ritual is kept only with a valid key, moment, days and window. */
    fun fromFile(f: RitualFile): Rituals.State {
        val rituals = f.rituals.mapNotNull { r ->
            val m = Moment.entries.firstOrNull { it.name == r.moment } ?: return@mapNotNull null
            val days = r.days.map { d -> DayOfWeek.entries.firstOrNull { it.name == d } ?: return@mapNotNull null }.toSet()
            if (!Rituals.KEY.matches(r.key) || m !in Rituals.ALLOWED || days.isEmpty() || r.startMin !in 0 until r.endMin || r.endMin > 24 * 60) return@mapNotNull null
            val created = r.createdDay?.let { runCatching { LocalDate.parse(it) }.getOrNull() ?: return@mapNotNull null }
            Rituals.Ritual(r.key, m, days, r.startMin, r.endMin, r.label.take(80), r.on, r.ignores.coerceIn(0, Rituals.MAX_IGNORES), r.paused, created)
        }.distinctBy { it.key }
        val nudges = f.nudges.mapNotNull { n ->
            val day = runCatching { LocalDate.parse(n.day) }.getOrNull() ?: return@mapNotNull null
            val o = Rituals.Outcome.entries.firstOrNull { it.name == n.outcome } ?: return@mapNotNull null
            if (!Rituals.KEY.matches(n.key)) return@mapNotNull null
            Rituals.Nudged(day, n.key, n.at, o, n.shown, n.inApp)
        }
        return Rituals.State(rituals, nudges)
    }
}

class RitualStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** The saved rituals, or none when the file is missing. A file that can't be read is set aside, never overwritten blind. */
    fun read(): Rituals.State {
        if (!file.exists()) return Rituals.State()
        return runCatching {
            val f = json.decodeFromString(RitualFile.serializer(), file.readText())
            require(f.v in 1..RitualCodec.VERSION) { "unknown rituals file version ${f.v}" }
            RitualCodec.fromFile(f).also { s ->
                // Review: rows the strict read dropped are kept aside too, before the next write leaves them out.
                if (s.rituals.size < f.rituals.size || s.nudges.size < f.nudges.size) runCatching { file.copyTo(File(file.parentFile, file.name + ".bad"), overwrite = true) }
            }
        }.getOrElse {
            runCatching { file.copyTo(File(file.parentFile, file.name + ".bad"), overwrite = true) }
            Rituals.State()
        }
    }

    /** Written whole through a checked temp file and a rename: a crash leaves the old or the new file, never half (R2). */
    fun write(s: Rituals.State) {
        file.parentFile?.mkdirs()
        com.hobbies.tracker.backup.LocalFiles.writeAtomic(file, json.encodeToString(RitualFile.serializer(), RitualCodec.toFile(s)))
    }

    companion object {
        const val FILE = "rituals.json"
    }
}
