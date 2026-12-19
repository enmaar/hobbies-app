package com.hobbies.tracker.cloud

import com.hobbies.tracker.sync.Http
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.net.URLEncoder

/**
 * B04b: the online profile over HTTP (PostgREST): reads by change number and the hobbies_* database functions.
 * - No connection → [OfflineError] (nothing is lost; everything is sent later).
 * - Sign-in refused or expired → [AuthError].
 * - The database functions are missing (the B04b server update isn't installed yet) → [ServerError] with a clear message;
 *   this phone then keeps everything and syncs once the server is updated.
 */
internal class HttpRemote(
    private val baseUrl: String,
    private val apiKey: String,
    private val token: suspend () -> String?,
    private val call: (url: String, method: String, headers: Map<String, String>, body: String?) -> Http.Response =
        { u, m, h, b -> Http.request(u, m, h, b) },
) : Remote {

    private suspend fun headers(): Map<String, String> {
        val t = try { token() } catch (e: IOException) { throw OfflineError("No connection") } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { throw AuthError(e.message ?: "Sign in again") }
            ?: throw AuthError("Not signed in")
        return mapOf("apikey" to apiKey, "Authorization" to "Bearer $t")
    }

    private suspend fun send(url: String, method: String, body: String?): String {
        val h = headers()
        val r = try { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { call(url, method, h, body) } } catch (e: IOException) { throw OfflineError("No connection") }
        return when {
            r.code in 200..299 -> r.body
            r.code == 401 || r.code == 403 -> throw AuthError("Your sign-in was refused (${r.code}). Sign in again.")
            r.code == 404 && url.contains("/rpc/") -> throw MissingFunction("The online profile needs its B04b update first. Everything stays saved on this phone.")
            r.code >= 500 || r.code == 0 -> throw OfflineError("The online profile can't be reached right now (${r.code}).")
            else -> throw ServerError("The online profile refused the request (${r.code}).")
        }
    }

    private suspend fun rpc(fn: String, args: JsonObject): JsonObject {
        val text = send("$baseUrl/rest/v1/rpc/$fn", "POST", args.toString())
        return runCatching { Http.json.parseToJsonElement(text).jsonObject }.getOrElse { throw ServerError("The online profile sent an answer that can't be read.") }
    }

    /**
     * P7-04c (D747, DEFERRED P4-06 review "rows are read loosely"): every row must carry its kind and id as text, a
     * whole-number change number and its deleted flag. A row without them can't be trusted, so the whole answer is
     * refused (nothing of it applied, the pull cursor stays where it was), never read with made-up defaults.
     */
    private fun rows(text: String): List<RemoteRow> {
        val bad = ServerError("The online profile sent rows that can't be read.")
        val arr = runCatching { Http.json.parseToJsonElement(text).jsonArray }.getOrElse { throw bad }
        return arr.map { e ->
            val o = e as? JsonObject ?: throw bad
            fun text(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw bad
            val rev = (o["rev"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.takeIf { it >= 0 } ?: throw bad
            val deleted = (o["deleted"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: throw bad
            RemoteRow(
                text("kind"), text("id"), o["data"] ?: JsonNull, deleted, rev,
                o["updated_by"]?.let { if (it is JsonNull) null else (it as? JsonPrimitive)?.contentOrNull },
            )
        }
    }

    private val select = "select=kind,id,data,deleted,rev,updated_by"

    override suspend fun head(): JsonObject = rpc("hobbies_head", JsonObject(emptyMap()))

    override suspend fun pull(since: Long, limit: Int): List<RemoteRow> =
        rows(send("$baseUrl/rest/v1/records?$select&rev=gt.$since&order=rev.asc&limit=$limit", "GET", null))

    override suspend fun get(kind: String, id: String): RemoteRow? {
        val k = URLEncoder.encode(kind, "UTF-8"); val i = URLEncoder.encode(id, "UTF-8")
        return rows(send("$baseUrl/rest/v1/records?$select&kind=eq.$k&id=eq.$i", "GET", null)).firstOrNull()
    }

    override suspend fun write(writes: JsonArray, atomic: Boolean, opId: String?, opHash: String?, epoch: String?, device: String, heroGen: Int?): JsonObject =
        rpc("hobbies_write", buildJsonObject {
            put("p_writes", writes); put("p_atomic", atomic)
            put("p_op_id", opId?.let { JsonPrimitive(it) } ?: JsonNull)
            put("p_op_hash", opHash?.let { JsonPrimitive(it) } ?: JsonNull)
            put("p_epoch", epoch?.let { JsonPrimitive(it) } ?: JsonNull)
            put("p_device", device); put("p_source", "phone")
            heroGen?.let { put("p_hero_gen", it) }
        })

    override suspend fun claimHero(device: String, expectedGen: Int, bound: HeroClaim?): JsonObject =
        rpc("hobbies_claim_hero", buildJsonObject {
            put("p_device", device); put("p_expected_gen", expectedGen)
            // P7-04c (D745): the bound claim (P7-04b D603). An older server has no such arguments: 404 = MissingFunction.
            bound?.let { put("p_hero_rev", it.heroRev); put("p_epoch", it.epoch?.let { e -> JsonPrimitive(e) } ?: JsonNull); put("p_hero_format", it.heroFormat) }
        })

    override suspend fun stage(restoreId: String, rows: JsonArray): JsonObject =
        rpc("hobbies_restore_stage", buildJsonObject { put("p_restore_id", restoreId); put("p_rows", rows) })

    override suspend fun commit(restoreId: String, expectedRev: Long, expectedCount: Int, newEpoch: String, device: String): JsonObject =
        rpc("hobbies_restore_commit", buildJsonObject {
            put("p_restore_id", restoreId); put("p_expected_rev", expectedRev); put("p_expected_count", expectedCount)
            put("p_new_epoch", newEpoch); put("p_device", device)
        })
}

/** [SyncState] in cloud_sync_state.json (written to a temporary file first, then renamed). */
class FileStateStore(private val file: File) : StateStore {
    // P7-04a ChatGPT closeout (R2): if the app died between the fallback's delete and its rename, the complete new state
    // is still in the temporary file: it is read instead of starting from nothing (a fresh state would also forget a
    // newer-format hero until the next format check).
    override fun load(): SyncState {
        for (f in listOf(file, File(file.path + ".tmp"))) runCatching { if (f.isFile) return CloudRows.json.decodeFromString(SyncState.serializer(), f.readText()) }
        return SyncState()
    }

    override fun save(s: SyncState) {
        val tmp = File(file.path + ".tmp")
        tmp.writeText(CloudRows.json.encodeToString(SyncState.serializer(), s))
        if (!tmp.renameTo(file)) { file.delete(); if (!tmp.renameTo(file)) throw IOException("Couldn't save the sync state") }
    }
}

