package com.hobbies.tracker.pictures

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * P4-11: reads a library manifest (wire format [LibraryRules.MANIFEST_FORMAT]). Pure Kotlin, unit-tested.
 *
 * Closeout fix 2 (ChatGPT review): strict, never coercing. `formatVersion` must be the JSON number 1 (not "1", 1.0 or
 * true). Every entry has exactly [LibraryRules.MANIFEST_FIELDS]; IDs, owner refs and all declared string fields must be
 * JSON strings (a number, boolean, null, array or object is refused); numbers must be JSON integers. One bad entry
 * rejects the whole manifest (fail closed): nothing is half-read.
 */
object LibraryManifest {
    sealed interface Parsed {
        data class Ok(val assets: List<AssetVersion>) : Parsed
        data class Rejected(val reason: String) : Parsed
    }

    private class Bad(msg: String) : Exception(msg)


    fun parse(text: String, createdAt: Long): Parsed {
        val root = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject
            ?: return Parsed.Rejected("not a JSON object")
        val fv = root["formatVersion"] as? JsonPrimitive
        if (fv == null || fv.isString || !fv.content.matches(INT) || fv.content.toIntOrNull() != LibraryRules.MANIFEST_FORMAT) {
            return Parsed.Rejected("unsupported formatVersion")
        }
        val assets = root["assets"] as? JsonArray ?: return Parsed.Rejected("assets is not a list")
        return try {
            Parsed.Ok(assets.mapIndexed { i, e -> entry(e, createdAt, i) })
        } catch (b: Bad) {
            Parsed.Rejected(b.message ?: "bad entry")
        }
    }

    private fun entry(e: JsonElement, createdAt: Long, i: Int): AssetVersion {
        val o = e as? JsonObject ?: throw Bad("entry $i is not an object")
        if (o.keys != LibraryRules.MANIFEST_FIELDS.toSet()) throw Bad("entry $i has the wrong fields")
        fun str(k: String): String {
            val p = o[k] as? JsonPrimitive
            if (p == null || !p.isString) throw Bad("entry $i: $k is not a string")
            return p.content
        }
        fun long(k: String): Long {
            val p = o[k] as? JsonPrimitive
            // A JSON integer only: not a string, boolean, null, decimal or exponent.
            if (p == null || p.isString || !p.content.matches(INT)) throw Bad("entry $i: $k is not an integer")
            return p.content.toLongOrNull() ?: throw Bad("entry $i: $k is out of range")
        }
        fun int(k: String): Int = long(k).let { if (it in Int.MIN_VALUE..Int.MAX_VALUE) it.toInt() else throw Bad("entry $i: $k is out of range") }
        val refs = o["refs"] as? JsonArray ?: throw Bad("entry $i: refs is not a list")
        val refSet = refs.map { r ->
            val p = r as? JsonPrimitive
            if (p == null || !p.isString) throw Bad("entry $i: an owner ref is not a string")
            p.content
        }.toSet()
        return AssetVersion(
            assetId = str("assetId"), version = int("version"), kind = str("kind"), sha256 = str("sha256"),
            bytes = long("bytes"), mime = str("mime"), width = int("width"), height = int("height"), source = str("source"),
            provider = str("provider"), model = str("model"), promptVersion = int("promptVersion"), jobRef = str("jobRef"),
            createdAt = createdAt, refs = refSet,
        )
    }

    private val INT = Regex("^-?(0|[1-9][0-9]*)$")
}
