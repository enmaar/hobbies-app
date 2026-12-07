package com.hobbies.tracker.legacy

import java.io.File
import java.security.MessageDigest

/**
 * P4-02: the committed legacy and harness fixtures are evidence: they are read exactly as written, never regenerated
 * or resealed in place. `test-fixtures/p4-02/FIXTURES.sha256` pins each one (sha256sum format, paths from the repo root).
 */
object FixtureManifest {
    fun root(): File {
        var d = File("").absoluteFile
        while (!File(d, "test-fixtures").isDirectory) d = d.parentFile ?: error("test-fixtures not found")
        return d
    }

    private fun sha256(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }

    /** path -> pinned hash. */
    fun expected(): Map<String, String> = File(root(), "test-fixtures/p4-02/FIXTURES.sha256").readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .associate { line -> line.substring(66).trim() to line.substring(0, 64) }

    /** path -> hash of the file as it is now. */
    fun actual(): Map<String, String> = expected().keys.associateWith { sha256(File(root(), it)) }
}
