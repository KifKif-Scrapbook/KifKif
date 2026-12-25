package io.github.kifkif_scrapbook.sync

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import io.github.kifkif_scrapbook.Entry
import io.github.kifkif_scrapbook.loadEntries

class OwnSnapshot : IOException("This is this phone's own collection")
/** The other phone uses a different KifKif data format: both need the same version. */
class FormatMismatch(val theirs: Int) : IOException("Different KifKif version")
class OlderSnapshot : IOException("Older than the copy we already have")
/** This phone's collection exceeds what the other phone accepts; [userMessage] explains it. */
class CollectionTooLarge(val userMessage: String) : IOException(userMessage)

/** A received collection that passed every check, waiting to be saved. */
class StagedSnapshot(
    val entries: List<Entry>,
    val createdAt: Long,
    /** The friend's name as they set it ("" if they didn't). */
    val name: String,
    val photos: File,
    val workDir: File
) {
    fun discard() {
        workDir.deleteRecursively()
    }
}

/**
 * What one phone sends the other: its entries and their photos, in a zip,
 * encrypted with [SyncCrypto]. Received data is treated as untrusted: every
 * field, name and size is checked, and nothing replaces the friend's copy
 * unless everything passed.
 */
object Snapshot {
    private const val APP = "kifkif"
    /** 2 = several photos per item (up to MAX_PHOTOS), on any type. */
    private const val FORMAT = 2
    private const val JSON_NAME = "collection.json"
    private const val PHOTO_DIR = "photos/"

    private val KINDS = setOf("Photo", "Note", "Link", "Place", "Event")
    private val PHOTO_NAME = Regex("^[A-Za-z0-9_-]{1,64}\\.jpg$")
    private val ID = Regex("^[A-Za-z0-9_-]{1,64}$")
    private val DEVICE = Regex("^[0-9a-f]{32}$")
    private val DECO_NAME = Regex("^[a-z0-9_]{1,40}$")

    private const val MAX_ENTRIES = 5_000
    private const val MAX_JSON_BYTES = 8L * 1024 * 1024
    private const val MAX_PHOTO_BYTES = 30L * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 500L * 1024 * 1024

    /** Random id of this installation, to recognize (and refuse) our own collection. */
    fun deviceId(context: Context): String {
        val prefs = context.getSharedPreferences("kifkif_device", Context.MODE_PRIVATE)
        prefs.getString("id", null)?.takeIf { DEVICE.matches(it) }?.let { return it }
        val id = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        prefs.edit().putString("id", id).commit()
        return id
    }

    // ------------------------------------------------------------------ sending

