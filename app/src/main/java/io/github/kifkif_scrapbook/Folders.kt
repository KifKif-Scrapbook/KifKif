package io.github.kifkif_scrapbook

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOff
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import org.json.JSONArray
import org.json.JSONObject

/**
 * Colors a folder tab can take (a key is stored, not the color), in rainbow order:
 * 18 soft paper tints (dark writing), then 8 deep ones (cream writing, see [FOLDER_DEEP]).
 * Keys are kept forever, so a folder never loses its color across versions.
 */
internal val FOLDER_COLORS: Map<String, Color> = linkedMapOf(
    // Soft
    "sky" to Color(0xFFDCE9F2), "dustyblue" to Color(0xFFC9D8E8), "periwinkle" to Color(0xFFDDE2F6),
    "aqua" to Color(0xFFD6EEF0), "sage" to Color(0xFFE1EAD6), "olive" to Color(0xFFDDE0C3),
    "lemon" to Color(0xFFF8F3C4), "butter" to Color(0xFFF6ECC6), "apricot" to Color(0xFFFBE3C3),
    "peach" to Color(0xFFF8E0D0), "terracotta" to Color(0xFFF0CDBE), "blush" to Color(0xFFF9D9D9),
    "rose" to Color(0xFFF5DCE3), "mauve" to Color(0xFFEBD9E8), "lilac" to Color(0xFFE6DFF2),
    "plum" to Color(0xFFE2CFE3), "sand" to Color(0xFFEFE3D0), "grey" to Color(0xFFE8E5E1),
    // Deep
    "navy" to Color(0xFF3E5A7E), "teal" to Color(0xFF2F6E73), "forest" to Color(0xFF4E6B47),
    "mustard" to Color(0xFF8A6219), "rust" to Color(0xFFA0522D), "wine" to Color(0xFF7A3450),
    "aubergine" to Color(0xFF5B3F6E), "cocoa" to Color(0xFF6B4A3A)
)

/** Deep colors: writing on them is cream instead of ink (contrast 5:1 or more). */
internal val FOLDER_DEEP = setOf("navy", "teal", "forest", "mustard", "rust", "wine", "aubergine", "cocoa")

/** The writing color for a folder tint: cream on deep colors, ink otherwise. */
internal fun inkOn(tint: Color?): Color =
    if (tint != null && FOLDER_COLORS.any { (k, c) -> c == tint && k in FOLDER_DEEP }) PaperCream else ink

/**
 * Folders group items (e.g. "Porto" for a trip). An item is in at most one folder,
 * stored as the folder's name in [Entry.folder] ("" = no folder), so folders travel
 * with sync and backups without any extra data.
 *
 * This object keeps what lives only on this phone: the folders' order (including
 * empty folders) and which folders are hidden from the tab row.
 */
object Folders {
    const val MAX_NAME = 30
    private const val PREFS = "kifkif_folders"

    /** Folders in creation order, including empty ones. */
    var order by mutableStateOf(listOf<String>())
        private set

    /** Folders not shown as tabs (still listed under "⋯"). */
    var hidden by mutableStateOf(setOf<String>())
        private set

    /** Each folder's washi tape (a [TAPE_CHOICES] name) and color (a [FOLDER_COLORS] key). Either is optional. */
    var tapes by mutableStateOf(mapOf<String, String>())
        private set
    var colors by mutableStateOf(mapOf<String, String>())
        private set

    /** Sub-folders of each folder, in their order (empty ones included). One level only. */
    var subs by mutableStateOf(mapOf<String, List<String>>())
        private set

    /** A sub-folder name as stored ("" when there is no folder to hold it). */
    fun cleanSub(folder: String, raw: String): String =
        if (cleanName(folder).isBlank()) "" else cleanName(raw)

    /** The sub-folders of [folder]: the saved order, then ones only known from items. */
    fun subsOf(folder: String, entries: List<Entry>): List<String> {
        val known = subs[folder].orEmpty()
        val extra = entries.filter { it.folder == folder && it.subfolder.isNotBlank() && it.subfolder !in known }
            .map { it.subfolder }.distinct().sorted()
        return known + extra
    }

    /** Adds a sub-folder to [folder] (an existing name is reused, ignoring case) and returns its name. */
    fun addSub(context: Context, entries: List<Entry>, folder: String, raw: String): String? {
        val name = cleanName(raw).ifBlank { return null }
        val all = subsOf(folder, entries)
        all.firstOrNull { it.equals(name, ignoreCase = true) }?.let { existing ->
            saveSubs(context, subs + (folder to all))
            return existing
        }
        saveSubs(context, subs + (folder to all + name))
        return name
    }

    /** Renames a sub-folder and its items (onto another sub-folder's name: the two merge). */
    fun renameSub(context: Context, entries: List<Entry>, folder: String, old: String, raw: String): Pair<String, List<Entry>>? {
        val name = cleanName(raw).ifBlank { return null }
        val all = subsOf(folder, entries)
        val target = all.firstOrNull { it != old && it.equals(name, ignoreCase = true) } ?: name
        val newList = if (target in all && target != old) all - old else all.map { if (it == old) target else it }
        saveSubs(context, subs + (folder to newList.distinct()))
        moveCovers(context) { f, s -> if (f == folder && s == old) (if (target != old && coverOf(folder, target) != null) null else f to target) else f to s }
        return target to entries.map { if (it.folder == folder && it.subfolder == old) it.copy(subfolder = target) else it }
    }

