package com.hobbies.tracker.privatebox

import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.BoxRoots
import com.hobbies.tracker.backup.DocStore
import com.hobbies.tracker.backup.PortableSettings
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.pictures.MemFolder
import com.hobbies.tracker.rpg.RpgState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.File
import java.nio.file.Files

/** In-memory [BoxRows] with Room's contract: [replaceAll] is one all-or-nothing step. */
class MemRows : BoxRows {
    var records = linkedMapOf<String, PrivateRecord>()
    var claims = linkedMapOf<String, PrivateClaim>()
    var meta = linkedMapOf<String, String>()
    override suspend fun content() = BoxContent(records.values.toList(), claims.values.toList()).canonical()
    override suspend fun meta(): Map<String, String> = LinkedHashMap(meta)
    override suspend fun setMeta(values: Map<String, String>) { meta.putAll(values) }
    override suspend fun putRecord(r: PrivateRecord) { records[r.id] = r }
    override suspend fun addClaim(c: PrivateClaim): Boolean = if (c.eventId in claims) false else { claims[c.eventId] = c; true }
    /** Fails before writing anything when [failNextApply] is set (Room's transaction rolls back the same way). */
    var failNextApply = false
    override suspend fun apply(records: List<PrivateRecord>, claims: List<PrivateClaim>) {
        if (failNextApply) { failNextApply = false; error("simulated failure") }
        records.forEach { this.records[it.id] = it }
        claims.forEach { if (it.eventId !in this.claims) this.claims[it.eventId] = it }
    }
    override suspend fun replaceAll(content: BoxContent, meta: Map<String, String>) {
        records = LinkedHashMap(content.records.associateBy { it.id }); claims = LinkedHashMap(content.claims.associateBy { it.eventId })
        this.meta = LinkedHashMap(meta)
    }
}

/** A stand-in for this phone's Keystore key: AES-GCM under its own random key; [forget] loses it. */
class FakeWrapper : KeyWrapper {
    private var key: ByteArray? = BoxCrypto.random(32)
    override fun wrap(k: ByteArray, aad: ByteArray) = BoxCrypto.seal(key ?: BoxCrypto.random(32).also { key = it }, aad, k)
    override fun unwrap(wrapped: ByteArray, aad: ByteArray) = key?.let { BoxCrypto.open(it, aad, wrapped) }
    override fun forget() { key = null }
}

private fun hexBytes(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

class PrivateBoxCryptoTest {
    // RFC 5869 appendix A, test cases 1-3 (SHA-256).
    @Test fun hkdfMatchesRfc5869() {
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865",
            BoxCrypto.hex(BoxCrypto.hkdf(hexBytes("0b".repeat(22)), hexBytes("000102030405060708090a0b0c"), hexBytes("f0f1f2f3f4f5f6f7f8f9"), 42)))
        val ikm2 = hexBytes((0x00..0x4f).joinToString("") { "%02x".format(it) })
        val salt2 = hexBytes((0x60..0xaf).joinToString("") { "%02x".format(it) })
        val info2 = hexBytes((0xb0..0xff).joinToString("") { "%02x".format(it) })
        assertEquals("b11e398dc80327a1c8e7f78c596a49344f012eda2d4efad8a050cc4c19afa97c59045a99cac7827271cb41c65e590e09da3275600c2f09b8367793a9aca3db71cc30c58179ec3e87c14c01d5c1f3434f1d87",
            BoxCrypto.hex(BoxCrypto.hkdf(ikm2, salt2, info2, 82)))
        assertEquals("8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8",
            BoxCrypto.hex(BoxCrypto.hkdf(hexBytes("0b".repeat(22)), ByteArray(0), ByteArray(0), 42)))
    }

    @Test fun gcmNeedsTheSameKeyAndAdditionalData() {
        val k = BoxCrypto.random(32)
        val s = BoxCrypto.seal(k, "a".toByteArray(), "hello".toByteArray())
        assertEquals("hello", String(BoxCrypto.open(k, "a".toByteArray(), s)!!))
        assertNull(BoxCrypto.open(k, "b".toByteArray(), s))
        assertNull(BoxCrypto.open(BoxCrypto.random(32), "a".toByteArray(), s))
        val tampered = s.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertNull(BoxCrypto.open(k, "a".toByteArray(), tampered))
        // A fresh nonce every time: the same input never gives the same bytes.
        assertFalse(s.contentEquals(BoxCrypto.seal(k, "a".toByteArray(), "hello".toByteArray())))
    }

    @Test fun recoveryCodeRoundTripAndTypingMistakes() {
        val secret = RecoveryCode.newSecret()
        val text = RecoveryCode.format(secret)
        assertEquals(9, RecoveryCode.groups(secret).size)
        assertArrayEquals(secret, (RecoveryCode.parse(text) as RecoveryCode.Parsed.Ok).secret)
        assertArrayEquals(secret, (RecoveryCode.parse(text.lowercase().replace("-", " ")) as RecoveryCode.Parsed.Ok).secret)
        // One wrong character in the code: the check group catches it (before any decryption).
        val g = RecoveryCode.groups(secret).toMutableList()
        g[3] = g[3].map { if (it == 'A') 'B' else 'A' }.joinToString("")
        assertEquals(RecoveryCode.Parsed.Mistyped, RecoveryCode.parse(g.joinToString("")))
        assertEquals(RecoveryCode.Parsed.Mistyped, RecoveryCode.parse(text.dropLast(1)))
        assertEquals(RecoveryCode.Parsed.Mistyped, RecoveryCode.parse(""))
        // Look-alikes read as meant: O -> 0, I/L -> 1.
        val withLookAlikes = text.replace('0', 'O').replace('1', 'I')
        assertArrayEquals(secret, (RecoveryCode.parse(withLookAlikes) as RecoveryCode.Parsed.Ok).secret)
    }

    @Test fun containerRoundTripPaddingAndTamper() {
        val k = BoxCrypto.random(32); val secret = RecoveryCode.newSecret()
        val wrap = BoxContainer.wrapForRecovery(k, RecoveryCode.recoveryKey(secret, "b".repeat(32)), "b".repeat(32), "k1", "test")
        val content = BoxContent(listOf(PrivateRecord(BoxContents.newRecordId(), "t", 1, 1, false, "{\"m\":\"SECRET-MARKER\"}")))
        val bytes = BoxContainer.build(content, k, wrap, "test", "b".repeat(32), "k1", 3)
        assertFalse(String(bytes, Charsets.ISO_8859_1).contains("SECRET-MARKER"))
        val p = (BoxContainer.read(bytes) as BoxContainer.Read.Ok).parts
        assertEquals(BoxContainer.MIN_PADDED, p.header.padded)
        assertEquals(content.canonical(), BoxContainer.content(p, k))
        assertArrayEquals(k, BoxContainer.keyFromCode(p, secret))
        assertNull(BoxContainer.keyFromCode(p, RecoveryCode.newSecret()))
        // Header change (run 3 -> 4) fails the content check.
        val changed = String(bytes, Charsets.ISO_8859_1).replace("\"run\":3", "\"run\":4").toByteArray(Charsets.ISO_8859_1)
        assertNull(BoxContainer.content((BoxContainer.read(changed) as BoxContainer.Read.Ok).parts, k))
        assertTrue(BoxContainer.read(bytes.copyOf(bytes.size - 10)) is BoxContainer.Read.Damaged)
        assertTrue(BoxContainer.read("nope".toByteArray()) is BoxContainer.Read.Damaged)
        val newer = String(bytes, Charsets.ISO_8859_1).replace("\"fmt\":1", "\"fmt\":2").toByteArray(Charsets.ISO_8859_1)
        assertTrue(BoxContainer.read(newer) is BoxContainer.Read.Newer)
        // Bigger content: the next power of two.
        assertEquals(131072, BoxContainer.paddedSize(70_000))
        assertEquals(65536, BoxContainer.paddedSize(65532))
        assertEquals(131072, BoxContainer.paddedSize(65533))
    }

    @Test fun restoreMergesClaimsAndRestoresRecordsExactly() {
        val r1 = PrivateRecord(BoxContents.newRecordId(), "t", 1, 1)
        val r2 = PrivateRecord(BoxContents.newRecordId(), "t", 2, 2)
        val phone = BoxContent(listOf(r1, r2), listOf(PrivateClaim("e1", 1, 5), PrivateClaim("e2", 2, 5)))
        val copy = BoxContent(listOf(r1), listOf(PrivateClaim("e1", 1, 5), PrivateClaim("e3", 3, 7)))
        val out = BoxContents.restored(phone, copy)
        assertEquals(listOf(r1), out.records)
        assertEquals(setOf("e1", "e2", "e3"), out.claims.map { it.eventId }.toSet())
    }

    @Test fun pointerTravelsInExtrasWithoutAFormatBump() {
        val p = BoxPointer("a".repeat(32), "k".repeat(32), 7, "f".repeat(64))
        val d = BackupFormat.make(emptyList(), emptyList(), RpgState(), PortableSettings.from(Settings()), true, "t", 1L, BackupFormat.privateBoxExtras(p))
        assertEquals(33, d.version) // P7-08: 33 (import marks) // P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2); P5-14b: 26 (card packs; 25 = paid picture import); P5-11: 24; P5-08a: 23; P5-06a: 22; P5-05a: 21; P5-04a: 20; P5-03b: 19; P5-03a: 18; P5-02b: 17
        val back = BackupFormat.decode(BackupFormat.encode(d))
        assertEquals(p, BackupFormat.privateBoxOf(back))
        assertEquals(d.checksum, BackupFormat.checksumOf(back))
        val text = BackupFormat.encode(d)
        // Only the four fields: no record, count, size or date.
        assertFalse(text.contains("records")); assertFalse(text.contains("length"))
        assertNull(BackupFormat.privateBoxOf(BackupFormat.make(emptyList(), emptyList(), RpgState(), PortableSettings.from(Settings()), true, "t", 1L)))
        assertTrue(BackupFormat.privateBoxExtras(null).isEmpty())
    }

    @Test fun androidBackupRulesNeverIncludeTheBoxFolder() {
        val res = listOf(File("src/main/res/xml/backup_rules.xml"), File("app/src/main/res/xml/backup_rules.xml")).first { it.exists() }.parentFile
        for (name in listOf("backup_rules.xml", "data_extraction_rules.xml")) {
            val xml = File(res, name).readText().replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
            assertFalse("$name includes the root domain", Regex("<include[^>]*domain=\"root\"").containsMatchIn(xml))
            assertFalse("$name names no_backup", xml.contains("no_backup"))
            assertFalse("$name names private", xml.contains("private"))
        }
        // The box code keeps everything under noBackupFilesDir and never under the backed-up places.
        val src = listOf(File("src/main/java/com/hobbies/tracker/privatebox"), File("app/src/main/java/com/hobbies/tracker/privatebox")).first { it.exists() }
        val code = src.listFiles()!!.joinToString("\n") { it.readText() }
        assertTrue(code.contains("noBackupFilesDir"))
        assertFalse(code.contains("getDatabasePath")); assertFalse(code.contains(".filesDir")); assertFalse(code.contains("cacheDir"))
    }
}

