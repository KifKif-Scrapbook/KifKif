package io.github.kifkif_scrapbook

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.net.Uri
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import android.os.SystemClock
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridItemScope
import androidx.compose.ui.draw.scale
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyStaggeredGridState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ------------------------------------------------------------------ look & feel

internal val PaperCream = Color(0xFFFBF4E8)
private val InkSoft = Color(0xFF4A4458)

/** The filters shown above the collection, with their hand-drawn icons. */
enum class Shelf(val label: String, val kind: String?, val icon: Int) {
    All("All", null, R.drawable.icon_all_line),
    Photos("Photos", "Photo", R.drawable.icon_photos_line),
    Places("Places", "Place", R.drawable.icon_places_line),
    Links("Links", "Link", R.drawable.icon_links_line),
    Notes("Notes", "Note", R.drawable.icon_notes_line),
    Events("Events", "Event", R.drawable.icon_events_line)
}

// ------------------------------------------------------------------ the collection screen

/**
 * One scrapbook view, used for both the user's collection and the friend's.
 * Tiles filter by type; "Events" shows the calendar; everything else is a
 * staggered wall of paper cards, newest first.
 */
@Composable
internal fun CollectionView(
    entries: List<Entry>,
    shelf: Shelf,
    onShelfChange: (Shelf) -> Unit,
    caption: String,
    emptyTitle: String,
    emptyText: String,
    onSelect: (Entry) -> Unit,
    onLongPress: (Entry) -> Unit,
    /** Ids to mark as new with a small dot (the friend's unseen items). */
    newIds: Set<String> = emptySet(),
    /** Ids selected in multi-select mode (border + check mark). */
    selectedIds: Set<String> = emptySet(),
    calendarDate: LocalDate,
    onCalendarDateChange: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Arranging (the user's own collection only; null = read-only): long-press and move a
     * card to drag it within its type. [onMove] is called while dragging, [onMoveDone] on drop.
     * A long-press released without moving calls [onLongPress] (multi-select) instead.
     */
    onMove: ((fromId: String, toId: String) -> Unit)? = null,
    onMoveDone: () -> Unit = {},
    /** False while selecting: dragging is paused so the two gestures never mix. */
    dragEnabled: Boolean = true,
    /** Every folder of this collection (no folders: no tab row). */
    folders: List<String> = emptyList(),
    /** The folders shown as tabs (the others are under "⋯"). */
    tabFolders: List<String> = folders,
    /** The open folder (null = everything). */
    folder: String? = null,
    onFolderChange: (String?) -> Unit = {},
    /** Own collection only (null = read-only): new folder, long-press menu, tab pins. */
    onNewFolder: (() -> Unit)? = null,
    onFolderLongPress: ((String) -> Unit)? = null,
    onToggleFolderTab: ((String) -> Unit)? = null,
    /** Own collection: the folders' new order from the ⋯ list. */
    onReorderFolders: ((List<String>) -> Unit)? = null,
    /** The folder tab row folded to one tab (see [FolderTabs]). */
    foldersFolded: Boolean = false,
    onFoldersFoldedChange: (Boolean) -> Unit = {},
    /** The open sub-folder of [folder] (null = the folder itself, with its stacks). */
    subfolder: String? = null,
    onSubfolderChange: (String?) -> Unit = {},
    /** Own collection only: new sub-folder in the open folder, and a stack's menu. */
    onNewSubfolder: (() -> Unit)? = null,
    onSubfolderLongPress: ((String) -> Unit)? = null,
    /** The sub-folders of a folder (default: from the items alone, as on the friend's collection). */
    subfoldersOf: ((String) -> List<String>)? = null,
    /** Inside a folder: also show its sub-folders' items ("Show all"). */
    showAllInFolder: Boolean = false,
    onShowAllInFolderChange: (Boolean) -> Unit = {},
    /** The chosen top photo of a sub-folder's stack (own collection). */
    coverOf: (folder: String, sub: String) -> String? = { _, _ -> null },
    /** Search words (blank = no search): shows matching items from every folder and type. */
    search: String = ""
) {
    val hand = handFont()
    // Photo shapes known up front, so cards keep their height (and column) while scrolling.
    rememberPhotoShapes(entries)
    // Which sections are folded: on the All tab, all of them at first (a clean, closed look);
    // inside a folder or sub-folder, all open. Each keeps its own state while the app is open.
    val collapsedAll = remember { mutableStateListOf<Shelf>().apply { addAll(Shelf.values().filter { it.kind != null }) } }
    val collapsedInFolder = remember { mutableStateListOf<Shelf>() }
    val collapsed = if (folder == null) collapsedAll else collapsedInFolder
    // When a new item appears, scroll back to the top so it is visible, and open its section.
    val gridState = rememberLazyStaggeredGridState()
    val newest = entries.maxByOrNull { it.created }
    val newestId = newest?.id
    var seenNewestId by remember { mutableStateOf(newestId) }
    LaunchedEffect(newestId) {
        if (newestId != null && newestId != seenNewestId) {
            Shelf.values().firstOrNull { it.kind == newest?.kind }?.let { collapsed.remove(it) }
            gridState.animateScrollToItem(0)
        }
        seenNewestId = newestId
    }
    var showFolderList by remember { mutableStateOf(false) }
    if (search.isNotBlank()) {
        SearchResults(entries, search, newIds, selectedIds, onSelect, onLongPress, onNewFolder != null, modifier)
        return
    }
    Column(modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        if (folders.isNotEmpty()) {
            FolderTabs(
                tabs = tabFolders,
                selected = folder,
                onSelect = { onFolderChange(it); onSubfolderChange(null) },
                onMore = { showFolderList = true },
                onNew = onNewFolder,
                onLongPress = onFolderLongPress,
                styled = onNewFolder != null,
                folded = foldersFolded,
                onFoldedChange = onFoldersFoldedChange
            )
        }
        ShelfPills(shelf, onShelfChange)
        if (caption.isNotBlank()) {
            Text(
                caption,
                color = InkSoft.copy(alpha = 0.7f),
                fontFamily = hand,
                fontSize = 14.sp,
                modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
            )
        }

        // The open folder applies to every view, the calendar included.
        val inFolder = if (folder == null) entries else entries.filter { it.folder == folder }
        val subs = when {
            folder == null -> emptyList()
            subfoldersOf != null -> subfoldersOf(folder)
            else -> entries.filter { it.folder == folder && it.subfolder.isNotBlank() }.map { it.subfolder }.distinct().sorted()
        }
        // Inside a folder: its loose items, with its sub-folders as stacks above; inside a sub-folder: its items.
        val inPlace = when {
            folder == null -> inFolder
            subfolder != null -> inFolder.filter { it.subfolder == subfolder }
            showAllInFolder -> inFolder
            else -> inFolder.filter { it.subfolder.isBlank() }
        }
        val showStacks = folder != null && subfolder == null && shelf != Shelf.Events && subs.isNotEmpty()
        val folderTape = if (folder != null && onNewFolder != null) Folders.tapeRes(folder) else null
        androidx.activity.compose.BackHandler(enabled = subfolder != null) { onSubfolderChange(null) }
        if (folder != null && subfolder != null) {
            SubfolderPath(folder, subfolder, folderTape) { onSubfolderChange(null) }
        }
        val visible = inPlace
            .filter { shelf.kind == null || it.kind == shelf.kind }
            .sortedByDescending { it.pos }
        val byId = visible.associateBy { it.id }

        // Drag-to-reorder: only between cards of the same type (section banners are not targets).
        val movedDuringDrag = remember { mutableStateOf(false) }
        val lastDragEnd = remember { mutableStateOf(0L) }
        val reorderState = rememberReorderableLazyStaggeredGridState(lazyStaggeredGridState = gridState) { from, to ->
            val a = byId[from.key as? String]
            val b = byId[to.key as? String]
            if (onMove != null && a != null && b != null && a.kind == b.kind) {
                movedDuringDrag.value = true
                onMove(a.id, b.id)
            }
        }

        /**
         * The folder label on cards: on the All tab (any type filter) the item's folder, and
         * inside a folder with "Show all" on, the item's sub-folder (if any).
         */
        fun labelFor(entry: Entry): String? = when {
            folder == null -> entry.folder.takeIf { it.isNotBlank() }
            subfolder == null && showAllInFolder -> entry.subfolder.takeIf { it.isNotBlank() }
            else -> null
        }

        /** A card of the wall: draggable on the user's own collection, plain on the friend's. */
        @Composable
        fun LazyStaggeredGridItemScope.Card(entry: Entry) {
            // A tap right after a drag isn't a real tap: ignore it.
            val click = { if (SystemClock.uptimeMillis() - lastDragEnd.value > 400) onSelect(entry) }
            if (onMove == null) {
                PaperCard(entry, isNew = entry.id in newIds, isSelected = entry.id in selectedIds, onClick = click, onLongPress = { onLongPress(entry) }, folderLabel = labelFor(entry), folderStyled = onNewFolder != null)
            } else {
                ReorderableItem(reorderState, key = entry.id) { isDragging ->
                    PaperCard(
                        entry,
                        isNew = entry.id in newIds,
                        isSelected = entry.id in selectedIds,
                        onClick = click,
                        // While selecting, long-press keeps its selection role; otherwise the drag handle decides.
                        onLongPress = if (dragEnabled) null else ({ onLongPress(entry) }),
                        lifted = isDragging,
                        folderLabel = labelFor(entry),
                        folderStyled = onNewFolder != null,
                        handle = Modifier.longPressDraggableHandle(
                            enabled = dragEnabled,
                            onDragStarted = { movedDuringDrag.value = false },
                            onDragStopped = {
                                lastDragEnd.value = SystemClock.uptimeMillis()
                                if (movedDuringDrag.value) onMoveDone() else onLongPress(entry)
                            }
                        )
                    )
                }
            }
        }

        when {
            shelf == Shelf.Events ->
                EventCalendar(if (subfolder != null) inPlace else inFolder, onSelect, calendarDate, onCalendarDateChange)

            visible.isEmpty() && !showStacks -> Box(Modifier.fillMaxSize().padding(bottom = 80.dp), contentAlignment = Alignment.Center) {
                if (folder != null && subfolder != null && inPlace.isEmpty()) {
                    PolaroidNote(
                        "Nothing in $subfolder yet",
                        if (onNewFolder != null) "Add something with + while this folder is open." else "This folder is empty for now."
                    )
                } else if (folder != null && inFolder.isEmpty()) {
                    PolaroidNote(
                        "Nothing in $folder yet",
                        if (onNewFolder != null) "Add something with + while this folder is open." else "This folder is empty for now."
                    )
                } else PolaroidNote(emptyTitle, emptyText)
            }

            else -> LazyVerticalStaggeredGrid(
                state = gridState,
                columns = StaggeredGridCells.Fixed(2),
                contentPadding = PaddingValues(top = 4.dp, bottom = 110.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalItemSpacing = 14.dp,
                modifier = Modifier.fillMaxSize()
            ) {
                if (showStacks && folder != null) {
                    item(key = "stacks", span = StaggeredGridItemSpan.FullLine) {
                        SubfolderStacks(
                            folder = folder,
                            subs = subs,
                            entries = entries,
                            tapeRes = folderTape,
                            onOpen = { onSubfolderChange(it) },
                            onNew = onNewSubfolder,
                            onLongPress = onSubfolderLongPress,
                            coverOf = { sub -> coverOf(folder, sub) }
                        )
                    }
                    item(key = "loose", span = StaggeredGridItemSpan.FullLine) {
                        LooseDivider(folder, showAllInFolder, onShowAllInFolderChange)
                    }
                }
                if (shelf == Shelf.All) {
                    // One folding banner per type, with its count. The type with the most
                    // recently added item comes first (editing doesn't move anything).
                    Shelf.entries.filter { it.kind != null }
                        .sortedByDescending { section -> visible.filter { it.kind == section.kind }.maxOfOrNull { it.created } ?: 0L }
                        .forEach { section ->
                        val inSection = visible.filter { it.kind == section.kind }
                        if (inSection.isEmpty()) return@forEach
                        val isCollapsed = section in collapsed
                        item(key = "header-" + section.name, span = StaggeredGridItemSpan.FullLine) {
                            SectionBanner(section, inSection.size, isCollapsed) {
                                if (isCollapsed) collapsed.remove(section) else collapsed.add(section)
                            }
                        }
                        if (!isCollapsed) {
                            items(inSection, key = { it.id }) { entry -> Card(entry) }
                        }
                    }
                } else {
                    items(visible, key = { it.id }) { entry -> Card(entry) }
                }
            }
        }
    }

    if (showFolderList) {
        FolderListDialog(
            folders = folders,
            counts = entries.filter { it.folder.isNotBlank() }.groupingBy { it.folder }.eachCount(),
            hidden = folders.toSet() - tabFolders.toSet(),
            onPick = { onFolderChange(it); onSubfolderChange(null); showFolderList = false },
            onToggleTab = onToggleFolderTab,
            onNew = onNewFolder?.let { new -> { showFolderList = false; new() } },
            onDismiss = { showFolderList = false },
            onReorder = onReorderFolders
        )
    }
}

/**
 * Search results: matching items from every folder and type, newest first, each
 * card labelled with its folder (as on the All tab). No dragging here.
 */
@Composable
private fun SearchResults(
    entries: List<Entry>,
    query: String,
    newIds: Set<String>,
    selectedIds: Set<String>,
    onSelect: (Entry) -> Unit,
    onLongPress: (Entry) -> Unit,
    folderStyled: Boolean,
    modifier: Modifier
) {
    val hand = handFont()
    val found = remember(entries, query) { ItemSearch.filter(entries, query) }
    Column(modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        Text(
            when (found.size) { 0 -> ""; 1 -> "1 found"; else -> "${found.size} found" },
            color = InkSoft.copy(alpha = 0.7f),
            fontFamily = hand,
            fontSize = 14.sp,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 6.dp)
        )
        if (found.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(bottom = 80.dp), contentAlignment = Alignment.Center) {
                PolaroidNote("Nothing found", "Try another word.")
            }
        } else LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Fixed(2),
            contentPadding = PaddingValues(top = 4.dp, bottom = 110.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalItemSpacing = 14.dp,
            modifier = Modifier.fillMaxSize()
        ) {
            items(found, key = { it.id }) { entry ->
                PaperCard(
                    entry,
                    isNew = entry.id in newIds,
                    isSelected = entry.id in selectedIds,
                    onClick = { onSelect(entry) },
                    onLongPress = { onLongPress(entry) },
                    folderLabel = entry.folder.ifBlank { null },
                    folderStyled = folderStyled
                )
            }
        }
    }
}