    /** Removes a sub-folder; its items stay in [folder], loose. */
    fun deleteSub(context: Context, entries: List<Entry>, folder: String, name: String): List<Entry> {
        saveSubs(context, subs + (folder to subsOf(folder, entries) - name))
        moveCovers(context) { f, s -> if (f == folder && s == name) null else f to s }
        return entries.map { if (it.folder == folder && it.subfolder == name) it.copy(subfolder = "") else it }
    }

    fun subsJson(): JSONObject = JSONObject().apply { subs.forEach { (f, list) -> put(f, JSONArray(list)) } }

    /** From a backup: [replace] = exactly the backup's; otherwise new sub-folders are added. */
    fun restoreSubs(context: Context, o: JSONObject, replace: Boolean) {
        val fromBackup = o.keys().asSequence().take(500).associate { key ->
            val a = o.optJSONArray(key)
            cleanName(key) to (0 until minOf(a?.length() ?: 0, 200)).map { cleanName(a!!.optString(it)) }.filter { it.isNotBlank() }.distinct()
        }.filterKeys { it.isNotBlank() }
        saveSubs(
            context,
            if (replace) fromBackup
            else (subs.keys + fromBackup.keys).associateWith { f -> (subs[f].orEmpty() + fromBackup[f].orEmpty()).distinct() }
        )
    }

    private fun saveSubs(context: Context, newSubs: Map<String, List<String>>) {
        subs = newSubs.filterValues { it.isNotEmpty() }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("subs", subsJson().toString())
            .apply()
    }

    /** Inside a folder: also show the items of its sub-folders ("Show all"). One setting for all folders. */
    var showAll by mutableStateOf(false)
        private set

    fun setShowAll(context: Context, value: Boolean) {
        showAll = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("showAll", value).apply()
    }

    /** The photo chosen to sit on top of a sub-folder's stack, by "folder␟sub" (only on this phone). */
    var covers by mutableStateOf(mapOf<String, String>())
        private set

    private fun coverKey(folder: String, sub: String) = folder + '\u001F' + sub

    fun coverOf(folder: String, sub: String): String? = covers[coverKey(folder, sub)]

    /** null = automatic (newest photos). */
    fun setCover(context: Context, folder: String, sub: String, photo: String?) {
        saveCovers(context, if (photo == null) covers - coverKey(folder, sub) else covers + (coverKey(folder, sub) to photo))
    }

    /** Covers follow renamed / merged / deleted folders and sub-folders. */
    private fun moveCovers(context: Context, transform: (folder: String, sub: String) -> Pair<String, String>?) {
        val moved = covers.entries.mapNotNull { (key, photo) ->
            val parts = key.split('\u001F')
            if (parts.size != 2) return@mapNotNull null
            transform(parts[0], parts[1])?.let { (f, s) -> coverKey(f, s) to photo }
        }.toMap()
        if (moved != covers) saveCovers(context, moved)
    }

    private fun saveCovers(context: Context, newCovers: Map<String, String>) {
        covers = newCovers
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("covers", JSONObject(covers as Map<*, *>).toString())
            .apply()
    }

    /** The tab row of the user's own collection is folded to a single tab. */
    var folded by mutableStateOf(false)
        private set

    fun setFolded(context: Context, value: Boolean) {
        folded = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("folded", value).apply()
    }

    fun init(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        folded = p.getBoolean("folded", false)
        showAll = p.getBoolean("showAll", false)
        covers = runCatching {
            val o = JSONObject(p.getString("covers", "{}") ?: "{}")
            o.keys().asSequence().associateWith { o.optString(it) }.filterValues { it.isNotBlank() }
        }.getOrDefault(emptyMap())
        subs = runCatching {
            val o = JSONObject(p.getString("subs", "{}") ?: "{}")
            o.keys().asSequence().associate { key ->
                val a = o.optJSONArray(key)
                cleanName(key) to (0 until (a?.length() ?: 0)).map { cleanName(a!!.optString(it)) }.filter { it.isNotBlank() }.distinct()
            }.filter { it.key.isNotBlank() && it.value.isNotEmpty() }
        }.getOrDefault(emptyMap())
        order = readList(p.getString("order", "[]"))
        hidden = readList(p.getString("hidden", "[]")).toSet()
        tapes = readMap(p.getString("tapes", "{}")).filterValues { it in TAPE_CHOICES }
        colors = readMap(p.getString("colors", "{}")).filterValues { it in FOLDER_COLORS }
    }

    fun tapeRes(name: String): Int? = tapes[name]?.let { TAPE_CHOICES[it] }
    fun tint(name: String): Color? = colors[name]?.let { FOLDER_COLORS[it] }

    /** "" removes the folder's tape. */
    fun setTape(context: Context, entries: List<Entry>, name: String, tape: String) {
        save(context, all(entries), hidden, newTapes = if (tape in TAPE_CHOICES) tapes + (name to tape) else tapes - name)
    }

