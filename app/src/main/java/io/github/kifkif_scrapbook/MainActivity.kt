package io.github.kifkif_scrapbook

import android.content.Context
import android.content.Intent
import android.widget.Toast
import android.app.DatePickerDialog
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.*
import androidx.compose.foundation.Image as ComposeImage
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.draw.paint
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.AutoStories
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.io.File
import java.io.FileOutputStream
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.activity.result.PickVisualMediaRequest
import kotlinx.coroutines.withContext

data class Entry(
    val id: String = UUID.randomUUID().toString(),
    val kind: String,
    val title: String,
    val detail: String = "",
    val uri: String = "",
    val created: Long = System.currentTimeMillis(),
    val eventDate: String = "",
    val eventTime: String = "",
    /** Up to [MAX_PHOTOS] photo paths (in files/photos/). The first one is the cover. */
    val photos: List<String> = emptyList(),
    /** Chosen tape / sticker by drawing name: "" = automatic, "none" = none (see CollectionUi). */
    val tape: String = "",
    val sticker: String = "",
    /**
     * Position in the user's arrangement: higher = shown first. Starts at the creation
     * time, so new items go on top; dragging a card reassigns positions within its type.
     */
    val pos: Long = created,
    /** The folder this item is in, by name ("" = none). See [Folders]. */
    val folder: String = "",
    /** The sub-folder inside [folder] ("" = loose in the folder). One level only. */
    val subfolder: String = "",
    /** Events only: remind me this many minutes before ([Reminders.NONE] = no reminder). Never synced. */
    val reminder: Int = Reminders.NONE,
    /** Links only: links after the first ([uri]), up to [MAX_LINKS] in all. See [allLinks]. */
    val extraLinks: List<String> = emptyList()
)

/** How an item is saved on the phone (also used for the friend's copy). */
internal fun Entry.toJson(): JSONObject = JSONObject().apply {
    put("id", id); put("kind", kind); put("title", title)
    put("detail", detail); put("uri", uri); put("created", created)
    put("eventDate", eventDate); put("eventTime", eventTime)
    put("photos", JSONArray().apply { photos.forEach { put(it) } })
    put("tape", tape); put("sticker", sticker)
    put("pos", pos)
    if (folder.isNotEmpty()) put("folder", folder)
    if (folder.isNotEmpty() && subfolder.isNotEmpty()) put("subfolder", subfolder)
    if (reminder >= 0) put("reminder", reminder)
    if (extraLinks.isNotEmpty()) put("links", org.json.JSONArray(extraLinks))
}

/**
 * Reads a saved item, migrating the legacy layout where a photo item kept
 * its single photo in `uri` (now stored in `photos`).
 */
internal fun entryFromJson(o: JSONObject): Entry {
    val kind = o.optString("kind")
    val photoArray = o.optJSONArray("photos")
    var photos = (0 until (photoArray?.length() ?: 0)).mapNotNull { i -> photoArray?.optString(i)?.takeIf { it.isNotBlank() } }
    var uri = o.optString("uri")
    if (kind == "Photo" && photos.isEmpty() && uri.isNotBlank()) {
        photos = listOf(uri)
        uri = ""
    }
    val title = o.optString("title").let { if (kind == "Photo" && it == "A photo to remember") "" else it }
    return Entry(
        id = o.optString("id"), kind = kind, title = title, detail = o.optString("detail"),
        uri = uri, created = o.optLong("created"),
        eventDate = o.optString("eventDate"), eventTime = o.optString("eventTime"),
        photos = photos.take(MAX_PHOTOS),
        tape = o.optString("tape"),
        sticker = o.optString("sticker"),
        pos = o.optLong("pos", 0L).takeIf { it > 0L } ?: o.optLong("created"),
        folder = Folders.cleanName(o.optString("folder")),
        subfolder = Folders.cleanSub(o.optString("folder"), o.optString("subfolder")),
        reminder = o.optInt("reminder", Reminders.NONE).takeIf { Reminders.isValid(it) } ?: Reminders.NONE,
        extraLinks = readExtraLinks(o)
    )
}

