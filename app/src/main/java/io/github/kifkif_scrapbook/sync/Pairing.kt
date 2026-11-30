package io.github.kifkif_scrapbook.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * A pairing = one secret key shared by exactly two phones.
 *
 * One phone creates 32 random bytes and shows them as a QR code; the friend's
 * phone scans it. From then on, both phones encrypt and decrypt sync files with
 * that key, and nobody else can open them.
 */
class Pairing(
    /** The 32-byte shared secret. Never logged, never shown except as the QR code. */
    val key: ByteArray,
    /** When this phone was paired (milliseconds). */
    val since: Long
) {
    companion object {
        const val KEY_BYTES = 32
        private const val PREFIX = "kifkif:pair:1:"

        /** Base64url without padding: 32 bytes are always exactly 43 characters. */
        private val QR_FORMAT = Regex("^" + Regex.escape(PREFIX) + "([A-Za-z0-9_-]{43})$")

        fun create(): Pairing =
            Pairing(ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }, System.currentTimeMillis())

        /** What goes inside the QR code. */
        fun qrText(key: ByteArray): String =
            PREFIX + Base64.encodeToString(key, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

        /**
         * Reads a scanned QR code. Returns null for anything that isn't exactly a
         * KifKif pairing code (a random QR code, a website link, a damaged code...).
         */
        fun keyFromQr(text: String?): ByteArray? {
            val match = text?.trim()?.let { QR_FORMAT.matchEntire(it) } ?: return null
            val key = runCatching {
                Base64.decode(match.groupValues[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            }.getOrNull()
            return key?.takeIf { it.size == KEY_BYTES }
        }
    }
}

/**
 * Whether this phone is paired, as observable state: the Friend tab is only shown
 * when paired. Kept up to date by [PairingStore.save] and [PairingStore.clear].
 */
object PairingState {
    var isPaired by mutableStateOf(false)
        internal set

    /** Reads the stored pairing once, at app start. */
    fun refresh(context: Context) {
        isPaired = PairingStore(context).load() != null
    }
}

/**
 * Saves the pairing on this phone only.
 *
 * The shared key is not stored as-is: it is encrypted with a second key that lives
 * inside the Android Keystore (secure hardware on most phones) and can never be
 * read by the app. Even a copy of the app's files is useless without this phone.
 * The app also has backups disabled (allowBackup="false"), so the key never leaves.
 */
class PairingStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("kifkif_pairing", Context.MODE_PRIVATE)

    fun load(): Pairing? {
        val stored = prefs.getString(KEY_WRAPPED, null) ?: return null
        return try {
            val raw = Base64.decode(stored, Base64.NO_WRAP)
            val iv = raw.copyOfRange(0, IV_BYTES)
            val sealed = raw.copyOfRange(IV_BYTES, raw.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, wrappingKey(create = false) ?: return null, GCMParameterSpec(128, iv))
            val key = cipher.doFinal(sealed)
            if (key.size != Pairing.KEY_BYTES) return null
            Pairing(key, prefs.getLong(KEY_SINCE, 0L))
        } catch (e: Exception) {
            // Damaged or the Keystore key is gone (e.g. phone reset): treat as not paired.
            Log.w(TAG, "Stored pairing unreadable: ${e.javaClass.simpleName}")
            null
        }
    }

    fun save(pairing: Pairing) {
        require(pairing.key.size == Pairing.KEY_BYTES)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // The Keystore picks a fresh random IV itself.
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey(create = true))
        val sealed = cipher.doFinal(pairing.key)
        val iv = cipher.iv
        check(iv.size == IV_BYTES) { "Unexpected IV size" }
        // commit() so it's on disk before we tell the user "paired".
        prefs.edit()
            .putString(KEY_WRAPPED, Base64.encodeToString(iv + sealed, Base64.NO_WRAP))
            .putLong(KEY_SINCE, pairing.since)
            .commit()
        PairingState.isPaired = true
    }

    /** Unpair: forget the shared key on this phone. */
    fun clear() {
        prefs.edit().clear().commit()
        runCatching {
            KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(WRAP_ALIAS)
        }
        PairingState.isPaired = false
    }

    private fun wrappingKey(create: Boolean): SecretKey? {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(WRAP_ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val spec = KeyGenParameterSpec.Builder(
            WRAP_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
            init(spec)
            generateKey()
        }
    }

    private companion object {
        const val TAG = "KifKifPairing"
        const val KEYSTORE = "AndroidKeyStore"
        const val WRAP_ALIAS = "kifkif_pairing_wrap_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val KEY_WRAPPED = "wrapped_key"
        const val KEY_SINCE = "since"
    }
}