    /** "" removes the folder's color. */
    fun setColor(context: Context, entries: List<Entry>, name: String, color: String) {
        save(context, all(entries), hidden, newColors = if (color in FOLDER_COLORS) colors + (name to color) else colors - name)
    }

    /** A folder name as stored: one line, no control characters, at most [MAX_NAME] characters. */
    fun cleanName(raw: String): String =
        raw.filterNot { it.isISOControl() }.trim().take(MAX_NAME).trim()

    /** Every folder: the saved order, then folders only known from items (e.g. after a restore). */
    fun all(entries: List<Entry>): List<String> {
        val known = order.toSet()
        val extra = entries.map { it.folder }.filter { it.isNotBlank() && it !in known }.distinct().sorted()
        return order + extra
    }

    /** The folders shown as tabs. */
    fun tabs(all: List<String>): List<String> = all.filter { it !in hidden }

    /** Adds a folder (if new) and returns its name; an existing name is reused, ignoring case. */
    fun add(context: Context, entries: List<Entry>, raw: String): String? {
        val name = cleanName(raw).ifBlank { return null }
        all(entries).firstOrNull { it.equals(name, ignoreCase = true) }?.let { existing ->
            if (existing !in order) save(context, order + existing, hidden)
            return existing
        }
        save(context, order + name, hidden)
        return name
    }

    /** Renames a folder and its items. Renaming onto another folder's name merges the two. */
    fun rename(context: Context, entries: List<Entry>, old: String, raw: String): Pair<String, List<Entry>>? {
        val name = cleanName(raw).ifBlank { return null }
        val target = all(entries).firstOrNull { it != old && it.equals(name, ignoreCase = true) } ?: name
        val full = all(entries)
        val newOrder = if (target in full && target != old) full - old else full.map { if (it == old) target else it }
        val newHidden = if (old in hidden && target !in full) hidden - old + target else hidden - old
        save(context, newOrder.distinct(), newHidden, tapes.moveKey(old, target), colors.moveKey(old, target))
        // Sub-folders follow (merged with the target's when two folders merge).
        subs[old]?.let { moved -> saveSubs(context, (subs - old) + (target to (subs[target].orEmpty() + moved).distinct())) }
        moveCovers(context) { f, s -> if (f == old) target to s else f to s }
        return target to entries.map { if (it.folder == old) it.copy(folder = target) else it }
    }

    /** Removes a folder; its items stay in the collection, without a folder. */
    fun delete(context: Context, entries: List<Entry>, name: String): List<Entry> {
        save(context, all(entries) - name, hidden - name)
        saveSubs(context, subs - name)
        moveCovers(context) { f, s -> if (f == name) null else f to s }
        return entries.map { if (it.folder == name) it.copy(folder = "", subfolder = "") else it }
    }

    /** New folder order from the ⋯ list (folders missing from [newOrder] keep their place at the end). */
    fun reorder(context: Context, entries: List<Entry>, newOrder: List<String>) {
        val full = all(entries)
        save(context, newOrder.filter { it in full } + full.filter { it !in newOrder }, hidden)
    }

    fun setShownAsTab(context: Context, entries: List<Entry>, name: String, shown: Boolean) {
        save(context, all(entries), if (shown) hidden - name else hidden + name)
    }

    /** From a backup ("Replace"): the saved order, tapes and colors, cleaned. */
    fun restore(context: Context, names: List<String>, tapeMap: JSONObject?, colorMap: JSONObject?, hiddenNames: List<String> = emptyList()) {
        val clean = names.map(::cleanName).filter { it.isNotBlank() }.distinct()
        save(
            context, clean, hiddenNames.map(::cleanName).toSet(),
            readMap(tapeMap?.toString()).filterValues { it in TAPE_CHOICES },
            readMap(colorMap?.toString()).filterValues { it in FOLDER_COLORS }
        )
    }

    /**
     * From a backup ("Add"): new folders join the end of the order, and folders without
     * a tape or color of their own take the backup's. Nothing already set is changed.
     */
    fun merge(context: Context, names: List<String>, tapeMap: JSONObject?, colorMap: JSONObject?) {
        val clean = names.map(::cleanName).filter { it.isNotBlank() }.distinct()
        val newOrder = (order + clean.filter { it !in order }).distinct()
        val backupTapes = readMap(tapeMap?.toString()).filterValues { it in TAPE_CHOICES }
        val backupColors = readMap(colorMap?.toString()).filterValues { it in FOLDER_COLORS }
        save(context, newOrder, hidden, backupTapes + tapes, backupColors + colors)
    }

    /** For backups: folder name → tape / color. */
    fun tapesJson(): JSONObject = JSONObject(tapes as Map<*, *>)
    fun colorsJson(): JSONObject = JSONObject(colors as Map<*, *>)

    private fun save(
        context: Context,
        newOrder: List<String>,
        newHidden: Set<String>,
        newTapes: Map<String, String> = tapes,
        newColors: Map<String, String> = colors
    ) {
        order = newOrder
        hidden = newHidden.filter { it in newOrder }.toSet()
        tapes = newTapes.filterKeys { it in newOrder }
        colors = newColors.filterKeys { it in newOrder }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("order", JSONArray(order).toString())
            .putString("hidden", JSONArray(hidden.toList()).toString())
            .putString("tapes", JSONObject(tapes as Map<*, *>).toString())
            .putString("colors", JSONObject(colors as Map<*, *>).toString())
            .apply()
    }