class MainActivity : ComponentActivity() {
    /** Something shared from another app, waiting to be shown in the add window. */
    private val shared = mutableStateOf<SharedContent?>(null)
    /** Set when KifKif is opened from the "new things" notification: show the Friend tab. */
    private val openFriendTab = mutableStateOf(false)
    /** A sync file from the friend (sync from afar), waiting to be opened. */
    private val syncFile = mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.init(this) // background and font choices
        Folders.init(this) // folder order and tabs
        io.github.kifkif_scrapbook.sync.PairingState.refresh(this)
        // Opened from another app's share menu (not when Android recreates the screen).
        if (savedInstanceState == null && Share.isShare(intent)) shared.value = Share.read(intent)
        if (savedInstanceState == null) openFriendTab.value = opensFriend(intent)
        if (savedInstanceState == null) syncFile.value = Share.syncFileUri(intent)
        setContent {
            KifKifApp(
                shared = shared.value,
                onSharedHandled = { shared.value = null },
                syncFile = syncFile.value,
                onSyncFileHandled = { syncFile.value = null },
                openFriendTab = openFriendTab.value,
                onFriendTabOpened = { openFriendTab.value = false }
            )
        }
    }

    /** Shared again while KifKif was already open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (Share.isShare(intent)) shared.value = Share.read(intent)
        if (opensFriend(intent)) openFriendTab.value = true
        Share.syncFileUri(intent)?.let { syncFile.value = it }
    }

    private fun opensFriend(intent: Intent?) =
        intent?.getStringExtra(io.github.kifkif_scrapbook.sync.SyncNotifications.EXTRA_OPEN) == io.github.kifkif_scrapbook.sync.SyncNotifications.OPEN_FRIEND

    // Look for the paired friend on Wi-Fi only while the app is on screen.
    override fun onStart() {
        super.onStart()
        io.github.kifkif_scrapbook.sync.LanSync.get(this).acquire("ui")
        // Background sync on? Make sure it's running (Android may have stopped it).
        io.github.kifkif_scrapbook.sync.SyncService.startIfEnabled(this)
    }

    override fun onStop() {
        io.github.kifkif_scrapbook.sync.LanSync.get(this).release("ui")
        super.onStop()
    }
}

internal val CoralBase = Color(0xFFC56565)
/** The accent color: follows the background chosen in Settings (coral for Peach). */
internal val coral: Color get() = AppSettings.accent
internal val yellow = Color(0xFFFFC857)
internal val mint = Color(0xFF64CDB5)
internal val lilac = Color(0xFF9B8AE8)
internal val ink = Color(0xFF343044)
internal val paper = Color(0xFFFFFBF5)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KifKifApp(
    shared: SharedContent? = null,
    onSharedHandled: () -> Unit = {},
    syncFile: Uri? = null,
    onSyncFileHandled: () -> Unit = {},
    openFriendTab: Boolean = false,
    onFriendTabOpened: () -> Unit = {}
) {
    val context = LocalContext.current
    var tab by remember { mutableStateOf(0) }
    var showSettings by remember { mutableStateOf(false) }
    // The phone's back button closes Settings instead of leaving the app.
    androidx.activity.compose.BackHandler(enabled = showSettings) { showSettings = false }
    var entries by remember { mutableStateOf(loadEntries(context)) }
    var showAdd by remember { mutableStateOf(false) }
    var showAddMenu by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Entry?>(null) }
    var addKind by remember { mutableStateOf("Note") }
    var mineShelf by remember { mutableStateOf(Shelf.All) }
    var calendarSelectedDate by remember { mutableStateOf(LocalDate.now()) }
    var title by remember { mutableStateOf("") }
    var detail by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    // Link items: the links after the first one (the first is [link]).
    var addMoreLinks by remember { mutableStateOf(listOf<String>()) }
    /** Photos of the item being added (paths in files/photos/). */
    var addPhotos by remember { mutableStateOf(listOf<String>()) }
    var editPhotos by remember { mutableStateOf(listOf<String>()) }
    var photoBusy by remember { mutableStateOf(false) }
    /** Shown in the add window when it was pre-filled from a share ("" otherwise). */
    var shareHint by remember { mutableStateOf("") }
    /** Text shared from another app, which can be appended to an existing note instead. */
    var sharedText by remember { mutableStateOf("") }
    var pickNoteForShare by remember { mutableStateOf(false) }
    // Decoration chosen in the add / edit window ("" = automatic).
    var addTape by remember { mutableStateOf("") }
    var addSticker by remember { mutableStateOf("") }
    var editTape by remember { mutableStateOf("") }
    /** Type chosen in the edit window: an item can be turned into another type. */
    var editKind by remember { mutableStateOf("Note") }
    var editSticker by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    var eventDate by remember { mutableStateOf(LocalDate.now().toString()) }
    var eventTime by remember { mutableStateOf("") }
    var photoError by remember { mutableStateOf("") }
    /** Multi-select: ids of the selected items (empty = not selecting). */
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    var askDeleteSelected by remember { mutableStateOf(false) }
    val selecting = selectedIds.isNotEmpty()
    fun toggleSelected(entry: Entry) {
        selectedIds = if (entry.id in selectedIds) selectedIds - entry.id else selectedIds + entry.id
    }
    // Back leaves selection mode; so does switching tab or opening Settings.
    androidx.activity.compose.BackHandler(enabled = selecting) { selectedIds = emptySet() }
    LaunchedEffect(tab, showSettings) { selectedIds = emptySet() }
    // Search (Mine and the friend's tab): the top bar becomes a search field. Back, the ×,
    // switching tab or opening Settings closes it. Selection's back comes first (declared later).
    var searching by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    androidx.activity.compose.BackHandler(enabled = searching && !selecting) { searching = false; searchQuery = "" }
    LaunchedEffect(tab, showSettings) { searching = false; searchQuery = "" }
    var editingEntry by remember { mutableStateOf<Entry?>(null) }
    var editTitle by remember { mutableStateOf("") }
    var editDetail by remember { mutableStateOf("") }
    var editUri by remember { mutableStateOf("") }
    var editMoreLinks by remember { mutableStateOf(listOf<String>()) }
    var editEventDate by remember { mutableStateOf("") }
    var editEventTime by remember { mutableStateOf("") }
    // Event reminders (own events only): none unless chosen.
    var addReminder by remember { mutableStateOf(Reminders.NONE) }
    var editReminder by remember { mutableStateOf(Reminders.NONE) }
    // Android 13+: reminders need the notification permission, asked when one is first chosen.
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val needNotifications = {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }
    var editPhotoError by remember { mutableStateOf("") }
    // Folders: the open one (null = everything), and the folder chosen in the add / edit window.
    var mineFolder by remember { mutableStateOf<String?>(null) }
    var addFolder by remember { mutableStateOf("") }
    var editFolder by remember { mutableStateOf("") }
    // Sub-folders: the open one inside mineFolder (null = the folder itself), and the add / edit choice.
    var mineSub by remember { mutableStateOf<String?>(null) }
    var addSub by remember { mutableStateOf("") }
    var editSub by remember { mutableStateOf("") }
    var subMenuFor by remember { mutableStateOf<String?>(null) }
    var coverFor by remember { mutableStateOf<String?>(null) }
    // Several photos on a new Photo item: one polaroid each, or all in one post.
    var onePerPhoto by remember { mutableStateOf(false) }
    var renameSubFor by remember { mutableStateOf<String?>(null) }
    var deleteSubFor by remember { mutableStateOf<String?>(null) }
    /** Where a new folder goes once named: "tab", "add", "edit" or "move" (null = no dialog). */
    var newFolderFor by remember { mutableStateOf<String?>(null) }
    var folderMenuFor by remember { mutableStateOf<String?>(null) }
    var renameFolderFor by remember { mutableStateOf<String?>(null) }
    var deleteFolderFor by remember { mutableStateOf<String?>(null) }
    var showMoveToFolder by remember { mutableStateOf(false) }
    val allFolders = Folders.all(entries)
    // The open folder was deleted or renamed elsewhere (e.g. a restored backup): show everything.
    LaunchedEffect(allFolders) { if (mineFolder != null && mineFolder !in allFolders) mineFolder = null }
    val mineSubs = mineFolder?.let { Folders.subsOf(it, entries) }.orEmpty()
    LaunchedEffect(mineFolder, mineSubs) { if (mineSub != null && mineSub !in mineSubs) mineSub = null }
    /** Add / edit window: inside a folder, the folder and its sub-folders; elsewhere, folders only. */
    val pickerRefs = mineFolder?.let { f -> listOf(FolderRef(f)) + mineSubs.map { FolderRef(f, it) } }
        ?: allFolders.map { FolderRef(it) }
    /** Move to folder: inside a folder, its sub-folders first, then the other folders; elsewhere, folders only. */
    val moveRefs = mineFolder?.let { f -> listOf(FolderRef(f)) + mineSubs.map { FolderRef(f, it) } + (allFolders - f).map { FolderRef(it) } }
        ?: allFolders.map { FolderRef(it) }

    // Android's photo picker: choose several photos at once, no permission needed
    // (Android only grants access to the photos the user picks).
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_IMPORT)
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val editing = editingEntry != null
        val current = if (editing) editPhotos else addPhotos
        // A new Photo item may take up to MAX_IMPORT photos (one polaroid each); anything else, MAX_PHOTOS.
        val limit = if (!editing && addKind == "Photo") MAX_IMPORT else MAX_PHOTOS
        val room = limit - current.size
        scope.launch {
            photoBusy = true
            val saved = uris.take(room).mapNotNull { savePhotoShrunk(context, it) }
            val message = when {
                uris.size > room -> "Only $limit photos here: kept the first ${saved.size}."
                saved.size < uris.size -> "One photo couldn't be saved. Please try another one."
                else -> ""
            }
            if (editing) {
                editPhotos = editPhotos + saved
                editPhotoError = message
            } else {
                addPhotos = addPhotos + saved
                photoError = message
            }
            photoBusy = false
        }
    }
    val pickPhotos = {
        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    // Reload the list whenever this screen comes back: an item may have been added
    // from another KifKif window (e.g. one opened by sharing from Maps).
    DisposableEffect(Unit) {
        val lifecycle = (context as? ComponentActivity)?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) entries = loadEntries(context)
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }

    // Not paired (anymore): leave the Friend tab if it was open.
    LaunchedEffect(io.github.kifkif_scrapbook.sync.PairingState.isPaired) {
        if (!io.github.kifkif_scrapbook.sync.PairingState.isPaired && tab == 1) tab = 0
    }

    // A file opened with KifKif: an invite / reply (pairing from afar), or a sync file from the
    // friend (sync from afar), which is opened and then shows their collection.
    var syncFileMessage by remember { mutableStateOf<String?>(null) }
    var pairMessage by remember { mutableStateOf<io.github.kifkif_scrapbook.sync.RemotePairing.Message?>(null) }
    var replyToSend by remember { mutableStateOf<java.io.File?>(null) }
    val pairScope = rememberCoroutineScope()
    LaunchedEffect(syncFile) {
        val uri = syncFile ?: return@LaunchedEffect
        val head = withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.openInputStream(uri)?.use { s -> ByteArray(32).let { b -> b.copyOf(maxOf(0, s.read(b))) } } }.getOrNull()
        } ?: ByteArray(0)
        if (io.github.kifkif_scrapbook.sync.RemotePairing.looksLikeInvite(head)) {
            val read = runCatching { io.github.kifkif_scrapbook.sync.RemotePairing.read(context, uri) }
            onSyncFileHandled()
            read.onSuccess { m ->
                // A reply must answer this phone's invite: checked before asking anything.
                val problem = if (m.kind == io.github.kifkif_scrapbook.sync.RemotePairing.Kind.REPLY)
                    runCatching { io.github.kifkif_scrapbook.sync.RemotePairing.checkReply(context, m) }.exceptionOrNull()
                else if (io.github.kifkif_scrapbook.sync.PairingState.isPaired) io.github.kifkif_scrapbook.sync.RemotePairing.AlreadyPaired()
                else null
                if (problem != null) syncFileMessage = io.github.kifkif_scrapbook.sync.RemotePairing.message(problem)
                else { pairMessage = m; tab = 2; showSettings = false }
            }.onFailure { syncFileMessage = io.github.kifkif_scrapbook.sync.RemotePairing.message(it) }
            return@LaunchedEffect
        }
        val result = runCatching { io.github.kifkif_scrapbook.sync.SyncFile.open(context, uri) }
        onSyncFileHandled()
        result
            .onSuccess { added ->
                tab = 1
                showSettings = false
                syncFileMessage = if (added > 0) "Collection updated: $added new." else "Collection updated."
            }
            .onFailure { syncFileMessage = io.github.kifkif_scrapbook.sync.SyncFile.message(it) }
    }

    // Opened from the "new things" notification: go to the Friend tab.
    LaunchedEffect(openFriendTab) {
        if (openFriendTab) {
            tab = 1
            showSettings = false
            onFriendTabOpened()
        }
    }

    // Shared from another app: open the add window, pre-filled with KifKif's best guess.
    // Nothing is saved until the user taps Save.
    LaunchedEffect(shared) {
        val content = shared ?: return@LaunchedEffect
        val draft = Share.guess(content)
        tab = 0
        showSettings = false
        editingEntry = null
        selected = null
        addKind = draft.kind
        title = draft.title
        link = draft.link
        addMoreLinks = emptyList()
        detail = draft.detail
        eventDate = LocalDate.now().toString()
        eventTime = ""
        addReminder = Reminders.NONE
        photoError = ""
        addPhotos = emptyList()
        shareHint = draft.hint
        sharedText = if (content.images.isEmpty()) content.text.trim() else ""
        addTape = ""
        addSticker = ""
        addFolder = ""
        addSub = ""
        onePerPhoto = content.images.size > MAX_PHOTOS
        showAdd = true
        if (content.images.isNotEmpty()) {
            photoBusy = true
            addPhotos = content.images.mapNotNull { savePhotoShrunk(context, it) }
            if (addPhotos.size < content.images.size) photoError = "Some photos couldn't be read."
            photoBusy = false
        }
        // Cleared last: clearing earlier would cancel the photo copying above.
        onSharedHandled()
    }

    // Tidy up photo files no item uses anymore (removed, replaced, deleted items).
    LaunchedEffect(Unit) { cleanUnusedPhotos(context, entries) }
    // Re-arm event reminders (some phones drop alarms when an app is swiped away), and show any
    // that were due meanwhile for events still to come.
    LaunchedEffect(Unit) { Reminders.sync(context, entries, catchUp = true) }

    val hand = handFont()
    // Shown once per session if saved items couldn't be fully read (see StorageHealth).
    var damageNoticeSeen by remember { mutableStateOf(false) }
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = coral, secondary = lilac, background = paper,
            surface = Color.White, onBackground = ink, onSurface = ink,
            // Dialogs and menus on cream paper (instead of Material's default lavender).
            surfaceContainerHigh = PaperCream, surfaceContainer = PaperCream,
            surfaceContainerHighest = PaperCream, surfaceContainerLow = PaperCream
        ),
        // The chosen font applies to every screen, dialog and button.
        typography = remember(hand) { kifkifTypography(hand) }
    ) {
        val customBg = customBackgroundBitmap()
        Scaffold(
            // The selected background is drawn behind every tab ("Your photo": under a light paper veil,
            // so the cards stay easy to read).
            modifier = Modifier.fillMaxSize().then(
                customBg?.let { Modifier.paint(androidx.compose.ui.graphics.painter.BitmapPainter(it), contentScale = ContentScale.Crop).background(Color(0x59FBF6EC)) }
                    ?: Modifier.paint(painterResource(AppSettings.backgroundRes), contentScale = ContentScale.Crop)
            ),
            containerColor = Color.Transparent,
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        if (selecting) {
                            Text("${selectedIds.size} selected", fontFamily = hand, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = ink)
                        } else if (searching) {
                            SearchField(searchQuery, { searchQuery = it }, hand)
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("kifkif", fontFamily = hand, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = ink)
                                SmallHeart(16.dp)
                            }
                        }
                    },
                    navigationIcon = {
                        if (selecting) {
                            IconButton(onClick = { selectedIds = emptySet() }) {
                                Icon(Icons.Default.Close, contentDescription = "Stop selecting", tint = ink.copy(alpha = 0.75f))
                            }
                        } else if (searching) {
                            IconButton(onClick = { searching = false; searchQuery = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "Close search", tint = ink.copy(alpha = 0.75f))
                            }
                        } else {
                            IconButton(onClick = { showSettings = !showSettings }) {
                                Icon(Icons.Outlined.Settings, contentDescription = "Settings", tint = ink.copy(alpha = 0.75f))
                            }
                        }
                    },
                    actions = {
                        if (selecting) {
                            // "Select all": everything in the current filter.
                            TextButton(onClick = {
                                selectedIds = (if (searching && searchQuery.isNotBlank()) ItemSearch.filter(entries, searchQuery)
                                else entries
                                    .filter { mineFolder == null || it.folder == mineFolder }
                                    .filter { mineFolder == null || it.subfolder == mineSub.orEmpty() }
                                    .filter { mineShelf.kind == null || it.kind == mineShelf.kind })
                                    .map { it.id }.toSet()
                            }) { Text("Select all") }
                            MoveToFolderButton { showMoveToFolder = true }
                            IconButton(onClick = { askDeleteSelected = true }) {
                                Icon(Icons.Outlined.Delete, contentDescription = "Delete selected", tint = coral)
                            }
                        } else if (!searching && !showSettings && tab <= 1) {
                            IconButton(onClick = { searching = true }) {
                                Icon(Icons.Outlined.Search, contentDescription = "Search", tint = ink.copy(alpha = 0.75f))
                            }
                        }
                    },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = Color.Transparent)
                )
            },
            floatingActionButton = {
                if (tab == 0 && !showSettings && !selecting && !searching) {
                    /** Opens the add window for [kind] with empty fields. */
                    fun startAdd(kind: String) {
                        title = ""; detail = ""; link = ""; addMoreLinks = emptyList(); addPhotos = emptyList(); photoError = ""; shareHint = ""
                        sharedText = ""; addTape = ""; addSticker = ""
                        addFolder = mineFolder.orEmpty() // added inside the open folder…
                        addSub = if (mineFolder != null) mineSub.orEmpty() else "" // …and sub-folder
                        addKind = kind
                        onePerPhoto = false
                        eventDate = if (kind == "Event" && mineShelf == Shelf.Events) calendarSelectedDate.toString()
                        else LocalDate.now().toString()
                        eventTime = ""
                        addReminder = Reminders.NONE
                        showAdd = true
                        if (kind == "Photo") pickPhotos() // straight to choosing photos
                    }
                    Row(verticalAlignment = Alignment.Bottom) {
                        // Quick note: one tap to jot something down.
                        SmallFloatingActionButton(
                            onClick = { startAdd("Note") },
                            containerColor = PaperCream.copy(alpha = 0.75f),
                            contentColor = coral,
                            shape = CircleShape,
                            elevation = FloatingActionButtonDefaults.elevation(0.dp, 0.dp, 0.dp, 0.dp)
                        ) { Icon(Icons.Outlined.EditNote, contentDescription = "Quick note") }
                        Spacer(Modifier.width(10.dp))
                        // Smart +: on a filter, adds that type directly; on All, asks.
                        FloatingActionButton(
                            onClick = {
                                val kind = mineShelf.kind
                                if (kind == null) showAddMenu = true else startAdd(kind)
                            },
                            containerColor = coral.copy(alpha = 0.85f), contentColor = Color.White,
                            shape = CircleShape,
                            elevation = FloatingActionButtonDefaults.elevation(0.dp, 0.dp, 0.dp, 0.dp),
                            modifier = Modifier.size(54.dp)
                        ) {
                            Box {
                                Icon(Icons.Default.Add, contentDescription = "Add")
                                DropdownMenu(
                                    expanded = showAddMenu,
                                    onDismissRequest = { showAddMenu = false }
                                ) {
                                    listOf(
                                        "Photo" to "Photo", "Place" to "Place", "Link" to "Link",
                                        "Note" to "Note", "Event" to "Event"
                                    ).forEach { (kind, label) ->
                                        DropdownMenuItem(
                                            text = { Text(label) },
                                            onClick = {
                                                showAddMenu = false
                                                startAdd(kind)
                                            }
                                        )
                                    }
                                    HorizontalDivider()
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text("Folder")
                                                mineFolder?.let { Text("inside $it", style = MaterialTheme.typography.bodySmall, color = Color.Gray) }
                                            }
                                        },
                                        onClick = {
                                            showAddMenu = false
                                            // In a folder: a sub-folder inside it. Otherwise a new folder (tab). Either opens.
                                            newFolderFor = if (mineFolder != null) "sub" else "tab"
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            },
            bottomBar = {
                // A slim floating paper bar, text only.
                Surface(
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(start = 36.dp, end = 36.dp, top = 6.dp, bottom = 10.dp)
                        .fillMaxWidth(),
                    shape = RoundedCornerShape(50),
                    // See-through paper, so the background shows a little (no shadow: it would show through).
                    color = PaperCream.copy(alpha = 0.75f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.5f))
                ) {
                    Row(Modifier.padding(6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                        // The Friend tab shows their name once it arrived (shortened to fit).
                        val friendName = io.github.kifkif_scrapbook.sync.FriendStore.get(context).data.collectAsState().value?.name.orEmpty()
                        val friendLabel = when {
                            friendName.isBlank() -> "Friend"
                            friendName.length > 10 -> friendName.take(9) + "…"
                            else -> friendName
                        }
                        val friendHasNew = io.github.kifkif_scrapbook.sync.FriendStore.get(context).newIds.collectAsState().value.isNotEmpty()
                        // The friend's tab only exists once paired; before that, KifKif is a personal scrapbook.
                        val tabs = buildList {
                            add(0 to "Mine")
                            if (io.github.kifkif_scrapbook.sync.PairingState.isPaired) add(1 to friendLabel)
                            add(2 to "Connect")
                        }
                        tabs.forEach { (index, label) ->
                            val isSelected = tab == index && !showSettings
                            Surface(
                                onClick = { tab = index; showSettings = false },
                                shape = RoundedCornerShape(50),
                                color = if (isSelected) coral.copy(alpha = 0.14f) else Color.Transparent,
                                modifier = Modifier.weight(1f)
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(vertical = 10.dp)
                                ) {
                                    Text(
                                        label,
                                        fontFamily = hand,
                                        fontSize = 17.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        // Full-strength ink: the bar is see-through, the words must not be.
                                        color = if (isSelected) coral else ink,
                                        maxLines = 1
                                    )
                                    // Dot: the friend's collection has unseen items.
                                    if (index == 1 && friendHasNew) {
                                        Spacer(Modifier.width(4.dp))
                                        Box(Modifier.size(7.dp).background(coral, CircleShape))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        ) { padding ->
            if (showSettings) SettingsScreen(
                onClose = { showSettings = false },
                modifier = Modifier.padding(padding),
                onDataChanged = { entries = loadEntries(context) }
            )
            else when (tab) {
                0 -> CollectionView(
                    entries = entries,
                    shelf = mineShelf,
                    onShelfChange = { mineShelf = it },
                    caption = "",
                    emptyTitle = "Your collection starts here",
                    emptyText = "Save a place, link, photo, event or little idea with the + button.",
                    // Long-press starts selecting; while selecting, a tap adds/removes an item.
                    onSelect = { if (selecting) toggleSelected(it) else selected = it },
                    onLongPress = { toggleSelected(it) },
                    selectedIds = selectedIds,
                    calendarDate = calendarSelectedDate,
                    onCalendarDateChange = { calendarSelectedDate = it },
                    modifier = Modifier.padding(padding),
                    // Long-press and move a card to arrange it within its type (saved on drop, synced).
                    onMove = { fromId, toId -> entries = moveEntry(entries, fromId, toId) },
                    onMoveDone = { saveEntries(context, entries) },
                    dragEnabled = !selecting,
                    folders = allFolders,
                    tabFolders = Folders.tabs(allFolders),
                    folder = mineFolder,
                    onFolderChange = { mineFolder = it; selectedIds = emptySet() },
                    onNewFolder = { newFolderFor = "tab" },
                    onFolderLongPress = { folderMenuFor = it },
                    onToggleFolderTab = { name -> Folders.setShownAsTab(context, entries, name, name in Folders.hidden) },
                    onReorderFolders = { Folders.reorder(context, entries, it) },
                    subfolder = mineSub,
                    onSubfolderChange = { mineSub = it; selectedIds = emptySet() },
                    onNewSubfolder = { newFolderFor = "sub" },
                    onSubfolderLongPress = { subMenuFor = it },
                    subfoldersOf = { Folders.subsOf(it, entries) },
                    showAllInFolder = Folders.showAll,
                    onShowAllInFolderChange = { Folders.setShowAll(context, it) },
                    coverOf = { f, s -> Folders.coverOf(f, s) },
                    foldersFolded = Folders.folded,
                    onFoldersFoldedChange = { Folders.setFolded(context, it) },
                    search = if (searching) searchQuery else ""
                )
                1 -> FriendCollection(Modifier.padding(padding), search = if (searching) searchQuery else "")
                else -> ConnectScreen(Modifier.padding(padding))
            }
        }

        if (showAdd) {
            AlertDialog(
                onDismissRequest = { showAdd = false },
                title = { Text("Add to your collection") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (shareHint.isNotBlank()) {
                            Text(
                                "$shareHint You can change the type below before saving.",
                                color = Color.Gray,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (sharedText.isNotBlank() && entries.isNotEmpty()) {
                            TextButton(onClick = { pickNoteForShare = true }) { Text("Add to an existing item instead") }
                        }
                        KindPicker(selectedKind = addKind, onChange = { addKind = it })
                        OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text(if (addKind == "Photo") "Caption (optional)" else "Title") }, singleLine = true)
                        if (addKind == "Link") LinkFields(listOf(link) + addMoreLinks) { all -> link = all.first(); addMoreLinks = all.drop(1) }
                        if (addKind == "Place") OutlinedTextField(value = link, onValueChange = { link = it }, label = { Text("Maps link or address") })
                        // Every type can have up to 3 photos.
                        PhotoPickerRow(
                            photos = addPhotos,
                            busy = photoBusy,
                            onAdd = { pickPhotos() },
                            onRemove = { path -> addPhotos = addPhotos - path },
                            onMakeCover = { path -> addPhotos = listOf(path) + (addPhotos - path) },
                            max = if (addKind == "Photo") MAX_IMPORT else MAX_PHOTOS
                        )
                        if (addKind == "Photo" && addPhotos.size >= 2) {
                            ImportChoice(addPhotos.size, onePerPhoto, onChange = { onePerPhoto = it })
                        }
                        if (photoError.isNotBlank()) Text(photoError, color = MaterialTheme.colorScheme.error)
                        if (addKind == "Event") {
                            OutlinedButton(onClick = {
                                val current = runCatching { LocalDate.parse(eventDate) }.getOrDefault(LocalDate.now())
                                DatePickerDialog(
                                    context,
                                    { _, year, month, day -> eventDate = LocalDate.of(year, month + 1, day).toString() },
                                    current.year, current.monthValue - 1, current.dayOfMonth
                                ).show()
                            }) {
                                Text("Choose date: ${formatEventDate(eventDate)}")
                            }
                            OutlinedTextField(
                                value = eventTime,
                                onValueChange = { eventTime = it },
                                label = { Text("Time (optional, e.g. 18:30)") },
                                singleLine = true
                            )
                            ReminderPicker(addReminder) { addReminder = it; if (it >= 0) needNotifications() }
                            Text("You can find this event later in the calendar.", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                        }
                        OutlinedTextField(value = detail, onValueChange = { detail = it }, label = { Text("A little note (optional)") }, minLines = 2)
                        FolderPicker(pickerRefs, FolderRef(addFolder, addSub), onChange = { addFolder = it.folder; addSub = it.sub }, onNew = { newFolderFor = if (mineFolder != null) "addsub" else "add" })
                        DecorationPicker(addTape, addSticker, onTape = { addTape = it }, onSticker = { addSticker = it })
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        // A photo item needs a photo but no title; everything else needs a title.
                        if (addKind == "Photo" && addPhotos.isEmpty()) {
                            photoError = "Choose at least one photo."
                        } else if (addKind != "Photo" && addPhotos.size > MAX_PHOTOS) {
                            photoError = "Up to $MAX_PHOTOS photos on this type: remove some, or switch to Photo."
                        } else if (addKind == "Photo" && addPhotos.size >= 2 && (onePerPhoto || addPhotos.size > MAX_PHOTOS)) {
                            // One polaroid per photo: blank captions, same folder, each its own automatic decoration.
                            val now = System.currentTimeMillis()
                            val made = addPhotos.mapIndexed { i, photo ->
                                Entry(
                                    kind = "Photo",
                                    title = "",
                                    photos = listOf(photo),
                                    created = now - i, // keeps the picked order, first photo on top
                                    pos = now - i,
                                    folder = addFolder,
                                    subfolder = if (addFolder.isBlank()) "" else addSub
                                )
                            }
                            entries = entries + made
                            saveEntries(context, entries)
                            showAdd = false
                        } else if (title.isNotBlank() || addKind == "Photo") {
                            val item = Entry(
                                kind = addKind,
                                title = title.trim(),
                                detail = detail.trim(),
                                uri = when (addKind) {
                                    "Photo" -> ""
                                    "Link" -> cleanLinks(listOf(link) + addMoreLinks).firstOrNull().orEmpty()
                                    else -> cleanLink(link)
                                },
                                extraLinks = if (addKind == "Link") cleanLinks(listOf(link) + addMoreLinks).drop(1) else emptyList(),
                                photos = addPhotos,
                                eventDate = if (addKind == "Event") eventDate.trim() else "",
                                eventTime = if (addKind == "Event") eventTime.trim() else "",
                                reminder = if (addKind == "Event") addReminder else Reminders.NONE,
                                tape = addTape,
                                sticker = addSticker,
                                folder = addFolder,
                                subfolder = if (addFolder.isBlank()) "" else addSub
                            )
                            entries = entries + item
                            saveEntries(context, entries)
                            showAdd = false
                        }
                    }) { Text("Save") }
                },
                dismissButton = { TextButton(onClick = { showAdd = false }) { Text("Cancel") } }
            )
        }

        // ---------------------------------------------------------- pairing from afar
        pairMessage?.let { m ->
            val isInvite = m.kind == io.github.kifkif_scrapbook.sync.RemotePairing.Kind.INVITE
            val who = m.name.ifBlank { "your friend" }
            AlertDialog(
                onDismissRequest = { pairMessage = null },
                title = { Text("Pair with $who?") },
                text = {
                    Text(
                        if (isInvite) "$who invited you to share your scrapbooks. You'll send back a reply to finish."
                        else "$who answered your invite. Not who you invited? Refuse, and nothing is paired."
                    )
                },
                confirmButton = {
                    Button(onClick = {
                        pairMessage = null
                        pairScope.launch {
                            runCatching {
                                if (isInvite) replyToSend = io.github.kifkif_scrapbook.sync.RemotePairing.accept(context, m)
                                else {
                                    io.github.kifkif_scrapbook.sync.RemotePairing.finish(context, m)
                                    syncFileMessage = "Paired with $who! Send your scrapbook from Connect whenever you like."
                                }
                                io.github.kifkif_scrapbook.sync.LanSync.get(context).refresh()
                            }.onFailure { syncFileMessage = io.github.kifkif_scrapbook.sync.RemotePairing.message(it) }
                        }
                    }) { Text(if (isInvite) "Yes, pair with $who" else "Pair with $who") }
                },
                dismissButton = { TextButton(onClick = { pairMessage = null }) { Text(if (isInvite) "Not now" else "Refuse") } }
            )
        }
        replyToSend?.let { file ->
            AlertDialog(
                onDismissRequest = { },
                title = { Text("Almost there!") },
                text = { Text("Send this reply back. As soon as your friend opens it, you're paired on both phones. Nothing secret is in it.") },
                confirmButton = {
                    Button(onClick = { io.github.kifkif_scrapbook.sync.RemotePairing.share(context, file) }) { Text("Send the reply") }
                },
                dismissButton = { TextButton(onClick = { replyToSend = null }) { Text("Done") } }
            )
        }

        syncFileMessage?.let { message ->
            AlertDialog(
                onDismissRequest = { syncFileMessage = null },
                title = { Text("From afar") },
                text = { Text(message) },
                confirmButton = { TextButton(onClick = { syncFileMessage = null }) { Text("OK") } }
            )
        }

        if (StorageHealth.damagedCopy != null && !damageNoticeSeen) {
            AlertDialog(
                onDismissRequest = { damageNoticeSeen = true },
                title = { Text("Some items couldn't be read") },
                text = {
                    Text(
                        "KifKif kept an untouched copy of your saved data, so nothing is erased. " +
                            "If items are missing, you can restore a backup from Settings."
                    )
                },
                confirmButton = { TextButton(onClick = { damageNoticeSeen = true }) { Text("OK") } }
            )
        }

        // Shared text or link appended to an existing item's note
        // (e.g. a book title added to "Books to read", a website added to a place).
        if (pickNoteForShare) {
            var query by remember { mutableStateOf("") }
            val notes = entries
                .filter { query.isBlank() || it.title.contains(query, ignoreCase = true) || it.detail.contains(query, ignoreCase = true) }
                .sortedByDescending { it.created }
            AlertDialog(
                onDismissRequest = { pickNoteForShare = false },
                title = { Text("Add to an item") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = query, onValueChange = { query = it }, placeholder = { Text("Search") }, singleLine = true)
                        Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                            notes.forEach { note ->
                                TextButton(
                                    onClick = {
                                        val added = sharedText.trim()
                                        // On a Link item, web addresses in the shared text join its links
                                        // (up to MAX_LINKS); any other words go to its note.
                                        val urls = if (note.kind == "Link") extractUrls(added) else emptyList()
                                        val rest = if (urls.isEmpty()) added else urls.fold(added) { t, u -> t.replace(u, "") }.trim()
                                        val links = if (urls.isEmpty()) note.allLinks else cleanLinks(note.allLinks + urls)
                                        val updated = note.copy(
                                            uri = if (note.kind == "Link") links.firstOrNull().orEmpty() else note.uri,
                                            extraLinks = if (note.kind == "Link") links.drop(1) else note.extraLinks,
                                            detail = when {
                                                rest.isBlank() -> note.detail
                                                note.detail.isBlank() -> rest
                                                else -> note.detail.trimEnd() + "\n" + rest
                                            }
                                        )
                                        entries = entries.map { if (it.id == note.id) updated else it }
                                        saveEntries(context, entries)
                                        Toast.makeText(context, "Added to \"${note.title.ifBlank { note.kind }}\"", Toast.LENGTH_SHORT).show()
                                        pickNoteForShare = false
                                        showAdd = false
                                        sharedText = ""
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    // Small type icon + title, so items of different types are easy to tell apart.
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Shelf.entries.firstOrNull { it.kind == note.kind }?.let { shelf ->
                                            ComposeImage(
                                                painter = painterResource(shelf.icon),
                                                contentDescription = shelf.label,
                                                colorFilter = iconColorFilter(),
                                                modifier = Modifier.size(22.dp)
                                            )
                                            Spacer(Modifier.width(8.dp))
                                        }
                                        Text(note.title.ifBlank { note.kind }, maxLines = 1, color = ink)
                                    }
                                }
                            }
                            if (notes.isEmpty()) Text("Nothing found.", color = Color.Gray)
                        }
                    }
                },
                confirmButton = {},
                dismissButton = { TextButton(onClick = { pickNoteForShare = false }) { Text("Cancel") } }
            )
        }

        selected?.let { entry ->
            AlertDialog(
                onDismissRequest = { selected = null },
                title = { Text(entry.title) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(entry.kind.uppercase(), color = coral, style = MaterialTheme.typography.labelMedium)
                        if (entry.kind == "Event" && entry.eventDate.isNotBlank()) {
                            Text("${formatEventDate(entry.eventDate)}${if (entry.eventTime.isNotBlank()) " · ${entry.eventTime}" else ""}", fontWeight = FontWeight.SemiBold)
                        }
                        if (entry.detail.isNotBlank()) Text(entry.detail)
                        PhotoGallery(entry.photos)
                        if (entry.kind != "Photo") entry.allLinks.forEach { LinkPill(it) }
                        FolderLine(entry, styled = true)
                        if (entry.kind == "Event" && entry.reminder >= 0) {
                            Text("Reminder: ${Reminders.describe(entry)}", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                        }
                        Text("Saved on this device", color = Color.Gray, style = MaterialTheme.typography.labelSmall)
                    }
                },
                confirmButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = {
                            editTitle = entry.title
                            editDetail = entry.detail
                            editUri = entry.uri
                            editMoreLinks = entry.extraLinks
                            editPhotos = entry.photos
                            editTape = entry.tape
                            editSticker = entry.sticker
                            editEventDate = entry.eventDate
                            editEventTime = entry.eventTime
                            editReminder = entry.reminder
                            editPhotoError = ""
                            editKind = entry.kind
                            editFolder = entry.folder
                            editSub = entry.subfolder
                            editingEntry = entry
                            selected = null
                        }) { Text("Edit") }
                        if (entry.kind == "Place") {
                            TextButton(onClick = { openInMaps(context, entry) }) { Text("Maps") }
                        }
                        TextButton(onClick = { shareItem(context, entry) }) { Text("Share") }
                    }
                },
                dismissButton = {
                    TextButton(onClick = { selected = null }) { Text("Close") }
                }
            )
        }

        editingEntry?.let { entry ->
            AlertDialog(
                onDismissRequest = { editingEntry = null },
                title = { Text("Edit item") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        // The type can be changed (e.g. a photo with a link becomes a place).
                        KindPicker(selectedKind = editKind, onChange = { editKind = it })
                        OutlinedTextField(
                            value = editTitle,
                            onValueChange = { editTitle = it },
                            label = { Text(if (editKind == "Photo") "Caption (optional)" else "Title") },
                            singleLine = true
                        )
                        if (editKind == "Link") {
                            LinkFields(listOf(editUri) + editMoreLinks) { all -> editUri = all.first(); editMoreLinks = all.drop(1) }
                        } else if (editKind == "Place") {
                            OutlinedTextField(
                                value = editUri,
                                onValueChange = { editUri = it },
                                label = { Text("Maps link or address") }
                            )
                        }
                        PhotoPickerRow(
                            photos = editPhotos,
                            busy = photoBusy,
                            onAdd = { pickPhotos() },
                            onRemove = { path -> editPhotos = editPhotos - path },
                            onMakeCover = { path -> editPhotos = listOf(path) + (editPhotos - path) }
                        )
                        if (editPhotoError.isNotBlank()) Text(editPhotoError, color = MaterialTheme.colorScheme.error)
                        if (editKind == "Event") {
                            OutlinedButton(onClick = {
                                val current = runCatching { LocalDate.parse(editEventDate) }.getOrDefault(LocalDate.now())
                                DatePickerDialog(
                                    context,
                                    { _, year, month, day -> editEventDate = LocalDate.of(year, month + 1, day).toString() },
                                    current.year, current.monthValue - 1, current.dayOfMonth
                                ).show()
                            }) {
                                Text("Choose date: ${formatEventDate(editEventDate)}")
                            }
                            OutlinedTextField(
                                value = editEventTime,
                                onValueChange = { editEventTime = it },
                                label = { Text("Time (optional)") },
                                singleLine = true
                            )
                            ReminderPicker(editReminder) { editReminder = it; if (it >= 0) needNotifications() }
                        }
                        OutlinedTextField(
                            value = editDetail,
                            onValueChange = { editDetail = it },
                            label = { Text("A little note") },
                            minLines = 2
                        )
                        FolderPicker(pickerRefs, FolderRef(editFolder, editSub), onChange = { editFolder = it.folder; editSub = it.sub }, onNew = { newFolderFor = if (mineFolder != null) "editsub" else "edit" })
                        DecorationPicker(editTape, editSticker, onTape = { editTape = it }, onSticker = { editSticker = it })
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (editKind == "Photo" && editPhotos.isEmpty()) {
                            editPhotoError = "A photo item needs at least one photo."
                        } else if (editTitle.isNotBlank() || editKind == "Photo") {
                            val updated = entry.copy(
                                title = editTitle.trim(),
                                detail = editDetail.trim(),
                                kind = editKind,
                                uri = if (editKind == "Link") cleanLinks(listOf(editUri) + editMoreLinks).firstOrNull().orEmpty() else cleanLink(editUri),
                                extraLinks = if (editKind == "Link") cleanLinks(listOf(editUri) + editMoreLinks).drop(1) else emptyList(),
                                photos = editPhotos,
                                eventDate = if (editKind == "Event") editEventDate.trim().ifBlank { LocalDate.now().toString() } else entry.eventDate,
                                eventTime = if (editKind == "Event") editEventTime.trim() else entry.eventTime,
                                reminder = if (editKind == "Event") editReminder else Reminders.NONE,
                                tape = editTape,
                                sticker = editSticker,
                                folder = editFolder,
                                subfolder = if (editFolder.isBlank()) "" else editSub
                            )
                            entries = entries.map { if (it.id == entry.id) updated else it }
                            saveEntries(context, entries)
                            editingEntry = null
                        }
                    }) { Text("Save changes") }
                },
                dismissButton = {
                    TextButton(onClick = { editingEntry = null }) { Text("Cancel") }
                }
            )
        }

        if (askDeleteSelected) {
            val count = selectedIds.size
            AlertDialog(
                onDismissRequest = { askDeleteSelected = false },
                title = { Text(if (count == 1) "Delete this item?" else "Delete $count items?") },
                text = { Text("They'll be removed from your collection, and from your friend's copy at the next sync.") },
                confirmButton = {
                    TextButton(onClick = {
                        entries = entries.filterNot { it.id in selectedIds }
                        saveEntries(context, entries)
                        selectedIds = emptySet()
                        askDeleteSelected = false
                    }) { Text("Delete") }
                },
                dismissButton = {
                    TextButton(onClick = { askDeleteSelected = false }) { Text("Cancel") }
                }
            )
        }

        // ---------------------------------------------------------- folders
        if (showMoveToFolder) {
            MoveToFolderDialog(
                count = selectedIds.size,
                refs = moveRefs,
                onMove = { ref ->
                    entries = entries.map { if (it.id in selectedIds) it.copy(folder = ref.folder, subfolder = ref.sub) else it }
                    saveEntries(context, entries)
                    selectedIds = emptySet()
                    showMoveToFolder = false
                },
                onNew = { showMoveToFolder = false; newFolderFor = "move" },
                onDismiss = { showMoveToFolder = false }
            )
        }

        newFolderFor?.let { target ->
            FolderNameDialog(
                title = if (target in setOf("sub", "addsub", "editsub")) "New folder in ${mineFolder.orEmpty()}" else "New folder",
                initial = "",
                confirm = "Create",
                onConfirm = { raw ->
                    val parent = mineFolder
                    val name = if (target in setOf("sub", "addsub", "editsub")) {
                        // A sub-folder of the open folder: opened ("sub"), or chosen in the add / edit window.
                        if (parent != null) Folders.addSub(context, entries, parent, raw)?.let { sub ->
                            when (target) {
                                "sub" -> mineSub = sub
                                "addsub" -> { addFolder = parent; addSub = sub }
                                else -> { editFolder = parent; editSub = sub }
                            }
                        }
                        null // handled above
                    } else Folders.add(context, entries, raw)
                    if (name != null) when (target) {
                        "tab" -> mineFolder = name
                        "add" -> { addFolder = name; addSub = "" }
                        "edit" -> { editFolder = name; editSub = "" }
                        "move" -> {
                            entries = entries.map { if (it.id in selectedIds) it.copy(folder = name, subfolder = "") else it }
                            saveEntries(context, entries)
                            selectedIds = emptySet()
                        }
                    }
                    newFolderFor = null
                },
                onDismiss = { newFolderFor = null }
            )
        }

        folderMenuFor?.let { name ->
            FolderMenuDialog(
                name = name,
                count = entries.count { it.folder == name },
                shownAsTab = name !in Folders.hidden,
                tape = Folders.tapes[name].orEmpty(),
                color = Folders.colors[name].orEmpty(),
                onTape = { Folders.setTape(context, entries, name, it) },
                onColor = { Folders.setColor(context, entries, name, it) },
                onRename = { folderMenuFor = null; renameFolderFor = name },
                onToggleTab = {
                    Folders.setShownAsTab(context, entries, name, name in Folders.hidden)
                    folderMenuFor = null
                },
                onDelete = { folderMenuFor = null; deleteFolderFor = name },
                onDismiss = { folderMenuFor = null }
            )
        }

        renameFolderFor?.let { old ->
            FolderNameDialog(
                title = "Rename folder",
                initial = old,
                confirm = "Rename",
                onConfirm = { raw ->
                    Folders.rename(context, entries, old, raw)?.let { (name, updated) ->
                        if (updated != entries) {
                            entries = updated
                            saveEntries(context, entries)
                        }
                        if (mineFolder == old) mineFolder = name
                    }
                    renameFolderFor = null
                },
                onDismiss = { renameFolderFor = null }
            )
        }

        // ---------------------------------------------------------- sub-folders (one level)
        val subParent = mineFolder
        if (subParent != null) {
            subMenuFor?.let { sub ->
                SubfolderMenuDialog(
                    folder = subParent,
                    sub = sub,
                    count = entries.count { it.folder == subParent && it.subfolder == sub },
                    onRename = { subMenuFor = null; renameSubFor = sub },
                    onDelete = { subMenuFor = null; deleteSubFor = sub },
                    onDismiss = { subMenuFor = null },
                    onChooseCover = if (entries.any { it.folder == subParent && it.subfolder == sub && it.photos.isNotEmpty() })
                        ({ subMenuFor = null; coverFor = sub }) else null
                )
            }
            coverFor?.let { sub ->
                CoverPickerDialog(
                    sub = sub,
                    photos = entries.filter { it.folder == subParent && it.subfolder == sub }
                        .sortedByDescending { it.created }.flatMap { it.photos }.distinct(),
                    current = Folders.coverOf(subParent, sub),
                    onPick = { photo -> Folders.setCover(context, subParent, sub, photo); coverFor = null },
                    onDismiss = { coverFor = null }
                )
            }
            renameSubFor?.let { old ->
                FolderNameDialog(
                    title = "Rename folder",
                    initial = old,
                    confirm = "Rename",
                    onConfirm = { raw ->
                        Folders.renameSub(context, entries, subParent, old, raw)?.let { (name, updated) ->
                            if (updated != entries) {
                                entries = updated
                                saveEntries(context, entries)
                            }
                            if (mineSub == old) mineSub = name
                        }
                        renameSubFor = null
                    },
                    onDismiss = { renameSubFor = null }
                )
            }
            deleteSubFor?.let { sub ->
                val count = entries.count { it.folder == subParent && it.subfolder == sub }
                AlertDialog(
                    onDismissRequest = { deleteSubFor = null },
                    title = { Text("Delete \"$sub\"?") },
                    text = {
                        Text(
                            if (count == 0) "The folder is empty."
                            else "The ${if (count == 1) "item stays" else "$count items stay"} in $subParent, outside any folder."
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            val updated = Folders.deleteSub(context, entries, subParent, sub)
                            if (updated != entries) {
                                entries = updated
                                saveEntries(context, entries)
                            }
                            if (mineSub == sub) mineSub = null
                            deleteSubFor = null
                        }) { Text("Delete") }
                    },
                    dismissButton = { TextButton(onClick = { deleteSubFor = null }) { Text("Cancel") } }
                )
            }
        }

        deleteFolderFor?.let { name ->
            DeleteFolderDialog(
                name = name,
                count = entries.count { it.folder == name },
                onDelete = {
                    val updated = Folders.delete(context, entries, name)
                    if (updated != entries) {
                        entries = updated
                        saveEntries(context, entries)
                    }
                    if (mineFolder == name) mineFolder = null
                    deleteFolderFor = null
                },
                onDismiss = { deleteFolderFor = null }
            )
        }
    }
}

