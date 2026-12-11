package com.hobbies.tracker.pictures

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** P4-11: reads a library manifest (wire format [LibraryRules.MANIFEST_FORMAT]). Pure Kotlin, unit-tested. */
object LibraryManifest {
    sealed interface Parsed {
        data class Ok(val assets: List<AssetVersion>) : Parsed
        data class Rejected(val reason: String) : Parsed
    }

    fun parse(text: String, createdAt: Long): Parsed = runCatching {
        val root = Json.parseToJsonElement(text).jsonObject
        if (root["formatVersion"]?.jsonPrimitive?.int != LibraryRules.MANIFEST_FORMAT) return Parsed.Rejected("format")
        Parsed.Ok(root["assets"]!!.jsonArray.map { e ->
            val o = e.jsonObject
            fun s(k: String) = o[k]!!.jsonPrimitive.content
            AssetVersion(
                assetId = s("assetId"), version = o["version"]!!.jsonPrimitive.int, kind = s("kind"), sha256 = s("sha256"),
                bytes = o["bytes"]!!.jsonPrimitive.long, mime = s("mime"), width = o["width"]!!.jsonPrimitive.int,
                height = o["height"]!!.jsonPrimitive.int, source = s("source"), provider = s("provider"), model = s("model"),
                promptVersion = o["promptVersion"]!!.jsonPrimitive.int, jobRef = s("jobRef"), createdAt = createdAt,
                refs = o["refs"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet(),
            )
        })
    }.getOrElse { Parsed.Rejected("unreadable") }
}
