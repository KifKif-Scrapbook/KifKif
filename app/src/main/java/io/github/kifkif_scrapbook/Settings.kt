package io.github.kifkif_scrapbook

import android.content.Context
import androidx.compose.material3.Switch
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import android.os.Build
import android.content.pm.PackageManager
import android.Manifest
import android.content.SharedPreferences
import android.graphics.Typeface
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * A background selectable in Settings, with its matching accent color
 * (icons, + button, selected labels...). [recolorIcons] is false when the
 * drawings already match (they were drawn in coral, for Peach).
 */
class BackgroundOption(
    val key: String,
    val label: String,
    val res: Int,
    val accent: Color,
    val recolorIcons: Boolean = true
)

val BACKGROUNDS = listOf(
    BackgroundOption("cream", "Cream", R.drawable.kifkif_background, CoralBase, recolorIcons = false),
    BackgroundOption("peach", "Peach", R.drawable.background_peach, CoralBase, recolorIcons = false),
    BackgroundOption("dotted", "Dotted", R.drawable.background_dotted, CoralBase, recolorIcons = false),
    BackgroundOption("lined", "Lined", R.drawable.background_lined, Color(0xFF6E8FB5)),
    BackgroundOption("grid", "Grid paper", R.drawable.background_grid, Color(0xFFE26F96)),
    BackgroundOption("daisies", "Daisies", R.drawable.background_daisies, Color(0xFFEE8445)),
    BackgroundOption("sage", "Sage", R.drawable.background_sage, Color(0xFF6B8C55)),
    BackgroundOption("sky", "Sky", R.drawable.background_sky, Color(0xFF3F7EA6)),
    BackgroundOption("kraft", "Kraft", R.drawable.background_kraft, Color(0xFFB56B4B))
)

/** A font selectable in Settings: [file] in assets/fonts, or "" for the phone's normal font. */
class FontOption(val file: String, val label: String)

/**
 * Personal look settings, saved on this phone only (they're not synced:
 * the friend sees this collection in their own chosen style).
 * Kept as Compose state, so changing them updates the whole app at once.
 */
object AppSettings {
    const val DEFAULT_FONT = "kifkif_hand.ttf"

    private var prefs: SharedPreferences? = null

    var background by mutableStateOf(BACKGROUNDS.first().key)
        private set
    var font by mutableStateOf(DEFAULT_FONT)
        private set

    /** Changes whenever the decorations allowed per type change, so cards redraw. */
    var decoVersion by mutableStateOf(0)
        private set

    /** The Connect polaroid on this phone (not synced): a photo path and a caption ("" = defaults). */
    var polaroidPhoto by mutableStateOf("")
        private set
    var polaroidCaption by mutableStateOf("")
        private set

    /** Background sync at home (off by default). */
    var autoSync by mutableStateOf(false)
        private set

