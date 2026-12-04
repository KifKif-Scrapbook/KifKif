package io.github.kifkif_scrapbook.sync

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import io.github.kifkif_scrapbook.AppSettings
import java.io.File
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** No pairing on this phone: a sync file can't be created or opened. */
class NotPaired : IOException("Not paired")

/**
 * Sync from afar: the same encrypted snapshot as Wi-Fi sync, written to a file the user
 * sends through any app (messenger, email, cloud drive). Only the paired phone can open it,
 * and it goes through exactly the same checks as a Wi-Fi sync (pairing key, integrity,
 * newer than the current copy, not this phone's own collection).
 */
object SyncFile {
    private const val EXTENSION = "kifkifsync"
    private const val OUT_DIR = "sync_out"

    /** Creates the encrypted file with this phone's collection. Background thread. */
    suspend fun create(context: Context): File = withContext(Dispatchers.IO) {
        val key = PairingStore(context).load()?.key ?: throw NotPaired()
        // Only the latest file is kept: older ones are removed first.
        val dir = File(context.cacheDir, OUT_DIR).apply { deleteRecursively(); mkdirs() }
        val name = AppSettings.savedName(context).filter { it.isLetterOrDigit() }.take(20)
        val file = File(dir, "KifKif" + (if (name.isNotEmpty()) "-$name" else "") + "-${LocalDate.now()}.$EXTENSION")
        try {
            file.outputStream().buffered().use { Snapshot.send(context, it, key) }
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        file
    }

    /** Opens Android's share menu to send [file]. */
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

    /**
     * Opens a sync file received from the friend and installs it as their collection.
     * Returns how many items are new. Throws [NotPaired], [NotForThisPairing],
     * [OlderSnapshot], [OwnSnapshot], [FormatMismatch] or another IOException.
     */
    suspend fun open(context: Context, uri: Uri): Int = withContext(Dispatchers.IO) {
        val key = PairingStore(context).load()?.key ?: throw NotPaired()
        val store = FriendStore.get(context)
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Can't read the file")
        val staged = input.buffered().use { Snapshot.receive(context, it, key, store.photosDir) }
        try {
            store.replace(staged.entries, staged.createdAt, staged.name, staged.photos)
        } finally {
            staged.discard()
        }
    }

    /** A short, friendly explanation of why a sync file couldn't be sent or opened. */
    fun message(e: Throwable): String = when (e) {
        is NotPaired -> "Pair with your friend first."
        is NotForThisPairing -> "This file isn't from your paired friend (or isn't a KifKif sync file)."
        is OlderSnapshot -> "You already have this collection or a newer one."
        is OwnSnapshot -> "This is your own collection."
        is FormatMismatch -> "This file comes from another KifKif version. Update KifKif on both phones."
        is CollectionTooLarge -> e.userMessage
        else -> "Couldn't open this file."
    }
}
