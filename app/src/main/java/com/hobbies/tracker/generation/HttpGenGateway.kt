package com.hobbies.tracker.generation

import kotlinx.serialization.json.Json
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
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.util.Base64

/**
 * P5-PICa (D300-D306, design §2-§3): the real app's connection to the in-app picture gateway (the Supabase function
 * `pictures-gateway`, finance/app-gateway.mjs). NOT switched on: [Generation] builds it only when a gateway address is
 * configured for the real app, which happens at the operational start (C06, P5-PICb). Hobbies Test never uses it
 * ("test mode never charges"; its install key is never registered).
 *
 * Every request carries the owner's online-profile login AND a signature by this install's own key ([RequestSigner]),
 * over [canonical]: the gateway answers only the real app on the owner's registered phone (closes P4-13a A-F4).
 * The phone never holds a provider key and never decides a price; asking is always safe (one intent per logical key).
 * Signed download links are used once and never stored (D152, D305: 5 minutes).
 */
class HttpGenGateway(
    private val endpoint: String,
    /** The owner's current login token (online profile), or null when signed out (then nothing is asked). */
    private val token: suspend () -> String?,
    private val signer: RequestSigner,
    /** The logical key a delivered picture belongs to (from the queue's own records): the gateway checks it. Text queues
     *  (C3b-5) pass a lookup that knows no picture: their texts come inline in the answer, never as a download. */
    private val keyOf: (String) -> String?,
    private val transport: Transport = HttpsTransport,
    private val now: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) : GenGateway {
    init { require(endpoint.startsWith("https://")) { "the picture gateway is reached over https only" } }

    /** One POST (or the link's GET). Tests inject a fake; the app uses [HttpsTransport]. */
    interface Transport {
        fun post(url: String, headers: Map<String, String>, body: ByteArray): Pair<Int, String>
        fun get(url: String): InputStream
    }

    @Volatile private var lastBudget: GenBudget? = null
    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun call(body: JsonObject): Pair<Int, JsonObject> {
        val tok = token() ?: throw IOException("not signed in to the online profile")
        val raw = body.toString().toByteArray(Charsets.UTF_8)
        val time = now().toString()
        val nonce = ByteArray(16).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val sig = Base64.getEncoder().encodeToString(signer.sign(canonical(time, nonce, sha256Hex(raw)).toByteArray(Charsets.UTF_8)))
        val headers = mapOf("Authorization" to "Bearer $tok", "Content-Type" to "application/json",
            "X-Hobbies-Time" to time, "X-Hobbies-Nonce" to nonce, "X-Hobbies-Signature" to sig)
        val (code, text) = transport.post(endpoint, headers, raw)
        val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrElse { throw IOException("the gateway's answer is not JSON (HTTP $code)") }
        (obj["budget"] as? JsonObject)?.let { lastBudget = parseBudget(it) }
        // The refusals that mean "not now" (switched off, not the owner, not registered, server error) are unreachable
        // for the queue: the jobs stay as they are and are asked again later (never sent twice).
        if (code == 401 || code == 403 || code == 503 || code >= 500) throw IOException("the picture gateway refused (HTTP $code)")
        return code to obj
    }

    override suspend fun ask(jobBatch: String): String {
        val (code, obj) = call(buildJsonObject { put("action", "ask"); put("batch", jobBatch) })
        // P5-PICb2 (review B-F1): a batch the gateway refuses as malformed (400) is its own outcome, not "unreachable".
        if (code == 400) throw RefusedBatchException("the picture gateway refused the batch (HTTP 400)")
        if (code != 200) throw IOException("the picture gateway refused the batch (HTTP $code)")
        return (obj["results"] as? JsonPrimitive)?.contentOrNull ?: throw IOException("no results in the gateway's answer")
    }

    override suspend fun cancel(logicalKey: String): Cancelled {
        val (code, obj) = call(buildJsonObject { put("action", "cancel"); put("logicalKey", logicalKey) })
        if (code != 200) throw IOException("cancel refused (HTTP $code)")
        val flag = { k: String -> obj[k]?.jsonPrimitive?.booleanOrNull == true }
        return when {
            flag("delivered") -> Cancelled.ALREADY_DELIVERED
            !flag("cancelled") -> throw IOException("cancel not done")
            flag("nothing") -> Cancelled.NOTHING_SENT
            else -> Cancelled.CANCELLED
        }
    }

    /**
     * The bytes of a delivered picture: a 5-minute signed link from the gateway, read at once over https (no redirects,
     * bounded timeouts) by the library OUTSIDE its lock (F04). A copy that is gone answers [GoneException]: the library
     * then waits (never "wrong bytes"), and the queue repairs it from a backup copy or reports it lost: never a paid try.
     */
    override fun open(sha256: String): InputStream {
        require(GenRules.SHA.matches(sha256)) { "bad picture id" }
        val key = keyOf(sha256) ?: throw IOException("no job knows this picture")
        val (code, obj) = kotlinx.coroutines.runBlocking { call(buildJsonObject { put("action", "status"); put("logicalKey", key); put("sha256", sha256) }) }
        if (code == 410 || obj["gone"]?.jsonPrimitive?.booleanOrNull == true) throw GoneException()
        if (code != 200) throw IOException("no download link (HTTP $code)")
        val url = obj["url"]?.jsonPrimitive?.contentOrNull ?: throw IOException("no download link")
        if (!url.startsWith("https://")) throw IOException("only https links are used")
        return transport.get(url)
    }

    override suspend fun ack(logicalKey: String, sha256: String): Boolean {
        val (code, obj) = call(buildJsonObject { put("action", "ack"); put("logicalKey", logicalKey); put("sha256", sha256) })
        return code == 200 && obj["acked"]?.jsonPrimitive?.booleanOrNull == true
    }

    override fun budget(): GenBudget? = lastBudget

    override suspend fun raise(newTotalCents: Long, shownMonth: String, tapAt: Long): GenRaise {
        val (code, obj) = call(buildJsonObject { put("action", "raise"); put("newTotalCents", newTotalCents); put("shownMonth", shownMonth); put("tapAt", tapAt) })
        return if (code == 200) GenRaise.Raised(lastBudget)
        else GenRaise.Refused(GenRules.safeText(obj["error"]?.jsonPrimitive?.contentOrNull) ?: "refused (HTTP $code)", lastBudget)
    }

    /** Asks only for the read-out (the AI Workshop page). */
    override suspend fun refreshBudget(): GenBudget? { call(buildJsonObject { put("action", "budget") }); return lastBudget }

    companion object {
        const val PREFIX = "hobbies-pictures:v1"
        /** Exactly finance/app-gateway.mjs `canonical` (the shared fixture finance/fixtures/p5-pic proves both agree). */
        fun canonical(time: String, nonce: String, bodySha: String) = "$PREFIX\n$time\n$nonce\n$bodySha"
        fun sha256Hex(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it.toInt() and 0xff) }

        fun parseBudget(o: JsonObject): GenBudget? = runCatching {
            GenBudget(
                month = o["month"]!!.jsonPrimitive.content, open = o["open"]?.jsonPrimitive?.booleanOrNull ?: false,
                ceilingCents = o["ceilingCents"]?.jsonPrimitive?.longOrNull ?: 0, committedCents = o["committedCents"]?.jsonPrimitive?.longOrNull ?: 0,
                usableLeftCents = o["usableLeftCents"]?.jsonPrimitive?.longOrNull ?: 0, notice8 = o["notice8"]?.jsonPrimitive?.booleanOrNull ?: false,
                askRaise = o["askRaise"]?.jsonPrimitive?.booleanOrNull ?: false,
                offers = (o["offers"]?.jsonArray ?: emptyList()).mapNotNull { it.jsonPrimitive.longOrNull }.filter { it in GenBudget.OFFERS },
                spentCents = o["spentCents"]?.jsonPrimitive?.longOrNull ?: 0, reservedCents = o["reservedCents"]?.jsonPrimitive?.longOrNull ?: 0,
                heldCents = o["heldCents"]?.jsonPrimitive?.longOrNull ?: 0,
            )
        }.getOrNull()
    }
}