    /** The user's first name or nickname, sent (encrypted) to the paired friend with the collection. */
    var myName by mutableStateOf("")
        private set

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("kifkif_settings", Context.MODE_PRIVATE)
        prefs = p
        background = p.getString("background", null)?.takeIf { key -> BACKGROUNDS.any { it.key == key } }
            ?: BACKGROUNDS.first().key
        font = p.getString("font", null) ?: DEFAULT_FONT
        myName = p.getString("name", null).orEmpty()
        polaroidPhoto = p.getString("polaroid_photo", null)?.takeIf { java.io.File(it).isFile }.orEmpty()
        polaroidCaption = p.getString("polaroid_caption", null).orEmpty()
        autoSync = p.getBoolean("auto_sync", false)
    }

    fun chooseAutoSync(on: Boolean) {
        autoSync = on
        prefs?.edit()?.putBoolean("auto_sync", on)?.apply()
    }

    /** Sets the polaroid photo ("" to remove it); the previous photo file is deleted. */
    fun choosePolaroidPhoto(path: String) {
        if (polaroidPhoto.isNotBlank() && polaroidPhoto != path) runCatching { java.io.File(polaroidPhoto).delete() }
        polaroidPhoto = path
        prefs?.edit()?.putString("polaroid_photo", path)?.apply()
    }

    fun choosePolaroidCaption(caption: String) {
        polaroidCaption = caption.filter { !it.isISOControl() }.take(60)
        prefs?.edit()?.putString("polaroid_caption", polaroidCaption)?.apply()
    }

    fun chooseName(name: String) {
        myName = cleanName(name)
        prefs?.edit()?.putString("name", myName)?.apply()
    }

    /** Names are short and plain: no line breaks or invisible characters, 30 characters max. */
    fun cleanName(raw: String?): String =
        raw.orEmpty().filter { !it.isISOControl() }.trim().take(30)

    /** Read straight from storage, for the sync code running in the background. */
    fun savedName(context: Context): String =
        cleanName(context.getSharedPreferences("kifkif_settings", Context.MODE_PRIVATE).getString("name", null))

    fun chooseBackground(key: String) {
        background = key
        prefs?.edit()?.putString("background", key)?.apply()
    }

    /** Tapes the automatic decoration may use on items of [kind] (drawing names). */
    fun allowedTapes(kind: String): Set<String> =
        prefs?.getStringSet("deco_tapes_$kind", null)?.toSet() ?: TAPE_CHOICES.keys

    /** Stickers the automatic decoration may use on items of [kind] (drawing names). */
    fun allowedStickers(kind: String): Set<String> =
        prefs?.getStringSet("deco_stickers_$kind", null)?.toSet() ?: DEFAULT_STICKERS[kind].orEmpty().toSet()

    fun chooseAllowedTapes(kind: String, names: Set<String>) {
        prefs?.edit()?.putStringSet("deco_tapes_$kind", names)?.apply()
        decoVersion++
    }

    fun chooseAllowedStickers(kind: String, names: Set<String>) {
        prefs?.edit()?.putStringSet("deco_stickers_$kind", names)?.apply()
        decoVersion++
    }

    /** For backups: the per-type automatic decorations the user changed, as {kind: {tapes, stickers}}. */
    fun decorationsJson(): org.json.JSONObject {
        val out = org.json.JSONObject()
        val p = prefs ?: return out
        listOf("Photo", "Place", "Link", "Note", "Event").forEach { kind ->
            val o = org.json.JSONObject()
            p.getStringSet("deco_tapes_$kind", null)?.let { o.put("tapes", org.json.JSONArray(it.toList())) }
            p.getStringSet("deco_stickers_$kind", null)?.let { o.put("stickers", org.json.JSONArray(it.toList())) }
            if (o.length() > 0) out.put(kind, o)
        }
        return out
    }

    /** From a backup ("Replace"): only known kinds and drawings are kept. */
    fun restoreDecorations(o: org.json.JSONObject) {
        listOf("Photo", "Place", "Link", "Note", "Event").forEach { kind ->
            val d = o.optJSONObject(kind)
            if (d == null) {
                resetDecorations(kind)
                return@forEach
            }
            fun names(key: String, allowed: Set<String>): Set<String>? = d.optJSONArray(key)?.let { a ->
                (0 until minOf(a.length(), 100)).map { a.optString(it) }.filter { it in allowed }.toSet()
            }
            names("tapes", TAPE_CHOICES.keys)?.let { chooseAllowedTapes(kind, it) }
            names("stickers", STICKER_CHOICES.keys)?.let { chooseAllowedStickers(kind, it) }
        }
    }

    /** Back to the default automatic decorations for [kind]. */
    fun resetDecorations(kind: String) {
        prefs?.edit()?.remove("deco_tapes_$kind")?.remove("deco_stickers_$kind")?.apply()
        decoVersion++
    }

    fun chooseFont(file: String) {
        font = file
        prefs?.edit()?.putString("font", file)?.apply()
    }

    val backgroundOption: BackgroundOption
        get() = BACKGROUNDS.firstOrNull { it.key == background } ?: BACKGROUNDS.first()

    val backgroundRes: Int get() = backgroundOption.res

    val accent: Color get() = backgroundOption.accent

    /** Every .ttf/.otf in assets/fonts, plus the phone's normal font. */
    fun availableFonts(context: Context): List<FontOption> {
        val files = runCatching { context.assets.list("fonts")?.toList() }.getOrNull().orEmpty()
            .filter { it.endsWith(".ttf", true) || it.endsWith(".otf", true) }
            .sortedWith(compareBy({ it != DEFAULT_FONT }, { it }))
        return files.map { FontOption(it, fontLabel(it)) } + FontOption("", "Simple (phone font)")
    }

    private fun fontLabel(file: String): String =
        if (file == DEFAULT_FONT) "KifKif (default)"
        else file.substringBeforeLast('.').removePrefix("font_").replace('_', ' ')
            .replaceFirstChar { it.uppercase() }
}

// ------------------------------------------------------------------ icon colors

private val iconFilters = mutableMapOf<String, ColorFilter>()

