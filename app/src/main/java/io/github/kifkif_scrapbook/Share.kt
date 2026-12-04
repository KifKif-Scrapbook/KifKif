package io.github.kifkif_scrapbook

import android.content.Intent
import android.net.Uri
import android.os.Build

/** What another app shared with KifKif (from Android's share menu). Untrusted. */
data class SharedContent(
    val text: String,
    val subject: String,
    /** Shared images: only content:// addresses, at most [MAX_PHOTOS]... plus how many were sent in total. */
    val images: List<Uri>,
    val imageCount: Int
)

/** What KifKif guessed from shared content, to pre-fill the add window. */
data class ShareDraft(
    val kind: String,
    val title: String,
    val link: String,
    val detail: String,
    /** Shown in the add window, e.g. "Looks like a place from Google Maps." */
    val hint: String
)

object Share {
    private const val MAX_TEXT = 5_000
    private val URL = Regex("""(https?://[^\s<>"]+|geo:[^\s<>"]+)""", RegexOption.IGNORE_CASE)

    /** True if [intent] is something shared with KifKif. */
    fun isShare(intent: Intent?): Boolean =
        (intent?.action == Intent.ACTION_SEND || intent?.action == Intent.ACTION_SEND_MULTIPLE) && syncFileUri(intent) == null

    /**
     * A sync file from the friend: a file opened with KifKif, or shared to it as a generic
     * file. Returns its address, or null for anything else (text, links, photos).
     */
    fun syncFileUri(intent: Intent?): Uri? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.takeIf { it.scheme == "content" }
            Intent.ACTION_SEND -> if (intent.type == "application/octet-stream") parcelable(intent)?.takeIf { it.scheme == "content" } else null
            else -> null
        }
    }

    /** Reads a share intent, keeping only what KifKif can safely use. */
    fun read(intent: Intent): SharedContent {
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty().take(MAX_TEXT)
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty().take(300)
        val streams: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND_MULTIPLE -> parcelableList(intent)
            else -> listOfNotNull(parcelable(intent))
        }
        // Only real shared files (content://). Never file:// paths, which could point
        // inside KifKif's own private folder.
        val images = streams.filter { it.scheme == "content" }
        return SharedContent(text, subject, images.take(MAX_PHOTOS), images.size)
    }

    /** Guesses the type of item: Place for map links, Link for other web links, else Note. */
    fun guess(content: SharedContent): ShareDraft {
        val text = content.text.trim()
        val url = URL.find(text)?.value?.trimEnd('.', ',', ';', ':', ')', ']', '}', '!', '?', '\'', '"').orEmpty()
        // The text without the link, split into tidy lines.
        val lines = text.replace(url, " ").lines().map { it.trim() }.filter { it.isNotEmpty() }
        val subject = content.subject.trim()

        if (content.images.isNotEmpty()) {
            return ShareDraft(
                kind = "Photo",
                title = subject.take(80),
                link = "",
                detail = text.take(2_000),
                hint = if (content.imageCount > MAX_PHOTOS)
                    "Only $MAX_PHOTOS photos per item: kept the first $MAX_PHOTOS."
                else "Shared photo" + (if (content.images.size > 1) "s" else "") + "."
            )
        }

        if (url.isNotEmpty() && isMapLink(url)) {
            // Google Maps shares "Name \n Address \n link" (sometimes only the link).
            val name = lines.firstOrNull() ?: subject
            return ShareDraft(
                kind = "Place",
                title = name.take(80),
                link = url.take(2_000),
                detail = lines.drop(1).joinToString("\n").take(2_000),
                hint = "Looks like a place from a map app."
            )
        }

        if (url.isNotEmpty()) {
            val title = subject.ifBlank { lines.firstOrNull().orEmpty() }.ifBlank { hostOf(url) }
            val rest = lines.filter { it != title }
            return ShareDraft(
                kind = "Link",
                title = title.take(80),
                link = url.take(2_000),
                detail = rest.joinToString("\n").take(2_000),
                hint = "Looks like a link."
            )
        }

        // Plain text: first line as title, the rest as the note.
        val first = lines.firstOrNull().orEmpty().ifBlank { subject }
        val title = if (first.length > 60) first.take(57).trimEnd() + "…" else first
        val detail = if (first.length > 60) text else lines.drop(1).joinToString("\n")
        return ShareDraft(
            kind = "Note",
            title = title,
            link = "",
            detail = detail.take(2_000),
            hint = "Saved as a note."
        )
    }

    private fun isMapLink(url: String): Boolean {
        val lower = url.lowercase()
        if (lower.startsWith("geo:")) return true
        val host = hostOf(url)
        return host == "maps.app.goo.gl" ||
            host.startsWith("maps.google.") ||
            (host == "goo.gl" && lower.contains("/maps")) ||
            (host.contains("google.") && lower.contains("/maps")) ||
            host == "maps.apple.com" ||
            host.endsWith("openstreetmap.org") || host == "osm.org" ||
            host == "waze.com" || host.endsWith(".waze.com")
    }

    private fun hostOf(url: String): String =
        runCatching { Uri.parse(url).host?.lowercase()?.removePrefix("www.") }.getOrNull().orEmpty()

    @Suppress("DEPRECATION")
    private fun parcelable(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri

    @Suppress("DEPRECATION")
    private fun parcelableList(intent: Intent): List<Uri> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
}