@RunWith(Parameterized::class)
class PrivateBoxEngineTest(private val ages: Boolean) {
    companion object {
        /** P4-17c (D168): every test runs as before (key ages off = a build before P4-17c, age-0 copies) and with key ages. */
        @JvmStatic @Parameterized.Parameters(name = "keyAges={0}") fun ages() = listOf(false, true)
    }
    private lateinit var tmp: File
    private var free = 10L shl 30
    private var crashAt: String? = null

    @Before fun setUp() { tmp = Files.createTempDirectory("p412b").toFile() }
    @After fun tearDown() { tmp.deleteRecursively() }

    inner class Phone(val name: String, val env: String = "test") {
        val rows = MemRows()
        val wrapper = FakeWrapper()
        val root = File(tmp, name).apply { mkdirs() }
        val engine = BoxEngine(rows, root, wrapper, env, freeBytes = { free }, keyAges = ages,
            checkpoint = { s -> if (s == crashAt) { crashAt = null; throw IllegalStateException("crash at $s") } })
    }

    private fun on(p: Phone): BoxEngine.NewKey = runBlocking {
        val n = p.engine.beginSetup()
        assertTrue(p.engine.finishSetup(n, mapOf(0 to n.groups[0], 5 to n.groups[5])).ok)
        n
    }

    private fun add(p: Phone, marker: String, n: Int = 1) = runBlocking {
        repeat(n) { p.engine.putRecord(PrivateRecord(BoxContents.newRecordId(), "test.marker", 1, 1, false, "{\"m\":\"$marker-$it\"}")) }
    }

    @Test fun setupNeedsTheTypedGroups() = runBlocking {
        val p = Phone("a")
        val n = p.engine.beginSetup()
        assertEquals("BOX-E01", p.engine.finishSetup(n, mapOf(0 to "XXXX", 1 to n.groups[1])).code)
        assertFalse(p.engine.status().on)
        assertTrue(p.engine.finishSetup(n, mapOf(0 to n.groups[0].lowercase(), 1 to n.groups[1])).ok)
        assertTrue(p.engine.status().on)
        assertEquals("BOX-ON", p.engine.finishSetup(n, mapOf(0 to n.groups[0])).code)
    }

