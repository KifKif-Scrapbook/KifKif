package io.github.kifkif_scrapbook

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.LocalDate
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** The chosen file isn't a KifKif backup (or comes from a newer, incompatible version). */
class NotABackup : IOException("Not a KifKif backup")

/** A backup that was read and checked, ready to be restored. */
class BackupContents(
    val entries: List<Entry>,
    /** Photo file names of each entry are resolved against [photosDir] when restoring. */
    val photosDir: File,
    val settings: JSONObject?,
    val polaroidPhoto: File?,
    val createdAt: Long,
    private val workDir: File
) {
    fun discard() {
        workDir.deleteRecursively()
    }
}

/**
 * Backup of the user's own collection in one file: a zip with `backup.json`
 * (items + settings), `photos/` and the Connect polaroid photo.
 *
 * Never included: the pairing key (pair again after restoring) and the friend's
 * collection (it comes back with the next sync). The file is not encrypted.
 *
 * A backup file is untrusted input: names, sizes and fields are checked exactly
 * like data received from the other phone.
 */
object Backup {
    private const val APP = "kifkif"
    private const val TYPE = "backup"
    private const val FORMAT = 1
    private const val JSON_NAME = "backup.json"
    private const val PHOTO_DIR = "photos/"
    private const val POLAROID_DIR = "polaroid/"

    private val KINDS = setOf("Photo", "Note", "Link", "Place", "Event")
    private val PHOTO_NAME = Regex("^[A-Za-z0-9_-]{1,64}\\.jpg$")
    private val ID = Regex("^[A-Za-z0-9_-]{1,64}$")
    private val DECO_NAME = Regex("^[a-z0-9_]{1,40}$")

    private const val MAX_ENTRIES = 10_000
    private const val MAX_JSON_BYTES = 16L * 1024 * 1024
    private const val MAX_PHOTO_BYTES = 30L * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 1024L * 1024 * 1024

    fun suggestedFileName(): String = "KifKif-backup-${LocalDate.now()}.kifkif"

    // ------------------------------------------------------------------ export

    /** Writes the backup to [target] (chosen by the user). Returns the number of items saved. */
    suspend fun export(context: Context, target: Uri): Int = withContext(Dispatchers.IO) {
        val entries = loadEntries(context)
        val photosRoot = File(context.filesDir, "photos").canonicalFile
        val out = context.contentResolver.openOutputStream(target, "w") ?: throw IOException("Can't write the file")
        ZipOutputStream(out.buffered()).use { zip ->
            val photos = mutableMapOf<String, File>()
            val items = JSONArray()
            entries.forEach { e ->
                val names = JSONArray()
                e.photos.forEach { path ->
                    val f = runCatching { File(path).canonicalFile }.getOrNull()
                    if (f != null && f.isFile && f.parentFile == photosRoot && PHOTO_NAME.matches(f.name)) {
                        photos[f.name] = f
                        names.put(f.name)
                    }
                }
                // Same fields as on the phone, with photo file names instead of full paths.
                items.put(e.toJson().put("photos", names))
            }

            val polaroid = AppSettings.polaroidPhoto.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.isFile }
            val settings = JSONObject()
                .put("name", AppSettings.myName)
                .put("background", AppSettings.background)
                .put("font", AppSettings.font)
                .put("polaroidCaption", AppSettings.polaroidCaption)
                .put("folders", JSONArray(Folders.order)) // folder order, empty folders included
                .put("folderTapes", Folders.tapesJson())
                .put("folderColors", Folders.colorsJson())
                .put("folderHidden", JSONArray(Folders.hidden.toList())) // folders not shown as tabs
                .put("subfolders", Folders.subsJson()) // sub-folder order per folder, empty ones included
                .put("decorations", AppSettings.decorationsJson()) // per-type automatic decorations
            if (polaroid != null && PHOTO_NAME.matches(polaroid.name)) settings.put("polaroidPhoto", polaroid.name)

            val json = JSONObject()
                .put("app", APP).put("type", TYPE).put("format", FORMAT)
                .put("created", System.currentTimeMillis())
                .put("entries", items)
                .put("settings", settings)
            zip.putNextEntry(ZipEntry(JSON_NAME))
            zip.write(json.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            photos.forEach { (name, file) -> zip.addFile(PHOTO_DIR + name, file) }
            if (polaroid != null && PHOTO_NAME.matches(polaroid.name)) zip.addFile(POLAROID_DIR + polaroid.name, polaroid)
        }
        entries.size
    }

