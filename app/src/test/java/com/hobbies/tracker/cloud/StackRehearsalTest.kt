package com.hobbies.tracker.cloud

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.CardBook
import com.hobbies.tracker.rpg.CardCat
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.WardrobePeak
import com.hobbies.tracker.rpg.WardrobeState
import com.hobbies.tracker.sync.Http
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.BeforeClass
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters
import java.io.File
import java.net.URI
import java.security.SecureRandom
import java.sql.DriverManager
import java.util.UUID

/**
 * B04b hero read-back REHEARSAL (D505-D509) on a THROWAWAY local Supabase stack: the real Supabase Postgres image, real
 * GoTrue sign-in (real JWTs), real PostgREST behind the real Kong gateway, started by `scripts/supabase-stack.sh` on this
 * machine only. Made-up users and made-up saves only; nothing here can reach the live project.
 *
 * It walks the release order of master-kit/RELEASE_GATE.md ("B04b closeout"): an old-style profile written directly by an
 * old client → the B04b migration → rollback rehearsal (allowed: no B04b client wrote yet) → the migration again → the
 * P4-06 wire step → the REAL phone code (SyncEngine + HttpRemote + the app's own Http) replaces the online profile with a
 * today-shaped synthetic hero and reads it back strictly → a second phone recovers the same hero → account isolation and
 * permissions with real JWTs → the strict step last → the hero still reads back exactly.
 *
 * Runs only when HOBBIES_STACK_ENV names the file the stack script wrote. Skipped on a computer without it; FAILS when
 * HOBBIES_STACK_REQUIRED=1 (the stack workflow), so it is never skipped silently there.
 * Refusals are checked for the right reason (401/403 + 42501) next to a positive control. The phone's LocalSave is the
 * in-memory test double (MemLocalSave, hero summary stub); the HTTP, sync and database parts are the real ones.
 * The steps share one stack and run in name order (s1 … s8); each prints a `STACK-REHEARSAL ok` line for the CI log.
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class StackRehearsalTest {
    companion object {
        private lateinit var api: String
        private lateinit var anon: String
        private lateinit var service: String
        private lateinit var db: String
        private val runTag = UUID.randomUUID().toString().take(8)

        // Shared across the ordered steps.
        lateinit var userA: User
        lateinit var userB: User
        var legacyRows = 0
        internal lateinit var phoneA: Phone
        lateinit var sentHero: RpgState
        lateinit var sentCloud: JsonObject

        @BeforeClass @JvmStatic fun setUp() {
            val path = System.getenv("HOBBIES_STACK_ENV")?.takeIf { it.isNotBlank() && File(it).isFile }
            if (path == null && System.getenv("HOBBIES_STACK_REQUIRED") == "1") throw AssertionError("HOBBIES_STACK_REQUIRED=1 but no stack env file: the rehearsal must run here.")
            Assume.assumeTrue("no throwaway Supabase stack (HOBBIES_STACK_ENV): rehearsal skipped on this computer", path != null)
            val env = File(path!!).readLines().filter { "=" in it }.associate { it.substringBefore("=") to it.substringAfter("=") }
            api = env.getValue("HOBBIES_STACK_API").trimEnd('/'); anon = env.getValue("HOBBIES_STACK_ANON")
            service = env.getValue("HOBBIES_STACK_SERVICE"); db = env.getValue("HOBBIES_STACK_DB")
            refuseUnlessThrowaway()
        }

        @AfterClass @JvmStatic fun tearDown() { /* the workflow stops and deletes the whole stack */ }

        /**
         * D509: positive proof that this is a FRESH throwaway local stack before anything is written: both addresses are
         * this machine, nothing names a hosted project, it has Supabase's auth schema (so it is the real image, not a
         * stand-in) and it is empty (no user at all, no Hobbies table yet): a real project would have both.
         */
        private fun refuseUnlessThrowaway() {
            val problems = mutableListOf<String>()
            val apiHost = URI(api).host
            val dbHost = Regex("^jdbc:postgresql://([^:/]+)").find(db)?.groupValues?.get(1)
            if (apiHost !in setOf("127.0.0.1", "localhost")) problems += "the API is not on this machine"
            if (dbHost !in setOf("127.0.0.1", "localhost")) problems += "the database is not on this machine"
            if (listOf(api, db).any { "supabase.co" in it || "supabase.com" in it }) problems += "a hosted Supabase address"
            if (problems.isEmpty()) DriverManager.getConnection(db).use { c ->
                c.createStatement().use { s ->
                    s.executeQuery("select count(*) from pg_namespace where nspname = 'auth'").use { it.next(); if (it.getInt(1) != 1) problems += "no auth schema (not the Supabase image)" }
                    s.executeQuery("select count(*) from auth.users").use { it.next(); if (it.getInt(1) != 0) problems += "the stack already has users (not fresh)" }
                    s.executeQuery("select to_regclass('public.records') is not null").use { it.next(); if (it.getBoolean(1)) problems += "the stack already has Hobbies tables (not fresh)" }
                }
            }
            if (problems.isNotEmpty()) throw IllegalStateException("Refusing (not a fresh throwaway local stack): " + problems.joinToString("; "))
        }

        // ------------------------------------------------------------------------------------------- helpers

        fun ok(step: String) = println("STACK-REHEARSAL ok $step")

        fun repo(): File { var d = File("").absoluteFile; while (!File(d, "supabase/migrations").isDirectory) d = d.parentFile ?: error("supabase/ not found"); return d }

        /** Applies one repository SQL file as the database owner (as a deploy would), then reloads PostgREST's schema cache. */
        fun apply(path: String) {
            DriverManager.getConnection(db).use { c -> c.createStatement().use { it.execute(File(repo(), path).readText()) } }
            reload()
        }

        fun reload() {
            DriverManager.getConnection(db).use { c -> c.createStatement().use { it.execute("notify pgrst, 'reload schema'") } }
            Thread.sleep(1500)
        }

        fun sqlInt(q: String): Int = DriverManager.getConnection(db).use { c -> c.createStatement().use { s -> s.executeQuery(q).use { it.next(); it.getInt(1) } } }

        data class Resp(val code: Int, val body: String)

        fun call(method: String, path: String, key: String, bearer: String?, body: String? = null, prefer: String? = null): Resp {
            val h = buildMap { put("apikey", key); if (bearer != null) put("Authorization", "Bearer $bearer"); if (prefer != null) put("Prefer", prefer) }
            val r = Http.request("$api$path", method, h, body)
            return Resp(r.code, r.body)
        }

        /** A refusal for the RIGHT reason: 401/403 and Postgres' insufficient_privilege (42501), never just "some 4xx". */
        fun assertRefused(what: String, r: Resp) =
            assertTrue("$what: expected 401/403 with 42501, got ${r.code} ${r.body.take(200)}", r.code in setOf(401, 403) && r.body.contains("42501"))

        data class User(val id: String, val token: String)

        /** A made-up user through the real GoTrue (admin create with the stack's local service key, then a real password sign-in). */
        fun newUser(label: String): User {
            val pw = ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
            val email = "$label-$runTag@example.invalid"
            val made = call("POST", "/auth/v1/admin/users", service, service, """{"email":"$email","password":"$pw","email_confirm":true}""")
            assertEquals(made.body.take(200), 200, made.code)
            val id = Json.parseToJsonElement(made.body).jsonObject["id"]!!.jsonPrimitive.content
            val t = call("POST", "/auth/v1/token?grant_type=password", anon, null, """{"email":"$email","password":"$pw"}""")
            assertEquals(t.body.take(200), 200, t.code)
            return User(id, Json.parseToJsonElement(t.body).jsonObject["access_token"]!!.jsonPrimitive.content)
        }

        /** The hero row exactly as PostgREST answers it to [u] (raw text, so the 64-bit seed is seen digit for digit). */
        fun heroText(u: User): String = call("GET", "/rest/v1/records?select=data&kind=eq.rpg&id=eq.hero", anon, u.token).also { assertEquals(it.body.take(200), 200, it.code) }.body

        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        const val SEED = 9_007_199_254_740_993L // 2^53 + 1: not representable as a JavaScript number
    }

    class MemState : StateStore { var s = SyncState(); override fun load() = s; override fun save(s: SyncState) { this.s = s } }

    /** A phone running the REAL sync engine over the REAL HTTP client (the app's own Http) with the user's real JWT. */
    internal class Phone(val user: User, val device: String) {
        var now = 1_800_000_000_000L
        val remote = HttpRemote(api, anon, { user.token })
        val local = MemLocalSave(clock = { now })
        val state = MemState()
        private var ids = 0
        val engine = SyncEngine(remote, local, state, device, { now }, { "$device-${++ids}-${UUID.randomUUID()}" })
        suspend fun sync(): Outcome = engine.sync(user.id)
    }

    private val t0 = 1_800_000_000_000L
    private fun item(id: Long, status: Status, ch: Int) = Item(id, "Synthetic title $id · ü 🐉", MediaType.MANGA, Moment.QUICK, status, queueOrder = id.toInt(), chapter = ch, totalChapters = 300, addedAt = t0)
    private fun log(id: Long, itemId: Long) = LogEntry(id, itemId, Moment.QUICK, MediaType.MANGA, t0 + id, 6, 1.0, "PLUS")

    /**
     * A today-shaped synthetic hero (D507): a format-20 fixture hero decoded by TODAY's code, then given a wardrobe and a
     * card book, a 64-bit seed, 2,000 claimed rewards and 1,400 log lines with multi-byte characters (so the row spans
     * many network chunks), sent the way the phone sends it ([Ledger.forCloud]: phone-only parts left out).
     */
    private fun syntheticHero(): RpgState {
        val fixture = json.parseToJsonElement(File(repo(), "test-fixtures/p5-05a/v20-before-wardrobe.json").readText()).jsonObject["rpg"]!!
        val base = json.decodeFromJsonElement(RpgState.serializer(), fixture)
        return base.copy(
            name = "Synthetic Mönk 🧘 \"Zen\"",
            seed = SEED,
            gold = 4518,
            claimed = base.claimed + (1..2000).map { "quest:$it:${1_796_317_609_695L + it}" },
            log = base.log + (1..1400).map { "Defeated Synthetic Boss $it · +${230 + it % 9} gold · Mönk 🐉 ü ${"·".repeat(it % 7)}" },
            wardrobe = WardrobeState(v = 1, from = t0, peak = WardrobePeak(weapon = 3, armor = 2, home = 1), shown = mapOf("weapon" to "base")),
            cards = CardBook(version = 1, from = t0, fav = listOf("crd_synthetic_1"), seen = listOf("crd_synthetic_2"),
                cat = mapOf("crd_synthetic_1" to CardCat(kind = "boss", rarity = "epic", item = 2, name = "Synthetic card ü 🐉"))),
        )
    }

    // ------------------------------------------------------------------------------------------------ the rehearsal

    @Test fun s1_freshStack_legacyMigrations_realUsers() {
        listOf("20261128000000_online_profile.sql", "20261128150000_pair_codes.sql", "20261129100000_rpg_kind.sql").forEach { apply("supabase/migrations/$it") }
        userA = newUser("a"); userB = newUser("b")
        ok("s1 fresh throwaway stack, the 3 original migrations, two made-up users signed in through GoTrue")
    }

    @Test fun s2_oldClientWritesDirectly_isolationHolds() {
        val legacyHero = """{"heroClass":"MONK","name":"Old Mönk 🧘","seed":$SEED,"gold":345,"claimed":["kill:1","chest:7"],"log":["Old line · ü"]}"""
        val rows = listOf(
            """{"kind":"item","id":"1","data":{"id":1,"title":"Old title 1","type":"MANGA","moment":"QUICK","status":"ACTIVE","chapter":4},"updated_by":"old-phone"}""",
            """{"kind":"item","id":"2","data":{"id":2,"title":"Old title 2","type":"MANGA","moment":"QUICK","status":"UP_NEXT","chapter":0},"updated_by":"old-phone"}""",
            """{"kind":"log","id":"1","data":{"id":1,"itemId":1,"moment":"QUICK","type":"MANGA","at":$t0,"minutes":6,"units":1.0,"kind":"PLUS"},"updated_by":"old-phone"}""",
            """{"kind":"rpg","id":"hero","data":$legacyHero,"updated_by":"old-phone"}""",
        )
        val w = call("POST", "/rest/v1/records", anon, userA.token, "[${rows.joinToString(",")}]", "resolution=merge-duplicates,return=minimal")
        assertTrue(w.body, w.code in 200..299)
        legacyRows = rows.size + 1 // + the positive-control row below
        assertTrue("seed digit for digit", heroText(userA).contains("$SEED"))
        // Real JWT isolation: B sees none of A's rows and can't write into A's profile; the anon key alone sees nothing.
        assertEquals("[]", call("GET", "/rest/v1/records?select=id", anon, userB.token).body.replace(" ", ""))
        val intoA = call("POST", "/rest/v1/records", anon, userB.token, """{"user_id":"${userA.id}","kind":"item","id":"9","data":{}}""")
        assertRefused("B writing into A", intoA)
        // Positive control: the same row shape is accepted for its owner (so the refusal above is row-level security).
        assertTrue(call("POST", "/rest/v1/records", anon, userA.token, """{"user_id":"${userA.id}","kind":"item","id":"9","data":{"id":9,"title":"Old title 9","type":"MANGA","moment":"QUICK","status":"UP_NEXT","chapter":0}}""", "resolution=merge-duplicates,return=minimal").code in 200..299)
        assertEquals("[]", call("GET", "/rest/v1/records?select=id", anon, anon).body.replace(" ", ""))
        assertRefused("anon writing", call("POST", "/rest/v1/records", anon, anon, """{"user_id":"${userA.id}","kind":"item","id":"9","data":{}}"""))
        ok("s2 an old client wrote a legacy profile directly (hero with a 64-bit seed); real-JWT isolation and anon refusal hold")
    }

    @Test fun s3_b04bMigration_rollbackRehearsal_migrationAgain_p406() {
        fun snapshot() = DriverManager.getConnection(db).use { c -> c.createStatement().use { s -> s.executeQuery("select string_agg(kind||'/'||id||'='||data::text||deleted, '|' order by kind, id) from public.records").use { it.next(); it.getString(1) } } }
        val before = snapshot()
        apply("supabase/migrations/20261201120000_b04b_reliable_sync.sql")
        assertEquals("the migration keeps every legacy row", before, snapshot())
        apply("supabase/deploy-later/20261201140000_b04b_rollback.sql") // allowed: no B04b client has written yet
        assertEquals("the rollback keeps every row", before, snapshot())
        val w = call("POST", "/rest/v1/records", anon, userA.token, """{"kind":"item","id":"2","data":{"id":2,"title":"Old title 2","type":"MANGA","moment":"QUICK","status":"UP_NEXT","chapter":1},"updated_by":"old-phone"}""", "resolution=merge-duplicates,return=minimal")
        assertTrue("old clients keep writing after the rollback (${w.code})", w.code in 200..299)
        apply("supabase/migrations/20261201120000_b04b_reliable_sync.sql")
        apply("supabase/migrations/20261209100000_p406_ids_wire.sql")
        val head = runBlocking { HttpRemote(api, anon, { userA.token }).head() }
        assertEquals(head.toString(), "1", head["wire"]?.jsonPrimitive?.content)
        ok("s3 B04b migration on the legacy profile, rollback rehearsal (rows unchanged, old writes work), migration again, P4-06 wire 1")
    }

    @Test fun s4_realPhoneCode_replacesTheOnlineProfile_heroReadsBackExactly() = runBlocking {
        phoneA = Phone(userA, "phoneA")
        val first = phoneA.sync()
        println("STACK-REHEARSAL first contact of the B04b phone on the legacy profile: $first")
        assertEquals(Outcome.Needs("recovery"), first)
        // "Replace my online profile" after a restore of a today-shaped synthetic save (the B19 / Ultimate Bug Check path).
        sentHero = syntheticHero()
        sentCloud = json.encodeToJsonElement(RpgState.serializer(), Ledger.forCloud(sentHero)) as JsonObject
        phoneA.local.hero = sentCloud
        phoneA.local.replaceAll((1L..6L).map { item(it, if (it == 1L) Status.ACTIVE else Status.UP_NEXT, it.toInt() * 3) }, (1L..40L).map { log(it, 1 + it % 6) })
        val r = phoneA.engine.replaceOnline(userA.id, phoneA.engine.preview { null })
        assertTrue(r.toString(), r is SyncEngine.Choice.Done)
        assertFalse("no read-back mismatch copy", phoneA.local.copies.keys.any { it.startsWith("replace-check-") })
        // Strict read-back through PostgREST: the same JSON as the phone sent, the seed digit for digit, no replacement character.
        val online = phoneA.remote.get("rpg", "hero")
        assertNotNull(online)
        assertTrue("same hero online", CloudRows.same(phoneA.local.heroCloud()!!, online!!.data))
        val raw = heroText(userA)
        assertTrue("seed digit for digit", Regex("\"seed\"\\s*:\\s*$SEED\\b").containsMatchIn(raw))
        assertFalse("no replacement character", raw.contains('�'))
        // Today's code still reads the read-back hero into exactly the hero it sent.
        val back = json.decodeFromJsonElement(RpgState.serializer(), JsonObject(online.data.jsonObject - "summary"))
        assertEquals(Ledger.forCloud(sentHero), back)
        // The old profile was archived row for row (the recovery copy online).
        assertTrue(sqlInt("select count(*) from public.records_archive where user_id = '${userA.id}'") >= legacyRows)
        assertEquals("phoneA", phoneA.remote.head()["heroWriter"]?.jsonPrimitive?.content)
        ok("s4 the real phone code replaced the online profile; the hero (${raw.length} chars) read back exactly, seed $SEED, old profile archived")
    }

    @Test fun s5_secondPhoneRecoversTheSameHero_andNeverWritesIt() = runBlocking {
        val b = Phone(userA, "phoneB")
        assertEquals(Outcome.Needs("recovery"), b.sync())
        val r = b.engine.recoverOnline(userA.id, b.engine.preview { null })
        assertTrue(r.toString(), r is SyncEngine.Choice.Done)
        assertEquals("$SEED", b.local.heroSeed())
        assertTrue(CloudRows.same(JsonObject(sentCloud), JsonObject(b.local.hero!!)))
        // The first phone reconnects: the hero moved to phone B, so phone A only reads it.
        val revBefore = phoneA.remote.get("rpg", "hero")!!.rev
        assertEquals(Outcome.Done, phoneA.sync())
        assertTrue(phoneA.local.heroRO)
        assertEquals(revBefore, phoneA.remote.get("rpg", "hero")!!.rev)
        ok("s5 a second phone recovered the same hero (seed digit for digit); the first phone now shows it read-only")
    }

    @Test fun s6_permissions_realJwt() {
        val before = heroText(userA)
        // An old web version writing the hero directly with the owner's own JWT is ignored (a B04b phone is the writer).
        call("POST", "/rest/v1/records", anon, userA.token, """{"kind":"rpg","id":"hero","data":{"heroClass":"MAGE","gold":99999},"updated_by":"web"}""", "resolution=merge-duplicates,return=minimal")
        assertEquals(before, heroText(userA))
        // Another account can't use A's id in the functions; the anon key alone can't call them at all.
        // Every hobbies_* function, called by B with A's id and by the anon key alone, is refused for the right reason.
        val a = userA.id
        val calls = mapOf(
            "hobbies_head" to """{"p_user":"$a"}""",
            "hobbies_write" to """{"p_writes":[],"p_atomic":false,"p_op_id":null,"p_op_hash":null,"p_epoch":null,"p_device":"x","p_source":"web","p_user":"$a"}""",
            "hobbies_claim_hero" to """{"p_device":"x","p_expected_gen":0,"p_user":"$a"}""",
            "hobbies_restore_stage" to """{"p_restore_id":"r","p_rows":[],"p_user":"$a"}""",
            "hobbies_restore_commit" to """{"p_restore_id":"r","p_expected_rev":0,"p_expected_count":0,"p_new_epoch":"e","p_device":"x","p_user":"$a"}""",
            "hobbies_undelete" to """{"p_kind":"item","p_id":"1","p_user":"$a"}""",
        )
        calls.forEach { (fn, args) ->
            assertRefused("B calling $fn for A", call("POST", "/rest/v1/rpc/$fn", anon, userB.token, args))
            assertRefused("anon calling $fn", call("POST", "/rest/v1/rpc/$fn", anon, anon, args))
        }
        // Positive control: A's own head answers.
        assertEquals(200, call("POST", "/rest/v1/rpc/hobbies_head", anon, userA.token, "{}").code)
        assertEquals("[]", call("GET", "/rest/v1/records_archive?select=id", anon, userB.token).body.replace(" ", ""))
        // Every hobbies_* function that runs with owner rights pins an empty search_path.
        val owners = "from pg_proc p join pg_namespace n on n.oid = p.pronamespace where n.nspname = 'public' and p.prosecdef"
        assertTrue("owner-rights functions exist", sqlInt("select count(*) $owners and p.proname like 'hobbies%'") >= 6)
        assertEquals(0, sqlInt("select count(*) $owners and not (coalesce(p.proconfig, '{}') @> array['search_path=\"\"'] or coalesce(p.proconfig, '{}') @> array['search_path='])"))
        ok("s6 real-JWT permissions: direct hero write ignored, all six hobbies_* functions refused to another account and to anon (401/403 + 42501), archive private, every owner-rights function pins search_path")
    }

    @Test fun s7_strictStepLast_heroStillReadsBackExactly() = runBlocking {
        val row77 = """{"kind":"item","id":"77","data":{"id":77}}"""
        // Positive control: just before the strict step the same direct write is still accepted (ignored by the epoch rule).
        assertTrue(call("POST", "/rest/v1/records", anon, userA.token, row77, "resolution=merge-duplicates,return=minimal").code in 200..299)
        apply("supabase/deploy-later/20261201130000_b04b_strict.sql")
        assertRefused("direct write after the strict step", call("POST", "/rest/v1/records", anon, userA.token, row77, "resolution=merge-duplicates,return=minimal"))
        // A third device recovers the profile and becomes the hero's writer; its change reads back exactly through the functions-only path.
        val b = Phone(userA, "phoneB-again")
        assertEquals(Outcome.Needs("recovery"), b.sync())
        assertTrue(b.engine.recoverOnline(userA.id, b.engine.preview { null }) is SyncEngine.Choice.Done)
        b.local.hero = JsonObject(b.local.hero!! + ("gold" to JsonPrimitive(5000)))
        assertEquals(Outcome.Done, b.sync())
        val online = b.remote.get("rpg", "hero")!!
        assertTrue(CloudRows.same(b.local.heroCloud()!!, online.data))
        assertTrue(Regex("\"seed\"\\s*:\\s*$SEED\\b").containsMatchIn(heroText(userA)))
        ok("s7 strict step applied last: direct writes refused; the hero writer's change read back exactly, seed kept")
    }

    @Test fun s8_archiveKeepsTheOldProfile_rollbackNowRefuses() {
        val archived = sqlInt("select count(*) from public.records_archive where user_id = '${userA.id}' and kind = 'rpg' and id = 'hero' and data::text like '%Old Mönk%'")
        assertEquals("the legacy hero is in the online recovery copy", 1, archived)
        val arr: JsonArray = Json.parseToJsonElement(call("GET", "/rest/v1/records_archive?select=kind,id&user_id=eq.${userA.id}", anon, userA.token).body).jsonArray
        assertTrue("the owner can read their own archive", arr.size >= legacyRows)
        // B04b clients have written now: the rollback script refuses (roll forward instead), and changes nothing.
        val refused = runCatching { apply("supabase/deploy-later/20261201140000_b04b_rollback.sql") }.exceptionOrNull()
        assertTrue(refused?.message ?: "rollback ran", refused?.message?.contains("roll forward") == true)
        assertEquals(1, sqlInt("select count(*) from pg_trigger where tgname = 'records_rev' and not tgisinternal"))
        ok("s8 rollback refused once B04b clients wrote (trigger kept); the replaced legacy profile is kept online row for row (hero included) and readable only by its owner")
    }
}