    @Test fun copiesGoToPhoneAndFolderAndTheNewPhoneRecoversWithTheCode() = runBlocking {
        val a = Phone("a"); val n = on(a); add(a, "P412B-MARKER", 5)
        val folder = MemFolder()
        assertTrue(a.engine.writeCopies(folder, true).ok)
        val ptr = a.engine.pointerForSnapshot()!!
        val sub = folder.subs[BoxEngine.folderName(true)]!!
        assertEquals(1, sub.docs.size)
        assertTrue(File(a.engine.copiesDir, ptr.name).isFile)
        // Nothing readable in either copy.
        assertFalse(String(sub.docs.values.first().second, Charsets.ISO_8859_1).contains("P412B-MARKER"))
        // A new phone: no key. Without a code: asked for it; wrong / mistyped code: refused; the right code: restored.
        val b = Phone("b")
        val bytes = a.engine.find(ptr, folder, true)!!
        assertEquals("BOX-E34", (b.engine.prepare(bytes, null) as BoxEngine.Prep.Failed).result.code)
        assertEquals("BOX-E36", (b.engine.prepare(bytes, RecoveryCode.format(RecoveryCode.newSecret())) as BoxEngine.Prep.Failed).result.code)
        val g = n.groups.toMutableList(); g[2] = g[2].map { if (it == 'A') 'B' else 'A' }.joinToString("")
        assertEquals("BOX-E35", (b.engine.prepare(bytes, g.joinToString("-")) as BoxEngine.Prep.Failed).result.code)
        val ready = b.engine.prepare(bytes, n.formatted) as BoxEngine.Prep.Ready
        assertTrue(b.engine.commit(ready.prepared).ok)
        assertEquals(BoxContents.hash(a.rows.content()), BoxContents.hash(b.rows.content()))
        // The new phone now opens its box without the code, and its next copies work.
        assertTrue(b.engine.status().keyReadable)
        assertTrue(b.engine.writeCopies(folder, true).ok)
        assertTrue(b.engine.checkCode(n.formatted).ok)
    }

    @Test fun wrongEnvironmentOtherBoxDamagedAndCutOffCopiesChangeNothing() = runBlocking {
        val a = Phone("a"); on(a); add(a, "M", 2); a.engine.writeCopies(null, true)
        val bytes = File(a.engine.copiesDir, a.engine.pointerForSnapshot()!!.name).readBytes()
        val real = Phone("real", env = "production"); on(real)
        assertEquals("BOX-E32", (real.engine.prepare(bytes, null) as BoxEngine.Prep.Failed).result.code)
        val other = Phone("other"); on(other); add(other, "O")
        val before = other.rows.content()
        assertEquals("BOX-E33", (other.engine.prepare(bytes, null) as BoxEngine.Prep.Failed).result.code)
        assertEquals("BOX-E30", (a.engine.prepare(bytes.copyOf(bytes.size - 1), null) as BoxEngine.Prep.Failed).result.code)
        val flipped = bytes.copyOf().also { it[it.size - 20] = (it[it.size - 20] + 1).toByte() }
        assertEquals("BOX-E37", (a.engine.prepare(flipped, null) as BoxEngine.Prep.Failed).result.code)
        assertEquals(before, other.rows.content())
    }

    @Test fun claimsAreNeverPaidTwiceOrLostByARestore() = runBlocking {
        val a = Phone("a"); on(a)
        a.engine.addClaim(PrivateClaim("e1", 1, 5)); a.engine.writeCopies(null, true)
        val old = File(a.engine.copiesDir, a.engine.pointerForSnapshot()!!.name).readBytes()
        a.engine.addClaim(PrivateClaim("e2", 2, 5))
        assertFalse(a.engine.addClaim(PrivateClaim("e1", 9, 99)))
        val r = a.engine.prepare(old, null) as BoxEngine.Prep.Ready
        assertTrue(a.engine.commit(r.prepared).ok)
        assertEquals(listOf("e1", "e2"), a.rows.content().claims.map { it.eventId })
        assertEquals(5L, a.rows.content().claims.first { it.eventId == "e1" }.amount)
    }

    @Test fun aCrashAtEveryRestoreStepLeavesOneConsistentBox() = runBlocking {
        for (step in listOf("restore-safety", "restore-intent", "restore-keys", "restore-committed")) {
            val a = Phone("crash-$step"); on(a); add(a, "OLD", 2); a.engine.writeCopies(null, true)
            val copy = File(a.engine.copiesDir, a.engine.pointerForSnapshot()!!.name).readBytes()
            add(a, "NEW", 1)
            val before = BoxContents.hash(a.rows.content())
            val prepared = (a.engine.prepare(copy, null) as BoxEngine.Prep.Ready).prepared
            val target = BoxContents.hash(BoxContents.restored(a.rows.content(), prepared.content))
            crashAt = step
            runCatching { a.engine.commit(prepared) }
            val after = a.engine.recoverOnStart()
            val now = BoxContents.hash(a.rows.content())
            assertTrue("$step: $now", now == before || now == target)
            if (step == "restore-committed") assertEquals(target, now) else assertEquals(before, now)
            assertFalse("$step left its marker", a.engine.intentFile.exists())
            if (step == "restore-intent" || step == "restore-keys" || step == "restore-committed") assertNotNull(after)
            assertTrue(a.engine.status().keyReadable)
        }
    }

    @Test fun noSpaceChangesNothing() = runBlocking {
        val a = Phone("a"); on(a); add(a, "M", 2); a.engine.writeCopies(null, true)
        val copy = File(a.engine.copiesDir, a.engine.pointerForSnapshot()!!.name).readBytes()
        add(a, "N")
        val before = a.rows.content()
        free = 1000
        assertEquals("BOX-E38", a.engine.commit((a.engine.prepare(copy, null) as BoxEngine.Prep.Ready).prepared).code)
        assertEquals(before, a.rows.content())
        assertFalse(a.engine.intentFile.exists())
    }

    @Test fun aFailedFolderCopyKeepsThePreviousPointerAndSaysSo() = runBlocking {
        val a = Phone("a"); on(a); add(a, "M")
        val folder = MemFolder()
        assertTrue(a.engine.writeCopies(folder, true).ok)
        val first = a.engine.pointerForSnapshot()!!
        folder.subs[BoxEngine.folderName(true)]!!.failWrite = true
        val r = a.engine.writeCopies(folder, true)
        assertEquals("BOX-E23", r.code)
        assertEquals(first, a.engine.pointerForSnapshot())
        assertEquals("BOX-E23", a.engine.status().copyError)
        assertEquals(1, folder.subs[BoxEngine.folderName(true)]!!.docs.size)
        folder.subs[BoxEngine.folderName(true)]!!.failWrite = false
        assertTrue(a.engine.writeCopies(folder, true).ok)
        assertNull(a.engine.status().copyError)
    }

    @Test fun aDamagedRecoveryWrapIsNoticedAtTheNextCopy() = runBlocking {
        val a = Phone("a"); on(a)
        val kf = a.engine.keys.read()
        val e = kf.entries.single()
        val bad = B64.d(e.wrapR).also { it[5] = (it[5] + 1).toByte() }
        a.engine.keys.write(kf.copy(entries = listOf(e.copy(wrapR = B64.e(bad)))))
        assertEquals("BOX-E21", a.engine.writeCopies(null, true).code)
        assertNull(a.engine.pointerForSnapshot())
    }