/**
 * Recolors the hand-drawn icons to the theme's accent:
 * a two-tone mapping by brightness. The darker strokes become the accent color,
 * the lighter paper square a pale version of it, so the texture is kept.
 * Returns null for Peach (the drawings are already coral).
 */
@Composable
internal fun iconColorFilter(): ColorFilter? {
    val option = AppSettings.backgroundOption
    if (!option.recolorIcons) return null
    return iconFilters.getOrPut(option.key) { twoTone(option.accent) }
}

private fun twoTone(accent: Color): ColorFilter {
    // Brightness of the strokes (~0.50) and of the paper square (~0.80).
    val low = 0.50f
    val high = 0.80f
    fun dark(c: Float) = c * 255f * 0.9f
    fun pale(c: Float) = (c + (1f - c) * 0.62f) * 255f
    val rows = listOf(accent.red, accent.green, accent.blue).map { c ->
        val d = dark(c)
        val p = pale(c)
        // out = d + (p - d) * (brightness - low) / (high - low), as a color matrix row.
        val k = (p - d) / (255f * (high - low))
        val offset = d - (p - d) * low / (high - low)
        floatArrayOf(0.299f * k, 0.587f * k, 0.114f * k, 0f, offset)
    }
    val matrix = rows[0] + rows[1] + rows[2] + floatArrayOf(0f, 0f, 0f, 1f, 0f)
    return ColorFilter.colorMatrix(ColorMatrix(matrix))
}

// ------------------------------------------------------------------ fonts

private val fontCache = mutableMapOf<String, FontFamily>()

/** Loads a font from assets/fonts once; falls back to the normal font if it's missing or broken. */
internal fun loadFont(context: Context, file: String): FontFamily {
    if (file.isEmpty()) return FontFamily.Default
    return fontCache.getOrPut(file) {
        runCatching { FontFamily(Typeface.createFromAsset(context.assets, "fonts/$file")) }
            .getOrDefault(FontFamily.Default)
    }
}

/** Every text style of the app in [font], so all screens, dialogs and buttons match. */
internal fun kifkifTypography(font: FontFamily): Typography {
    val t = Typography()
    fun TextStyle.f() = copy(fontFamily = font)
    return Typography(
        displayLarge = t.displayLarge.f(), displayMedium = t.displayMedium.f(), displaySmall = t.displaySmall.f(),
        headlineLarge = t.headlineLarge.f(), headlineMedium = t.headlineMedium.f(), headlineSmall = t.headlineSmall.f(),
        titleLarge = t.titleLarge.f(), titleMedium = t.titleMedium.f(), titleSmall = t.titleSmall.f(),
        bodyLarge = t.bodyLarge.f(), bodyMedium = t.bodyMedium.f(), bodySmall = t.bodySmall.f(),
        labelLarge = t.labelLarge.f(), labelMedium = t.labelMedium.f(), labelSmall = t.labelSmall.f()
    )
}

/** The font chosen in Settings. Reading it here means text updates when the choice changes. */
@Composable
internal fun handFont(): FontFamily = loadFont(LocalContext.current, AppSettings.font)

// ------------------------------------------------------------------ the Settings screen

/**
 * A small preview of a background. Decoded at a reduced size: eight full-size
 * backgrounds at once would use a lot of memory.
 */
@Composable
private fun BackgroundPreview(res: Int, label: String) {
    val context = LocalContext.current
    val bitmap by produceState<android.graphics.Bitmap?>(initialValue = null, res) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                android.graphics.BitmapFactory.decodeResource(
                    context.resources, res,
                    android.graphics.BitmapFactory.Options().apply { inSampleSize = 8 }
                )
            }.getOrNull()
        }
    }
    bitmap?.let {
        Image(
            bitmap = it.asImageBitmap(),
            contentDescription = label,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    }
}

/**
 * Backup section: "Save a backup" writes one file (items, photos, settings) where the user
 * chooses; "Restore a backup" reads one, then asks whether to add to or replace the collection.
 */