internal fun formatEventDate(raw: String): String {
    return runCatching {
        LocalDate.parse(raw).format(java.time.format.DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.getDefault()))
    }.getOrDefault(raw)
}

@Composable
internal fun EventCalendar(
    entries: List<Entry>,
    onSelect: (Entry) -> Unit,
    selectedDate: LocalDate,
    onDateSelected: (LocalDate) -> Unit
) {
    var month by remember { mutableStateOf(YearMonth.now()) }
    val eventEntries = entries.filter { it.kind == "Event" && runCatching { LocalDate.parse(it.eventDate) }.isSuccess }
    val eventsByDate = eventEntries.groupBy { it.eventDate }
    val firstDayOffset = month.atDay(1).dayOfWeek.value - 1
    val dayCount = month.lengthOfMonth()
    val cellCount = ((firstDayOffset + dayCount + 6) / 7) * 7
    val selectedEvents = eventsByDate[selectedDate.toString()].orEmpty().sortedBy { it.eventTime }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 90.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text("Your events", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("${eventEntries.size} saved", color = Color.Gray, style = MaterialTheme.typography.labelMedium)
        }
        Surface(shape = RoundedCornerShape(20.dp), color = Color.White) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = { month = month.minusMonths(1); onDateSelected(month.atDay(1)) }) { Text("‹ Previous") }
                    Text("${month.month.getDisplayName(TextStyle.FULL, Locale.getDefault())} ${month.year}", fontWeight = FontWeight.Bold)
                    TextButton(onClick = { month = month.plusMonths(1); onDateSelected(month.atDay(1)) }) { Text("Next ›") }
                }
                Row(Modifier.fillMaxWidth()) {
                    listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").forEach { day ->
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            Text(day, color = Color.Gray, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                for (week in 0 until cellCount / 7) {
                    Row(Modifier.fillMaxWidth()) {
                        for (weekday in 0..6) {
                            val cellIndex = week * 7 + weekday
                            val dayNumber = cellIndex - firstDayOffset + 1
                            if (dayNumber in 1..dayCount) {
                                val date = month.atDay(dayNumber)
                                val hasEvents = eventsByDate.containsKey(date.toString())
                                val isSelected = selectedDate == date
                                Surface(
                                    onClick = { onDateSelected(date) },
                                    modifier = Modifier.weight(1f).padding(2.dp).height(48.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (isSelected) coral.copy(alpha = 0.18f) else Color.Transparent
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                        Text(dayNumber.toString(), fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal)
                                        Text(if (hasEvents) "•" else " ", color = coral, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            } else {
                                Spacer(Modifier.weight(1f).height(48.dp))
                            }
                        }
                    }
                }
            }
        }
        Text(formatEventDate(selectedDate.toString()), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (selectedEvents.isEmpty()) {
            Surface(shape = RoundedCornerShape(16.dp), color = Color.White) {
                Text("No events on this day yet", modifier = Modifier.fillMaxWidth().padding(16.dp), color = Color.Gray)
            }
        } else {
            selectedEvents.forEach { event -> EventRow(event, showDate = false) { onSelect(event) } }
        }

        // Every event of the month shown above, in date order.
        val monthEvents = eventEntries
            .filter { YearMonth.from(LocalDate.parse(it.eventDate)) == month }
            .sortedWith(compareBy({ it.eventDate }, { it.eventTime }))
        Text(
            "This month",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 8.dp)
        )
        if (monthEvents.isEmpty()) {
            Surface(shape = RoundedCornerShape(16.dp), color = Color.White) {
                Text("No events this month", modifier = Modifier.fillMaxWidth().padding(16.dp), color = Color.Gray)
            }
        } else {
            monthEvents.forEach { event -> EventRow(event, showDate = true) { onSelect(event) } }
        }
    }
}

/** One event in the calendar lists: icon, title, date (optional) and time, a bit of its note. */
@Composable
private fun EventRow(event: Entry, showDate: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = Color.White
    ) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            ComposeImage(
                painter = painterResource(R.drawable.icon_events_line),
                contentDescription = null,
                colorFilter = iconColorFilter(),
                modifier = Modifier.size(26.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(event.title, fontWeight = FontWeight.Bold)
                val whenText = listOfNotNull(
                    if (showDate) formatEventDate(event.eventDate) else null,
                    event.eventTime.takeIf { it.isNotBlank() }
                ).joinToString(" · ")
                if (whenText.isNotBlank()) Text(whenText, color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                if (event.detail.isNotBlank()) Text(event.detail, color = Color.Gray, style = MaterialTheme.typography.bodySmall, maxLines = 2)
            }
            Text("›", color = coral, style = MaterialTheme.typography.titleLarge)
        }
    }
}