    @Test fun aLostPhoneKeyNeedsTheCode() = runBlocking {
        val a = Phone("a"); val n = on(a); add(a, "M", 2)
        val records = a.rows.content()
        a.wrapper.forget()
        assertFalse(a.engine.status().keyReadable)
        assertEquals("BOX-E20", a.engine.writeCopies(null, true).code)
        // Round 1 H1: the code opens it again ("Check my code"), the records stay exactly as they are, copies work again.
        assertEquals("BOX-E36", a.engine.checkCode(RecoveryCode.format(RecoveryCode.newSecret())).code)
        assertFalse(a.engine.status().keyReadable)
        assertTrue(a.engine.checkCode(n.formatted).ok)
        assertTrue(a.engine.status().keyReadable)
        assertEquals(records, a.rows.content())
        assertTrue(a.engine.writeCopies(null, true).ok)
        assertTrue(a.engine.empty().ok)
        val n2 = a.engine.beginRotation(a.engine.status().boxId!!)
        assertTrue(a.engine.finishRotation(n2, mapOf(1 to n2.groups[1], 6 to n2.groups[6]), null, true).ok)
    }

    @Test fun aLostPhoneKeyIsAlsoRenewedByARestoreWithTheCode() = runBlocking {
        val a = Phone("a"); val n = on(a); add(a, "M", 2); a.engine.writeCopies(null, true)
        val copy = File(a.engine.copiesDir, a.engine.pointerForSnapshot()!!.name).readBytes()
        add(a, "NEWER")
        a.wrapper.forget()
        assertEquals("BOX-E34", (a.engine.prepare(copy, null) as BoxEngine.Prep.Failed).result.code)
        val ready = a.engine.prepare(copy, n.formatted) as BoxEngine.Prep.Ready
        val before = a.rows.content()
        assertTrue(a.engine.commit(ready.prepared).ok)
        assertTrue(a.engine.status().keyReadable)
        // The box as it was is kept in a safety copy (under the key the code proved), and copies work again.
        assertEquals(before, a.engine.newestSafety())
        assertTrue(a.engine.writeCopies(null, true).ok)
    }

    @Test fun aNewBoxIsNotMadeOverAnEarlierOneUnlessTheOwnerSaysSo() = runBlocking {
        val p = Phone("a")
        val n = p.engine.beginSetup()
        val typed = mapOf(0 to n.groups[0], 3 to n.groups[3])
        assertEquals("BOX-E42", p.engine.finishSetup(n, typed, earlierCopy = true).code)
        assertFalse(p.engine.status().on)
        assertTrue(p.engine.finishSetup(n, typed, earlierCopy = true, startNewAnyway = true).ok)
    }

    @Test fun restoreTriesTheNewestCopyThatOpensAndSkipsDamagedOnes() = runBlocking {
        val a = Phone("a"); val n = on(a); add(a, "M", 2)
        val folder = MemFolder()
        a.engine.writeCopies(folder, true); val older = a.engine.pointerForSnapshot()!!
        add(a, "N")
        a.engine.writeCopies(folder, true); val newest = a.engine.pointerForSnapshot()!!
        val sub = folder.subs[BoxEngine.folderName(true)]!!
        val (id, doc) = sub.docs.entries.first { it.value.first == newest.name }.let { it.key to it.value }
        sub.docs[id] = doc.first to doc.second.copyOf(doc.second.size / 2)
        // A new phone, no game backup at hand: the cut newest copy is skipped, the older one comes back.
        val b = Phone("b")
        val r = b.engine.prepareBest(b.engine.candidates(listOf(newest), folder, true), n.formatted) as BoxEngine.Prep.Ready
        assertEquals(older.run, r.prepared.header.run)
        assertTrue(b.engine.commit(r.prepared).ok)
        // Nothing found at all: E41. Only damaged files: the damage is named.
        assertEquals("BOX-E41", (Phone("c").engine.prepareBest(emptyList(), n.formatted) as BoxEngine.Prep.Failed).result.code)
        assertNull(Phone("d").engine.find(BoxPointer(older.boxId, older.keyId, 999, "00"), folder, true))
        val onlyCut = sub.docs.values.first { it.first == newest.name }.second
        assertEquals("BOX-E30", (Phone("e").engine.prepareBest(listOf(BoxEngine.Candidate(newest.run, onlyCut)), n.formatted) as BoxEngine.Prep.Failed).result.code)
    }

    @Test fun anotherBoxsCopiesNeverBlockThisBoxesRestore() = runBlocking {
        val folder = MemFolder()
        val a = Phone("a"); val na = on(a); add(a, "A")
        repeat(10) { a.engine.writeCopies(folder, true) }
        // Box B was started anyway in the same folder; its runs are lower than A's.
        val b = Phone("b"); val nb = b.engine.beginSetup()
        assertTrue(b.engine.finishSetup(nb, mapOf(1 to nb.groups[1], 2 to nb.groups[2]), earlierCopy = true, startNewAnyway = true).ok)
        add(b, "B", 2)
        repeat(2) { b.engine.writeCopies(folder, true) }
        val c = Phone("c")
        val rb = c.engine.prepareBest(c.engine.candidates(emptyList(), folder, true), nb.formatted) as BoxEngine.Prep.Ready
        assertEquals(nb.boxId, rb.prepared.header.boxId)
        val ra = Phone("d").engine.let { it.prepareBest(it.candidates(emptyList(), folder, true), na.formatted) } as BoxEngine.Prep.Ready
        assertEquals(na.boxId, ra.prepared.header.boxId)
        // Neither code: "this code doesn't open" (not a damage message).
        assertEquals("BOX-E36", (Phone("e").engine.let { it.prepareBest(it.candidates(emptyList(), folder, true), RecoveryCode.format(RecoveryCode.newSecret())) } as BoxEngine.Prep.Failed).result.code)
    }

    /** P4 safety closeout (DEFERRED "P4-12b final check" B L2): an old box's code is not restored over the backups' box without a choice. */
    @Test fun aCodeForAnotherBoxThanTheBackupsPointToWarnsFirst() = runBlocking {
        val folder = MemFolder()
        val a = Phone("a"); val na = on(a); add(a, "A")
        repeat(6) { a.engine.writeCopies(folder, true) }
        val b = Phone("b"); val nb = b.engine.beginSetup()
        assertTrue(b.engine.finishSetup(nb, mapOf(1 to nb.groups[1], 2 to nb.groups[2]), earlierCopy = true, startNewAnyway = true).ok)
        add(b, "B", 2)
        repeat(2) { b.engine.writeCopies(folder, true) }
        // The newest game backup points to box B; the owner types box A's (old) code on a new phone. ChatGPT P4-SAFE F03:
        // box A has MORE runs than box B, so a run comparison would wrongly call A the newest; the backups' own times decide.
        val pointTo = BoxEngine.newestBox(listOf(1_000L to a.engine.pointerForSnapshot(), 2_000L to b.engine.pointerForSnapshot(), 500L to null))
        assertEquals(nb.boxId, pointTo)
        val prefer = listOf(na.boxId, nb.boxId) // by run, as the pointers sort: A first
        val c = Phone("c")
        val warned = c.engine.prepareBest(c.engine.candidates(emptyList(), folder, true), na.formatted, prefer, expectedBox = pointTo) as BoxEngine.Prep.Failed
        assertEquals("BOX-E47", warned.result.code)
        assertFalse(c.engine.status().on)
        // The owner's explicit choice restores box A; the right code for box B needs no choice, even with A ranked first by run.
        val chosen = c.engine.prepareBest(c.engine.candidates(emptyList(), folder, true), na.formatted, prefer, allowOlderKey = true, expectedBox = pointTo) as BoxEngine.Prep.Ready
        assertEquals(na.boxId, chosen.prepared.header.boxId)
        val right = Phone("d").engine.let { it.prepareBest(it.candidates(emptyList(), folder, true), nb.formatted, prefer, expectedBox = pointTo) } as BoxEngine.Prep.Ready
        assertEquals(nb.boxId, right.prepared.header.boxId)
        // No backup pointer known: unchanged, the code's box opens.
        assertTrue(Phone("e").engine.let { it.prepareBest(it.candidates(emptyList(), folder, true), na.formatted, prefer) } is BoxEngine.Prep.Ready)
        // This phone's own box is never "another box".
        assertTrue(a.engine.prepareBest(a.engine.candidates(emptyList(), folder, true), null, prefer, expectedBox = pointTo) is BoxEngine.Prep.Ready)
        // Two newest backups at the same time pointing to different boxes: unknown, so no warning.
        assertEquals(null, BoxEngine.newestBox(listOf(3_000L to a.engine.pointerForSnapshot(), 3_000L to b.engine.pointerForSnapshot())))
        assertEquals(null, BoxEngine.newestBox(listOf(3_000L to null)))
    }