@Composable
private fun BackupSetting(onDataChanged: () -> Unit) {
    val context = LocalContext.current
    val hand = handFont()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<BackupContents?>(null) }

    val saveTo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            message = runCatching { Backup.export(context, uri) }
                .fold({ "Backup saved: $it items." }, { "Couldn't save the backup. Please try another place." })
            busy = false
        }
    }
    val openFrom = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            runCatching { Backup.read(context, uri) }
                .onSuccess { pending = it; message = "" }
                .onFailure { message = if (it is NotABackup) "This file isn't a KifKif backup." else "Couldn't read this file." }
            busy = false
        }
    }

    Text("Backup", fontFamily = hand, fontSize = 20.sp, color = ink)
    Text(
        "Save all your items, photos and settings in one file, to restore them later or on a new phone. " +
            "The file isn't password-protected: keep it somewhere safe.",
        fontSize = 13.sp,
        color = ink.copy(alpha = 0.65f)
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(enabled = !busy, onClick = { saveTo.launch(Backup.suggestedFileName()) }) { Text("Save a backup") }
        OutlinedButton(enabled = !busy, onClick = { openFrom.launch(arrayOf("*/*")) }) { Text("Restore") }
    }
    if (busy) Text("Working…", fontSize = 13.sp, color = ink.copy(alpha = 0.65f))
    if (message.isNotBlank()) Text(message, fontSize = 13.sp, color = coral)

    pending?.let { contents ->
        val date = if (contents.createdAt > 0)
            java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(contents.createdAt)) else ""
        AlertDialog(
            onDismissRequest = { contents.discard(); pending = null },
            title = { Text("Restore ${contents.entries.size} items?") },
            text = {
                Text(
                    (if (date.isNotBlank()) "Backup from $date. " else "") +
                        "Add them to your collection (items you already have are kept), " +
                        "or replace your collection and settings with the backup."
                )
            },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = {
                        pending = null
                        scope.launch {
                            busy = true
                            message = runCatching { Backup.restore(context, contents, replace = false) }
                                .fold({ "Added $it items." }, { "Couldn't restore the backup." })
                            busy = false
                            onDataChanged()
                        }
                    }) { Text("Add to my collection") }
                    TextButton(onClick = {
                        pending = null
                        scope.launch {
                            busy = true
                            message = runCatching { Backup.restore(context, contents, replace = true) }
                                .fold({ "Collection restored: $it items." }, { "Couldn't restore the backup." })
                            busy = false
                            onDataChanged()
                        }
                    }) { Text("Replace my collection") }
                }
            },
            dismissButton = { TextButton(onClick = { contents.discard(); pending = null }) { Text("Cancel") } }
        )
    }
}

/**
 * "Decorations by type": for each item type, tick the tapes and stickers the automatic
 * decoration may use. A decoration picked on an item itself always wins.
 */
@Composable
private fun DecorationsByTypeSetting() {
    val hand = handFont()
    var kind by remember { mutableStateOf("Place") }
    val version = AppSettings.decoVersion // read so the ticks refresh after a change
    val tapes = remember(kind, version) { AppSettings.allowedTapes(kind) }
    val stickers = remember(kind, version) { AppSettings.allowedStickers(kind) }

    Text("Decorations by type", fontFamily = hand, fontSize = 20.sp, color = ink)
    Text(
        "Choose which tapes and stickers appear automatically on each type.",
        fontSize = 13.sp,
        color = ink.copy(alpha = 0.65f)
    )
    KindPicker(selectedKind = kind, onChange = { kind = it })
    Text("Tapes", fontSize = 13.sp, color = ink.copy(alpha = 0.7f))
    MultiDecorationRow(TAPE_CHOICES, tapes, wide = true) { name ->
        AppSettings.chooseAllowedTapes(kind, if (name in tapes) tapes - name else tapes + name)
    }
    Text("Stickers", fontSize = 13.sp, color = ink.copy(alpha = 0.7f))
    MultiDecorationRow(STICKER_CHOICES, stickers, wide = false) { name ->
        AppSettings.chooseAllowedStickers(kind, if (name in stickers) stickers - name else stickers + name)
    }
    TextButton(onClick = { AppSettings.resetDecorations(kind) }) { Text("Reset $kind to default") }
}

