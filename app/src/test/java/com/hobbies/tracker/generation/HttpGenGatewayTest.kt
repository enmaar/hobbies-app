package com.hobbies.tracker.generation

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** P5-PICa (D300-D306): the real app's gateway client against a fake transport (no network), and the shared signing fixture. */
class HttpGenGatewayTest {
    private class SoftKey : RequestSigner {
        val kp = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        override fun publicKeySpki(): ByteArray = kp.public.encoded
        override fun sign(data: ByteArray): ByteArray = Signature.getInstance("SHA256withECDSA").run { initSign(kp.private); update(data); sign() }
    }

    private class Fake(var answer: (String, Map<String, String>) -> Pair<Int, String>) : HttpGenGateway.Transport {
        val sent = mutableListOf<Pair<Map<String, String>, ByteArray>>()
        val gets = mutableListOf<String>()
        override fun post(url: String, headers: Map<String, String>, body: ByteArray): Pair<Int, String> {
            sent += headers to body
            return answer(String(body), headers)
        }
        override fun get(url: String): InputStream { gets += url; return ByteArrayInputStream(byteArrayOf(1, 2, 3)) }
    }

    private val key = SoftKey()
    private val sha = "a".repeat(64)
    private fun gw(fake: Fake, token: String? = "eyJtoken") =
        HttpGenGateway("https://gw.example/functions/v1/pictures-gateway", { token }, key, keyOf = { if (it == sha) "gen:hero:x" else null }, transport = fake, now = { 1_765_800_000_000L })

