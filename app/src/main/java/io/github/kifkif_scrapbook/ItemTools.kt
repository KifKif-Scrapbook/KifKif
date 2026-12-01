package io.github.kifkif_scrapbook

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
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

/** Shares an item as text (title, date, link, note) through Android's share menu. */
fun shareItem(context: Context, entry: Entry) {
    val text = buildString {
        if (entry.title.isNotBlank()) appendLine(entry.title)
        if (entry.kind == "Event" && entry.eventDate.isNotBlank()) {
            appendLine(formatEventDate(entry.eventDate) + if (entry.eventTime.isNotBlank()) " · ${entry.eventTime}" else "")
        }
        if (entry.uri.isNotBlank()) appendLine(entry.uri)
        if (entry.detail.isNotBlank()) appendLine(entry.detail)
    }.trim()
    if (text.isEmpty()) return
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
        if (entry.title.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, entry.title)
    }
    runCatching { context.startActivity(Intent.createChooser(send, null)) }
}