    /** The value for [old] moves to [new], unless [new] already has one (merged folders). */
    private fun Map<String, String>.moveKey(old: String, new: String): Map<String, String> {
        val value = this[old] ?: return this
        val rest = this - old
        return if (new in rest) rest else rest + (new to value)
    }

    private fun readMap(raw: String?): Map<String, String> = runCatching {
        val o = JSONObject(raw ?: "{}")
        o.keys().asSequence().associate { cleanName(it) to o.optString(it) }.filterKeys { it.isNotBlank() }
    }.getOrDefault(emptyMap())

    private fun readList(raw: String?): List<String> = runCatching {
        val a = JSONArray(raw ?: "[]")
        (0 until a.length()).map { cleanName(a.optString(it)) }.filter { it.isNotBlank() }.distinct()
    }.getOrDefault(emptyList())
}

// ------------------------------------------------------------------ tab row

/**
 * Folder tabs above the type filters: "All", the folders shown as tabs, "⋯" (every
 * folder) and, on the user's own collection, "+" (new folder). Scrolls sideways when
 * there are many; the chosen folder is scrolled into view.
 */
@Composable
internal fun FolderTabs(
    tabs: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit,
    onMore: () -> Unit,
    onNew: (() -> Unit)?,
    onLongPress: ((String) -> Unit)?,
    /** True on the user's own collection: tabs show the tapes and colors chosen on this phone. */
    styled: Boolean = false,
    /** Folded: only the open folder's tab and ▾ show; tapping it unfolds the row. */
    folded: Boolean = false,
    onFoldedChange: (Boolean) -> Unit = {}
) {
    if (folded) {
        Row(
            Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            FolderTab(
                selected ?: "All", selected = true,
                tapeRes = if (styled && selected != null) Folders.tapeRes(selected) else null,
                tint = if (styled && selected != null) Folders.tint(selected) else null,
                onClick = { onFoldedChange(false) },
                onLongPress = null
            )
            TabIcon(Icons.Filled.ExpandMore, "Show folders", { onFoldedChange(false) })
        }
        return
    }
    // A hidden folder picked from the list still gets a tab while it is open.
    val shown = if (selected != null && selected !in tabs) tabs + selected else tabs
    val listState = rememberLazyListState()
    LaunchedEffect(selected, shown.size) {
        val index = if (selected == null) 0 else shown.indexOf(selected) + 1
        if (index >= 0) listState.animateScrollToItem(maxOf(0, index - 1))
    }
    LazyRow(
        state = listState,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Bottom,
        contentPadding = PaddingValues(end = 4.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 8.dp)
    ) {
        item(key = "all") { FolderTab("All", selected == null, onClick = { onSelect(null) }, onLongPress = null) }
        itemsIndexed(shown, key = { _, name -> "f-$name" }) { _, name ->
            FolderTab(
                name, selected == name,
                tapeRes = if (styled) Folders.tapeRes(name) else null,
                tint = if (styled) Folders.tint(name) else null,
                onClick = { onSelect(name) },
                onLongPress = onLongPress?.let { { it(name) } }
            )
        }
        item(key = "more") { TabIcon(Icons.Filled.MoreHoriz, "All folders", onMore) }
        if (onNew != null) item(key = "new") { TabIcon(Icons.Filled.Add, "New folder", onNew, dashed = true) }
        item(key = "fold") { TabIcon(Icons.Filled.ExpandLess, "Fold the folders", { onFoldedChange(true) }) }
    }
}

private val TabShape = RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp, bottomStart = 4.dp, bottomEnd = 4.dp)

/**
 * One folder tab: cream paper (or the folder's [tint]), with an optional strip of
 * washi tape ([tapeRes]) along the top edge, like a binder divider.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FolderTab(
    label: String,
    selected: Boolean,
    tapeRes: Int? = null,
    tint: Color? = null,
    onClick: () -> Unit,
    onLongPress: (() -> Unit)?
) {
    Box(
        Modifier
            .height(if (tapeRes != null) 40.dp else 36.dp)
            .clip(TabShape)
            .background(tint ?: if (selected) PaperCream else PaperCream.copy(alpha = 0.55f))
            .border(BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) coral else ink.copy(alpha = 0.15f)), TabShape)
            .combinedClickable(onClick = onClick, onLongClick = onLongPress, onLongClickLabel = if (onLongPress != null) "Folder options" else null)
    ) {
        // The tape is sized to the tab (matchParentSize), never to the drawing itself.
        if (tapeRes != null) Box(Modifier.matchParentSize()) {
            Image(
                painter = painterResource(tapeRes),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().height(8.dp)
            )
        }
        Text(
            label,
            fontFamily = handFont(),
            fontSize = 16.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            // On a deep color the writing is cream (bold when selected; the coral border marks it).
            color = when {
                tint != null && inkOn(tint) == PaperCream -> PaperCream
                selected -> coral
                else -> ink.copy(alpha = if (tint != null) 0.85f else 0.7f)
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(start = 14.dp, end = 14.dp, top = if (tapeRes != null) 7.dp else 0.dp)
                .widthIn(max = 140.dp)
        )
    }
}

@Composable
private fun TabIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit, dashed: Boolean = false) {
    Surface(
        onClick = onClick,
        shape = TabShape,
        color = if (dashed) Color.Transparent else PaperCream.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, ink.copy(alpha = if (dashed) 0.35f else 0.15f)),
        modifier = Modifier.size(width = 40.dp, height = 36.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, tint = ink.copy(alpha = 0.6f), modifier = Modifier.size(20.dp))
        }
    }
}

// ------------------------------------------------------------------ dialogs

/**
 * Every folder, with its item count: tap to open one. With [onToggleTab] (own
 * collection), a pin shows and switches whether the folder appears as a tab.
 */
