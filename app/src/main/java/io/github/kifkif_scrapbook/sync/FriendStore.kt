package io.github.kifkif_scrapbook.sync

import android.content.Context
import android.util.Log
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import io.github.kifkif_scrapbook.Entry
import io.github.kifkif_scrapbook.toJson

/** The friend's collection as last received. Read-only in the app. */
data class FriendCopy(
    val entries: List<Entry>,
    /** The name the friend chose in their Settings ("" if none). */
    val name: String,
    /** When the friend's phone made this copy (their clock). */
    val createdAt: Long,
    /** When we received it (our clock). */
    val receivedAt: Long
)

/**
 * Keeps the friend's copy in its own folder (files/friend/), completely separate
 * from the user's own entries. A new copy is prepared elsewhere and then swapped in
 * whole, so the Friend tab never shows a half-received collection.
 */
class FriendStore private constructor(context: Context) {

    companion object {
        private const val TAG = "KifKifFriend"
        @Volatile private var instance: FriendStore? = null

        fun get(context: Context): FriendStore =
            instance ?: synchronized(this) {
                instance ?: FriendStore(context.applicationContext).also { instance = it }
            }
    }

    private val filesDir = context.applicationContext.filesDir
    val dir: File get() = File(filesDir, "friend")
    val photosDir: File get() = File(dir, "photos")
    private val file: File get() = File(dir, "collection.json")

    private val _data = MutableStateFlow(read())
    val data: StateFlow<FriendCopy?> = _data.asStateFlow()

    /** Ids of the friend's items not seen yet (for the "new" dot on cards and on the tab). */
    private val newPrefs = context.applicationContext.getSharedPreferences("kifkif_friend_new", Context.MODE_PRIVATE)
    private val _newIds = MutableStateFlow(newPrefs.getStringSet("ids", emptySet()).orEmpty().toSet())
    val newIds: StateFlow<Set<String>> = _newIds.asStateFlow()

    /** The Friend tab was viewed: nothing is "new" anymore. */
    fun markAllSeen() {
        if (_newIds.value.isEmpty()) return
        _newIds.value = emptySet()
        newPrefs.edit().remove("ids").apply()
    }

    /** Creation time of the copy we have, to refuse older ones. */
    val lastCreatedAt: Long get() = _data.value?.createdAt ?: 0L

    /**
     * Replaces the friend's copy with [entries] (whose photo paths already point
     * into the final photos folder) and the photos in [stagedPhotos].
     */
    /** Returns how many items are new compared with the previous copy. */
    @Synchronized
    fun replace(entries: List<Entry>, createdAt: Long, name: String, stagedPhotos: File): Int {
        val previousIds = _data.value?.entries?.map { it.id }?.toSet() ?: emptySet()
        val next = File(filesDir, "friend_next").apply { deleteRecursively() }
        val receivedAt = System.currentTimeMillis()

        // 1. Prepare the new copy completely, next to the current one (which is not touched).
        try {
            val nextPhotos = File(next, "photos").apply { mkdirs() }
            stagedPhotos.listFiles()?.forEach { photo ->
                if (!photo.renameTo(File(nextPhotos, photo.name))) photo.copyTo(File(nextPhotos, photo.name), overwrite = true)
            }
            File(next, "collection.json").writeText(encode(entries, name, createdAt, receivedAt).toString())
        } catch (e: Exception) {
            next.deleteRecursively()
            throw e
        }

        // 2. Swap: move the current copy aside, put the new one in place. If anything fails,
        //    the previous copy is put back; it is only deleted once the new one is installed.
        val old = File(filesDir, "friend_old").apply { deleteRecursively() }
        val hadPrevious = dir.exists()
        if (hadPrevious && !dir.renameTo(old)) {
            next.deleteRecursively()
            throw java.io.IOException("Could not move the previous copy aside")
        }
        if (!next.renameTo(dir)) {
            if (hadPrevious) old.renameTo(dir)
            next.deleteRecursively()
            throw java.io.IOException("Could not save friend's collection")
        }
        old.deleteRecursively()
        // Only now, with the new copy installed, the app shows it.
        _data.value = FriendCopy(entries, name, createdAt, receivedAt)

        // New = not in the previous copy. Still-unseen ones stay new; deleted ones are dropped.
        val incomingIds = entries.map { it.id }.toSet()
        val added = incomingIds - previousIds
        val stillNew = (_newIds.value + added) intersect incomingIds
        _newIds.value = stillNew
        newPrefs.edit().putStringSet("ids", stillNew).apply()
        return added.size
    }

    /** Unpair: forget the friend's collection and photos. */
    @Synchronized
    fun clear() {
        dir.deleteRecursively()
        File(filesDir, "friend_next").deleteRecursively()
        File(filesDir, "friend_old").deleteRecursively()
        _data.value = null
        _newIds.value = emptySet()
        newPrefs.edit().clear().apply()
    }

    /**
     * If the app stopped in the middle of a swap (previous copy moved aside, new one not yet
     * in place), put the previous copy back.
     */
    private fun recoverInterruptedSwap() {
        val old = File(filesDir, "friend_old")
        if (!dir.exists() && old.exists()) old.renameTo(dir)
        File(filesDir, "friend_next").takeIf { it.exists() && dir.exists() }?.deleteRecursively()
    }

    private fun read(): FriendCopy? = runCatching {
        recoverInterruptedSwap()
        if (!file.isFile) return@runCatching null
        val o = JSONObject(file.readText())
        val array = o.getJSONArray("entries")
        // Same format as the user's own items (legacy copies are migrated on read).
        val entries = (0 until array.length()).map { i -> io.github.kifkif_scrapbook.entryFromJson(array.getJSONObject(i)) }
        FriendCopy(entries, o.optString("name").take(30), o.optLong("createdAt"), o.optLong("receivedAt"))
    }.onFailure { Log.w(TAG, "Friend collection unreadable: ${it.javaClass.simpleName}") }.getOrNull()

    private fun encode(entries: List<Entry>, name: String, createdAt: Long, receivedAt: Long) = JSONObject()
        .put("name", name)
        .put("createdAt", createdAt)
        .put("receivedAt", receivedAt)
        .put("entries", JSONArray().apply { entries.forEach { put(it.toJson()) } })
}
