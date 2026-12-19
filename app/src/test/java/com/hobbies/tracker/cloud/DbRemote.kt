package com.hobbies.tracker.cloud

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assume
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

/**
 * B04b: an ISOLATED throwaway PostgreSQL database for the sync tests (made-up users, synthetic data only).
 * Set HOBBIES_TEST_PG to a JDBC URL of a throwaway server, e.g. jdbc:postgresql://localhost:5432/postgres?user=postgres
 * (CI: a postgres:16 service container). Each test class gets its own new database, which is dropped afterwards.
 * Never point this at the live project.
 *
 * Without HOBBIES_TEST_PG the database tests are skipped on a computer, but FAIL in CI (CI=true), so they can never be
 * skipped silently there.
 */
object TestDb {
    val url: String? = System.getenv("HOBBIES_TEST_PG")?.takeIf { it.isNotBlank() }

    fun require() {
        if (url == null && System.getenv("CI") == "true") throw AssertionError("HOBBIES_TEST_PG is not set in CI: the sync database tests must run there.")
        Assume.assumeTrue("HOBBIES_TEST_PG not set: database tests skipped on this computer", url != null)
        require(!url!!.contains("supabase.co")) { "Refusing to run against a Supabase project: use a throwaway server." }
    }

    private fun root(): File {
        var d = File("").absoluteFile
        while (!File(d, "supabase/migrations").isDirectory) d = d.parentFile ?: error("supabase/migrations not found")
        return d
    }

    /**
     * Creates a new database with the Supabase stand-ins and every migration; returns its JDBC URL. [deployLater]: file
     * names in `supabase/deploy-later/` applied after the migrations (P7-04c: the undeployed P7-04b server drafts, to test
     * the phone against the server as it will be after the P7-13 deploy).
     */
    fun create(name: String, deployLater: List<String> = emptyList()): String {
        val admin = DriverManager.getConnection(url!!)
        admin.createStatement().use { it.execute("drop database if exists $name"); it.execute("create database $name") }
        admin.close()
        val dbUrl = url.replace(Regex("/[^/?]+(\\?|$)"), "/$name$1")
        DriverManager.getConnection(dbUrl).use { c ->
            val r = root()
            c.createStatement().use { it.execute(File(r, "supabase/tests/supabase-shim.sql").readText()) }
            File(r, "supabase/migrations").listFiles()!!.filter { it.name.endsWith(".sql") }.sortedBy { it.name }.forEach { f ->
                c.createStatement().use { it.execute(f.readText()) }
            }
            deployLater.forEach { n -> c.createStatement().use { it.execute(File(r, "supabase/deploy-later/$n").readText()) } }
        }
        return dbUrl
    }

    fun drop(name: String) {
        runCatching {
            DriverManager.getConnection(url!!).use { c ->
                c.createStatement().use {
                    it.execute("select pg_terminate_backend(pid) from pg_stat_activity where datname = '$name' and pid <> pg_backend_pid()")
                    it.execute("drop database if exists $name")
                }
            }
        }
    }
}

/**
 * The online profile for one made-up user, called the way PostgREST does it: role `authenticated` and the user's JWT
 * claims, one transaction per call, row level security on. [fail] injects failures to test retries:
 * "before" = no connection (nothing reaches the server), "after" = the server did it but the answer got lost.
 */
class DbRemote(private val dbUrl: String, val user: String, private val role: String = "authenticated") : Remote {
    var fail: ((call: String) -> String?)? = null
    var calls = 0
    private val conn: Connection by lazy { DriverManager.getConnection(dbUrl).apply { autoCommit = false } }

    private fun <T> asUser(name: String, inject: Boolean = true, block: (Connection) -> T): T {
        if (inject) calls++
        val mode = if (inject) fail?.invoke(name) else null
        if (mode == "before") throw OfflineError("injected: no connection before $name")
        if (mode == "auth") throw AuthError("injected: sign-in refused")
        val c = conn
        try {
            c.createStatement().use { it.execute("set local role $role") }
            c.prepareStatement("select set_config('request.jwt.claims', ?, true)").use {
                it.setString(1, """{"sub":"$user","role":"$role"}"""); it.execute()
            }
            val r = block(c)
            c.commit()
            if (mode == "after") throw OfflineError("injected: answer lost after $name")
            return r
        } catch (e: java.sql.SQLException) {
            c.rollback(); throw ServerError(e.message ?: "sql")
        }
    }

    private fun rpc(fn: String, sql: String, vararg args: Any?): JsonObject = asUser(fn) { c ->
        c.prepareStatement("select public.$fn($sql)::text").use { st ->
            args.forEachIndexed { i, a ->
                when (a) {
                    null -> st.setNull(i + 1, java.sql.Types.VARCHAR)
                    is Boolean -> st.setBoolean(i + 1, a)
                    is Int -> st.setInt(i + 1, a)
                    is Long -> st.setLong(i + 1, a)
                    else -> st.setString(i + 1, a.toString())
                }
            }
            st.executeQuery().use { rs -> rs.next(); CloudRows.json.parseToJsonElement(rs.getString(1)).jsonObject }
        }
    }