/** Details of one of the friend's items: same as yours, but read-only. */
@Composable
private fun FriendEntryDialog(entry: Entry, friendName: String, onClose: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(entry.title) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(entry.kind.uppercase(), color = coral, style = MaterialTheme.typography.labelMedium)
                if (entry.kind == "Event" && entry.eventDate.isNotBlank()) {
                    Text("${formatEventDate(entry.eventDate)}${if (entry.eventTime.isNotBlank()) " · ${entry.eventTime}" else ""}", fontWeight = FontWeight.SemiBold)
                }
                if (entry.detail.isNotBlank()) Text(entry.detail)
                PhotoGallery(entry.photos)
                // Links come from the other phone: the pill only opens normal web addresses.
                if (entry.kind != "Photo") entry.allLinks.forEach { LinkPill(it) }
                FolderLine(entry, styled = false)
                Text(if (friendName.isNotBlank()) "From $friendName" else "From your friend", color = Color.Gray, style = MaterialTheme.typography.labelSmall)
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (entry.kind == "Place") {
                    TextButton(onClick = { openInMaps(context, entry) }) { Text("Maps") }
                }
                TextButton(onClick = { shareItem(context, entry) }) { Text("Share") }
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } }
    )
}

@Composable
private fun FriendCollection(modifier: Modifier = Modifier, search: String = "") {
    val context = LocalContext.current
    val copy by io.github.kifkif_scrapbook.sync.FriendStore.get(context).data.collectAsState()
    val friend = copy
    var shelf by remember { mutableStateOf(Shelf.All) }
    var calendarDate by remember { mutableStateOf(LocalDate.now()) }
    var selected by remember { mutableStateOf<Entry?>(null) }
    var folder by remember { mutableStateOf<String?>(null) }
    var foldersFolded by remember { mutableStateOf(false) }
    var sub by remember { mutableStateOf<String?>(null) }
    var showAll by remember { mutableStateOf(false) }
    // The friend's folders, from their items: the one with the newest item first.
    val friendFolders = friend?.entries.orEmpty()
        .filter { it.folder.isNotBlank() }
        .groupBy { it.folder }
        .entries.sortedByDescending { group -> group.value.maxOf { it.created } }
        .map { it.key }
    LaunchedEffect(friendFolders) { if (folder != null && folder !in friendFolders) folder = null }
    val newIds by io.github.kifkif_scrapbook.sync.FriendStore.get(context).newIds.collectAsState()
    // "New" ribbons show during this visit; leaving the tab marks everything as seen.
    DisposableEffect(Unit) {
        onDispose { io.github.kifkif_scrapbook.sync.FriendStore.get(context).markAllSeen() }
    }

    val name = friend?.name.orEmpty()
    val caption = if (friend == null) "Nothing received yet"
    else (if (name.isNotBlank()) "$name · " else "") + "${friend.entries.size} little things · updated " +
        java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
            .format(java.util.Date(friend.receivedAt))

    // Same scrapbook as yours, read-only: tapping shows details, nothing can be edited.
    CollectionView(
        entries = friend?.entries.orEmpty(),
        shelf = shelf,
        onShelfChange = { shelf = it },
        caption = caption,
        emptyTitle = when {
            friend == null -> "Your friend's discoveries"
            name.isNotBlank() -> "Nothing from $name here yet"
            else -> "Nothing here yet"
        },
        emptyText = if (friend == null)
            "Once you're paired, open KifKif on both phones on the same Wi-Fi: your friend's collection will appear here."
        else "Your friend hasn't saved anything of this kind.",
        onSelect = { selected = it },
        onLongPress = { selected = it },
        newIds = newIds,
        calendarDate = calendarDate,
        onCalendarDateChange = { calendarDate = it },
        modifier = modifier,
        folders = friendFolders,
        folder = folder,
        onFolderChange = { folder = it },
        foldersFolded = foldersFolded,
        onFoldersFoldedChange = { foldersFolded = it },
        subfolder = sub,
        onSubfolderChange = { sub = it },
        showAllInFolder = showAll,
        onShowAllInFolderChange = { showAll = it },
        search = search
    )
    selected?.let { entry -> FriendEntryDialog(entry, friendName = name, onClose = { selected = null }) }
}

