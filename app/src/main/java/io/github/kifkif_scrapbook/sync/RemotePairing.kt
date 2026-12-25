package io.github.kifkif_scrapbook.sync

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.FileProvider
import io.github.kifkif_scrapbook.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pairing from afar, through any messenger, without anything secret ever being sent.
 *
 * 1. Ello creates an **invite**: a fresh key pair; only its *public* half (and Ello's name)
 *    goes in the `.kifkifinvite` file. The private half stays on Ello's phone.
 * 2. Ella opens it and accepts: her phone makes its own key pair, combines its private half
 *    with Ello's public half (elliptic-curve Diffie-Hellman, P-256) and gets a secret that only
 *    the two phones can compute. It sends back a **reply** with her public half and name.
 * 3. Ello opens the reply, confirms ("Pair with Ella?"), and computes the same secret.
 *
 * Both phones turn that secret into the 32-byte pairing key with HKDF-SHA256, bound to the
 * invite's id and both public keys. From then on it is used exactly like a QR pairing key,
 * so sync (Wi-Fi or files) is unchanged. Someone who reads the two files learns nothing they
 * can use; only someone who swaps both files on the way could interfere (safety words,
 * compared by voice, can be added later to rule that out).
 *
 * An invite works once and expires after [INVITE_DAYS] days.
 */
object RemotePairing {
    const val EXTENSION = "kifkifinvite"
    const val INVITE_DAYS = 7
    private const val MAGIC = "kifkif-pair"
    private const val VERSION = 1
    private const val MAX_FILE = 16 * 1024
    private const val PREFS = "kifkif_remote_pairing"
    private const val WRAP_ALIAS = "kifkif_invite_wrap"
    private const val OUT_DIR = "invite_out"

    /** What a `.kifkifinvite` file holds. */
    class Message(
        val kind: Kind,
        val id: String,
        val publicKey: PublicKey,
        val publicBytes: ByteArray,
        val name: String,
        val expires: Long
    )

    enum class Kind { INVITE, REPLY }

    /** The invite this phone sent and is waiting a reply for (null = none). */
    class Pending(val id: String, val expires: Long)

    class Expired : IOException("Invite expired")
    class UnknownInvite : IOException("No matching invite")
    class AlreadyPaired : IOException("Already paired")
    class NotAnInvite : IOException("Not a KifKif invite")

    fun message(e: Throwable): String = when (e) {
        is Expired -> "This invite has expired. Ask for a new one."
        is UnknownInvite -> "This reply doesn't match an invite from this phone (maybe it was cancelled or already used)."
        is AlreadyPaired -> "You're already paired. Unpair first in Connect to pair with someone else."
        is NotAnInvite -> "This file isn't a KifKif invite."
        else -> "Couldn't read this file."
    }

    // ------------------------------------------------------------------ reading files

    /** True if [head] (the first bytes of a file) looks like an invite or reply. */
    fun looksLikeInvite(head: ByteArray): Boolean =
        String(head, Charsets.UTF_8).trimStart().startsWith("{\"$MAGIC\"")

    /** Reads an invite or reply file (small, plain JSON). Throws [NotAnInvite] or [Expired]. */
    suspend fun read(context: Context, uri: Uri): Message = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(MAX_FILE + 1)
            var total = 0
            while (total < buffer.size) {
                val n = input.read(buffer, total, buffer.size - total)
                if (n < 0) break
                total += n
            }
            if (total > MAX_FILE) throw NotAnInvite()
            buffer.copyOf(total)
        } ?: throw NotAnInvite()
        parse(String(bytes, Charsets.UTF_8))
    }

    private fun parse(text: String): Message {
        val o = runCatching { JSONObject(text) }.getOrNull() ?: throw NotAnInvite()
        if (o.optInt(MAGIC, -1) != VERSION) throw NotAnInvite()
        val kind = when (o.optString("kind")) {
            "invite" -> Kind.INVITE
            "reply" -> Kind.REPLY
            else -> throw NotAnInvite()
        }
        val id = o.optString("id").takeIf { ID_FORMAT.matches(it) } ?: throw NotAnInvite()
        val pubBytes = runCatching { b64d(o.optString("pub")) }.getOrNull() ?: throw NotAnInvite()
        val pub = decodePublic(pubBytes) ?: throw NotAnInvite()
        val name = AppSettings.cleanName(o.optString("name"))
        val expires = o.optLong("expires", 0L)
        if (kind == Kind.INVITE && expires < System.currentTimeMillis()) throw Expired()
        return Message(kind, id, pub, pubBytes, name, expires)
    }

    private val ID_FORMAT = Regex("^[A-Za-z0-9_-]{22}$")

    // ------------------------------------------------------------------ step 1: invite

    /** The invite waiting for a reply, if any (expired ones are forgotten). */
    fun pending(context: Context): Pending? {
        val p = prefs(context)
        val id = p.getString("id", null) ?: return null
        val expires = p.getLong("expires", 0L)
        if (expires < System.currentTimeMillis()) {
            cancel(context)
            return null
        }
        return Pending(id, expires)
    }

    /** Creates a new invite (replacing any previous one) and returns its file, ready to share. */
    suspend fun createInvite(context: Context): File = withContext(Dispatchers.IO) {
        if (PairingStore(context).load() != null) throw AlreadyPaired()
        val pair = newKeyPair()
        val id = b64e(ByteArray(16).also { SecureRandom().nextBytes(it) })
        val expires = System.currentTimeMillis() + INVITE_DAYS * 24L * 3600 * 1000
        prefs(context).edit()
            .putString("id", id)
            .putLong("expires", expires)
            .putString("private", b64e(wrap(pair.private.encoded)))
            .putString("public", b64e(pair.public.encoded))
            .commit()
        writeFile(context, "invite", id, pair.public.encoded, expires)
    }

    /** The current invite's file again (e.g. "Send it again"), or null if there's none. */
    suspend fun inviteFile(context: Context): File? = withContext(Dispatchers.IO) {
        val p = pending(context) ?: return@withContext null
        val pub = prefs(context).getString("public", null)?.let { b64d(it) } ?: return@withContext null
        writeFile(context, "invite", p.id, pub, p.expires)
    }

    /** Forgets the invite: a reply to it will no longer be accepted. */
    fun cancel(context: Context) {
        prefs(context).edit().clear().commit()
    }

    // ------------------------------------------------------------------ step 2: accept an invite

    /**
     * Accepts [invite] on this phone: computes and saves the pairing key, and returns the
     * reply file to send back. This phone is paired from now on; the inviter finishes when
     * opening the reply.
     */
    suspend fun accept(context: Context, invite: Message): File = withContext(Dispatchers.IO) {
        require(invite.kind == Kind.INVITE)
        if (invite.expires < System.currentTimeMillis()) throw Expired()
        val store = PairingStore(context)
        if (store.load() != null) throw AlreadyPaired()
        val mine = newKeyPair()
        val key = deriveKey(mine.private, invite.publicKey, invite.id, inviterPub = invite.publicBytes, guestPub = mine.public.encoded)
        store.save(Pairing(key, System.currentTimeMillis()))
        key.fill(0)
        writeFile(context, "reply", invite.id, mine.public.encoded, 0L)
    }

    // ------------------------------------------------------------------ step 3: finish with the reply

    /** Checks that [reply] answers this phone's invite (before asking "Pair with …?"). */
    fun checkReply(context: Context, reply: Message) {
        require(reply.kind == Kind.REPLY)
        val p = pending(context) ?: throw UnknownInvite()
        if (p.id != reply.id) throw UnknownInvite()
        if (PairingStore(context).load() != null) throw AlreadyPaired()
    }

    /** Completes the pairing with [reply]; the invite can't be used again. */
    suspend fun finish(context: Context, reply: Message) = withContext(Dispatchers.IO) {
        checkReply(context, reply)
        val p = prefs(context)
        val private = p.getString("private", null)?.let { decodePrivate(unwrap(b64d(it))) } ?: throw UnknownInvite()
        val myPub = p.getString("public", null)?.let { b64d(it) } ?: throw UnknownInvite()
        val key = deriveKey(private, reply.publicKey, reply.id, inviterPub = myPub, guestPub = reply.publicBytes)
        PairingStore(context).save(Pairing(key, System.currentTimeMillis()))
        key.fill(0)
        cancel(context) // one use
    }

    // ------------------------------------------------------------------ sharing

    fun share(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    private fun writeFile(context: Context, kind: String, id: String, pub: ByteArray, expires: Long): File {
        val name = AppSettings.savedName(context)
        val json = JSONObject()
            .put(MAGIC, VERSION)
            .put("kind", kind)
            .put("id", id)
            .put("pub", b64e(pub))
            .put("name", name)
        if (expires > 0) json.put("expires", expires)
        val dir = File(context.cacheDir, OUT_DIR).apply { deleteRecursively(); mkdirs() }
        val safeName = name.filter { it.isLetterOrDigit() }.take(20)
        val label = if (kind == "invite") "Invite" else "Reply"
        val file = File(dir, "KifKif-$label" + (if (safeName.isNotEmpty()) "-$safeName" else "") + ".$EXTENSION")
        file.writeText(json.toString(), Charsets.UTF_8)
        return file
    }

    // ------------------------------------------------------------------ crypto

    private fun newKeyPair() = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"), SecureRandom())
    }.generateKeyPair()

    /** Only P-256 public keys are accepted. */
    private fun decodePublic(bytes: ByteArray): PublicKey? = runCatching {
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(bytes)) as ECPublicKey
        key.takeIf { it.params.curve.field.fieldSize == 256 && it.params.order.bitLength() == 256 }
    }.getOrNull()

    private fun decodePrivate(bytes: ByteArray): PrivateKey =
        KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(bytes))

    /**
     * ECDH, then HKDF-SHA256 (salt = invite id, info = label + both public keys, inviter's
     * first) → 32 bytes. Both phones get the same key; it depends on this exact exchange.
     */
    private fun deriveKey(mine: PrivateKey, theirs: PublicKey, id: String, inviterPub: ByteArray, guestPub: ByteArray): ByteArray {
        val shared = KeyAgreement.getInstance("ECDH").run {
            init(mine)
            doPhase(theirs, true)
            generateSecret()
        }
        try {
            val info = "kifkif pairing v1".toByteArray() + sha256(inviterPub) + sha256(guestPub)
            return hkdf(salt = id.toByteArray(), ikm = shared, info = info, length = Pairing.KEY_BYTES)
        } finally {
            shared.fill(0)
        }
    }

    private fun hkdf(salt: ByteArray, ikm: ByteArray, info: ByteArray, length: Int): ByteArray {
        val extract = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(salt, "HmacSHA256")) }
        val prk = extract.doFinal(ikm)
        val expand = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(prk, "HmacSHA256")) }
        prk.fill(0)
        val okm = expand.doFinal(info + byteArrayOf(1)) // one block is enough for 32 bytes
        return okm.copyOf(length)
    }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)

    // The invite's private key waits on the phone wrapped by a key in the Android Keystore.

    private fun wrap(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey())
        return cipher.iv + cipher.doFinal(plain)
    }

    private fun unwrap(sealed: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(128, sealed, 0, 12))
        return cipher.doFinal(sealed, 12, sealed.size - 12)
    }

    private fun wrappingKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(WRAP_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(WRAP_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun b64e(b: ByteArray) = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    private fun b64d(s: String) = Base64.decode(s, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
}