    private fun verify(spki: ByteArray, text: String, sig: ByteArray): Boolean {
        val pub = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(spki))
        return Signature.getInstance("SHA256withECDSA").run { initVerify(pub); update(text.toByteArray()); verify(sig) }
    }

    @Test fun `every request carries the login and a signature of its exact body by the install key`() = runBlocking {
        val fake = Fake { _, _ -> 200 to """{"results":"{}","budget":{"month":"2026-12","open":true,"ceilingCents":1000,"committedCents":850,"usableLeftCents":50,"notice8":true,"askRaise":false,"offers":[1200,1500,2000]}}""" }
        assertEquals("{}", gw(fake).ask("""{"x":1}"""))
        val (h, body) = fake.sent.single()
        assertEquals("Bearer eyJtoken", h["Authorization"])
        val canon = HttpGenGateway.canonical(h.getValue("X-Hobbies-Time"), h.getValue("X-Hobbies-Nonce"), HttpGenGateway.sha256Hex(body))
        assertTrue(verify(key.publicKeySpki(), canon, Base64.getDecoder().decode(h["X-Hobbies-Signature"])))
        assertFalse(verify(key.publicKeySpki(), canon + "x", Base64.getDecoder().decode(h["X-Hobbies-Signature"])))
        assertEquals("ask", Json.parseToJsonElement(String(body)).jsonObject["action"]!!.jsonPrimitive.content)
        assertEquals(32, h.getValue("X-Hobbies-Nonce").length)
        val b = gw(fake).let { g -> g.ask("{}"); g.budget()!! }
        assertTrue(b.notice8); assertEquals(listOf(1200L, 1500L, 2000L), b.offers)
    }

    @Test fun `the shared fixture - the gateway's canonical text and a Node-made DER signature verify on the phone`() {
        val text = listOf(File("../finance/fixtures/p5-pic/signed-request.json"), File("finance/fixtures/p5-pic/signed-request.json")).first { it.exists() }.readText()
        val f = Json.parseToJsonElement(text).jsonObject.mapValues { it.value.jsonPrimitive.content }
        val canon = HttpGenGateway.canonical(f.getValue("time"), f.getValue("nonce"), HttpGenGateway.sha256Hex(f.getValue("body").toByteArray()))
        assertEquals(f["canonical"], canon)
        assertTrue(verify(Base64.getDecoder().decode(f["spki"]), canon, Base64.getDecoder().decode(f["signature"])))
    }

    @Test fun `refusals and outages are unreachable for the queue (asked again later), never a result`() = runBlocking {
        for (code in listOf(401, 403, 500, 503)) {
            val g = gw(Fake { _, _ -> code to """{"error":"no"}""" })
            try { g.ask("{}"); fail("HTTP $code must throw") } catch (e: IOException) { assertTrue(e.message!!.contains("$code")) }
        }
        try { gw(Fake { _, _ -> 200 to "<html>" }).ask("{}"); fail() } catch (e: IOException) { }
        try { gw(Fake { _, _ -> 200 to "{}" }, token = null).ask("{}"); fail("signed out: nothing is asked") } catch (e: IOException) { }
        try { HttpGenGateway("http://plain.example", { "t" }, key, { null }); fail("http refused") } catch (e: IllegalArgumentException) { }
    }

    @Test fun `a picture's bytes come through a one-time https link, a gone server copy is GONE, never wrong bytes`() {
        var answer = 200 to """{"url":"https://storage.example/sign/x?token=t","seconds":300}"""
        val fake = Fake { body, _ -> assertTrue(body.contains("\"status\"") && body.contains("gen:hero:x")); answer }
        val g = gw(fake)
        assertEquals(3, g.open(sha).readBytes().size)
        assertEquals(1, fake.gets.size)
        answer = 410 to """{"error":"the server copy is gone","gone":true}"""
        try { g.open(sha); fail() } catch (e: GoneException) { assertTrue(e.message!!.contains(GoneException.GONE)) }
        answer = 200 to """{"url":"http://storage.example/x"}"""
        try { g.open(sha); fail() } catch (e: IOException) { assertFalse(e is GoneException) }
        try { g.open("b".repeat(64)); fail("unknown picture") } catch (e: IOException) { }
    }

    @Test fun `cancel, ack and raise map the gateway's answers`() = runBlocking {
        val g = { a: String -> gw(Fake { _, _ -> 200 to a }) }
        assertEquals(Cancelled.ALREADY_DELIVERED, g("""{"cancelled":false,"delivered":true}""").cancel("gen:k"))
        assertEquals(Cancelled.NOTHING_SENT, g("""{"cancelled":true,"nothing":true,"sent":false}""").cancel("gen:k"))
        assertEquals(Cancelled.CANCELLED, g("""{"cancelled":true,"nothing":false,"sent":true}""").cancel("gen:k"))
        assertTrue(g("""{"acked":true}""").ack("gen:k", sha))
        assertFalse(gw(Fake { _, _ -> 404 to """{"error":"no such picture for this job"}""" }).ack("gen:k", sha))
        val refused = gw(Fake { _, _ -> 409 to """{"error":"the tap is too old (or from the future); ask again","budget":{"month":"2026-12","open":true}}""" }).raise(1500, "2026-12", 1)
        assertTrue(refused is GenRaise.Refused && refused.why.contains("too old"))
        assertTrue(gw(Fake { _, _ -> 200 to """{"raised":true,"budget":{"month":"2026-12","open":true,"ceilingCents":1500}}""" }).raise(1500, "2026-12", 1) is GenRaise.Raised)
        assertNull(HttpGenGateway.parseBudget(Json.parseToJsonElement("""{"open":true}""").jsonObject))
    }

    @Test fun `P5-PICb2 - a batch the gateway refuses as malformed is its own outcome, any other refusal stays unreachable`() = runBlocking {
        val refused = runCatching { gw(Fake { _, _ -> 400 to "{\"error\":\"job batch: bad route\"}" }).ask("{}") }.exceptionOrNull()
        assertTrue(refused is RefusedBatchException)
        val busy = runCatching { gw(Fake { _, _ -> 429 to "{\"error\":\"busy\"}" }).ask("{}") }.exceptionOrNull()
        assertTrue(busy is java.io.IOException && busy !is RefusedBatchException)
        val off = runCatching { gw(Fake { _, _ -> 503 to "{\"error\":\"pictures are switched off\"}" }).ask("{}") }.exceptionOrNull()
        assertTrue(off is java.io.IOException && off !is RefusedBatchException)
    }
}