    private fun ZipOutputStream.addFile(name: String, file: File) {
        putNextEntry(ZipEntry(name))
        file.inputStream().use { it.copyTo(this) }
        closeEntry()
    }

    // ------------------------------------------------------------------ import

    /** Reads and checks the backup at [source]. Nothing is changed yet; see [restore]. */
    suspend fun read(context: Context, source: Uri): BackupContents = withContext(Dispatchers.IO) {
        val work = File(context.cacheDir, "backup-in-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val photos = File(work, "photos").apply { mkdirs() }
            var polaroid: File? = null
            var json: String? = null
            var budget = MAX_TOTAL_BYTES
            val input = context.contentResolver.openInputStream(source) ?: throw IOException("Can't read the file")
            ZipInputStream(input.buffered()).use { z ->
                var count = 0
                while (true) {
                    val entry = runCatching { z.nextEntry }.getOrElse { throw NotABackup() } ?: break
                    if (++count > MAX_ENTRIES * 4) throw NotABackup()
                    if (entry.isDirectory) continue
                    val name = entry.name
                    when {
                        name == JSON_NAME && json == null ->
                            json = readLimited(z, MAX_JSON_BYTES).toString(Charsets.UTF_8)
                        name.startsWith(PHOTO_DIR) && PHOTO_NAME.matches(name.removePrefix(PHOTO_DIR)) -> {
                            val target = File(photos, name.removePrefix(PHOTO_DIR))
                            if (!target.exists()) target.outputStream().use { budget -= copyLimited(z, it, minOf(MAX_PHOTO_BYTES, budget)) }
                        }
                        name.startsWith(POLAROID_DIR) && PHOTO_NAME.matches(name.removePrefix(POLAROID_DIR)) && polaroid == null -> {
                            val target = File(work, "polaroid.jpg")
                            target.outputStream().use { budget -= copyLimited(z, it, minOf(MAX_PHOTO_BYTES, budget)) }
                            polaroid = target
                        }
                        else -> Unit // anything else is ignored
                    }
                }
            }

            val o = runCatching { JSONObject(json ?: throw NotABackup()) }.getOrElse { throw NotABackup() }
            if (o.optString("app") != APP || o.optString("type") != TYPE || o.optInt("format", -1) != FORMAT) throw NotABackup()
            val array = o.optJSONArray("entries") ?: throw NotABackup()
            if (array.length() > MAX_ENTRIES) throw NotABackup()

            val entries = (0 until array.length()).mapNotNull { i ->
                val e = array.optJSONObject(i) ?: return@mapNotNull null
                val kind = e.optString("kind")
                val id = e.optString("id")
                if (kind !in KINDS || !ID.matches(id)) return@mapNotNull null
                val names = e.optJSONArray("photos")
                val entryPhotos = (0 until (names?.length() ?: 0))
                    .mapNotNull { j -> names?.optString(j) }
                    .filter { PHOTO_NAME.matches(it) && File(photos, it).isFile }
                    .distinct()
                    .take(MAX_PHOTOS)
                Entry(
                    id = id,
                    kind = kind,
                    title = e.optString("title").take(500),
                    detail = e.optString("detail").take(10_000),
                    uri = e.optString("uri").take(2_000),
                    extraLinks = if (e.optString("kind") == "Link") readExtraLinks(e) else emptyList(),
                    created = e.optLong("created"),
                    eventDate = e.optString("eventDate").take(20),
                    eventTime = e.optString("eventTime").take(20),
                    photos = entryPhotos, // file names for now, real paths on restore
                    tape = e.optString("tape").takeIf { DECO_NAME.matches(it) }.orEmpty(),
                    sticker = e.optString("sticker").takeIf { DECO_NAME.matches(it) }.orEmpty(),
                    pos = e.optLong("pos", 0L).takeIf { it > 0L } ?: e.optLong("created"),
                    folder = Folders.cleanName(e.optString("folder")),
                    subfolder = Folders.cleanSub(e.optString("folder"), e.optString("subfolder")),
                    reminder = e.optInt("reminder", Reminders.NONE).takeIf { Reminders.isValid(it) } ?: Reminders.NONE
                )
            }.distinctBy { it.id }

            BackupContents(
                entries = entries,
                photosDir = photos,
                settings = o.optJSONObject("settings"),
                polaroidPhoto = polaroid,
                createdAt = o.optLong("created"),
                workDir = work
            )
        } catch (e: Exception) {
            work.deleteRecursively()
            throw e
        }
    }

