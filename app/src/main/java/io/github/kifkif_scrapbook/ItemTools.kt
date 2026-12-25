package io.github.kifkif_scrapbook

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ------------------------------------------------------------------ links

/** Query parameters that only track where a link was shared from; removed when saving a link. */
private val TRACKING_PARAMS = setOf(
    "fbclid", "gclid", "dclid", "msclkid", "igsh", "igshid", "si", "mc_cid", "mc_eid",
    "ref_src", "ref_url", "share_id", "feature"
)

/** Removes tracking parameters (utm_*, fbclid, si…) from a web link; other links are returned unchanged. */
fun cleanLink(raw: String): String {
    val text = raw.trim()
    val uri = runCatching { Uri.parse(text) }.getOrNull() ?: return text
    if (uri.scheme != "http" && uri.scheme != "https") return text
    val names = runCatching { uri.queryParameterNames }.getOrNull() ?: return text
    if (names.isEmpty()) return text
    val keep = names.filterNot { it.startsWith("utm_", ignoreCase = true) || it.lowercase() in TRACKING_PARAMS }
    if (keep.size == names.size) return text
    val builder = uri.buildUpon().clearQuery()
    keep.forEach { name -> uri.getQueryParameters(name).forEach { builder.appendQueryParameter(name, it) } }
    return builder.build().toString()
}

/** Most links a Link item can hold. */
const val MAX_LINKS = 10

private val URL_IN_TEXT = Regex("""https?://[^\s<>"'«»]+""", RegexOption.IGNORE_CASE)

/** Every web address in [text] (e.g. a pasted message), without trailing punctuation. */
fun extractUrls(text: String): List<String> =
    URL_IN_TEXT.findAll(text).map { it.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}') }
        .filter { it.length > 8 }.distinct().toList()

/** Links cleaned of trackers, blanks and duplicates, at most [MAX_LINKS]. */
fun cleanLinks(links: List<String>): List<String> =
    links.map { cleanLink(it) }.filter { it.isNotBlank() }.distinct().take(MAX_LINKS)

/** All of an item's links: [Entry.uri] then [Entry.extraLinks]. */
val Entry.allLinks: List<String> get() = (listOf(uri) + extraLinks).filter { it.isNotBlank() }

/** The extra links saved with an item, synced or in a backup (checked and capped). */
fun readExtraLinks(o: org.json.JSONObject): List<String> {
    val a = o.optJSONArray("links") ?: return emptyList()
    return (0 until minOf(a.length(), MAX_LINKS - 1)).map { a.optString(it).trim().take(2_000) }.filter { it.isNotBlank() }
}

/**
 * The link fields of a Link item: one per link, "+ Add a link" up to [MAX_LINKS], × to
 * remove one. Pasting text that holds web addresses keeps just the addresses, one per field.
 */
@Composable
fun LinkFields(links: List<String>, onChange: (List<String>) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        links.forEachIndexed { i, value ->
            OutlinedTextField(
                value = value,
                onValueChange = { typed ->
                    val urls = extractUrls(typed)
                    val pasted = urls.isNotEmpty() && (urls.size > 1 || urls[0] != typed.trim())
                    val next = if (pasted) {
                        (links.take(i) + urls + links.drop(i + 1)).take(MAX_LINKS)
                    } else links.toMutableList().also { it[i] = typed }
                    onChange(next)
                },
                label = { Text(if (links.size == 1) "URL" else "Link ${i + 1}") },
                singleLine = true,
                trailingIcon = if (links.size > 1) {
                    {
                        IconButton(onClick = { onChange(links.filterIndexed { j, _ -> j != i }) }) {
                            Icon(Icons.Default.Close, contentDescription = "Remove this link")
                        }
                    }
                } else null,
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (links.size < MAX_LINKS) {
            TextButton(onClick = { onChange(links + "") }) { Text("+ Add a link") }
        }
    }
}

/** A short, readable form of a link: "instagram.com › cafe_lumiere". */
fun prettyLink(raw: String): String {
    val uri = runCatching { Uri.parse(raw.trim()) }.getOrNull() ?: return raw
    val host = uri.host?.removePrefix("www.")?.removePrefix("m.") ?: return raw.take(60)
    val path = uri.pathSegments.filter { it.isNotBlank() }.take(2).joinToString(" › ")
    return if (path.isBlank()) host else "$host › ${path.take(40)}"
}

private fun isWebLink(raw: String): Boolean {
    val scheme = runCatching { Uri.parse(raw.trim()).scheme }.getOrNull()?.lowercase()
    return scheme == "http" || scheme == "https"
}

/**
 * A link shown as a tidy pill (icon + "site › page") instead of the raw address.
 * Tapping it opens web links; anything else (e.g. an address) is shown as plain text.
 */
@Composable
fun LinkPill(raw: String) {
    val context = LocalContext.current
    val web = isWebLink(raw)
    Surface(
        shape = RoundedCornerShape(50),
        color = coral.copy(alpha = 0.1f),
        modifier = if (web) Modifier.clickable {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(raw.trim()))) }
        } else Modifier
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (web) {
                Image(
                    painter = painterResource(R.drawable.icon_links_line),
                    contentDescription = null,
                    colorFilter = iconColorFilter(),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                if (web) prettyLink(raw) else raw,
                color = coral,
                fontSize = 14.sp,
                maxLines = if (web) 1 else 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

// ------------------------------------------------------------------ maps

/**
 * Opens a place in the phone's maps app: its link if it has one (a Google Maps
 * link, `geo:`…), otherwise a search for its name and address.
 */
fun openInMaps(context: Context, entry: Entry) {
    val link = entry.uri.trim()
    val scheme = runCatching { Uri.parse(link).scheme }.getOrNull()?.lowercase()
    val uri = if (scheme == "geo" || scheme == "http" || scheme == "https") Uri.parse(link)
    else Uri.parse("geo:0,0?q=" + Uri.encode(listOf(entry.title, link).filter { it.isNotBlank() }.joinToString(", ")))
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
}

// ------------------------------------------------------------------ share

/**
 * Shares an item through Android's share menu: its text (title, date, links, note) and its
 * photos, so a photo with no caption can be shared too. Photos go out as temporary,
 * read-only links (FileProvider), never as file paths.
 */
fun shareItem(context: Context, entry: Entry) {
    val text = buildString {
        if (entry.title.isNotBlank()) appendLine(entry.title)
        if (entry.kind == "Event" && entry.eventDate.isNotBlank()) {
            appendLine(formatEventDate(entry.eventDate) + if (entry.eventTime.isNotBlank()) " · ${entry.eventTime}" else "")
        }
        if (entry.kind != "Photo") entry.allLinks.forEach { appendLine(it) }
        if (entry.detail.isNotBlank()) appendLine(entry.detail)
    }.trim()
    val photos = entry.photos.mapNotNull { path ->
        runCatching {
            val file = java.io.File(path)
            if (file.isFile) androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".files", file) else null
        }.getOrNull()
    }
    if (text.isEmpty() && photos.isEmpty()) return
    val send = when {
        photos.isEmpty() -> Intent(Intent.ACTION_SEND).apply { type = "text/plain" }
        photos.size == 1 -> Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, photos[0])
        }
        else -> Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/jpeg"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(photos))
        }
    }.apply {
        if (text.isNotEmpty()) putExtra(Intent.EXTRA_TEXT, text)
        if (entry.title.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, entry.title)
        if (photos.isNotEmpty()) {
            clipData = android.content.ClipData.newRawUri("", photos[0]).also { clip ->
                photos.drop(1).forEach { clip.addItem(android.content.ClipData.Item(it)) }
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    runCatching {
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
}