/**
 * Moves the item [fromId] to the place of [toId] (same type only). The type's position
 * values are kept and handed out again in the new order, so items of other types and
 * newer items (which get higher positions) are not affected.
 */
internal fun moveEntry(entries: List<Entry>, fromId: String, toId: String): List<Entry> {
    val from = entries.firstOrNull { it.id == fromId } ?: return entries
    val to = entries.firstOrNull { it.id == toId } ?: return entries
    if (from.kind != to.kind || from.id == to.id) return entries
    val sameType = entries.filter { it.kind == from.kind }.sortedByDescending { it.pos }.toMutableList()
    val fromIndex = sameType.indexOfFirst { it.id == fromId }
    val toIndex = sameType.indexOfFirst { it.id == toId }
    sameType.add(toIndex, sameType.removeAt(fromIndex))
    // Same slots, highest first; strictly decreasing even if two items shared a position.
    val slots = sameType.map { it.pos }.sortedDescending().toMutableList()
    for (i in 1 until slots.size) if (slots[i] >= slots[i - 1]) slots[i] = slots[i - 1] - 1
    val newPos = sameType.mapIndexed { i, e -> e.id to slots[i] }.toMap()
    return entries.map { e -> newPos[e.id]?.let { e.copy(pos = it) } ?: e }
}

