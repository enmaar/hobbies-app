package com.hobbies.tracker.cloud

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Test-gap pass (2026-12-16): runs scripts/syncwrite-check.mjs (the web version's and the Claude connector's shared
 * safe-write rules and the web page's write guard, with fake database answers) as part of the unit tests, so CI runs it
 * without a workflow change. On CI (env CI=true) a missing Node.js FAILS this test instead of skipping it; only a local
 * machine without Node.js skips it. Needs Node.js 22.18 or newer (it imports the connector's .ts file directly).
 */
class SyncwriteCheckTest {
    private fun node(): String? = listOf("node", "/usr/bin/node", "/usr/local/bin/node").firstOrNull { cmd ->
        runCatching { ProcessBuilder(cmd, "--version").redirectErrorStream(true).start().let { it.inputStream.readBytes(); it.waitFor(20, TimeUnit.SECONDS) && it.exitValue() == 0 } }.getOrDefault(false)
    }

    @Test fun `shared safe-write rules and the web write guard pass`() {
        val script = listOf(File("../scripts/syncwrite-check.mjs"), File("scripts/syncwrite-check.mjs")).first { it.exists() }.canonicalFile
        val node = node()
        if (node == null) {
            check(System.getenv("CI") != "true") { "Node.js is needed for scripts/syncwrite-check.mjs on CI" }
            assumeTrue("Node.js not installed on this machine", false)
        }
        val p = ProcessBuilder(node, script.path).directory(script.parentFile.parentFile).redirectErrorStream(true).start()
        // The output is read on its own thread, so a hanging Node fails after 120 s instead of holding the CI job.
        val out = StringBuilder()
        val reader = Thread { out.append(p.inputStream.bufferedReader().readText()) }.apply { isDaemon = true; start() }
        if (!p.waitFor(120, TimeUnit.SECONDS)) { p.destroyForcibly(); error("syncwrite-check timed out") }
        reader.join(10_000)
        assertEquals("syncwrite-check failed:\n$out", 0, p.exitValue())
        check(Regex("""syncwrite-check: (\d+) checks, 0 failed""").find(out)?.groupValues?.get(1)?.toInt()?.let { it >= 90 } == true) { "unexpected output:\n$out" }
    }
}
