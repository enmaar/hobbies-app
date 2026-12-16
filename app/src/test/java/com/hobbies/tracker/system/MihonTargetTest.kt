package com.hobbies.tracker.system

import com.hobbies.tracker.system.MihonTarget.Target
import org.junit.Assert.assertEquals
import org.junit.Test

/** P7-03 AC3: the pure "Open in Mihon" decision. Only one clean http(s) link is sent as a link; all else is the title. */
class MihonTargetTest {
    private val t = "Some manga"
    private fun title() = Target.Title(t)

    @Test fun validLinkIsSentAsLink() {
        assertEquals(Target.Link("https://example.org/manga/42"), MihonTarget.of("  https://example.org/manga/42 \n", t))
        assertEquals(Target.Link("http://example.org/m?id=7&x=1"), MihonTarget.of("http://example.org/m?id=7&x=1", t))
        assertEquals(Target.Link("HTTPS://Example.org/a"), MihonTarget.of("HTTPS://Example.org/a", t))
    }

    @Test fun fragmentIsDropped() =
        assertEquals(Target.Link("https://example.org/manga/42"), MihonTarget.of("https://example.org/manga/42#chapter-3", t))

    @Test fun emptyOrMissingPasteIsTitle() {
        assertEquals(title(), MihonTarget.of(null, t))
        assertEquals(title(), MihonTarget.of("", t))
        assertEquals(title(), MihonTarget.of("   ", t))
    }

    @Test fun nonHttpTextIsTitle() {
        assertEquals(title(), MihonTarget.of("just some words", t))
        assertEquals(title(), MihonTarget.of("example.org/manga/42", t))
        assertEquals(title(), MihonTarget.of("ftp://example.org/x", t))
        assertEquals(title(), MihonTarget.of("file:///sdcard/x", t))
        assertEquals(title(), MihonTarget.of("content://media/x", t))
    }

    @Test fun dangerousSchemesAreTitle() {
        assertEquals(title(), MihonTarget.of("javascript:alert(1)", t))
        assertEquals(title(), MihonTarget.of("JavaScript://example.org/%0Aalert(1)", t))
        assertEquals(title(), MihonTarget.of("intent://scan/#Intent;scheme=zxing;package=x;end", t))
        assertEquals(title(), MihonTarget.of("tachiyomi://add-repo?url=x", t))
    }

    @Test fun multiLineOrSpacesIsTitle() {
        assertEquals(title(), MihonTarget.of("https://example.org/a\nhttps://example.org/b", t))
        assertEquals(title(), MihonTarget.of("https://example.org/a\rb", t))
        assertEquals(title(), MihonTarget.of("https://example.org/a b", t))
    }

    @Test fun tooLongIsTitle() {
        val base = "https://example.org/"
        val ok = base + "a".repeat(MihonTarget.MAX_LINK - base.length)
        assertEquals(Target.Link(ok), MihonTarget.of(ok, t))
        assertEquals(title(), MihonTarget.of(ok + "a", t))
    }

    @Test fun userInfoOrNoHostIsTitle() {
        assertEquals(title(), MihonTarget.of("https://user:pass@example.org/manga", t))
        assertEquals(title(), MihonTarget.of("https://user@example.org/manga", t))
        assertEquals(title(), MihonTarget.of("https:///manga", t))
        assertEquals(title(), MihonTarget.of("https://", t))
        assertEquals(title(), MihonTarget.of("https:example.org", t))
    }

    @Test fun oddCharactersAreTitle() {
        assertEquals(title(), MihonTarget.of("https://example.org/a\u200Bb", t))
        assertEquals(title(), MihonTarget.of("https://example.org/\u202Eevil", t))
        assertEquals(title(), MihonTarget.of("https://exämple.org/a", t))
        assertEquals(title(), MihonTarget.of("https://example.org/a\u00A0b", t))
        assertEquals(title(), MihonTarget.of("https://example.org/a\tb", t))
    }

    @Test fun routeDecidesTheDialog() {
        assertEquals(MihonTarget.Route.MISSING, MihonTarget.route("https://example.org/a", owned = true, installed = false))
        assertEquals(MihonTarget.Route.HELPER, MihonTarget.route("", owned = true, installed = true))
        assertEquals(MihonTarget.Route.HELPER, MihonTarget.route("  ", owned = true, installed = true))
        assertEquals(MihonTarget.Route.OPEN, MihonTarget.route("", owned = false, installed = true))
        // design §3: only an EMPTY field keeps the helper; any typed text (valid or not) goes to openInMihon
        assertEquals(MihonTarget.Route.OPEN, MihonTarget.route("intent://x", owned = true, installed = true))
        assertEquals(MihonTarget.Route.OPEN, MihonTarget.route("https://example.org/a", owned = true, installed = true))
    }
}
