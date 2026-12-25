package io.github.kifkif_scrapbook

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Surface
import androidx.compose.material.icons.filled.Sync
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Share
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.rememberCoroutineScope
import io.github.kifkif_scrapbook.sync.RemotePairing
import kotlinx.coroutines.launch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay
import androidx.compose.material3.OutlinedTextField
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import io.github.kifkif_scrapbook.sync.FriendStore
import io.github.kifkif_scrapbook.sync.CollectionTooLarge
import io.github.kifkif_scrapbook.sync.SyncFile
import io.github.kifkif_scrapbook.sync.LanStatus
import io.github.kifkif_scrapbook.sync.SyncStatus
import io.github.kifkif_scrapbook.sync.LanSync
import io.github.kifkif_scrapbook.sync.Pairing
import io.github.kifkif_scrapbook.sync.PairingStore
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState

/**
 * Connect tab — QR pairing.
 *
 * One phone shows a QR code holding a fresh secret key; the friend's phone scans it.
 * Both then share that key, which encrypts everything the two phones exchange.
 * No network is used at all: pairing happens face to face, through the camera.
 */
@Composable
fun ConnectScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember { PairingStore(context.applicationContext) }
    val lan = remember { LanSync.get(context.applicationContext) }
    // Reloaded when pairing changes elsewhere (e.g. finished from an invite reply).
    var pairing by remember(io.github.kifkif_scrapbook.sync.PairingState.isPaired) { mutableStateOf(store.load()) }
    /** A key being shown as a QR code, not saved until the user confirms. */
    var showing by remember { mutableStateOf<Pairing?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var askUnpair by remember { mutableStateOf(false) }
    var editPolaroid by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // One photo for the polaroid, shrunk and kept in its own folder (only on this phone).
    val polaroidPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            savePhotoShrunk(context, uri, folder = "polaroid")?.let { AppSettings.choosePolaroidPhoto(it) }
        }
    }

    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val text = result.contents ?: return@rememberLauncherForActivityResult // scan cancelled
        val key = Pairing.keyFromQr(text)
        if (key == null) {
            message = "That's not a KifKif pairing code. Ask your friend to open Connect → Show my code."
        } else {
            val p = Pairing(key, System.currentTimeMillis())
            store.save(p)
            pairing = p
            lan.refresh()
            message = "Paired! Your phones can now share your collections."
        }
    }

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(4.dp))

        message?.let {
            Explanation(it)
            TextButton(onClick = { message = null }) { Text("OK") }
        }

        val current = pairing
        val qr = showing
        when {
            qr != null -> ShowCode(
                pairing = qr,
                onDone = {
                    store.save(qr)
                    pairing = qr
                    showing = null
                    lan.refresh()
                    message = "Paired! Your phones can now share your collections."
                },
                onCancel = { showing = null }
            )

            current != null -> {
                val friendName = FriendStore.get(context).data.collectAsState().value?.name.orEmpty()
                val names = AppSettings.myName.ifBlank { "You" } + " & " + friendName.ifBlank { "your friend" }
                val since = if (current.since > 0) "since " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(current.since)) else ""
                val hasPhoto = AppSettings.polaroidPhoto.isNotBlank()
                // Custom caption, or: names + date when there's a photo, "paired since…" when there isn't.
                val caption = AppSettings.polaroidCaption.ifBlank {
                    if (hasPhoto) listOf(names, since).filter { it.isNotBlank() }.joinToString(", ")
                    else "paired $since".trim()
                }
                PolaroidNote(
                    title = names,
                    text = caption,
                    photo = AppSettings.polaroidPhoto.takeIf { hasPhoto },
                    onClick = { editPolaroid = true }
                )
                if (!hasPhoto && AppSettings.polaroidCaption.isBlank()) {
                    Text("Tap the polaroid to add a photo or a caption", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(4.dp))
                SyncCard(lan)
                FromAfarCard()
                TextButton(onClick = { askUnpair = true }) { Text("Unpair", color = Color.Gray) }
            }

            else -> {
                PolaroidNote(
                    "Find your person",
                    "How to pair: one person shows a code, the other scans it."
                )
                Spacer(Modifier.height(4.dp))
                Button(onClick = {
                    message = null
                    showing = Pairing.create()
                }) {
                    Icon(Icons.Default.QrCode2, null)
                    Text("  Show my code")
                }
                OutlinedButton(onClick = {
                    message = null
                    scanner.launch(
                        ScanOptions()
                            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                            .setPrompt("Scan the code on your friend's phone")
                            .setBeepEnabled(false)
                            .setOrientationLocked(false)
                    )
                }) {
                    Icon(Icons.Default.QrCodeScanner, null)
                    Text("  Scan friend's code")
                }
                Text(
                    "Scanning uses the camera only while the scanner is open",
                    color = Color.Gray,
                    style = MaterialTheme.typography.labelSmall,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                PairFromAfar(onMessage = { message = it })
            }
        }
    }

    if (editPolaroid) {
        var captionDraft by remember { mutableStateOf(AppSettings.polaroidCaption) }
        AlertDialog(
            onDismissRequest = { editPolaroid = false },
            title = { Text("Your polaroid") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            polaroidPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }) { Text(if (AppSettings.polaroidPhoto.isBlank()) "Choose photo" else "Change photo") }
                        if (AppSettings.polaroidPhoto.isNotBlank()) {
                            TextButton(onClick = { AppSettings.choosePolaroidPhoto("") }) { Text("Remove photo") }
                        }
                    }
                    OutlinedTextField(
                        value = captionDraft,
                        onValueChange = { captionDraft = it.take(60) },
                        label = { Text("Caption") },
                        placeholder = { Text("paired since…") },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    AppSettings.choosePolaroidCaption(captionDraft.trim())
                    editPolaroid = false
                }) { Text("Done") }
            },
            dismissButton = { TextButton(onClick = { editPolaroid = false }) { Text("Cancel") } }
        )
    }

    if (askUnpair) {
        AlertDialog(
            onDismissRequest = { askUnpair = false },
            title = { Text("Unpair?") },
            text = {
                Text(
                    "This phone will forget the shared key and delete your friend's collection from this phone. " +
                        "To share again, you'll need to pair again."
                )
            },
            confirmButton = {
                Button(onClick = {
                    askUnpair = false
                    store.clear()
                    FriendStore.get(context).clear() // also forget their collection
                    AppSettings.choosePolaroidPhoto("") // and the polaroid of this pairing
                    AppSettings.choosePolaroidCaption("")
                    pairing = null
                    message = null
                    lan.refresh()
                }) { Text("Unpair") }
            },
            dismissButton = { TextButton(onClick = { askUnpair = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ShowCode(pairing: Pairing, onDone: () -> Unit, onCancel: () -> Unit) {
    // While the code is visible, block screenshots and screen recording,
    // and hide it from the "recent apps" preview.
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val window = context.findActivity()?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    Explanation("Let your friend scan this with KifKif (Connect → Scan friend's code).")
    QrCode(
        Pairing.qrText(pairing.key),
        Modifier
            .fillMaxWidth()
            .widthIn(max = 300.dp)
            .aspectRatio(1f)
            .clip(RoundedCornerShape(16.dp))
    )
    Text(
        "This code is like a house key: only show it to your friend, in person. " +
            "Never send it or post it.",
        color = Color.Gray,
        style = MaterialTheme.typography.bodySmall,
        textAlign = TextAlign.Center
    )
    Button(onClick = onDone) { Text("Done — my friend scanned it") }
    OutlinedButton(onClick = onCancel) { Text("Cancel") }
}

/** Draws [text] as a crisp black-on-white QR code. */
@Composable
private fun QrCode(text: String, modifier: Modifier = Modifier) {
    val bitmap = remember(text) {
        val matrix = QRCodeWriter().encode(
            text,
            BarcodeFormat.QR_CODE,
            0,
            0,
            mapOf(
                EncodeHintType.MARGIN to 2,
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M
            )
        )
        val pixels = IntArray(matrix.width * matrix.height) { i ->
            if (matrix[i % matrix.width, i / matrix.width]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        }
        Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    Image(
        bitmap = bitmap,
        contentDescription = "Pairing code",
        modifier = modifier.background(Color.White),
        // Keep the squares sharp when scaled up.
        filterQuality = FilterQuality.None
    )
}

/**
 * Everything about syncing in one card: a status dot, what's happening,
 * the last sync time, and one button that fits the situation.
 */
@Composable
private fun SyncCard(lan: LanSync) {
    val context = LocalContext.current
    val state by lan.state.collectAsState()
    val sync by lan.sync.collectAsState()
    val friendCopy by FriendStore.get(context).data.collectAsState()

    // After a while without finding the friend, explain the usual reasons.
    var slow by remember(state.lookingSinceMs) { mutableStateOf(false) }
    LaunchedEffect(state.lookingSinceMs) {
        if (state.status == LanStatus.Looking) {
            val waited = SystemClock.elapsedRealtime() - state.lookingSinceMs
            delay((30_000L - waited).coerceAtLeast(0L))
            slow = true
        }
    }

    val status = state.status
    val syncing = sync == SyncStatus.Syncing
    val savedName = friendCopy?.name.orEmpty()
    val (dot, headline, detail) = when (status) {
        LanStatus.FriendHere -> Triple(
            Color(0xFF6DBE8C),
            if (syncing) "Syncing your collections…" else savedName.ifBlank { "Your friend" } + " is on this Wi-Fi",
            when (val s = sync) {
                is SyncStatus.Done -> "All synced. Their collection is in the Friend tab."
                is SyncStatus.Failed -> s.message
                else -> null
            }
        )
        LanStatus.Looking -> Triple(
            Color(0xFFFFC857),
            "Looking for " + savedName.ifBlank { "your friend" } + "…",
            if (!slow) "Open KifKif on your friend's phone too, on the same Wi-Fi."
            else "Still not found. Check that KifKif is open on both phones, on the same Wi-Fi."
        )
        LanStatus.NotOnWifi -> Triple(Color.LightGray, "Not on Wi-Fi", "You both need to be on the same Wi-Fi network to sync.")
        is LanStatus.Failed -> Triple(coral, "Something went wrong", status.message)
        LanStatus.NotPaired, LanStatus.Off -> Triple(Color.LightGray, "Not looking", null)
    }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = PaperCream,
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (syncing || status == LanStatus.Looking) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = dot)
                } else {
                    Box(Modifier.size(12.dp).background(dot, CircleShape))
                }
                Spacer(Modifier.width(10.dp))
                Text(headline, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = ink)
            }
            detail?.let { Text(it, color = Color.Gray, style = MaterialTheme.typography.bodyMedium) }
            friendCopy?.let {
                Text(
                    "Last synced " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it.receivedAt)),
                    color = Color.Gray,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            // One button, matching the situation.
            when (status) {
                LanStatus.FriendHere -> Button(
                    onClick = { lan.syncNow() },
                    enabled = !syncing,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Sync, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (syncing) "Syncing…" else "Sync now")
                }
                LanStatus.NotOnWifi -> OutlinedButton(
                    onClick = { runCatching { context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) } },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Open Wi-Fi settings") }
                is LanStatus.Failed -> OutlinedButton(
                    onClick = { lan.refresh() },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Try again") }
                else -> Unit
            }
        }
    }
}

/**
 * Sync from afar: send this phone's collection as an encrypted file through any app,
 * or open the file the friend sent.
 */
@Composable
private fun FromAfarCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            message = runCatching { SyncFile.open(context, uri) }
                .fold({ if (it > 0) "Collection updated: $it new." else "Collection updated." }, { SyncFile.message(it) })
            busy = false
        }
    }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = PaperCream,
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("From afar", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = ink)
            Text("Not on the same Wi-Fi? Send your collection as a file only your friend can open.", color = Color.Gray, style = MaterialTheme.typography.bodyMedium)
            Button(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        busy = true
                        message = ""
                        runCatching { SyncFile.create(context) }
                            .onSuccess { runCatching { SyncFile.share(context, it) } }
                            .onFailure { message = if (it is CollectionTooLarge) it.userMessage else "Couldn't create the file." }
                        busy = false
                    }
                },
                shape = RoundedCornerShape(50),
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (busy) "Preparing…" else "Send my collection") }
            OutlinedButton(
                enabled = !busy,
                onClick = { openFile.launch(arrayOf("*/*")) },
                shape = RoundedCornerShape(50),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Open a sync file") }
            if (message.isNotBlank()) Text(message, color = coral, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Explanation(text: String) {
    Text(text, color = Color.Gray, textAlign = TextAlign.Center)
}

private tailrec fun Context.findActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Pairing from afar (see [RemotePairing]): "Pair from afar" creates an invite to send through
 * any messenger; while it waits for a reply, it can be sent again or cancelled. The invite
 * carries the user's name, so it is asked for first if it's empty.
 */
@Composable
private fun PairFromAfar(onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf(RemotePairing.pending(context)) }
    var askName by remember { mutableStateOf(false) }

    fun send(file: java.io.File) = RemotePairing.share(context, file)
    fun createAndSend() = scope.launch {
        runCatching { RemotePairing.createInvite(context) }
            .onSuccess { pending = RemotePairing.pending(context); send(it) }
            .onFailure { onMessage(RemotePairing.message(it)) }
    }

    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Box(Modifier.weight(1f).height(1.dp).background(Color.Gray.copy(alpha = 0.3f)))
        Text("  far apart?  ", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
        Box(Modifier.weight(1f).height(1.dp).background(Color.Gray.copy(alpha = 0.3f)))
    }
    val waiting = pending
    if (waiting == null) {
        Button(onClick = { if (AppSettings.myName.isBlank()) askName = true else createAndSend() }) {
            Icon(Icons.Default.Share, null)
            Text("  Pair from afar")
        }
        Text(
            "Sends an invite through any messenger. Nothing secret or private is in it.",
            color = Color.Gray,
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center
        )
    } else {
        val until = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(waiting.expires))
        Card(colors = CardDefaults.cardColors(containerColor = PaperCream), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Invite sent", style = MaterialTheme.typography.titleMedium)
                Text(
                    "When your friend opens it in KifKif, they'll send you a reply. Open it here to finish.",
                    style = MaterialTheme.typography.bodySmall
                )
                Text("Valid until $until · one use", color = Color.Gray, style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        scope.launch { RemotePairing.inviteFile(context)?.let { send(it) } }
                    }) { Text("Send it again") }
                    TextButton(onClick = { RemotePairing.cancel(context); pending = null }) { Text("Cancel") }
                }
            }
        }
    }

    if (askName) {
        var draft by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { askName = false },
            title = { Text("Your name first") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Your invite will say who it's from.")
                    androidx.compose.material3.OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it.take(30) },
                        label = { Text("Your name") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (draft.isNotBlank()) {
                        AppSettings.chooseName(draft)
                        askName = false
                        createAndSend()
                    }
                }) { Text("Continue") }
            },
            dismissButton = { TextButton(onClick = { askName = false }) { Text("Cancel") } }
        )
    }
}