    /** Writes this phone's collection, encrypted, to [out]. Runs on a background thread. */
    fun send(context: Context, out: OutputStream, sharedKey: ByteArray) {
        val photosRoot = File(context.filesDir, "photos").canonicalFile
        val zip = File(context.cacheDir, "sync-out-${UUID.randomUUID()}.zip")
        try {
            ZipOutputStream(zip.outputStream().buffered()).use { z ->
                val entries = loadEntries(context)
                // Check against the limits the receiving phone enforces, so we never send
                // something it will refuse, and the user gets a clear reason instead.
                if (entries.size > MAX_ENTRIES) {
                    throw CollectionTooLarge("Your collection has ${entries.size} items; syncing supports up to $MAX_ENTRIES.")
                }
                val photos = mutableMapOf<String, File>()
                val array = JSONArray()
                entries.forEach { e ->
                    val o = JSONObject()
                        .put("id", e.id).put("kind", e.kind).put("title", e.title)
                        .put("detail", e.detail).put("created", e.created)
                        .put("eventDate", e.eventDate).put("eventTime", e.eventTime)
                    // Photos (any type): only files KifKif itself stored, never anything else on the phone.
                    val names = JSONArray()
                    e.photos.take(io.github.kifkif_scrapbook.MAX_PHOTOS).forEach { path ->
                        val f = runCatching { File(path).canonicalFile }.getOrNull()
                        // Missing, unreadable or oversized photos are left out; the item is still sent.
                        if (f != null && f.isFile && f.canRead() && f.length() <= MAX_PHOTO_BYTES &&
                            f.parentFile == photosRoot && PHOTO_NAME.matches(f.name)
                        ) {
                            photos[f.name] = f
                            names.put(f.name)
                        }
                    }
                    o.put("photos", names)
                    if (e.tape.isNotEmpty()) o.put("tape", e.tape)
                    if (e.sticker.isNotEmpty()) o.put("sticker", e.sticker)
                    o.put("pos", e.pos) // the sender's arrangement (optional field)
                    if (e.folder.isNotEmpty()) o.put("folder", e.folder) // optional field, ignored by older versions
                    if (e.folder.isNotEmpty() && e.subfolder.isNotEmpty()) o.put("subfolder", e.subfolder) // optional (1.3.0+)
                    if (e.kind != "Photo") o.put("uri", e.uri) // e.g. a link's address
                    if (e.extraLinks.isNotEmpty()) o.put("links", org.json.JSONArray(e.extraLinks)) // more links (1.5.1+, optional)
                    array.put(o)
                }
                val totalPhotoBytes = photos.values.sumOf { it.length() }
                if (totalPhotoBytes > MAX_TOTAL_BYTES) {
                    throw CollectionTooLarge(
                        "Your collection is too big to sync in one go " +
                            "(${totalPhotoBytes / (1024 * 1024)} MB of photos, the limit is ${MAX_TOTAL_BYTES / (1024 * 1024)} MB). " +
                            "Removing some photos will help."
                    )
                }
                val json = JSONObject()
                    .put("app", APP).put("format", FORMAT)
                    .put("device", deviceId(context))
                    .put("name", io.github.kifkif_scrapbook.AppSettings.savedName(context))
                    .put("created", System.currentTimeMillis())
                    .put("entries", array)
                val jsonBytes = json.toString().toByteArray(Charsets.UTF_8)
                if (jsonBytes.size > MAX_JSON_BYTES) {
                    throw CollectionTooLarge("Your notes are too long to sync in one go. Shortening a few long notes will help.")
                }
                z.putNextEntry(ZipEntry(JSON_NAME))
                z.write(jsonBytes)
                z.closeEntry()
                photos.forEach { (name, file) ->
                    z.putNextEntry(ZipEntry(PHOTO_DIR + name))
                    file.inputStream().use { it.copyTo(z) }
                    z.closeEntry()
                }
            }
            zip.inputStream().buffered().use { SyncCrypto.encrypt(it, out, sharedKey) }
        } finally {
            zip.delete()
        }
    }

    // ------------------------------------------------------------------ receiving