/**
 * Filter row: the chosen filter is a white pill with its icon and name; the
 * others are small round buttons with just the icon (their name is still read
 * out by screen readers). Fits on one line; scrolls only on very narrow screens.
 */
@Composable
private fun ShelfPills(selected: Shelf, onChange: (Shelf) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(top = 2.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Shelf.entries.forEach { shelf ->
            IconPill(shelf.icon, shelf.label, shelf == selected) { onChange(shelf) }
        }
    }
}

/**
 * Item type picker in the add window: same round icon buttons as the filter row,
 * the chosen type shows its name.
 */
@Composable
internal fun KindPicker(selectedKind: String, onChange: (String) -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        listOf(Shelf.Notes, Shelf.Links, Shelf.Places, Shelf.Photos, Shelf.Events).forEach { shelf ->
            val kind = shelf.kind ?: return@forEach
            IconPill(shelf.icon, kind, kind == selectedKind) { onChange(kind) }
        }
    }
}

/**
 * A round icon button; when [selected], a white pill with the icon and [label].
 * The label is always available to screen readers.
 */
@Composable
private fun IconPill(icon: Int, label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) Color.White else PaperCream.copy(alpha = 0.6f),
        shadowElevation = if (selected) 2.dp else 0.dp,
        modifier = Modifier
            .height(42.dp)
            .animateContentSize()
            .semantics { contentDescription = label }
    ) {
        Row(
            Modifier.padding(horizontal = if (selected) 12.dp else 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                painter = painterResource(icon),
                contentDescription = null,
                colorFilter = iconColorFilter(), // follows the selected background's accent
                modifier = Modifier.size(24.dp).alpha(if (selected) 1f else 0.75f)
            )
            if (selected) {
                Spacer(Modifier.width(6.dp))
                Text(
                    label,
                    fontFamily = handFont(),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = coral,
                    maxLines = 1
                )
            }
        }
    }
}