    @Test fun aRenamedOldCopyNeverWinsAndANewerFormatIsReported() = runBlocking {
        val a = Phone("a"); val n = on(a); add(a, "M")
        val folder = MemFolder()
        a.engine.writeCopies(folder, true); val old = a.engine.pointerForSnapshot()!!
        add(a, "N"); a.engine.writeCopies(folder, true); val newest = a.engine.pointerForSnapshot()!!
        val sub = folder.subs[BoxEngine.folderName(true)]!!
        val id = sub.docs.entries.first { it.value.first == old.name }.key
        sub.docs[id] = BoxContainer.name(old.boxId, 99999999) to sub.docs.getValue(id).second
        val r = Phone("b").engine.let { it.prepareBest(it.candidates(emptyList(), folder, true), n.formatted) } as BoxEngine.Prep.Ready
        assertEquals(newest.run, r.prepared.header.run)
        // A copy of the newest file under a higher-run name doesn't hide the real one.
        sub.create(BoxContainer.name(newest.boxId, 88888888)).also { d -> sub.write(d.id, sub.docs.values.first { it.first == newest.name }.second) }
        val rd = Phone("b2").engine.let { it.prepareBest(it.candidates(emptyList(), folder, true), n.formatted) } as BoxEngine.Prep.Ready
        assertEquals(newest.run, rd.prepared.header.run)
        sub.docs.entries.removeIf { it.value.first == BoxContainer.name(newest.boxId, 88888888) }
        // A newer-format copy is skipped, and the result says so.
        val text = String(sub.docs.values.first { it.first == newest.name }.second, Charsets.ISO_8859_1)
        val at = text.indexOf("\"fmt\":1")
        val nid = sub.docs.entries.first { it.value.first == newest.name }.key
        sub.docs[nid] = newest.name to sub.docs.getValue(nid).second.copyOf().also { it[at + 6] = '2'.code.toByte() }
        sub.docs[id] = old.name to sub.docs.getValue(id).second
        val c = Phone("c")
        val r2 = c.engine.prepareBest(c.engine.candidates(emptyList(), folder, true), n.formatted) as BoxEngine.Prep.Ready
        assertEquals(old.run, r2.prepared.header.run)
        assertTrue(c.engine.commit(r2.prepared).message.contains("newer version"))
        // P4 safety closeout (B N2): a wrong code with a newer-format copy present says both.
        val wrong = Phone("w").engine.let { it.prepareBest(it.candidates(emptyList(), folder, true), RecoveryCode.format(RecoveryCode.newSecret())) } as BoxEngine.Prep.Failed
        assertEquals("BOX-E36", wrong.result.code)
        assertTrue(wrong.result.message.contains("newer version"))
    }

    @Test fun anOldCodeOpensOnlyAnOlderCopyAndSaysSo() = runBlocking {
        val a = Phone("a"); val n1 = on(a); add(a, "M")
        val folder = MemFolder()
        a.engine.writeCopies(folder, true)
        val n2 = a.engine.beginRotation(a.engine.status().boxId!!)
        assertTrue(a.engine.finishRotation(n2, mapOf(4 to n2.groups[4], 5 to n2.groups[5]), folder, true).ok)
        val b = Phone("b")
        // The newest copy needs the new code. The old code never restores the older copy on its own: BOX-E44 names both runs
        // and nothing changes; only the owner's explicit "Restore the older copy" opens it (and the result says so).
        val refused = b.engine.prepareBest(b.engine.candidates(emptyList(), folder, true), n1.formatted) as BoxEngine.Prep.Failed
        assertEquals("BOX-E44", refused.result.code)
        assertFalse(b.engine.status().on)
        val old = b.engine.prepareBest(b.engine.candidates(emptyList(), folder, true), n1.formatted, allowOlderKey = true) as BoxEngine.Prep.Ready
        assertEquals(n1.keyId, old.prepared.header.keyId)
        assertNotNull(old.prepared.newerNeedsOtherCode)
        assertTrue(b.engine.commit(old.prepared).message.contains("needs a different recovery code"))
        assertTrue(b.engine.prepareBest(b.engine.candidates(emptyList(), folder, true), n2.formatted) is BoxEngine.Prep.Ready)
    }

    @Test fun manySnapshotsOfOneCopyNeverPushOlderKeptCopiesOut() = runBlocking {
        val a = Phone("a"); on(a)
        val folder = MemFolder()
        val kept = (1..7).map {
            a.engine.writeCopies(folder, true)
            repeat(6) { a.engine.pointerForSnapshot() } // safety copies, sync, "Save a copy"...
            a.engine.pointerForSnapshot()!!
        }
        repeat(BoxEngine.LOG_KEEP) { a.engine.pointerForSnapshot() }
        a.engine.prune(folder, emptySet(), true)
        kept.forEach { assertNotNull(it.name, a.engine.find(it, folder, true)) }
    }

    @Test fun aCrashWhileWritingACopyKeepsThePreviousPointer() = runBlocking {
        for (step in listOf("copy-phone", "copy-folder")) {
            val a = Phone("crash-$step"); on(a); add(a, "M")
            val folder = MemFolder()
            assertTrue(a.engine.writeCopies(folder, true).ok)
            val first = a.engine.pointerForSnapshot()!!
            add(a, "N")
            crashAt = step
            runCatching { a.engine.writeCopies(folder, true) }
            assertEquals(step, first, a.engine.pointerForSnapshot())
            // The next run works and doesn't reuse a name.
            assertTrue(step, a.engine.writeCopies(folder, true).ok)
            val next = a.engine.pointerForSnapshot()!!
            assertTrue(step, next.run > first.run + 1)
            assertNotNull(a.engine.find(next, folder, true))
        }
    }