    private fun rows(where: String, vararg args: Any): List<RemoteRow> = rowsAs(true, where, *args)

    private fun rowsAs(inject: Boolean, where: String, vararg args: Any): List<RemoteRow> = asUser("select", inject) { c ->
        c.prepareStatement("select kind, id, data::text, deleted, rev, updated_by from public.records where $where").use { st ->
            args.forEachIndexed { i, a -> if (a is Long) st.setLong(i + 1, a) else if (a is Int) st.setInt(i + 1, a) else st.setString(i + 1, a.toString()) }
            st.executeQuery().use { rs ->
                val out = mutableListOf<RemoteRow>()
                while (rs.next()) out += RemoteRow(rs.getString(1), rs.getString(2), CloudRows.json.parseToJsonElement(rs.getString(3)), rs.getBoolean(4), rs.getLong(5), rs.getString(6))
                out
            }
        }
    }

    override suspend fun head(): JsonObject = rpc("hobbies_head", "")
    override suspend fun pull(since: Long, limit: Int): List<RemoteRow> = rows("rev > ? order by rev asc limit ?", since, limit)
    override suspend fun get(kind: String, id: String): RemoteRow? = rows("kind = ? and id = ?", kind, id).firstOrNull()
    override suspend fun write(writes: JsonArray, atomic: Boolean, opId: String?, opHash: String?, epoch: String?, device: String, heroGen: Int?): JsonObject =
        rpc("hobbies_write", "p_writes => ?::jsonb, p_atomic => ?, p_op_id => ?, p_op_hash => ?, p_epoch => ?, p_device => ?, p_source => ?, p_hero_gen => ?::integer",
            writes.toString(), atomic, opId, opHash, epoch, device, sourceOf(device), heroGen)
    override suspend fun claimHero(device: String, expectedGen: Int, bound: HeroClaim?): JsonObject =
        if (bound == null) rpc("hobbies_claim_hero", "p_device => ?, p_expected_gen => ?", device, expectedGen)
        // P7-04c: like PostgREST, a server without the bound claim (P7-04b drafts not applied) answers "no such function".
        else try {
            rpc("hobbies_claim_hero", "p_device => ?, p_expected_gen => ?, p_hero_rev => ?::bigint, p_epoch => ?, p_hero_format => ?::integer",
                device, expectedGen, bound.heroRev, bound.epoch, bound.heroFormat)
        } catch (e: ServerError) { if (e.message.orEmpty().contains("does not exist")) throw MissingFunction(e.message!!) else throw e }
    override suspend fun stage(restoreId: String, rows: JsonArray): JsonObject = rpc("hobbies_restore_stage", "p_restore_id => ?, p_rows => ?::jsonb", restoreId, rows.toString())
    override suspend fun commit(restoreId: String, expectedRev: Long, expectedCount: Int, newEpoch: String, device: String): JsonObject =
        rpc("hobbies_restore_commit", "p_restore_id => ?, p_expected_rev => ?, p_expected_count => ?, p_new_epoch => ?, p_device => ?", restoreId, expectedRev, expectedCount, newEpoch, device)

    /** Web and Claude rows are marked as theirs (like the real clients); phones as "phone". */
    private fun sourceOf(device: String) = when { device.startsWith("web") -> "web"; device.startsWith("claude") -> "claude"; else -> "phone" }

    /** P7-04c: the P7-04b reader function (only on a database with the drafts applied). */
    fun heroRead(): JsonObject = rpc("hobbies_hero_read", "")

    /** Direct reads for checks (as the user, through row level security). */
    fun live(kind: String): List<RemoteRow> = rowsAs(false, "kind = ? and not deleted order by id", kind)
    fun row(kind: String, id: String): RemoteRow? = rowsAs(false, "kind = ? and id = ?", kind, id).firstOrNull()

    /** A legacy (pre-B04b) direct write, like an old web version or connector doing an upsert. */
    fun legacyUpsert(kind: String, id: String, data: String, by: String = "web", deleted: Boolean = false) = asUser("legacy", false) { c ->
        c.prepareStatement("insert into public.records(user_id, kind, id, data, deleted, updated_by) values (?::uuid, ?, ?, ?::jsonb, ?, ?) on conflict (user_id, kind, id) do update set data = excluded.data, deleted = excluded.deleted, updated_by = excluded.updated_by").use {
            it.setString(1, user); it.setString(2, kind); it.setString(3, id); it.setString(4, data); it.setBoolean(5, deleted); it.setString(6, by); it.executeUpdate()
        }
    }

    fun close() = runCatching { conn.close() }

    companion object {
        /** Adds a made-up user (auth.users) as the database owner. */
        fun addUser(dbUrl: String, id: String) = DriverManager.getConnection(dbUrl).use { c ->
            c.prepareStatement("insert into auth.users(id, email) values (?::uuid, ?) on conflict do nothing").use { it.setString(1, id); it.setString(2, "${id.take(4)}@test.invalid"); it.executeUpdate() }
        }

        /** Superuser SQL for setting up test situations (never available to the app). */
        fun su(dbUrl: String, sql: String) = DriverManager.getConnection(dbUrl).use { c -> c.createStatement().use { it.execute(sql) } }
    }
}

