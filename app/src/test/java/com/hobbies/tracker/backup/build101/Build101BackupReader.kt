// Verbatim copy of the backup reader of Hobbies Test build 101 / the last build before B03a
// (git 861a9c2:app/src/main/java/com/hobbies/tracker/backup/BackupFormat.kt). Only the package line changed, and
// PortableSettings (unchanged since then) comes from the app, so this old reader can be run on files the new app writes.
// Used by B03aBackupV4Test to show that an app from before B03a refuses a v4 backup before it changes anything.
@file:Suppress("unused")
package com.hobbies.tracker.backup.build101

import com.hobbies.tracker.backup.PortableSettings

import com.hobbies.tracker.data.BackupData
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.rpg.RpgState
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.security.MessageDigest

/**
 * B02b: the backup file format, checks and fingerprints. Pure Kotlin (no Android), so every rule
 * here is covered by unit tests.
 *
 * Format history:
 * - v1: items and logs.
 * - v2: + the hero (`rpg`, the whole rpg_state.json).
 * - v3: + `format`, `environment` (production/test), `createdAt`, `appVersion`, portable `settings`
 *   (incl. achievements, milestones and break days), `extras` (room for future sections) and a
 *   SHA-256 `checksum` over everything else, so a damaged or cut-off file is always noticed.
 */
object BackupFormat {
    const val CURRENT = 3
    const val FORMAT_ID = "hobbies-backup"
    const val ENV_PRODUCTION = "production"
    const val ENV_TEST = "test"
    /** Far above any real save (a few MB at most), low enough to never run the phone out of memory. */
    const val MAX_BYTES = 50L * 1024 * 1024

    /** For reading: tolerant of fields an older app didn't write. */
    val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
    /** For checksums and fingerprints: one fixed, compact spelling. */
    private val canon = Json { encodeDefaults = true; explicitNulls = true }

    fun environment(isTestApp: Boolean) = if (isTestApp) ENV_TEST else ENV_PRODUCTION

    /** A complete, sealed v3 backup. */
    fun make(
        items: List<Item>,
        logs: List<LogEntry>,
        hero: RpgState,
        settings: PortableSettings,
        isTestApp: Boolean,
        appVersion: String,
        now: Long,
    ): BackupData = seal(
        BackupData(
            version = CURRENT,
            items = items.sortedBy { it.id },
            logs = logs.sortedBy { it.id },
            rpg = canon.encodeToJsonElement(RpgState.serializer(), hero),
            format = FORMAT_ID,
            environment = environment(isTestApp),
            createdAt = now,
            appVersion = appVersion,
            settings = settings,
        )
    )

    fun seal(d: BackupData): BackupData = d.copy(checksum = checksumOf(d))

    fun checksumOf(d: BackupData): String = sha256(canon.encodeToString(BackupData.serializer(), d.copy(checksum = null)))

    fun encode(d: BackupData): String = json.encodeToString(BackupData.serializer(), d)

    fun decode(text: String): BackupData = json.decodeFromString(BackupData.serializer(), text)

    fun decodeHero(e: JsonElement): RpgState = json.decodeFromJsonElement(RpgState.serializer(), e)

    internal fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /**
     * One number for "the whole save": items, logs, hero and settings, in a fixed order.
     * Used to prove that what was restored is exactly what the backup holds.
     */
    fun fingerprint(items: List<Item>, logs: List<LogEntry>, hero: RpgState?, settings: PortableSettings?): String {
        val sb = StringBuilder()
        items.sortedBy { it.id }.forEach { sb.append(canon.encodeToString(Item.serializer(), it)).append('\n') }
        sb.append("--logs\n")
        logs.sortedBy { it.id }.forEach { sb.append(canon.encodeToString(LogEntry.serializer(), it)).append('\n') }
        sb.append("--hero\n")
        if (hero != null) sb.append(canon.encodeToString(RpgState.serializer(), hero.normalized()))
        sb.append("\n--settings\n")
        if (settings != null) sb.append(canon.encodeToString(PortableSettings.serializer(), settings.normalized()))
        return sha256(sb.toString())
    }

    private fun RpgState.normalized() = copy(
        perks = perks.toSortedMap(), stickers = stickers.toSortedMap(), claimed = claimed.toSortedSet(),
        recentSurprises = recentSurprises.toSortedMap(),
    )
}


/** What a backup file holds, shown before anything is restored. */
data class BackupPreview(
    val version: Int,
    /** "production", "test" or null for older backups without a label. */
    val environment: String?,
    val createdAt: Long?,
    val appVersion: String?,
    val items: Int,
    val logs: Int,
    val hasHero: Boolean,
    /** The backup has a hero file, even if no hero was chosen yet in it; restoring then replaces the current hero too. */
    val heroIncluded: Boolean,
    val heroName: String?,
    val gold: Int?,
    val stickers: Int?,
    val hasSettings: Boolean,
    val verified: Boolean,
)