    @Test fun aRevokedFolderAndAnOlderFormatAreRefusedSafely() = runBlocking {
        val a = Phone("a"); on(a); add(a, "M")
        assertTrue(a.engine.writeCopies(null, true).ok)
        val first = a.engine.pointerForSnapshot()!!
        val revoked = object : MemFolder() { override fun subfolder(name: String, create: Boolean): DocStore? = throw SecurityException("permission revoked") }
        assertEquals("BOX-E24", a.engine.writeCopies(revoked, true).code)
        assertEquals(first, a.engine.pointerForSnapshot())
        assertEquals("BOX-E24", a.engine.status().copyError)
        // A container whose label says format 0 (older than any real one): refused as damaged before any key is used.
        val bytes = File(a.engine.copiesDir, first.name).readBytes()
        val text = String(bytes, Charsets.ISO_8859_1)
        val at = text.indexOf("\"fmt\":1")
        assertTrue(at > 0)
        val old = bytes.copyOf().also { it[at + 6] = '0'.code.toByte() }
        val before = a.rows.content()
        assertEquals("BOX-E30", (a.engine.prepare(old, null) as BoxEngine.Prep.Failed).result.code)
        assertEquals(before, a.rows.content())
    }

    @Test fun aNewPhoneNeverReusesAFileNameTheOldPhoneWrote() = runBlocking {
        val a = Phone("a"); val n = on(a)
        val folder = MemFolder()
        a.engine.writeCopies(folder, true); val firstPtr = a.engine.pointerForSnapshot()!!
        repeat(3) { a.engine.writeCopies(folder, true) }
        val b = Phone("b")
        val r = b.engine.prepare(a.engine.find(firstPtr, folder, true)!!, n.formatted) as BoxEngine.Prep.Ready
        assertTrue(b.engine.commit(r.prepared).ok)
        val names = folder.subs[BoxEngine.folderName(true)]!!.docs.values.map { it.first }.toSet()
        assertTrue(b.engine.writeCopies(folder, true).ok)
        assertFalse(b.engine.pointerForSnapshot()!!.name in names)
    }

    @Test fun rotationKeepsOldCopiesOpenableUntilPruned() = runBlocking {
        val a = Phone("a"); val n1 = on(a); add(a, "M", 2)
        val folder = MemFolder()
        a.engine.writeCopies(folder, true); val oldPtr = a.engine.pointerForSnapshot()!!
        a.engine.empty() // a safety copy under the old key
        add(a, "M2", 1)
        val n2 = a.engine.beginRotation(a.engine.status().boxId!!)
        assertEquals("BOX-E01", a.engine.finishRotation(n2, mapOf(2 to "ZZZZ"), folder, true).code)
        assertEquals(oldPtr.keyId, a.engine.status().keyId)
        assertTrue(a.engine.finishRotation(n2, mapOf(2 to n2.groups[2], 7 to n2.groups[7]), folder, true).ok)
        assertEquals(n2.keyId, a.engine.status().keyId)
        assertTrue(a.engine.checkCode(n2.formatted).ok)
        assertEquals("BOX-E36", a.engine.checkCode(n1.formatted).code)
        assertEquals(1, a.engine.status().oldKeys)
        // The old copy still opens with the old code on a new phone.
        val old = a.engine.find(oldPtr, folder, true)!!
        assertTrue(Phone("b").engine.prepare(old, n1.formatted) is BoxEngine.Prep.Ready)
        // The safety copy was re-encrypted under the new key (its label names the new key) and still opens.
        assertNotNull(a.engine.newestSafety())
        a.engine.safetyDir.listFiles()!!.forEach {
            assertEquals(n2.keyId, (BoxContainer.read(it.readBytes()) as BoxContainer.Read.Ok).parts.header.keyId)
        }
        // Many later runs: the old copy falls out of every kept root and the old key goes.
        repeat(BoxEngine.LOG_KEEP + 2) { a.engine.writeCopies(folder, true); a.engine.pointerForSnapshot(); a.engine.prune(folder, emptySet(), true) }
        assertEquals(0, a.engine.status().oldKeys)
        assertNull(a.engine.find(oldPtr, folder, true))
        assertTrue(a.engine.find(a.engine.pointerForSnapshot()!!, folder, true) != null)
    }

    @Test fun pruningKeepsWhatBackupsNeedAndNeverTrustsAnIncompleteListing() = runBlocking {
        val a = Phone("a"); on(a)
        val folder = MemFolder()
        val ptrs = (1..6).map { a.engine.writeCopies(folder, true); a.engine.pointerForSnapshot()!! }
        val sub = folder.subs[BoxEngine.folderName(true)]!!
        // Another box's file and an unrelated file in the same folder: never touched.
        sub.create("box-deadbeef-00000001.hbox").also { sub.write(it.id, byteArrayOf(1)) }
        sub.create("notes.txt").also { sub.write(it.id, byteArrayOf(2)) }
        sub.incomplete = true
        a.engine.prune(folder, emptySet(), true)
        assertEquals(8, sub.docs.size)
        sub.incomplete = false
        // Every pointer handed to a backup is still in the log: nothing of ours goes yet; the strangers stay.
        a.engine.prune(folder, setOf(ptrs[0].name), true)
        assertTrue(sub.docs.values.any { it.first == "box-deadbeef-00000001.hbox" })
        assertTrue(sub.docs.values.any { it.first == "notes.txt" })
        ptrs.forEach { assertNotNull(a.engine.find(it, folder, true)) }
    }

    @Test fun emptyingKeepsASafetyCopyAndTheBoxStaysOn() = runBlocking {
        val a = Phone("a"); on(a); add(a, "M", 3)
        a.engine.addClaim(PrivateClaim("e1", 1, 5))
        val before = a.rows.content()
        assertTrue(a.engine.empty().ok)
        assertEquals(0, a.rows.content().records.size)
        // Claims stay: a paid reward is never paid again (rule 5).
        assertEquals(listOf("e1"), a.rows.content().claims.map { it.eventId })
        assertEquals(before, a.engine.newestSafety())
        assertTrue(a.engine.status().on)
    }

    @Test fun anOrdinaryBackupCarriesNoPrivateContent() = runBlocking {
        val a = Phone("a"); on(a); add(a, "P412B-LEAK-MARKER", 3)
        a.engine.writeCopies(null, true)
        val p = a.engine.pointerForSnapshot()
        val d = BackupFormat.make(emptyList(), emptyList(), RpgState(), PortableSettings.from(Settings()), true, "t", 1L, BackupFormat.privateBoxExtras(p))
        val text = BackupFormat.encode(d)
        assertFalse(text.contains("P412B-LEAK-MARKER"))
        assertFalse(text.contains("prv_"))
        assertFalse(text.contains(a.engine.keys.read().entries.single().wrapR))
        assertTrue(text.contains(p!!.sha256))
    }
}