/** A slim paper banner for a section of the All view: icon, name, count, fold arrow. */
@Composable
private fun SectionBanner(section: Shelf, count: Int, collapsed: Boolean, onToggle: () -> Unit) {
    val hand = handFont()
    Surface(
        onClick = onToggle,
        shape = RoundedCornerShape(50),
        color = PaperCream.copy(alpha = 0.85f),
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                painter = painterResource(section.icon),
                contentDescription = null,
                colorFilter = iconColorFilter(),
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(section.label, fontFamily = hand, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = ink, modifier = Modifier.weight(1f))
            Text("$count", fontFamily = hand, fontSize = 16.sp, color = coral)
            Spacer(Modifier.width(8.dp))
            Text(if (collapsed) "▸" else "▾", fontSize = 16.sp, color = InkSoft)
        }
    }
}

/**
 * A polaroid with handwritten text instead of a photo: used for empty screens
 * and friendly messages, instead of emojis.
 */
@Composable
internal fun PolaroidNote(
    title: String,
    text: String? = null,
    modifier: Modifier = Modifier,
    /** Optional photo shown in the picture area instead of [title]. */
    photo: String? = null,
    onClick: (() -> Unit)? = null
) {
    val hand = handFont()
    Box(modifier.width(250.dp).rotate(-1.5f)) {
        Surface(
            modifier = Modifier
                .padding(top = TAPE_OVERHANG)
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
            shape = RoundedCornerShape(6.dp),
            color = PaperCream,
            shadowElevation = 3.dp
        ) {
            Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 22.dp)) {
                // The "photo" area, with the words written in it.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(1.15f)
                        .clip(RoundedCornerShape(2.dp))
                        .background(coral.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (!photo.isNullOrBlank()) {
                        // Automatically fitted: fills the square, the edges that stick out are cut.
                        PhotoSquare(photo, Modifier.matchParentSize())
                    } else {
                        Text(
                            title,
                            fontFamily = hand,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            color = ink,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
                if (!text.isNullOrBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(text, fontFamily = hand, fontSize = 16.sp, color = InkSoft, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                }
            }
        }
        TapeStrip(R.drawable.tape_clouds, Modifier.align(Alignment.TopCenter).fillMaxWidth(TAPE_WIDTH).rotate(2f))
    }
}

/** A washi tape drawn at its own proportions (read from the image file, so any size works). */
@Composable
internal fun TapeStrip(res: Int, modifier: Modifier = Modifier) {
    val painter = painterResource(res)
    val size = painter.intrinsicSize
    val ratio = if (size.isSpecified && size.height > 0f) size.width / size.height else 3.5f
    Image(
        painter = painter,
        contentDescription = null,
        modifier = modifier.aspectRatio(ratio).alpha(0.92f),
        contentScale = ContentScale.FillBounds
    )
}

// ------------------------------------------------------------------ paper cards

/**
 * A scrapbook card: cream paper, slightly tilted, with an optional washi tape
 * across the top edge or an optional sticker. Photos are polaroids, notes are
 * notepaper, events get a date stamp.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PaperCard(
    entry: Entry,
    isNew: Boolean = false,
    isSelected: Boolean = false,
    onClick: () -> Unit,
    /** null when long-press is handled by [handle] (drag to arrange). */
    onLongPress: (() -> Unit)?,
    /** True while the card is being dragged: slightly bigger, as if picked up. */
    lifted: Boolean = false,
    /** Folder name shown as a small label under the content (null = none). */
    folderLabel: String? = null,
    /** True on the user's own collection: the label shows the folder's tape and color. */
    folderStyled: Boolean = false,
    handle: Modifier = Modifier
) {
    val decoVersion = AppSettings.decoVersion
    val deco = remember(entry.id, entry.kind, entry.tape, entry.sticker, decoVersion) { decorationFor(entry) }

    Box(Modifier.rotate(deco.cardTilt).scale(if (lifted) 1.04f else 1f)) {
        // Several photos: a second print peeks out behind, like a little stack.
        if (entry.photos.size > 1) {
            Surface(
                modifier = Modifier
                    .matchParentSize()
                    .padding(top = TAPE_OVERHANG + 6.dp, start = 6.dp)
                    .rotate(3f),
                shape = RoundedCornerShape(6.dp),
                color = PaperCream.copy(red = 0.95f, green = 0.92f, blue = 0.86f),
                shadowElevation = 2.dp
            ) {}
        }
        Surface(
            modifier = Modifier
                .padding(top = TAPE_OVERHANG, end = STICKER_OVERHANG)
                .fillMaxWidth()
                .then(handle)
                .combinedClickable(onClick = onClick, onLongClick = onLongPress),
            shape = RoundedCornerShape(6.dp),
            color = PaperCream,
            shadowElevation = 3.dp,
            // Selected (multi-select): a border in the accent color.
            border = if (isSelected) BorderStroke(3.dp, coral) else null
        ) {
            // A column, so a cover photo and the text sit one under the other.
            Column {
                when (entry.kind) {
                    "Photo" -> PolaroidContent(entry)
                    "Event" -> EventContent(entry)
                    else -> NoteContent(entry)
                }
                if (folderLabel != null) FolderChip(folderLabel, folderStyled)
            }
        }

        // Washi tape (on about half the cards): a thin strip across the top edge.
        deco.tape?.let { tape ->
            TapeStrip(
                tape,
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(end = STICKER_OVERHANG) // center it on the card, not the outer box
                    .fillMaxWidth(TAPE_WIDTH)
                    .rotate(deco.tapeTilt)
            )
        }

        // Selected: a round check mark in the top-right corner.
        if (isSelected) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = TAPE_OVERHANG + 6.dp, end = STICKER_OVERHANG + 6.dp)
                    .size(24.dp)
                    .background(coral, CircleShape),
                contentAlignment = Alignment.Center
            ) { Text("✓", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
        }

        // New item (added by the friend since the Friend tab was last viewed):
        // a small dot in the accent color, matching the dot on the Friend tab.
        if (isNew) {
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(top = TAPE_OVERHANG + 8.dp, start = 8.dp)
                    .size(8.dp)
                    .background(coral, CircleShape)
                    .semantics { contentDescription = "New" }
            )
        }

        // Sticker (on some of the other cards), peeking past the bottom-right corner.
        if (deco.sticker != null) Image(
            painter = painterResource(deco.sticker),
            contentDescription = null,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(STICKER_SIZE)
                .rotate(deco.stickerTilt),
            contentScale = ContentScale.Fit
        )
    }
}

