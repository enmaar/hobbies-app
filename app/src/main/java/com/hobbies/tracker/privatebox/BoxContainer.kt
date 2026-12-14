package com.hobbies.tracker.privatebox

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer

/**
 * P4-12b (D159): the encrypted copy of the private box (`.hbox`, container format 1). Pure, unit tested.
 *
 * Layout: `HBOX` · u16 header length · header JSON · u16 wrap length · Wrap_R(K) · content sealed with K.
 * - The header is plain (format, environment, box id, key id, backup-run counter, padded length); it says nothing about
 *   the records. It is part of the additional authenticated data (AAD) of the content, together with the wrap, so any
 *   change to either fails decryption.
 * - Wrap_R(K): the box key K sealed with the recovery key R (from the owner's code). Its AAD is the stable part
 *   `HBOX-R|boxId|keyId|env`, so the same verified wrap is reused in every container of that key.
 * - Content: u32 length + canonical JSON + zero padding, to the next power of two with a 64 KiB minimum, so the size
 *   says very little about how many records changed.
 * - P4-17c (D168): the header may also carry [Header.keyGen], the key's generation (1, 2, 3 … per box; "made after"). It is
 *   written only when not 0, so a copy of a key without an age is byte-for-byte as before, and every reader of format 1
 *   ignores fields it doesn't know (older builds open new copies and ignore the age).
 */
object BoxContainer {
    const val FORMAT = 1
    const val MAGIC = "HBOX"
    const val MIN_PADDED = 64 * 1024
    /** Far above any private box, low enough never to run the phone out of memory. */
    const val MAX_BYTES = 32L * 1024 * 1024
    const val EXT = ".hbox"

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    data class Header(val fmt: Int, val env: String, val boxId: String, val keyId: String, val run: Long, val padded: Int,
                      /** P4-17c: the key's generation; 0 = unknown (a copy made before P4-17c, or a key without an age). */
                      @EncodeDefault(EncodeDefault.Mode.NEVER) val keyGen: Long = 0)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = true }

    fun wrapAad(boxId: String, keyId: String, env: String) = "HBOX-R|$boxId|$keyId|$env".toByteArray()

    /** Wraps K with the recovery key (done once per key, at setup or rotation; then verified with the typed code). */
    fun wrapForRecovery(k: ByteArray, r: ByteArray, boxId: String, keyId: String, env: String): ByteArray =
        BoxCrypto.seal(r, wrapAad(boxId, keyId, env), k)

    fun paddedSize(contentBytes: Int): Int {
        var n = MIN_PADDED
        while (n < contentBytes + 4) n = n shl 1
        return n
    }

    /** The file name: `box-<first 8 of box id>-<run, 8 digits>.hbox`. */
    fun name(boxId: String, run: Long) = "box-${boxId.take(8)}-${"%08d".format(run)}$EXT"
    private val NAME = Regex("^box-([0-9a-f]{8})-(\\d{8})\\.hbox$")
    /** (box id prefix, run) of one of our container names, or null. */
    fun parseName(name: String): Pair<String, Long>? = NAME.matchEntire(name)?.let { it.groupValues[1] to it.groupValues[2].toLong() }

    fun build(content: BoxContent, k: ByteArray, wrapR: ByteArray, env: String, boxId: String, keyId: String, run: Long, keyGen: Long = 0): ByteArray {
        val plain = BoxContents.encode(content)
        val padded = paddedSize(plain.size)
        val body = ByteBuffer.allocate(padded).putInt(plain.size).put(plain).array() // the rest stays zero
        val header = json.encodeToString(Header.serializer(), Header(FORMAT, env, boxId, keyId, run, padded, keyGen)).toByteArray()
        require(header.size < 65536 && wrapR.size < 65536)
        val prefix = ByteBuffer.allocate(4 + 2 + header.size + 2 + wrapR.size)
            .put(MAGIC.toByteArray()).putShort(header.size.toShort()).put(header).putShort(wrapR.size.toShort()).put(wrapR).array()
        return prefix + BoxCrypto.seal(k, prefix, body)
    }

    /** A container split into its parts (nothing decrypted yet). */
    class Parts(val header: Header, val wrapR: ByteArray, val prefix: ByteArray, val sealed: ByteArray)

    sealed interface Read {
        data class Ok(val parts: Parts) : Read
        /** Not a box copy, cut off, or damaged before anything could be decrypted. */
        data class Damaged(val why: String) : Read
        /** Made by a newer app (a container format this app doesn't know). */
        data class Newer(val fmt: Int) : Read
    }

    fun read(bytes: ByteArray): Read {
        if (bytes.size > MAX_BYTES) return Read.Damaged("the file is far too big")
        if (bytes.size < 8 || String(bytes, 0, 4) != MAGIC) return Read.Damaged("it isn't a private box copy")
        val buf = ByteBuffer.wrap(bytes)
        buf.position(4)
        val hl = buf.short.toInt() and 0xffff
        if (buf.remaining() < hl + 2) return Read.Damaged("the file is cut off")
        val hb = ByteArray(hl).also { buf.get(it) }
        val header = runCatching { json.decodeFromString(Header.serializer(), String(hb)) }.getOrNull() ?: return Read.Damaged("its label is damaged")
        if (header.fmt > FORMAT) return Read.Newer(header.fmt)
        if (header.fmt < 1) return Read.Damaged("its label is damaged")
        val wl = buf.short.toInt() and 0xffff
        if (buf.remaining() < wl) return Read.Damaged("the file is cut off")
        val wrap = ByteArray(wl).also { buf.get(it) }
        val prefix = bytes.copyOf(buf.position())
        val sealed = bytes.copyOfRange(buf.position(), bytes.size)
        // The sealed content is exactly the padded size plus the nonce and the tag; anything else is cut off or added to.
        if (sealed.size != header.padded + BoxCrypto.NONCE_BYTES + 16) return Read.Damaged("the file is cut off or damaged")
        return Read.Ok(Parts(header, wrap, prefix, sealed))
    }

    /** K from the container's own wrap and the owner's code, or null when the code doesn't open this box. */
    fun keyFromCode(p: Parts, secret: ByteArray): ByteArray? =
        BoxCrypto.open(RecoveryCode.recoveryKey(secret, p.header.boxId), wrapAad(p.header.boxId, p.header.keyId, p.header.env), p.wrapR)

    /** The content, or null when [k] isn't this container's key or the file was changed. */
    fun content(p: Parts, k: ByteArray): BoxContent? {
        val body = BoxCrypto.open(k, p.prefix, p.sealed) ?: return null
        if (body.size != p.header.padded || body.size < 4) return null
        val len = ByteBuffer.wrap(body).int
        if (len < 0 || len > body.size - 4) return null
        return runCatching { BoxContents.decode(body.copyOfRange(4, 4 + len)) }.getOrNull()
    }
}