class PrivateBoxCrashLogTest {
    @Test fun aCrashInsideThePrivateBoxLeavesOnlyAMarker() {
        val t = com.hobbies.tracker.system.CrashLog.entryText("2026 · v1", "backup", "java.lang.IllegalStateException: P412B-SECRET\n\tat com.hobbies.tracker.privatebox.BoxEngine.commit(BoxEngine.kt:1)")
        assertFalse(t.contains("P412B-SECRET")); assertFalse(t.contains("BoxEngine"))
        assertTrue(t.contains("BOX-CRASH"))
        val w = com.hobbies.tracker.system.CrashLog.entryText("2026 · v1", "privatebox restore", "anything P412B-SECRET")
        assertFalse(w.contains("P412B-SECRET"))
        // Other crashes keep their trace (unchanged behaviour).
        assertTrue(com.hobbies.tracker.system.CrashLog.entryText("2026 · v1", "home", "at com.hobbies.tracker.ui.Home").contains("ui.Home"))
    }
}

/** P4-12b ChatGPT closeout (F01–F05): written failing first. */
@RunWith(Parameterized::class)
class PrivateBoxCloseoutTest(private val ages: Boolean) {
    companion object {
        /** P4-17c (D168): every test runs as before (key ages off = a build before P4-17c, age-0 copies) and with key ages. */
        @JvmStatic @Parameterized.Parameters(name = "keyAges={0}") fun ages() = listOf(false, true)
    }
    private lateinit var tmp: File
    private var crashAt: String? = null

    @Before fun setUp() { tmp = Files.createTempDirectory("p412b-c").toFile() }
    @After fun tearDown() { tmp.deleteRecursively() }

    inner class Phone(val name: String) {
        val rows = MemRows()
        val wrapper = FakeWrapper()
        val root = File(tmp, name).apply { mkdirs() }
        val engine = BoxEngine(rows, root, wrapper, "test", freeBytes = { 10L shl 30 }, keyAges = ages,
            checkpoint = { s -> if (s == crashAt) { crashAt = null; throw IllegalStateException("crash at $s") } })
    }

    private fun on(p: Phone): BoxEngine.NewKey = runBlocking {
        val n = p.engine.beginSetup()
        assertTrue(p.engine.finishSetup(n, mapOf(0 to n.groups[0], 5 to n.groups[5])).ok)
        n
    }

    private fun rec(marker: String) = PrivateRecord(BoxContents.newRecordId(), "test.marker", 1, 1, false, "{\"m\":\"$marker\"}")

    private fun gameBackupWith(p: BoxPointer?) = BackupFormat.encode(
        BackupFormat.make(emptyList(), emptyList(), RpgState(), PortableSettings.from(Settings()), true, "t", 1L, BackupFormat.privateBoxExtras(p)))

    // F01: a failed replace of key.json must leave the last valid key file exactly as it was.
    @Test fun f01_aFailedKeyFileReplaceKeepsTheOldFile() = runBlocking {
        val a = Phone("a"); on(a)
        val keyFile = File(a.root, "key.json")
        val before = keyFile.readBytes()
        val saved = BoxFiles.mover
        BoxFiles.mover = { _, _ -> throw java.io.IOException("power cut") }
        try {
            assertTrue(runCatching { a.engine.keys.add(a.engine.keys.read().entries.single().copy(keyId = "k2")) }.isFailure)
        } finally { BoxFiles.mover = saved }
        assertTrue(keyFile.isFile)
        assertArrayEquals(before, keyFile.readBytes())
        assertTrue(a.engine.status().keyReadable)
        assertFalse(File(a.root, "key.json.tmp").exists())
    }

    // F02: game backups kept in the folder keep their box copies, however long the game file writes fail.
    @Test fun f02_folderGameBackupsAreRootsEvenWhenLaterGameWritesFail() = runBlocking {
        val a = Phone("a"); on(a); a.engine.putRecord(rec("M"))
        val folder = MemFolder()
        assertTrue(a.engine.writeCopies(folder, true).ok)
        val kept = a.engine.pointerForSnapshot()!!
        folder.create("hobbies-test-2026-12-01-1200.json").also { folder.write(it.id, gameBackupWith(kept).toByteArray()) }
        repeat(BoxEngine.LOG_KEEP + 10) {
            a.engine.writeCopies(folder, true); a.engine.pointerForSnapshot() // the game file write fails: no new JSON
            a.engine.prune(folder, emptySet(), true, BoxRoots.inFolder(folder))
        }
        assertNotNull(a.engine.find(kept, folder, true))
        assertEquals(setOf(kept.name), BoxRoots.inFolder(folder))
    }

    @Test fun f02_rootsThatCannotBeEstablishedPruneNothing() = runBlocking {
        val bad = object : MemFolder() { override fun readBytes(id: String, limit: Long): ByteArray = throw java.io.IOException("offline") }
        bad.create("hobbies-test-2026-12-01-1200.json").also { bad.write(it.id, "{}".toByteArray()) }
        assertNull(BoxRoots.inFolder(bad))
        val incomplete = MemFolder().apply { incomplete = true }
        assertNull(BoxRoots.inFolder(incomplete))
        val a = Phone("a"); on(a)
        val folder = MemFolder()
        val first = (1..3).map { a.engine.writeCopies(folder, true); a.engine.pointerForSnapshot()!! }.first()
        repeat(BoxEngine.LOG_KEEP + 5) { a.engine.writeCopies(folder, true); a.engine.pointerForSnapshot() }
        a.engine.prune(folder, emptySet(), true, null)
        assertNotNull(a.engine.find(first, folder, true))
    }

    @Test fun f02_aFailedFolderDeleteKeepsTheRegistryAndTheKey() = runBlocking {
        val a = Phone("a"); on(a); a.engine.putRecord(rec("M"))
        val folder = MemFolder()
        val sub = object : MemFolder() { override fun delete(id: String) = throw java.io.IOException("can't delete") }
        folder.subs[BoxEngine.folderName(true)] = sub
        a.engine.writeCopies(folder, true)
        val n2 = a.engine.beginRotation(a.engine.status().boxId!!)
        assertTrue(a.engine.finishRotation(n2, mapOf(0 to n2.groups[0], 3 to n2.groups[3]), folder, true).ok)
        repeat(BoxEngine.LOG_KEEP + 5) { a.engine.writeCopies(folder, true); a.engine.pointerForSnapshot(); a.engine.prune(folder, emptySet(), true, emptySet()) }
        // The old key's copy is still in the folder (its delete failed), so the old key must still be here.
        assertTrue(sub.docs.values.any { (BoxContainer.read(it.second) as? BoxContainer.Read.Ok)?.parts?.header?.keyId != n2.keyId })
        assertEquals(1, a.engine.status().oldKeys)
    }