/**
 * Set when the saved items couldn't be fully read. The untouched saved data was copied
 * to `files/recovery/` first, so nothing is lost even if the user keeps using the app.
 */
object StorageHealth {
    var damagedCopy by mutableStateOf<String?>(null)
}

internal fun loadEntries(context: Context): List<Entry> {
    val raw = context.getSharedPreferences("kifkif_entries", Context.MODE_PRIVATE).getString("entries", "[]") ?: "[]"
    val array = runCatching { JSONArray(raw) }.getOrNull()
    if (array == null) {
        keepDamagedCopy(context, raw)
        return emptyList()
    }
    // Keep every readable item; if any can't be read, keep a copy of the original data too.
    var unreadable = 0
    val entries = (0 until array.length()).mapNotNull { i ->
        runCatching { entryFromJson(array.getJSONObject(i)) }.getOrNull().also { if (it == null) unreadable++ }
    }
    if (unreadable > 0) keepDamagedCopy(context, raw)
    return entries
}

/** Copies the saved data, as it is, to `files/recovery/` (once per distinct content). */
private fun keepDamagedCopy(context: Context, raw: String) {
    runCatching {
        val dir = File(context.filesDir, "recovery").apply { mkdirs() }
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        val name = "entries-" + digest.take(8).joinToString("") { "%02x".format(it) } + ".json"
        val file = File(dir, name)
        if (!file.exists()) file.writeText(raw)
        StorageHealth.damagedCopy = name
    }
}

