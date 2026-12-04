package com.hobbies.tracker.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** B04b closeout §7: recovery copies are sealed; damage is found before anyone relies on one. */
class RecoveryCopyTest {
    private val rows = """[{"kind":"rpg","id":"hero","deleted":false,"data":{"heroClass":"MONK","seed":9007199254740993}},{"kind":"item","id":"1","deleted":false,"data":{"title":"Ünïcode “quotes”","chapter":12}}]"""

    @Test fun sealedCopyOpensExactly_digitForDigit() {
        val sealed = RecoveryCopy.seal("online-profile-before-replace-1.json", rows, 1_800_000_000_000L)
        val o = RecoveryCopy.open(sealed) as RecoveryCopy.Opened.Ok
        assertEquals(rows, o.data)
        assertTrue(o.data.contains("9007199254740993"))
        assertEquals(1_800_000_000_000L, o.createdAt)
    }

    @Test fun changedTruncatedOrForeignFilesAreReportedDamaged() {
        val sealed = RecoveryCopy.seal("x", rows, 1L)
        assertTrue(RecoveryCopy.open(sealed.replace("\\\"chapter\\\":12", "\\\"chapter\\\":13")) is RecoveryCopy.Opened.Damaged)
        assertTrue(RecoveryCopy.open(sealed.dropLast(10)) is RecoveryCopy.Opened.Damaged)
        assertTrue(RecoveryCopy.open(rows) is RecoveryCopy.Opened.Damaged)
        assertTrue(RecoveryCopy.open("") is RecoveryCopy.Opened.Damaged)
    }
}