    // F03: a rotation interrupted before the new key became current: the old code stays authoritative.
    @Test fun f03_aRotationCrashBeforeActivationKeepsTheOldCodeWorking() = runBlocking {
        val a = Phone("a"); val n1 = on(a); a.engine.putRecord(rec("M"))
        val folder = MemFolder()
        a.engine.writeCopies(folder, true)
        val n2 = a.engine.beginRotation(a.engine.status().boxId!!)
        crashAt = "rotate-copy-written"
        runCatching { a.engine.finishRotation(n2, mapOf(0 to n2.groups[0], 3 to n2.groups[3]), folder, true) }
        a.engine.recoverOnStart()
        assertEquals(n1.keyId, a.engine.status().keyId)
        assertTrue(a.engine.checkCode(n1.formatted).ok)
        assertEquals(0, a.engine.status().oldKeys)
        assertTrue(a.engine.writeCopies(folder, true).ok)
        assertNotNull(a.engine.status().notice)
        // A new phone with only the folder: the old code restores the newest copy it opens, without any question.
        val b = Phone("b")
        val r = b.engine.prepareBest(b.engine.candidates(emptyList(), folder, true), n1.formatted)
        assertTrue(r.toString(), r is BoxEngine.Prep.Ready)
        // The copy the cut-off rotation wrote to the folder is removed by the next pruning (it is in no kept root).
        a.engine.prune(folder, emptySet(), true, emptySet())
        val sub = folder.subs[BoxEngine.folderName(true)]!!
        assertTrue(sub.docs.values.none { (BoxContainer.read(it.second) as? BoxContainer.Read.Ok)?.parts?.header?.keyId == n2.keyId })
    }

    @Test fun f03_theOldPhoneLostMidRotationTheOwnerChoosesTheOlderCopy() = runBlocking {
        val a = Phone("a"); val n1 = on(a); a.engine.putRecord(rec("M"))
        val folder = MemFolder()
        a.engine.writeCopies(folder, true)
        val n2 = a.engine.beginRotation(a.engine.status().boxId!!)
        crashAt = "rotate-copy-written"
        runCatching { a.engine.finishRotation(n2, mapOf(0 to n2.groups[0], 3 to n2.groups[3]), folder, true) }
        // Phone A is never started again. On a new phone the old code gets BOX-E44 first, then restores when the owner says so.
        val b = Phone("b")
        assertEquals("BOX-E44", (b.engine.prepareBest(b.engine.candidates(emptyList(), folder, true), n1.formatted) as BoxEngine.Prep.Failed).result.code)
        val r = b.engine.prepareBest(b.engine.candidates(emptyList(), folder, true), n1.formatted, allowOlderKey = true) as BoxEngine.Prep.Ready
        assertTrue(b.engine.commit(r.prepared).ok)
        assertTrue(b.engine.checkCode(n1.formatted).ok)
    }

    // Closeout review N3: with no folder ever used, old keys still go once no kept copy needs them.
    @Test fun withoutAnyFolderOldKeysStillGo() = runBlocking {
        val a = Phone("a"); on(a)
        a.engine.writeCopies(null, true)
        val n2 = a.engine.beginRotation(a.engine.status().boxId!!)
        assertTrue(a.engine.finishRotation(n2, mapOf(0 to n2.groups[0], 3 to n2.groups[3]), null, true).ok)
        repeat(BoxEngine.LOG_KEEP + 5) { a.engine.writeCopies(null, true); a.engine.pointerForSnapshot(); a.engine.prune(null, emptySet(), true, emptySet()) }
        assertEquals(0, a.engine.status().oldKeys)
    }

    @Test fun f03_aRotationCrashAfterActivationKeepsTheNewCode() = runBlocking {
        val a = Phone("a"); a.let { on(it) }; a.engine.putRecord(rec("M"))
        val folder = MemFolder()
        a.engine.writeCopies(folder, true)
        val n2 = a.engine.beginRotation(a.engine.status().boxId!!)
        crashAt = "rotate-activated"
        runCatching { a.engine.finishRotation(n2, mapOf(0 to n2.groups[0], 3 to n2.groups[3]), folder, true) }
        a.engine.recoverOnStart()
        assertEquals(n2.keyId, a.engine.status().keyId)
        assertTrue(a.engine.checkCode(n2.formatted).ok)
        val b = Phone("b")
        assertTrue(b.engine.prepareBest(b.engine.candidates(emptyList(), folder, true), n2.formatted) is BoxEngine.Prep.Ready)
    }

    // F04: start-up recovery that can establish neither state keeps the marker and blocks private writes.
    @Test fun f04_anUnprovableInterruptedRestoreBlocksWrites() = runBlocking {
        val a = Phone("a"); on(a); a.engine.putRecord(rec("M"))
        val folder = MemFolder()
        a.engine.writeCopies(folder, true)
        val copy = a.engine.find(a.engine.pointerForSnapshot()!!, folder, true)!!
        a.engine.intentFile.writeText("{\"expected\":\"00\",\"before\":\"11\",\"keyId\":\"x\",\"at\":1}")
        assertEquals("BOX-E40", a.engine.recoverOnStart()!!.code)
        assertTrue(a.engine.intentFile.exists())
        assertEquals("BOX-E40", a.engine.putRecord(rec("N")).code)
        assertFalse(a.engine.addClaim(PrivateClaim("e9", 1, 1)))
        assertEquals("BOX-E40", a.engine.writeCopies(folder, true).code)
        // A garbled marker: the same.
        a.engine.intentFile.writeText("garbage")
        assertEquals("BOX-E40", a.engine.recoverOnStart()!!.code)
        assertTrue(a.engine.intentFile.exists())
        // A full restore settles it.
        assertTrue(a.engine.commit((a.engine.prepare(copy, null) as BoxEngine.Prep.Ready).prepared).ok)
        assertFalse(a.engine.intentFile.exists())
        assertTrue(a.engine.putRecord(rec("N")).ok)
    }

    // F05: whatever is accepted for writing also passes the restore checks; two groups are always needed.
    @Test fun f05_writesAreCheckedLikeRestoresAndTwoGroupsAreNeeded() = runBlocking {
        val p = Phone("a")
        val n = p.engine.beginSetup()
        assertEquals("BOX-E01", p.engine.finishSetup(n, mapOf(0 to n.groups[0])).code)
        assertEquals("BOX-E01", p.engine.finishSetup(n, mapOf(0 to n.groups[0], 8 to n.groups[8])).code) // the check group doesn't count
        assertTrue(p.engine.finishSetup(n, mapOf(0 to n.groups[0], 1 to n.groups[1])).ok)
        val bad = listOf(rec("x").copy(kind = ""), rec("x").copy(kind = "Has Spaces"), rec("x").copy(body = "a".repeat(BoxContents.MAX_BODY + 1)), rec("x").copy(createdAt = -1))
        bad.forEach { assertFalse(it.toString().take(60), runCatching { p.engine.putRecord(it).ok }.getOrDefault(false)) }
        assertFalse(p.engine.addClaim(PrivateClaim("", 1, 1)))
        assertFalse(p.engine.addClaim(PrivateClaim("e".repeat(BoxContents.MAX_EVENT_ID + 1), 1, 1)))
        assertFalse(p.engine.addClaim(PrivateClaim("e1", 1, -5)))
        assertTrue(p.engine.putRecord(rec("ok")).ok)
        assertTrue(p.engine.addClaim(PrivateClaim("e1", 1, 5)))
        assertNull(BoxContents.problem(p.rows.content()))
        bad.forEach { assertNotNull(BoxContents.problem(BoxContent(listOf(it)))) }
    }
}
