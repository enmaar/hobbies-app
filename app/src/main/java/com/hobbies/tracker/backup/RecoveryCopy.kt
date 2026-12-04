package com.hobbies.tracker.backup

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * B04b closeout §7: a recovery copy made by the sync (the online profile before it was replaced, a title deleted elsewhere
 * with unsent changes, hero changes that couldn't be sent) is sealed with a SHA-256 of its exact text, so damage is found
 * before anyone relies on it. The content is kept as a string, never re-encoded (the hero's 64-bit seed stays exact).
 *
 * Recovery procedure (documented in master-kit/RELEASE_GATE.md "Recovery copies"): [open] the file; if it is intact its
 * `data` is the exact rows ({kind, id, deleted, data}) or record as it was; the live rows can be staged and committed
 * again with hobbies_restore_stage / hobbies_restore_commit (tested in SyncEngineDbTest and sync-db.test.mjs).
 */
object RecoveryCopy {
    const val FORMAT = "hobbies-recovery-copy"

    fun seal(name: String, text: String, createdAt: Long): String = buildJsonObject {
        put("format", FORMAT); put("version", 1); put("name", name); put("createdAt", createdAt)
        put("sha256", BackupFormat.sha256(text)); put("data", text)
    }.toString()

    sealed interface Opened {
        data class Ok(val name: String, val createdAt: Long, val data: String) : Opened
        data class Damaged(val why: String) : Opened
    }

    fun open(text: String): Opened {
        val o = runCatching { BackupFormat.json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return Opened.Damaged("not readable")
        if ((o["format"] as? JsonPrimitive)?.content != FORMAT) return Opened.Damaged("not a recovery copy")
        val data = (o["data"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return Opened.Damaged("no content")
        val sum = (o["sha256"] as? JsonPrimitive)?.content ?: return Opened.Damaged("no checksum")
        if (BackupFormat.sha256(data) != sum) return Opened.Damaged("the content doesn't match its checksum")
        return Opened.Ok((o["name"] as? JsonPrimitive)?.content ?: "", o["createdAt"]?.jsonPrimitive?.longOrNull ?: 0, data)
    }
}