@Composable
internal fun FolderListDialog(
    folders: List<String>,
    counts: Map<String, Int>,
    hidden: Set<String>,
    onPick: (String?) -> Unit,
    onToggleTab: ((String) -> Unit)?,
    onNew: (() -> Unit)?,
    onDismiss: () -> Unit,
    /** Own collection only: drag the ≡ handles to reorder (tabs follow the same order). */
    onReorder: ((List<String>) -> Unit)? = null
) {
    var query by remember { mutableStateOf("") }
    // The order while dragging; saved when the finger lifts.
    var working by remember(folders) { mutableStateOf(folders) }
    val reordering = onReorder != null && query.isBlank()
    val shown = working.filter { query.isBlank() || it.contains(query.trim(), ignoreCase = true) }
    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        val a = (from.key as? String)?.removePrefix("f-")
        val b = (to.key as? String)?.removePrefix("f-")
        val i = working.indexOf(a)
        val j = working.indexOf(b)
        if (i >= 0 && j >= 0) working = working.toMutableList().apply { add(j, removeAt(i)) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Folders") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (folders.size > 8) {
                    OutlinedTextField(value = query, onValueChange = { query = it }, placeholder = { Text("Search") }, singleLine = true)
                }
                if (onToggleTab != null) {
                    Text(
                        if (reordering) "The pin shows a folder as a tab. Drag ≡ to change the order."
                        else "The pin shows a folder as a tab.",
                        color = Color.Gray,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                LazyColumn(state = listState, modifier = Modifier.heightIn(max = 360.dp)) {
                    if (query.isBlank()) item(key = "all") {
                        FolderRow("All", null, pinned = null, onClick = { onPick(null) }, onPin = null)
                    }
                    items(shown, key = { "f-$it" }) { name ->
                        ReorderableItem(reorderState, key = "f-$name") { isDragging ->
                            FolderRow(
                                name, counts[name] ?: 0,
                                pinned = if (onToggleTab != null) name !in hidden else null,
                                onClick = { onPick(name) },
                                onPin = onToggleTab?.let { { it(name) } },
                                lifted = isDragging,
                                handle = if (reordering) Modifier.draggableHandle(onDragStopped = { onReorder?.invoke(working) }) else null
                            )
                        }
                    }
                    if (shown.isEmpty()) item(key = "none") {
                        Text("Nothing found.", color = Color.Gray, modifier = Modifier.padding(8.dp))
                    }
                }
            }
        },
        confirmButton = { if (onNew != null) TextButton(onClick = onNew) { Text("New folder") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
internal fun FolderRow(
    name: String,
    count: Int?,
    pinned: Boolean?,
    onClick: () -> Unit,
    onPin: (() -> Unit)?,
    /** True while dragged: on cream paper, slightly raised. */
    lifted: Boolean = false,
    /** The drag handle's gesture modifier (null = no handle). */
    handle: Modifier? = null
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (lifted) PaperCream else Color.Transparent,
        shadowElevation = if (lifted) 4.dp else 0.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(start = 8.dp, top = 2.dp, bottom = 2.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Folder, contentDescription = null, tint = coral, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(name, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (count != null) Text("$count", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
            if (pinned != null && onPin != null) {
                IconButton(onClick = onPin) {
                    Icon(
                        if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                        contentDescription = if (pinned) "Shown as a tab" else "Not shown as a tab",
                        tint = if (pinned) coral else Color.Gray
                    )
                }
            } else Spacer(Modifier.width(12.dp))
            if (handle != null) {
                Box(handle.size(40.dp), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.DragHandle, contentDescription = "Drag to reorder", tint = ink.copy(alpha = 0.5f))
                }
            }
        }
    }
}

/** A folder's name: for a new folder or a rename. */
@Composable
internal fun FolderNameDialog(title: String, initial: String, confirm: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(Folders.MAX_NAME) },
                label = { Text("Name") },
                singleLine = true
            )
        },
        confirmButton = {
            TextButton(onClick = { if (Folders.cleanName(name).isNotBlank()) onConfirm(name) }) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/**
 * Long-press on a tab: a live preview of the tab, rename, show/hide as a tab, its tape
 * and color (each optional, only on this phone), delete (the items stay).
 */
@Composable
internal fun FolderMenuDialog(
    name: String,
    count: Int,
    shownAsTab: Boolean,
    tape: String,
    color: String,
    onTape: (String) -> Unit,
    onColor: (String) -> Unit,
    onRename: () -> Unit,
    onToggleTab: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FolderTab(name, selected = true, tapeRes = TAPE_CHOICES[tape], tint = FOLDER_COLORS[color], onClick = {}, onLongPress = null)
                Spacer(Modifier.width(12.dp))
                Text(if (count == 1) "1 item" else "$count items", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TextButton(onClick = onRename) { Text("Rename") }
                TextButton(onClick = onToggleTab) { Text(if (shownAsTab) "Hide from tabs" else "Show as a tab") }
                Spacer(Modifier.height(4.dp))
                Text("Tape", color = Color.Gray, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ChoiceBox(tape.isBlank(), onClick = { onTape("") }) { Text("None", fontSize = 13.sp, color = ink) }
                    TAPE_CHOICES.forEach { (key, res) ->
                        ChoiceBox(tape == key, onClick = { onTape(key) }) {
                            Image(
                                painter = painterResource(res),
                                contentDescription = key.removePrefix("tape_").replace('_', ' '),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(width = 56.dp, height = 16.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("Pastel ·", color = Color.Gray, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                // Soft colors (with "no color" first), then deep ones, in rows of six.
                val soft = listOf<Pair<String, Color>?>(null) + FOLDER_COLORS.filterKeys { it !in FOLDER_DEEP }.toList()
                val deep = FOLDER_COLORS.filterKeys { it in FOLDER_DEEP }.toList()
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    (soft.chunked(6) + listOf(emptyList()) + deep.chunked(6)).forEach { row ->
                        if (row.isEmpty()) {
                            Text("Deep ·", color = Color.Gray, fontSize = 12.sp)
                        } else Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { pair ->
                                if (pair == null) ColorDot(PaperCream, color.isBlank(), "No color", dashed = true) { onColor("") }
                                else ColorDot(pair.second, color == pair.first, pair.first) { onColor(pair.first) }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text("Only on this phone.", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(4.dp))
                TextButton(onClick = onDelete) { Text("Delete folder", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}

@Composable
private fun ChoiceBox(selected: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .border(if (selected) 2.dp else 1.dp, if (selected) coral else Color.LightGray, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) { content() }
}

@Composable
private fun ColorDot(color: Color, selected: Boolean, label: String, dashed: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(color)
            .border(if (selected) 2.5.dp else 1.dp, if (selected) coral else ink.copy(alpha = if (dashed) 0.35f else 0.15f), CircleShape)
            .clickable(onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (dashed) Text("×", color = ink.copy(alpha = 0.5f), fontSize = 16.sp)
    }
}

@Composable
internal fun DeleteFolderDialog(name: String, count: Int, onDelete: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete \"$name\"?") },
        text = {
            Text(
                if (count == 0) "The folder is empty."
                else "The ${if (count == 1) "item stays" else "$count items stay"} in your collection, just without a folder."
            )
        },
        confirmButton = { TextButton(onClick = onDelete) { Text("Delete") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** A place for an item: a folder and, optionally, one of its sub-folders ("" = none). */
internal data class FolderRef(val folder: String = "", val sub: String = "") {
    val label: String get() = if (sub.isBlank()) folder else "$folder › $sub"
}

/** Every place an item can go: each folder, followed by its sub-folders. */
internal fun folderRefs(folders: List<String>, entries: List<Entry>): List<FolderRef> =
    folders.flatMap { f -> listOf(FolderRef(f)) + Folders.subsOf(f, entries).map { FolderRef(f, it) } }

/** Multi-select: move the selected items to a folder or sub-folder, or out of their folder. */
@Composable
internal fun MoveToFolderDialog(count: Int, refs: List<FolderRef>, onMove: (FolderRef) -> Unit, onNew: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (count == 1) "Move 1 item to…" else "Move $count items to…") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                refs.forEach { ref ->
                    Box(Modifier.padding(start = if (ref.sub.isBlank()) 0.dp else 20.dp)) {
                        FolderRow(if (ref.sub.isBlank()) ref.folder else ref.sub, null, pinned = null, onClick = { onMove(ref) }, onPin = null)
                    }
                }
                Surface(onClick = { onMove(FolderRef()) }, shape = RoundedCornerShape(12.dp), color = Color.Transparent, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 8.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.FolderOff, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("No folder", color = Color.Gray)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onNew) { Text("New folder") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** In the add / edit window: which folder (or "folder › sub-folder") the item goes in. */
@Composable
internal fun FolderPicker(refs: List<FolderRef>, selected: FolderRef, onChange: (FolderRef) -> Unit, onNew: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Folder", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FolderPill("None", selected.folder.isBlank()) { onChange(FolderRef()) }
            refs.forEach { ref -> FolderPill(ref.sub.ifBlank { ref.folder }, selected == ref) { onChange(ref) } }
            FolderPill("+ New", false, onNew)
        }
    }
}

@Composable
private fun FolderPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) coral.copy(alpha = 0.14f) else Color.White,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) coral else ink.copy(alpha = 0.15f)),
        modifier = Modifier.height(36.dp)
    ) {
        Box(Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
            Text(label, color = if (selected) coral else ink.copy(alpha = 0.75f), fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
        }
    }
}

/**
 * The small folder label at the bottom of a card (All view only). With [styled]
 * (own collection), it carries the folder's color and a bit of its tape.
 */
@Composable
internal fun FolderChip(name: String, styled: Boolean = false) {
    val tapeRes = if (styled) Folders.tapeRes(name) else null
    val tint = if (styled) Folders.tint(name) else null
    Row(
        Modifier
            .padding(start = 9.dp, end = 9.dp, bottom = 8.dp)
            .background(tint ?: ink.copy(alpha = 0.06f), RoundedCornerShape(8.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (tapeRes != null) {
            Image(
                painter = painterResource(tapeRes),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(width = 16.dp, height = 8.dp)
            )
        } else {
            Icon(Icons.Outlined.Folder, contentDescription = null, tint = inkOn(tint).copy(alpha = 0.6f), modifier = Modifier.size(12.dp))
        }
        Spacer(Modifier.width(4.dp))
        Text(name, fontSize = 11.sp, color = inkOn(tint).copy(alpha = if (tint != null) 0.9f else 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The "move to folder" button for the selection bar. */
@Composable
internal fun MoveToFolderButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(Icons.Outlined.DriveFileMove, contentDescription = "Move to folder", tint = coral)
    }
}

// ------------------------------------------------------------------ sub-folders

/**
 * The sub-folders of the open folder, as little stacks of polaroids (photos of their
 * own items), in a row that scrolls sideways. On the user's own collection, "+" adds
 * one and a long-press opens its menu.
 */
@Composable
internal fun SubfolderStacks(
    folder: String,
    subs: List<String>,
    entries: List<Entry>,
    tapeRes: Int?,
    onOpen: (String) -> Unit,
    onNew: (() -> Unit)?,
    onLongPress: ((String) -> Unit)?,
    /** The chosen top photo of a sub-folder (null = automatic). */
    coverOf: (String) -> String? = { null }
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        subs.forEachIndexed { index, sub ->
            val inside = entries.filter { it.folder == folder && it.subfolder == sub }.sortedByDescending { it.created }
            PolaroidStack(
                name = sub,
                items = inside,
                cover = coverOf(sub),
                tapeRes = tapeRes ?: TAPE_CHOICES.values.elementAtOrNull(index % maxOf(1, TAPE_CHOICES.size)),
                tilt = if (index % 2 == 0) -1f else 1f,
                onClick = { onOpen(sub) },
                onLongPress = onLongPress?.let { { it(sub) } }
            )
        }
        if (onNew != null) {
            Surface(
                onClick = onNew,
                shape = RoundedCornerShape(10.dp),
                color = PaperCream.copy(alpha = 0.4f),
                border = BorderStroke(1.dp, ink.copy(alpha = 0.3f)),
                modifier = Modifier.padding(top = 14.dp).size(width = 70.dp, height = 104.dp)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(Icons.Filled.Add, contentDescription = null, tint = ink.copy(alpha = 0.55f))
                    Text("Folder", fontSize = 12.sp, color = ink.copy(alpha = 0.6f))
                }
            }
        }
    }
}

/** Three fanned-out polaroids, taped together, with the name on the top one. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PolaroidStack(
    name: String,
    items: List<Entry>,
    cover: String?,
    tapeRes: Int?,
    tilt: Float,
    onClick: () -> Unit,
    onLongPress: (() -> Unit)?
) {
    // Up to three covers: the chosen one on top, then photos, then other items (blank paper).
    val coverEntry = cover?.let { c -> items.firstOrNull { c in it.photos } }
    val auto = items.filter { it.photos.isNotEmpty() } + items.filter { it.photos.isEmpty() }
    val covers = (listOfNotNull(coverEntry) + (auto - setOfNotNull(coverEntry))).take(3)
    Box(
        Modifier
            .size(width = 112.dp, height = 150.dp)
            .graphicsLayer { rotationZ = tilt }
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongPress,
                onClickLabel = "Open $name",
                onLongClickLabel = if (onLongPress != null) "Folder options" else null
            )
    ) {
        val angles = listOf(-9f, 7f, -1f)
        (0 until 3).forEach { i ->
            val entry = covers.getOrNull(2 - i) // the newest item ends on top
            Column(
                Modifier
                    .padding(start = (10 + i * 4).dp, top = (10 - i * 2).dp)
                    .size(width = 84.dp, height = 100.dp)
                    .graphicsLayer { rotationZ = angles[i] }
                    .background(Color(0xFFFFFDF8))
                    .border(0.5.dp, ink.copy(alpha = 0.12f))
                    .padding(start = 5.dp, end = 5.dp, top = 5.dp)
            ) {
                val photo = if (entry != null && entry == coverEntry) cover else entry?.photos?.firstOrNull()
                if (photo != null) {
                    PhotoSquare(photo, Modifier.fillMaxWidth().height(68.dp))
                } else {
                    Box(Modifier.fillMaxWidth().height(68.dp).background(coral.copy(alpha = 0.10f)), contentAlignment = Alignment.Center) {
                        if (entry != null) Text(entry.title.take(18), fontSize = 10.sp, color = ink.copy(alpha = 0.6f), maxLines = 2, modifier = Modifier.padding(4.dp))
                    }
                }
                if (i == 2) Text(
                    name,
                    fontFamily = handFont(),
                    fontSize = 14.sp,
                    color = ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 3.dp)
                )
            }
        }
        if (tapeRes != null) Image(
            painter = painterResource(tapeRes),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.padding(start = 34.dp).size(width = 46.dp, height = 14.dp).graphicsLayer { rotationZ = -8f }
        )
        Text(
            if (items.size == 1) "1 item" else "${items.size} items",
            fontSize = 11.sp,
            color = ink.copy(alpha = 0.6f),
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 14.dp, bottom = 4.dp)
        )
    }
}

/** Inside a sub-folder: ‹ back, then "Folder › Sub-folder". */
@Composable
internal fun SubfolderPath(folder: String, sub: String, tapeRes: Int?, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to $folder", tint = ink)
        }
        Text(
            folder,
            fontFamily = handFont(),
            fontSize = 16.sp,
            color = ink.copy(alpha = 0.6f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 120.dp).clickable(onClickLabel = "Back to $folder", onClick = onBack)
        )
        Text("  ›  ", color = ink.copy(alpha = 0.5f))
        if (tapeRes != null) {
            Image(
                painter = painterResource(tapeRes),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(width = 26.dp, height = 10.dp).graphicsLayer { rotationZ = -4f }
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(sub, fontFamily = handFont(), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The thin line under the stacks: "Loose in Porto" (items not in a sub-folder) or, with
 * "Show all" on, "Everything in Porto" (sub-folder items too).
 */
@Composable
internal fun LooseDivider(folder: String, showAll: Boolean, onShowAllChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).height(1.dp).background(ink.copy(alpha = 0.15f)))
        Text(
            if (showAll) "  Everything in $folder  " else "  Loose in $folder  ",
            fontSize = 12.sp,
            color = ink.copy(alpha = 0.55f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 200.dp)
        )
        Box(Modifier.weight(1f).height(1.dp).background(ink.copy(alpha = 0.15f)))
        Spacer(Modifier.width(8.dp))
        Text("Show all", fontSize = 12.sp, color = ink.copy(alpha = 0.6f))
        Spacer(Modifier.width(4.dp))
        androidx.compose.material3.Switch(
            checked = showAll,
            onCheckedChange = onShowAllChange,
            modifier = Modifier.graphicsLayer { scaleX = 0.75f; scaleY = 0.75f }
        )
    }
}

/** Long-press on a stack: rename or delete (the items stay in the folder, loose). */
@Composable
internal fun SubfolderMenuDialog(
    folder: String,
    sub: String,
    count: Int,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    /** null = no photos inside, so nothing to choose. */
    onChooseCover: (() -> Unit)? = null
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("$folder › $sub") },
        text = {
            Column {
                Text(if (count == 1) "1 item" else "$count items", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(6.dp))
                TextButton(onClick = onRename) { Text("Rename") }
                if (onChooseCover != null) TextButton(onClick = onChooseCover) { Text("Choose cover") }
                TextButton(onClick = onDelete) { Text("Delete folder", color = MaterialTheme.colorScheme.error) }
                Text("Deleting keeps the items in $folder.", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

/** "Choose cover": every photo in the sub-folder; the chosen one sits on top of its stack. */
@Composable
internal fun CoverPickerDialog(sub: String, photos: List<String>, current: String?, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cover of $sub") },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                photos.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { path ->
                            PhotoSquare(
                                path,
                                Modifier
                                    .size(76.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .border(if (path == current) 3.dp else 0.dp, if (path == current) coral else Color.Transparent, RoundedCornerShape(8.dp))
                                    .clickable(onClickLabel = "Use as cover") { onPick(path) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(null) }) { Text("Automatic") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** In an item's details: which folder (or "Folder › Sub-folder") it is in. With [styled], the folder's tape and color. */
@Composable
internal fun FolderLine(entry: Entry, styled: Boolean) {
    if (entry.folder.isBlank()) return
    val tapeRes = if (styled) Folders.tapeRes(entry.folder) else null
    val tint = if (styled) Folders.tint(entry.folder) else null
    Row(
        Modifier
            .background(tint ?: ink.copy(alpha = 0.06f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (tapeRes != null) {
            Image(
                painter = painterResource(tapeRes),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(width = 20.dp, height = 9.dp)
            )
        } else {
            Icon(Icons.Outlined.Folder, contentDescription = null, tint = inkOn(tint).copy(alpha = 0.6f), modifier = Modifier.size(14.dp))
        }
        Spacer(Modifier.width(6.dp))
        Text(
            if (entry.subfolder.isBlank()) entry.folder else "${entry.folder} › ${entry.subfolder}",
            fontSize = 13.sp,
            color = inkOn(tint).copy(alpha = if (tint != null) 0.9f else 0.75f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** With 2+ photos on a new Photo item: one polaroid per photo, or one post with them all. */
@Composable
internal fun ImportChoice(count: Int, onePerPhoto: Boolean, onChange: (Boolean) -> Unit) {
    val forced = count > MAX_PHOTOS
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FolderPill("One polaroid each", onePerPhoto || forced) { onChange(true) }
            if (!forced) FolderPill("All in one post", !onePerPhoto) { onChange(false) }
        }
        Text(
            if (forced) "More than $MAX_PHOTOS photos: each one becomes its own polaroid."
            else if (onePerPhoto) "$count polaroids, each with its own decoration."
            else "One post with $count photos.",
            color = Color.Gray,
            fontSize = 12.sp
        )
    }
}