    /**
     * Reads one encrypted collection from [input] and checks everything.
     * Returns it staged (not yet saved); throws if anything is wrong.
     */
    fun receive(context: Context, input: InputStream, sharedKey: ByteArray, finalPhotosDir: File): StagedSnapshot {
        val work = File(context.cacheDir, "sync-in-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val zip = File(work, "in.zip")
            zip.outputStream().buffered().use {
                SyncCrypto.decrypt(input, it, sharedKey, MAX_TOTAL_BYTES + MAX_JSON_BYTES)
            }
            // From here on, the data is authentic (made with our pairing key).
            val photos = File(work, "photos").apply { mkdirs() }
            var json: String? = null
            var budget = MAX_TOTAL_BYTES
            ZipInputStream(zip.inputStream().buffered()).use { z ->
                var count = 0
                while (true) {
                    val entry = z.nextEntry ?: break
                    if (++count > MAX_ENTRIES + 1) throw IOException("Too many files")
                    if (entry.isDirectory) continue
                    val name = entry.name
                    when {
                        name == JSON_NAME && json == null ->
                            json = readLimited(z, MAX_JSON_BYTES).toString(Charsets.UTF_8)
                        name.startsWith(PHOTO_DIR) && PHOTO_NAME.matches(name.removePrefix(PHOTO_DIR)) -> {
                            val target = File(photos, name.removePrefix(PHOTO_DIR))
                            if (target.exists()) throw IOException("Duplicate photo")
                            target.outputStream().use { budget -= copyLimited(z, it, minOf(MAX_PHOTO_BYTES, budget)) }
                        }
                        else -> Unit // ignore anything unexpected
                    }
                }
            }
            zip.delete()

            val o = JSONObject(json ?: throw IOException("Missing collection"))
            if (o.optString("app") != APP) throw IOException("Not a KifKif collection")
            val format = o.optInt("format", -1)
            if (format != FORMAT) throw FormatMismatch(format)
            val device = o.optString("device")
            if (!DEVICE.matches(device)) throw IOException("Bad device id")
            if (device == deviceId(context)) throw OwnSnapshot()
            val created = o.optLong("created", 0L)
            if (created <= 0L) throw IOException("Bad date")
            if (created <= FriendStore.get(context).lastCreatedAt) throw OlderSnapshot()

            val array = o.optJSONArray("entries") ?: throw IOException("Missing entries")
            if (array.length() > MAX_ENTRIES) throw IOException("Too many entries")
            val entries = (0 until array.length()).mapNotNull { i ->
                val e = array.optJSONObject(i) ?: return@mapNotNull null
                val kind = e.optString("kind")
                val id = e.optString("id")
                if (kind !in KINDS || !ID.matches(id)) return@mapNotNull null
                val uri = if (kind == "Photo") "" else e.optString("uri").take(2_000)
                // Point to our own copies of the photos, never to paths the other phone chose.
                val names = e.optJSONArray("photos")
                val entryPhotos = (0 until (names?.length() ?: 0))
                    .mapNotNull { j -> names?.optString(j) }
                    .filter { PHOTO_NAME.matches(it) && File(photos, it).isFile }
                    .distinct()
                    .take(io.github.kifkif_scrapbook.MAX_PHOTOS)
                    .map { File(finalPhotosDir, it).absolutePath }
                Entry(
                    id = id,
                    kind = kind,
                    title = e.optString("title").take(500),
                    detail = e.optString("detail").take(10_000),
                    uri = uri,
                    extraLinks = if (kind == "Link") io.github.kifkif_scrapbook.readExtraLinks(e) else emptyList(),
                    created = e.optLong("created"),
                    eventDate = e.optString("eventDate").take(20),
                    eventTime = e.optString("eventTime").take(20),
                    photos = entryPhotos,
                    // Decoration names: optional, plain names only (unknown ones just show nothing).
                    tape = e.optString("tape").takeIf { DECO_NAME.matches(it) }.orEmpty(),
                    sticker = e.optString("sticker").takeIf { DECO_NAME.matches(it) }.orEmpty(),
                    pos = e.optLong("pos", 0L).takeIf { it > 0L } ?: e.optLong("created"),
                    folder = io.github.kifkif_scrapbook.Folders.cleanName(e.optString("folder")),
                    subfolder = io.github.kifkif_scrapbook.Folders.cleanSub(e.optString("folder"), e.optString("subfolder"))
                )
            }
            // Each entry once (the Friend tab needs unique ids).
            val name = io.github.kifkif_scrapbook.AppSettings.cleanName(o.optString("name"))
            return StagedSnapshot(entries.distinctBy { it.id }, created, name, photos, work)
        } catch (e: Exception) {
            work.deleteRecursively()
            throw e
        }
    }

    private fun readLimited(input: InputStream, max: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        copyLimited(input, out, max)
        return out.toByteArray()
    }

    private fun copyLimited(input: InputStream, output: OutputStream, max: Long): Long {
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return total
            total += n
            if (total > max) throw IOException("Too large")
            output.write(buffer, 0, n)
        }
    }
}