/** HTTPS only, no redirects, bounded timeouts (the same rules as the library's [com.hobbies.tracker.pictures.HttpsSource]). */
object HttpsTransport : HttpGenGateway.Transport {
    private const val MAX_ANSWER = 2 * 1024 * 1024

    override fun post(url: String, headers: Map<String, String>, body: ByteArray): Pair<Int, String> {
        val con = URL(url).openConnection() as HttpURLConnection
        try {
            if (con.url.protocol != "https") throw IOException("https only")
            con.instanceFollowRedirects = false
            con.connectTimeout = 15_000
            con.readTimeout = 120_000   // the gateway answers within its own 110 s provider limit
            con.requestMethod = "POST"; con.doOutput = true
            headers.forEach { (k, v) -> con.setRequestProperty(k, v) }
            con.outputStream.use { it.write(body) }
            val code = con.responseCode
            val stream = if (code >= 400) con.errorStream else con.inputStream
            val bytes = stream?.use { s -> s.readNBytes(MAX_ANSWER + 1) } ?: ByteArray(0)
            if (bytes.size > MAX_ANSWER) throw IOException("the gateway's answer is too long")
            return code to bytes.toString(Charsets.UTF_8)
        } finally { con.disconnect() }
    }

    override fun get(url: String): InputStream = com.hobbies.tracker.pictures.HttpsSource.open(url)
}

/** Signs the gateway requests with this install's own key. */
interface RequestSigner {
    /** The public half (X.509 SubjectPublicKeyInfo, DER), which the owner registers once as the gateway's APP_INSTALL_KEY. */
    fun publicKeySpki(): ByteArray
    /** An ECDSA P-256 / SHA-256 signature (ASN.1 DER, the gateway converts it). */
    fun sign(data: ByteArray): ByteArray

    /** The text the owner copies (base64 SPKI). */
    fun publicKeyText(): String = Base64.getEncoder().encodeToString(publicKeySpki())
}

/**
 * The real app's install key: an EC P-256 key made on this phone in the Android Keystore, never exported, never in a
 * backup (a new phone or a reinstall makes a new key, which the owner registers again). Real app only.
 */
class AndroidInstallKey(private val alias: String = ALIAS) : RequestSigner {
    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun ensure(): KeyStore {
        val ks = keyStore()
        if (!ks.containsAlias(alias)) {
            val g = KeyPairGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
            g.initialize(android.security.keystore.KeyGenParameterSpec.Builder(alias, android.security.keystore.KeyProperties.PURPOSE_SIGN)
                .setDigests(android.security.keystore.KeyProperties.DIGEST_SHA256)
                .setAlgorithmParameterSpec(java.security.spec.ECGenParameterSpec("secp256r1"))
                .build())
            g.generateKeyPair()
        }
        return ks
    }

    override fun publicKeySpki(): ByteArray = ensure().getCertificate(alias).publicKey.encoded

    override fun sign(data: ByteArray): ByteArray {
        val key = ensure().getKey(alias, null) as PrivateKey
        return Signature.getInstance("SHA256withECDSA").run { initSign(key); update(data); sign() }
    }

    companion object { const val ALIAS = "hobbies-pictures-install" }
}