/** "Sync automatically at home": switch + what it means, honestly. */
@Composable
private fun AutoSyncSetting() {
    val context = LocalContext.current
    val hand = handFont()
    var notificationsDenied by remember { mutableStateOf(false) }

    // Android 13+: ask before showing "Lina added 3 new things".
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationsDenied = !granted
        AppSettings.chooseAutoSync(true)
        io.github.kifkif_scrapbook.sync.SyncService.startIfEnabled(context)
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Sync automatically at home", fontFamily = hand, fontSize = 20.sp, color = ink)
            Text(
                "When both on the same Wi-Fi, your collections update by themselves",
                fontSize = 13.sp,
                color = ink.copy(alpha = 0.65f)
            )
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = AppSettings.autoSync,
            onCheckedChange = { on ->
                if (on) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        AppSettings.chooseAutoSync(true)
                        io.github.kifkif_scrapbook.sync.SyncService.startIfEnabled(context)
                    }
                } else {
                    AppSettings.chooseAutoSync(false)
                    io.github.kifkif_scrapbook.sync.SyncService.stop(context)
                }
            }
        )
    }
    if (AppSettings.autoSync) {
        Text(
            "Android shows a small notification while this is on, " +
                "you can hide it by clicking on Hide this notification : syncing keeps working." +
                "On some phones you need to allow KifKif to run in the background in the battery settings.",
            fontSize = 12.sp,
            color = ink.copy(alpha = 0.6f)
        )
        // Opens Android's switch for just this notification category.
        TextButton(onClick = {
            io.github.kifkif_scrapbook.sync.SyncNotifications.ensureChannels(context)
            val intent = android.content.Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, io.github.kifkif_scrapbook.sync.SyncNotifications.CHANNEL_BACKGROUND)
            runCatching { context.startActivity(intent) }
        }) { Text("Hide this notification") }
    }
    if (notificationsDenied) {
        Text(
            "Notifications are off: syncing still works, but you won't be updated if your friend adds something.",
            fontSize = 12.sp,
            color = coral
        )
    }
}

@Composable
internal fun SettingsScreen(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** Called after a backup was restored, so the collection on screen is reloaded. */
    onDataChanged: () -> Unit = {}
) {
    val context = LocalContext.current
    val hand = handFont()
    val fonts = remember { AppSettings.availableFonts(context) }

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            // A cream paper panel, so text stays readable on every background.
            .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 96.dp)
            .background(PaperCream.copy(alpha = 0.94f), RoundedCornerShape(24.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Settings", fontFamily = hand, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = ink, modifier = Modifier.weight(1f))
            TextButton(onClick = onClose) { Text("Done", fontFamily = hand, fontSize = 18.sp) }
        }

        // The user's name: shown to the friend instead of "your friend".
        Text("Your name", fontFamily = hand, fontSize = 20.sp, color = ink)
        var nameDraft by remember { mutableStateOf(AppSettings.myName) }
        OutlinedTextField(
            value = nameDraft,
            onValueChange = {
                nameDraft = it.take(30)
                AppSettings.chooseName(nameDraft)
            },
            placeholder = { Text("e.g. Athena") },
            singleLine = true,
            supportingText = { Text("Only your paired friend sees it, after your next sync.") },
            modifier = Modifier.fillMaxWidth()
        )

        // Background sync at home.
        AutoSyncSetting()

        // Backup: save everything to one file, or restore it.
        BackupSetting(onDataChanged)

        // Which tapes and stickers appear automatically on each type.
        DecorationsByTypeSetting()

        // Backgrounds: small previews, tap to choose.
        Text("Background", fontFamily = hand, fontSize = 20.sp, color = ink)
        // Rows of four.
        BACKGROUNDS.chunked(4).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            row.forEach { option ->
                val selected = AppSettings.background == option.key
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Surface(
                        onClick = { AppSettings.chooseBackground(option.key) },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(if (selected) 3.dp else 1.dp, if (selected) coral else Color.White),
                        shadowElevation = if (selected) 4.dp else 1.dp,
                        modifier = Modifier.fillMaxWidth().aspectRatio(0.45f)
                    ) {
                        BackgroundPreview(option.res, option.label)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        option.label,
                        fontFamily = hand,
                        fontSize = 14.sp,
                        color = if (selected) coral else ink,
                        maxLines = 1
                    )
                }
            }
            // A short last row keeps the same tile size (empty cells fill the gap).
            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
        }

        // Fonts: each name written in its own font.
        Text("Font", fontFamily = hand, fontSize = 20.sp, color = ink)
        fonts.forEach { option ->
            val selected = AppSettings.font == option.file
            Surface(
                onClick = { AppSettings.chooseFont(option.file) },
                shape = RoundedCornerShape(16.dp),
                color = if (selected) Color.White else PaperCream.copy(alpha = 0.85f),
                border = if (selected) BorderStroke(2.dp, coral) else null,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(option.label, fontFamily = loadFont(context, option.file), fontSize = 20.sp, color = ink)
                        Text(
                            "Café à Noël · 0123456789",
                            fontFamily = loadFont(context, option.file),
                            fontSize = 15.sp,
                            color = ink.copy(alpha = 0.6f)
                        )
                    }
                    if (selected) Text("✓", color = coral, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Text(
            "Your choices are saved on this phone only. Your friend sees your collection in their own style.",
            color = ink.copy(alpha = 0.6f),
            fontSize = 13.sp
        )
    }
}