sealed interface Inspection {
    data class Ok(val data: BackupData, val preview: BackupPreview, val warnings: List<String>) : Inspection
    data class Problem(val reason: String) : Inspection
}

/**
 * Every check happens here, on the file's text, before anything on the phone is changed.
 * The seal (checksum) only proves a file wasn't damaged or edited by accident: anyone can recompute it, so it is
 * not proof of who made the file. The environment label inside it is what separates real and test backups.
 */
object BackupCheck {
    /** Test fixtures carry `"synthetic": true`; older ones are recognised by their made-up titles. */
    fun isSynthetic(text: String, data: BackupData): Boolean {
        val marked = runCatching {
            (kotlinx.serialization.json.Json.parseToJsonElement(text) as? kotlinx.serialization.json.JsonObject)
                ?.get("synthetic")?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content == "true" } == true
        }.getOrDefault(false)
        val madeUp = data.items.isNotEmpty() && data.items.all { it.title.startsWith("Test ") && it.description == "Synthetic test title" }
        return marked || madeUp
    }

    fun inspect(text: String, isTestApp: Boolean): Inspection {
        if (text.length.toLong() > BackupFormat.MAX_BYTES) return Inspection.Problem("This file is too big to be a Hobbies backup.")
        if (text.isBlank()) return Inspection.Problem("This file is empty.")
        val data = try { BackupFormat.decode(text) } catch (e: Exception) {
            return Inspection.Problem("This file isn't a Hobbies backup, or it is damaged or incomplete.")
        }
        if (data.version < 1) return Inspection.Problem("This file isn't a Hobbies backup.")
        if (data.version > BackupFormat.CURRENT) return Inspection.Problem("This backup was made by a newer version of Hobbies. Update the app first.")
        val warnings = mutableListOf<String>()
        var verified = false
        if (data.version >= 3) {
            if (data.format != BackupFormat.FORMAT_ID) return Inspection.Problem("This file isn't a Hobbies backup.")
            val sum = data.checksum ?: return Inspection.Problem("This backup is incomplete (its seal is missing).")
            if (sum != BackupFormat.checksumOf(data)) return Inspection.Problem("This backup is damaged or incomplete: its contents don't match its seal.")
            verified = true
            when (data.environment) {
                BackupFormat.ENV_TEST -> if (!isTestApp) return Inspection.Problem("This backup comes from Hobbies Test, the test app. It can't be restored into your real Hobbies app.")
                BackupFormat.ENV_PRODUCTION -> if (isTestApp) warnings += "This backup comes from your real Hobbies app. Restoring it here only changes Hobbies Test."
                else -> return Inspection.Problem("This backup has an unknown label.")
            }
        } else {
            warnings += "This is an older backup (format ${data.version}). It has no label and no seal, so Hobbies can't tell which app made it or whether it was changed. Check that it is the file you meant."
        }
        // Made-up test saves (fixtures) are marked, and the real app never accepts them, whatever their format.
        if (!isTestApp && isSynthetic(text, data)) return Inspection.Problem("This is a made-up test save for Hobbies Test. It can't be restored into your real Hobbies app.")
        // The contents must make sense on their own.
        if (data.items.any { it.id <= 0 }) return Inspection.Problem("This backup has titles without a valid number.")
        if (data.items.map { it.id }.toSet().size != data.items.size) return Inspection.Problem("This backup has the same title number twice.")
        if (data.logs.any { it.id <= 0 }) return Inspection.Problem("This backup has history entries without a valid number.")
        if (data.logs.map { it.id }.toSet().size != data.logs.size) return Inspection.Problem("This backup has the same history entry twice.")
        val ids = data.items.map { it.id }.toSet()
        val orphans = data.logs.count { it.itemId !in ids }
        if (orphans > 0) warnings += "$orphans history entr${if (orphans == 1) "y belongs" else "ies belong"} to titles that are no longer in the backup. They are kept as they are."
        val hero = data.rpg?.let { e ->
            try { BackupFormat.decodeHero(e) } catch (x: Exception) { return Inspection.Problem("The hero in this backup is damaged.") }
        }
        if (data.items.isEmpty() && data.logs.isEmpty()) warnings += "This backup has no titles and no history."
        if (data.version < 2 || data.rpg == null) warnings += "This backup has no hero. Your current hero stays as it is."
        if (data.settings == null) warnings += "This backup has no settings or achievements. Your current ones stay as they are."
        val preview = BackupPreview(
            version = data.version,
            environment = data.environment,
            createdAt = data.createdAt.takeIf { it > 0 },
            appVersion = data.appVersion,
            items = data.items.size,
            logs = data.logs.size,
            hasHero = hero?.heroClass != null,
            heroIncluded = hero != null,
            heroName = hero?.takeIf { it.heroClass != null }?.name,
            gold = hero?.gold,
            stickers = hero?.stickers?.values?.count { it > 0 },
            hasSettings = data.settings != null,
            verified = verified,
        )
        return Inspection.Ok(data, preview, warnings)
    }
}
