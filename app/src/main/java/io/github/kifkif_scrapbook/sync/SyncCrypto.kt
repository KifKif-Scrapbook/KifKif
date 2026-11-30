package io.github.kifkif_scrapbook.sync

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The data was not made with this pairing's key (or is not KifKif data at all). */
class NotForThisPairing : IOException("Not encrypted for this pairing")

/**
 * Encrypts a collection with the pairing key, piece by piece, so even large photo
 * collections never have to fit in memory.
 *
 * Standard building blocks only: AES-256-GCM (built into Android) on 64 KB chunks.
 * Each chunk's nonce is a random prefix + the chunk number, and the header plus a
 * "last chunk" flag are authenticated with every chunk. So any change, reordering,
 * removed or added chunk, or cut-off stream is detected and rejected.
 * (The chunked approach follows the one used by the Since Us app.)
 *
 * Layout:
 *   "KIFKIF-SYNC1" | key id (8 bytes) | nonce prefix (8 bytes)
 *   then chunks: last flag (1 byte) | length (4 bytes) | AES-GCM ciphertext+tag
 */
object SyncCrypto {
    private val MAGIC = "KIFKIF-SYNC1".toByteArray(Charsets.US_ASCII)
    private const val KEY_ID_BYTES = 8
    private const val PREFIX_BYTES = 8
    private val HEADER_BYTES = MAGIC.size + KEY_ID_BYTES + PREFIX_BYTES
    private const val CHUNK = 64 * 1024
    private const val TAG_BITS = 128
    private const val MAX_SEALED_CHUNK = CHUNK + 16

    fun encrypt(input: InputStream, output: OutputStream, sharedKey: ByteArray) {
        val out = DataOutputStream(output)
        val prefix = ByteArray(PREFIX_BYTES).also { SecureRandom().nextBytes(it) }
        val header = MAGIC + keyId(sharedKey) + prefix
        out.write(header)
        val key = encryptionKey(sharedKey)

        var current = ByteArray(CHUNK)
        var next = ByteArray(CHUNK)
        var length = readFully(input, current)
        var counter = 0
        while (true) {
            // Read one chunk ahead to know whether this one is the last.
            val nextLength = if (length < CHUNK) 0 else readFully(input, next)
            val last = nextLength == 0
            val sealed = cipher(Cipher.ENCRYPT_MODE, key, header, prefix, counter, last).doFinal(current, 0, length)
            out.writeByte(if (last) 1 else 0)
            out.writeInt(sealed.size)
            out.write(sealed)
            if (last) break
            val swap = current
            current = next
            next = swap
            length = nextLength
            counter++
            if (counter < 0) throw IOException("Too large")
        }
        out.flush()
    }

    /**
     * Decrypts into [output], stopping after the last chunk. Throws on a wrong key,
     * any tampering, a cut-off stream, or more than [maxPlainBytes] of data.
     * Note: chunks are written as they are verified, so the caller must discard
     * [output] if this throws.
     */
    fun decrypt(input: InputStream, output: OutputStream, sharedKey: ByteArray, maxPlainBytes: Long) {
        val data = DataInputStream(input)
        val header = ByteArray(HEADER_BYTES)
        data.readFully(header)
        val magicOk = MessageDigest.isEqual(header.copyOfRange(0, MAGIC.size), MAGIC)
        val keyOk = MessageDigest.isEqual(header.copyOfRange(MAGIC.size, MAGIC.size + KEY_ID_BYTES), keyId(sharedKey))
        if (!magicOk || !keyOk) throw NotForThisPairing()
        val prefix = header.copyOfRange(MAGIC.size + KEY_ID_BYTES, HEADER_BYTES)
        val key = encryptionKey(sharedKey)

        var counter = 0
        var total = 0L
        while (true) {
            val flag = data.readUnsignedByte()
            if (flag != 0 && flag != 1) throw IOException("Bad chunk")
            val length = data.readInt()
            if (length !in 16..MAX_SEALED_CHUNK) throw IOException("Bad chunk size")
            val sealed = ByteArray(length)
            data.readFully(sealed)
            // Throws AEADBadTagException if anything was changed.
            val plain = cipher(Cipher.DECRYPT_MODE, key, header, prefix, counter, flag == 1).doFinal(sealed)
            total += plain.size
            if (total > maxPlainBytes) throw IOException("Too large")
            output.write(plain)
            if (flag == 1) {
                output.flush()
                return
            }
            counter++
            if (counter < 0) throw IOException("Too large")
        }
    }

    private fun cipher(
        mode: Int,
        key: SecretKeySpec,
        header: ByteArray,
        prefix: ByteArray,
        counter: Int,
        last: Boolean
    ): Cipher {
        val nonce = ByteBuffer.allocate(12).put(prefix).putInt(counter).array()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(TAG_BITS, nonce))
            updateAAD(header)
            updateAAD(byteArrayOf(if (last) 1 else 0))
        }
    }

    /** Separate keys for separate jobs, all derived from the one pairing key. */
    private fun encryptionKey(sharedKey: ByteArray) =
        SecretKeySpec(hmac(sharedKey, "kifkif-sync-enc-v1"), "AES")

    private fun keyId(sharedKey: ByteArray): ByteArray =
        hmac(sharedKey, "kifkif-key-id-v1").copyOf(KEY_ID_BYTES)

    private fun hmac(key: ByteArray, label: String): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(label.toByteArray(Charsets.US_ASCII))
        }

    private fun readFully(input: InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val n = input.read(buffer, total, buffer.size - total)
            if (n < 0) break
            total += n
        }
        return total
    }
}