internal fun saveEntries(context: Context, entries: List<Entry>) {
    val array = JSONArray()
    entries.forEach { e -> array.put(e.toJson()) }
    context.getSharedPreferences("kifkif_entries", Context.MODE_PRIVATE)
        .edit().putString("entries", array.toString()).apply()
    // If the friend is on the same Wi-Fi, push the change after a short delay.
    io.github.kifkif_scrapbook.sync.LanSync.get(context).syncSoon()
    // Event reminders follow the items (added, changed, deleted).
    Reminders.sync(context, entries)
}


private fun copyPhotoToPrivateStorage(context: Context, source: Uri): String? {
    return runCatching {
        val photosDir = File(context.filesDir, "photos")
        if (!photosDir.exists()) photosDir.mkdirs()
        val destination = File(photosDir, "${UUID.randomUUID()}.jpg")
        context.contentResolver.openInputStream(source).use { input ->
            requireNotNull(input) { "Could not open selected photo" }
            FileOutputStream(destination).use { output -> input.copyTo(output) }
        }
        destination.absolutePath
    }.getOrNull()
}

@Composable
private fun PhotoPreview(pathOrUri: String) {
    val context = LocalContext.current
    val bitmap by produceState<android.graphics.Bitmap?>(initialValue = null, pathOrUri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                if (pathOrUri.startsWith("content://")) {
                    context.contentResolver.openInputStream(Uri.parse(pathOrUri))?.use {
                        BitmapFactory.decodeStream(it)
                    }
                } else {
                    BitmapFactory.decodeFile(pathOrUri)
                }
            }.getOrNull()
        }
    }

    if (bitmap != null) {
        ComposeImage(
            bitmap = bitmap!!.asImageBitmap(),
            contentDescription = "Saved photo",
            modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
            contentScale = ContentScale.Fit
        )
    } else {
        Text("Photo couldn't be loaded", color = Color.Gray)
    }
}

@Composable
private fun PhotoThumbnail(pathOrUri: String) {
    val context = LocalContext.current
    val bitmap by produceState<android.graphics.Bitmap?>(initialValue = null, pathOrUri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                if (pathOrUri.startsWith("content://")) {
                    context.contentResolver.openInputStream(Uri.parse(pathOrUri))?.use {
                        BitmapFactory.decodeStream(it)
                    }
                } else {
                    BitmapFactory.decodeFile(pathOrUri)
                }
            }.getOrNull()
        }
    }

    if (bitmap != null) {
        ComposeImage(
            bitmap = bitmap!!.asImageBitmap(),
            contentDescription = "Photo: saved in your collection",
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop
        )
    } else {
        Text("📷", style = MaterialTheme.typography.displaySmall)
    }
}