@Composable
private fun PolaroidContent(entry: Entry) {
    val hand = handFont()
    Column(Modifier.padding(start = 9.dp, end = 9.dp, top = 12.dp, bottom = 8.dp)) {
        val cover = entry.photos.firstOrNull()
        if (cover != null) {
            CoverPhoto(entry, cover)
        } else {
            Box(Modifier.fillMaxWidth().aspectRatio(1f).background(coral.copy(alpha = 0.12f)))
        }
        // Caption only if there is one: otherwise just the photo, like a real polaroid.
        if (entry.title.isNotBlank()) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                entry.title,
                fontFamily = hand,
                fontSize = 17.sp,
                color = ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
        // Polaroids keep a wider bottom edge, even without a caption.
        Spacer(Modifier.height(if (entry.title.isBlank()) 18.dp else 2.dp))
    }
}

/** Notes, links and places: handwritten title with a colored underline. */
@Composable
private fun NoteContent(entry: Entry) {
    val hand = handFont()
    val accent = when (entry.kind) {
        "Link" -> lilac
        "Place" -> mint
        else -> coral
    }
    entry.photos.firstOrNull()?.let { cover ->
        Box(Modifier.padding(start = 9.dp, end = 9.dp, top = 12.dp)) { CoverPhoto(entry, cover) }
    }
    Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Places without a photo get a small pin in front of their name
            // (with a photo, the polaroid is enough).
            if (entry.kind == "Place" && entry.photos.isEmpty()) {
                Image(
                    painter = painterResource(R.drawable.icon_places_line),
                    contentDescription = null,
                    colorFilter = iconColorFilter(),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(4.dp))
            }
            Text(
                entry.title,
                fontFamily = hand,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = ink,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box(
            Modifier
                .padding(top = 2.dp)
                .fillMaxWidth(0.55f)
                .height(2.dp)
                .background(accent.copy(alpha = 0.55f), RoundedCornerShape(1.dp))
        )
        if (entry.kind == "Link" && entry.uri.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                linkHost(entry.uri) + if (entry.extraLinks.isNotEmpty()) "  +${entry.extraLinks.size}" else "",
                fontFamily = hand,
                fontSize = 14.sp,
                color = lilac,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (entry.detail.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                entry.detail,
                fontFamily = hand,
                fontSize = 15.sp,
                lineHeight = 21.sp,
                color = InkSoft,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis
            )
        } else if (entry.kind == "Place" && entry.uri.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(entry.uri, fontFamily = hand, fontSize = 14.sp, color = InkSoft, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun EventContent(entry: Entry) {
    val hand = handFont()
    val date = runCatching { LocalDate.parse(entry.eventDate) }.getOrNull()
    entry.photos.firstOrNull()?.let { cover ->
        Box(Modifier.padding(start = 9.dp, end = 9.dp, top = 12.dp)) { CoverPhoto(entry, cover) }
    }
    Column(Modifier.padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (date != null) {
                // A little date stamp, like on a paper calendar.
                Column(
                    Modifier
                        .border(1.5.dp, coral.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        date.month.getDisplayName(TextStyle.SHORT, Locale.getDefault()).uppercase(),
                        color = coral,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text("${date.dayOfMonth}", fontFamily = hand, fontSize = 22.sp, color = ink, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(entry.title, fontFamily = hand, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                // The stamp shows the date; here just the time (or the raw date if it couldn't be read).
                val whenText = if (date != null) entry.eventTime.trim() else formatEventDate(entry.eventDate)
                if (whenText.isNotBlank()) {
                    Text(whenText, fontFamily = hand, fontSize = 14.sp, color = InkSoft, maxLines = 1)
                }
            }
        }
        if (entry.detail.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(entry.detail, fontFamily = hand, fontSize = 15.sp, color = InkSoft, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The cover photo of a card, with a small "+2" when the item has more photos. */
@Composable
private fun CoverPhoto(entry: Entry, cover: String) {
    Box {
        SampledPhoto(cover, Modifier.clip(RoundedCornerShape(2.dp)))
        val more = entry.photos.size - 1
        if (more > 0) {
            Text(
                "+$more",
                fontFamily = handFont(),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = ink,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .background(PaperCream.copy(alpha = 0.9f), RoundedCornerShape(50))
                    .padding(horizontal = 8.dp, vertical = 1.dp)
            )
        }
    }
}

/** A small hand-drawn heart. Used instead of ♥, which many handwritten fonts lack. */
@Composable
internal fun SmallHeart(size: androidx.compose.ui.unit.Dp = 14.dp) {
    Image(
        painter = painterResource(R.drawable.dessin_2),
        contentDescription = null,
        modifier = Modifier.padding(horizontal = 3.dp).size(size)
    )
}

private fun linkHost(uri: String): String =
    runCatching { Uri.parse(uri.trim()).host?.removePrefix("www.") }.getOrNull()?.takeIf { it.isNotBlank() } ?: uri

// ------------------------------------------------------------------ decorations

private val TAPE_OVERHANG = 9.dp
private val STICKER_OVERHANG = 5.dp
private val STICKER_SIZE = 28.dp
/** Tape length as a fraction of the card width. Smaller tapes = change this one number. */
private const val TAPE_WIDTH = 0.42f

internal class CardDecoration(
    /** null = no tape on this card. */
    val tape: Int?,
    /** null = no sticker on this card. */
    val sticker: Int?,
    val tapeTilt: Float,
    val stickerTilt: Float,
    val cardTilt: Float
)

/** Tapes that can be chosen for an item, by name (names are stable across versions and synced). */
internal val TAPE_CHOICES: Map<String, Int> = linkedMapOf(
    "tape_clouds" to R.drawable.tape_clouds, "tape_dots" to R.drawable.tape_dots,
    "tape2" to R.drawable.tape2, "tape_teal" to R.drawable.tape_teal,
    "tape_kraft" to R.drawable.tape_kraft, "tape_sage" to R.drawable.tape_sage,
    "tape_green" to R.drawable.tape_green, "tape_sky" to R.drawable.tape_sky,
    "tape_blush" to R.drawable.tape_blush, "tape_sparkles" to R.drawable.tape_sparkles,
    "tape_plum" to R.drawable.tape_plum, "tape_rose" to R.drawable.tape_rose
)

/** Stickers used automatically on each type until the user changes it in Settings. */
internal val DEFAULT_STICKERS: Map<String, List<String>> = mapOf(
    "Photo" to listOf("doodle_flower", "flow_1", "fleur3"),
    "Place" to listOf("palnte1", "doodle_leaf", "vert2"),
    "Event" to listOf("doodle_sparkles", "dessin_6", "etoile2"),
    "Link" to listOf("musique", "rose", "ruban"),
    "Note" to listOf("dessin_2", "etoile2", "rose")
)

/** Stickers that can be chosen for an item, by name. */
internal val STICKER_CHOICES: Map<String, Int> = linkedMapOf(
    "dessin_2" to R.drawable.dessin_2, "dessin_6" to R.drawable.dessin_6,
    "fleur3" to R.drawable.fleur3, "flow_1" to R.drawable.flow_1, "doodle_flower" to R.drawable.doodle_flower,
    "etoile2" to R.drawable.etoile2, "doodle_sparkles" to R.drawable.doodle_sparkles,
    "palnte1" to R.drawable.palnte1, "doodle_leaf" to R.drawable.doodle_leaf, "vert2" to R.drawable.vert2,
    "rose" to R.drawable.rose, "musique" to R.drawable.musique, "ruban" to R.drawable.ruban
)

/** Item decoration choice: "" = automatic, [DECO_NONE] = none, otherwise a name from the lists above. */
internal const val DECO_AUTO = ""
internal const val DECO_NONE = "none"

/**
 * The decoration of a card. Without a choice on the item, it's automatic; once the user
 * picks a tape or a sticker, the other automatic decoration is switched off (one decoration
 * per card, unless both are chosen). Unknown names (e.g. from a newer version) show nothing.
 */
internal fun decorationFor(entry: Entry): CardDecoration {
    val auto = autoDecoration(entry.kind, entry.id.hashCode())
    if (entry.tape == DECO_AUTO && entry.sticker == DECO_AUTO) return auto
    return CardDecoration(
        tape = if (entry.tape == DECO_AUTO) null else TAPE_CHOICES[entry.tape],
        sticker = if (entry.sticker == DECO_AUTO) null else STICKER_CHOICES[entry.sticker],
        tapeTilt = auto.tapeTilt,
        stickerTilt = auto.stickerTilt,
        cardTilt = auto.cardTilt
    )
}

/** Picks a tape and a sticker suited to the entry type; the same card always gets the same look. */
private fun autoDecoration(kind: String, seed: Int): CardDecoration {
    // Tapes and stickers allowed for this type in Settings (in a fixed order, so a card keeps its look).
    val allowedTapes = AppSettings.allowedTapes(kind)
    val tapes = TAPE_CHOICES.filterKeys { it in allowedTapes }.values.toList()
    val allowedStickers = AppSettings.allowedStickers(kind)
    val stickers = STICKER_CHOICES.filterKeys { it in allowedStickers }.values.toList()
    val n = seed.toLong() and 0xffffffffL // never negative
    // Like a real scrapbook, not every card gets everything:
    // ~half get a tape, ~a third get a sticker, the rest stay plain.
    val style = (n / 13) % 10
    val tape = if (tapes.isEmpty()) null else tapes[(n % tapes.size).toInt()]
    return CardDecoration(
        tape = if (style < 5) tape else null,
        sticker = if (style in 5..7 && stickers.isNotEmpty()) stickers[((n / 7) % stickers.size).toInt()] else null,
        tapeTilt = ((n / 31) % 7).toFloat() - 3f,          // -3° … +3°
        stickerTilt = ((n / 211) % 17).toFloat() - 8f,     // -8° … +8°
        cardTilt = (((n / 1009) % 5).toFloat() - 2f) * 0.35f // -0.7° … +0.7°
    )
}

// ------------------------------------------------------------------ photos

/**
 * Shows a photo at a size suited to a card: it's decoded smaller than the
 * original (a full-size phone photo can be 50 MB in memory), keeping the wall smooth.
 * The card takes the photo's own shape (within limits), for a natural scrapbook look.
 */
@Composable
private fun SampledPhoto(pathOrUri: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    // A photo seen recently comes straight from memory, so a card never shows empty when scrolled back to.
    val bitmap by produceState<Bitmap?>(initialValue = cardPhotos.get(pathOrUri), pathOrUri) {
        if (value == null) value = withContext(Dispatchers.IO) {
            decodeSampled(context, pathOrUri, 720)?.also { b ->
                cardPhotos.put(pathOrUri, b)
                photoRatios[pathOrUri] = b.width.toFloat() / b.height
            }
        }
    }
    val b = bitmap
    // The card's shape is known before the photo loads (see [photoRatios]), so its height never
    // changes once on screen: the two-column wall then keeps every card in its column.
    val ratio = (photoRatios[pathOrUri] ?: b?.let { it.width.toFloat() / it.height } ?: 1f).coerceIn(0.75f, 1.33f)
    Box(
        modifier.fillMaxWidth().aspectRatio(ratio).background(Color(0xFFFFE5E1)),
        contentAlignment = Alignment.Center
    ) {
        if (b != null) {
            Image(
                bitmap = b.asImageBitmap(),
                contentDescription = "Photo",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Text("📷", style = MaterialTheme.typography.headlineMedium)
        }
    }
}

/**
 * Each photo's width / height, read once from the file's header (cheap, no pixels). Filled
 * for the whole collection when the wall opens ([rememberPhotoShapes]); observed by Compose,
 * so cards take their final shape right away.
 */
internal val photoRatios = androidx.compose.runtime.mutableStateMapOf<String, Float>()

/** Recently shown card photos (about 1/8 of the app's memory, at most 64 MB). */
private val cardPhotos = object : android.util.LruCache<String, Bitmap>(
    (Runtime.getRuntime().maxMemory() / 8).coerceAtMost(64L * 1024 * 1024).toInt()
) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
}

/** Reads the shape of every cover photo not known yet, in the background. */
@Composable
internal fun rememberPhotoShapes(entries: List<Entry>) {
    val context = LocalContext.current
    LaunchedEffect(entries) {
        withContext(Dispatchers.IO) {
            entries.mapNotNull { it.photos.firstOrNull() }.filter { it !in photoRatios }.forEach { path ->
                photoRatio(context, path)?.let { photoRatios[path] = it }
            }
        }
    }
}

private fun photoRatio(context: Context, pathOrUri: String): Float? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val input = if (pathOrUri.startsWith("content://")) context.contentResolver.openInputStream(Uri.parse(pathOrUri))
    else java.io.File(pathOrUri).inputStream()
    input?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth > 0 && bounds.outHeight > 0) bounds.outWidth.toFloat() / bounds.outHeight else null
}.getOrNull()

internal fun decodeSampled(context: Context, pathOrUri: String, targetPx: Int): Bitmap? = runCatching {
    fun open() = if (pathOrUri.startsWith("content://")) {
        context.contentResolver.openInputStream(Uri.parse(pathOrUri))
    } else {
        java.io.File(pathOrUri).inputStream()
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= targetPx && bounds.outHeight / (sample * 2) >= targetPx) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    open()?.use { BitmapFactory.decodeStream(it, null, options) }
}.getOrNull()

// ------------------------------------------------------------------ decoration picker

/**
 * "Decoration" section of the add / edit window, folded by default to keep the window short:
 * choose the item's tape and sticker (Auto, None, or one of the drawings).
 */
@Composable
internal fun DecorationPicker(tape: String, sticker: String, onTape: (String) -> Unit, onSticker: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val summary = if (tape == DECO_AUTO && sticker == DECO_AUTO) "Auto" else "Custom"
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "Decoration: $summary " + if (open) "▴" else "▾",
            color = coral,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable { open = !open }
                .padding(vertical = 4.dp)
        )
        if (open) {
            Text("Tape", color = InkSoft.copy(alpha = 0.7f), fontSize = 13.sp)
            DecorationRow(TAPE_CHOICES, tape, onTape, wide = true)
            Text("Sticker", color = InkSoft.copy(alpha = 0.7f), fontSize = 13.sp)
            DecorationRow(STICKER_CHOICES, sticker, onSticker, wide = false)
        }
    }
}

@Composable
private fun DecorationRow(choices: Map<String, Int>, selected: String, onSelect: (String) -> Unit, wide: Boolean) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DecorationOption(selected == DECO_AUTO, { onSelect(DECO_AUTO) }) { Text("Auto", fontSize = 13.sp, color = ink) }
        DecorationOption(selected == DECO_NONE, { onSelect(DECO_NONE) }) { Text("None", fontSize = 13.sp, color = ink) }
        choices.forEach { (name, res) ->
            DecorationOption(selected == name, { onSelect(name) }) {
                if (wide) TapeStrip(res, Modifier.width(64.dp))
                else Image(painter = painterResource(res), contentDescription = null, modifier = Modifier.size(32.dp))
            }
        }
    }
}

/** Like [DecorationRow], but several drawings can be ticked (Settings → Decorations by type). */
@Composable
internal fun MultiDecorationRow(choices: Map<String, Int>, selected: Set<String>, wide: Boolean, onToggle: (String) -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        choices.forEach { (name, res) ->
            DecorationOption(name in selected, { onToggle(name) }) {
                if (wide) TapeStrip(res, Modifier.width(64.dp))
                else Image(painter = painterResource(res), contentDescription = null, modifier = Modifier.size(32.dp))
            }
        }
    }
}

@Composable
private fun DecorationOption(selected: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .border(if (selected) 2.dp else 1.dp, if (selected) coral else Color.LightGray, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) { content() }
}