    /**
     * Restores a checked backup. [replace] = the collection becomes exactly the backup's
     * (and settings are restored too); otherwise the backup's items are added to the current
     * collection, skipping items that already exist. Returns the number of items added.
     * Copies files on a background thread; call from the main thread.
     */
    suspend fun restore(context: Context, contents: BackupContents, replace: Boolean): Int {
        val current = loadEntries(context)
        val currentIds = current.map { it.id }.toSet()
        val toRestore = if (replace) contents.entries else contents.entries.filter { it.id !in currentIds }

        val restored = withContext(Dispatchers.IO) {
            // Photos get new file names, so they never overwrite the photos already on the phone.
            val photosDir = File(context.filesDir, "photos").apply { mkdirs() }
            val copied = mutableMapOf<String, String>()
            toRestore.map { e ->
                e.copy(photos = e.photos.mapNotNull { name ->
                    copied.getOrPut(name) {
                        val target = File(photosDir, "${UUID.randomUUID()}.jpg")
                        File(contents.photosDir, name).copyTo(target)
                        target.absolutePath
                    }
                })
            }
        }
        saveEntries(context, if (replace) restored else current + restored)

        if (replace) restoreSettings(context, contents)
        else contents.settings?.let { s ->
            // "Add": the settings stay as they are, but folders arriving with the items keep their look.
            Folders.merge(
                context,
                s.optJSONArray("folders")?.let { a -> (0 until minOf(a.length(), 500)).map { a.optString(it) } }.orEmpty(),
                s.optJSONObject("folderTapes"),
                s.optJSONObject("folderColors")
            )
            s.optJSONObject("subfolders")?.let { Folders.restoreSubs(context, it, replace = false) }
        }
        withContext(Dispatchers.IO) { contents.discard() }
        return restored.size
    }

    /** Name, background, font, polaroid, folders and decorations, as in the backup (only values this version knows). */
    private suspend fun restoreSettings(context: Context, contents: BackupContents) {
        val s = contents.settings ?: return
        s.optString("name").let { AppSettings.chooseName(it) }
        s.optString("background").takeIf { key -> BACKGROUNDS.any { it.key == key } }?.let { AppSettings.chooseBackground(it) }
        AppSettings.renamedFont(s.optString("font")).takeIf { file -> AppSettings.availableFonts(context).any { it.file == file } }
            ?.let { AppSettings.chooseFont(it) }
        AppSettings.choosePolaroidCaption(s.optString("polaroidCaption"))
        s.optJSONArray("folders")?.let { a ->
            Folders.restore(
                context,
                (0 until minOf(a.length(), 500)).map { a.optString(it) },
                s.optJSONObject("folderTapes"),
                s.optJSONObject("folderColors"),
                s.optJSONArray("folderHidden")?.let { h -> (0 until minOf(h.length(), 500)).map { h.optString(it) } }.orEmpty()
            )
        }
        s.optJSONObject("subfolders")?.let { Folders.restoreSubs(context, it, replace = true) }
        s.optJSONObject("decorations")?.let { AppSettings.restoreDecorations(it) }
        val photo = contents.polaroidPhoto
        if (photo != null && photo.isFile) {
            val target = withContext(Dispatchers.IO) {
                File(File(context.filesDir, "polaroid").apply { mkdirs() }, "${UUID.randomUUID()}.jpg")
                    .also { photo.copyTo(it) }
            }
            AppSettings.choosePolaroidPhoto(target.absolutePath)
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
