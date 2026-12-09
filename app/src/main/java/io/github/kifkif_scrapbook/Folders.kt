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

/** Soft paper tints a folder tab can take (a key is stored, not the color). */
internal val FOLDER_COLORS: Map<String, Color> = linkedMapOf(
    "sky" to Color(0xFFDCE9F2), "butter" to Color(0xFFF6ECC6), "rose" to Color(0xFFF5DCE3),
    "peach" to Color(0xFFF8E0D0), "sage" to Color(0xFFE1EAD6), "lilac" to Color(0xFFE6DFF2),
    "grey" to Color(0xFFE8E5E1)
)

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
        return target to entries.map { if (it.folder == old) it.copy(folder = target) else it }
    }

    /** Removes a folder; its items stay in the collection, without a folder. */
    fun delete(context: Context, entries: List<Entry>, name: String): List<Entry> {
        save(context, all(entries) - name, hidden - name)
        return entries.map { if (it.folder == name) it.copy(folder = "") else it }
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
            color = if (selected) coral else ink.copy(alpha = if (tint != null) 0.85f else 0.7f),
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
private fun FolderRow(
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
                Text("Color", color = Color.Gray, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ColorDot(PaperCream, color.isBlank(), "No color", dashed = true) { onColor("") }
                    FOLDER_COLORS.forEach { (key, value) -> ColorDot(value, color == key, key) { onColor(key) } }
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
            .size(36.dp)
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

/** Multi-select: move the selected items to a folder, or out of their folder. */
@Composable
internal fun MoveToFolderDialog(count: Int, folders: List<String>, onMove: (String) -> Unit, onNew: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (count == 1) "Move 1 item to…" else "Move $count items to…") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                folders.forEach { name -> FolderRow(name, null, pinned = null, onClick = { onMove(name) }, onPin = null) }
                Surface(onClick = { onMove("") }, shape = RoundedCornerShape(12.dp), color = Color.Transparent, modifier = Modifier.fillMaxWidth()) {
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

/** In the add / edit window: which folder the item goes in. */
@Composable
internal fun FolderPicker(folders: List<String>, selected: String, onChange: (String) -> Unit, onNew: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Folder", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FolderPill("None", selected.isBlank()) { onChange("") }
            folders.forEach { name -> FolderPill(name, selected == name) { onChange(name) } }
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
            Icon(Icons.Outlined.Folder, contentDescription = null, tint = ink.copy(alpha = 0.55f), modifier = Modifier.size(12.dp))
        }
        Spacer(Modifier.width(4.dp))
        Text(name, fontSize = 11.sp, color = ink.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The "move to folder" button for the selection bar. */
@Composable
internal fun MoveToFolderButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(Icons.Outlined.DriveFileMove, contentDescription = "Move to folder", tint = coral)
    }
}
