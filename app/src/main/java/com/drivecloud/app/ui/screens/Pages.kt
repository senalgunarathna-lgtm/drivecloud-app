package com.drivecloud.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Search
import com.drivecloud.app.ui.components.DcButton as Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import com.drivecloud.app.ui.components.DcTextButton as TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivecloud.app.data.Found
import com.drivecloud.app.data.TrashItem
import com.drivecloud.app.ui.CloudViewModel
import com.drivecloud.app.ui.Page
import com.drivecloud.app.ui.Photo
import com.drivecloud.app.ui.ViewerState
import com.drivecloud.app.ui.components.*
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.Bright
import com.drivecloud.app.ui.theme.Muted
import com.drivecloud.app.ui.theme.OnAccent
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A full-screen page with a back button and a title. */
@Composable
fun PageFrame(
    title: String,
    onBack: () -> Unit,
    action: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(AppBackground)
            // Touches must not fall through to the screen underneath
            .pointerInput(Unit) { detectTapGestures { } }
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
    ) {
        Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Bright)
            }
            Spacer(Modifier.width(6.dp))
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                color = Bright,
                modifier = Modifier.weight(1f)
            )
            action()
        }
        content()
    }
}

/** A card with an icon, two lines of text and optional buttons. */
@Composable
fun InfoRow(
    icon: ImageVector,
    title: String,
    detail: String,
    onClick: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val feel = rememberFeel()
    Row(
        Modifier
            .fillMaxWidth()
            .glass(RoundedCornerShape(18.dp))
            .then(
                if (onClick != null) {
                    Modifier.clickable {
                        feel(Feel.CLICK)
                        onClick()
                    }
                } else {
                    Modifier
                }
            )
            .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = Accent, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Bright, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        actions()
    }
}

private fun folderName(path: String) = path.substringBeforeLast('/', "").ifEmpty { "Drive" }

// ---- trash

@Composable
fun TrashPage(vm: CloudViewModel) {
    var version by remember { mutableIntStateOf(0) }
    var items by remember { mutableStateOf<List<TrashItem>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var erasing by remember { mutableStateOf<TrashItem?>(null) }
    var emptying by remember { mutableStateOf(false) }

    LaunchedEffect(version) {
        vm.load { it.trash() }
            .onSuccess { items = it; error = null }
            .onFailure { items = emptyList(); error = it.message }
    }

    PageFrame(
        "Trash",
        onBack = { vm.page = Page.NONE },
        action = {
            if (!items.isNullOrEmpty()) {
                TextButton(onClick = { emptying = true }) { Text("Empty", color = Accent) }
            }
        }
    ) {
        when {
            items == null -> LoadingPattern("Opening the trash…")
            items.orEmpty().isEmpty() -> Text(error ?: "The trash is empty.", color = Muted)
            else -> LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(items.orEmpty(), key = { it.id }) { item ->
                    InfoRow(
                        icon = if (item.isDirectory) Icons.Default.Folder else Icons.AutoMirrored.Filled.InsertDriveFile,
                        title = item.name,
                        detail = "${formatSize(item.size)} · ${formatDate(item.deletedAt)} · was in ${folderName(item.original)}"
                    ) {
                        IconButton(onClick = { vm.restore(item.id) { version++ } }) {
                            Icon(Icons.Default.RestoreFromTrash, contentDescription = "Put back", tint = Bright)
                        }
                        IconButton(onClick = { erasing = item }) {
                            Icon(Icons.Default.DeleteForever, contentDescription = "Delete for good", tint = Muted)
                        }
                    }
                }
            }
        }
    }

    erasing?.let { item ->
        ConfirmDialog(
            title = "Delete for good?",
            text = "${item.name} will be removed from the drive. This can't be undone.",
            confirm = "Delete",
            onConfirm = { vm.erase(item.id) { version++ } },
            onDismiss = { erasing = null }
        )
    }
    if (emptying) {
        ConfirmDialog(
            title = "Empty the trash?",
            text = "All ${items.orEmpty().size} items will be removed from the drive. This can't be undone.",
            confirm = "Empty trash",
            onConfirm = { vm.erase(null) { version++ } },
            onDismiss = { emptying = false }
        )
    }
}

// ---- activity history

@Composable
fun ActivityPage(vm: CloudViewModel) {
    val result by produceState<Result<List<com.drivecloud.app.data.Activity>>?>(null) {
        value = vm.load { it.activity() }
    }
    PageFrame("Activity", onBack = { vm.page = Page.NONE }) {
        val list = result?.getOrNull()
        when {
            result == null -> LoadingPattern("Loading activity…")
            list == null -> Text(result?.exceptionOrNull()?.message ?: "Can't load activity", color = Muted)
            list.isEmpty() -> Text("Nothing has happened yet.", color = Muted)
            else -> LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(list) { item ->
                    InfoRow(
                        icon = Icons.AutoMirrored.Filled.InsertDriveFile,
                        title = "${item.device} ${item.action} ${item.path.substringAfterLast('/')}",
                        detail = "${formatDate(item.time)} ${formatTime(item.time)}" +
                            if (item.size > 0) " · ${formatSize(item.size)}" else ""
                    )
                }
            }
        }
    }
}

private fun formatTime(seconds: Double): String =
    java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
        .format(java.util.Date((seconds * 1000).toLong()))

// ---- connecting to a PC

@Composable
fun ConnectPage(vm: CloudViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(vm.server.url) }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun connect(address: String, pairingCode: String) {
        busy = true
        error = null
        scope.launch {
            error = vm.pair(address, pairingCode)
            busy = false
            if (error == null) {
                vm.showToast("Connected to ${vm.server.name}")
                vm.page = Page.NONE
            }
        }
    }

    fun scan() {
        // A failure inside Google's scanner must never close the app; it is shown as a message instead
        val started = runCatching {
            val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
            GmsBarcodeScanning.getClient(context, options).startScan()
        }
        if (started.isFailure) {
            error = "The scanner isn't available. Type the code instead."
            return
        }
        started.getOrThrow()
            .addOnSuccessListener { barcode ->
                val link = android.net.Uri.parse(barcode.rawValue.orEmpty())
                val address = if (link.scheme == "drivecloud") link.getQueryParameter("url") else null
                val pairingCode = if (address != null) link.getQueryParameter("code") else null
                if (address != null && pairingCode != null) {
                    url = address
                    connect(address, pairingCode)
                } else {
                    error = "That isn't a Drive Cloud code"
                }
            }
            .addOnFailureListener { error = "The scanner isn't available. Type the code instead." }
    }

    PageFrame("Connect a PC", onBack = { vm.page = Page.NONE }) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(
                "On the PC, open Drive Cloud, go to Phones and press “Pair my phone”. " +
                    "For a friend's drive, scan the invite they show you.",
                color = Muted,
                fontSize = 13.sp
            )
            Button(
                onClick = { scan() },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(56.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = OnAccent)
            ) {
                Icon(Icons.Default.QrCodeScanner, contentDescription = null)
                Spacer(Modifier.width(10.dp))
                Text("Scan QR code", fontWeight = FontWeight.SemiBold)
            }
            // A friend's watch pass: eight letters, no address to type
            var passCode by remember { mutableStateOf("") }
            OutlinedTextField(
                value = passCode,
                onValueChange = { passCode = it.uppercase().filter(Char::isLetterOrDigit).take(8) },
                label = { Text("Watch a friend's drive: 8-letter code") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (passCode.length == 8) {
                Button(
                    onClick = {
                        busy = true
                        error = null
                        scope.launch {
                            error = vm.watch(passCode)
                            busy = false
                            if (error == null) {
                                vm.showToast("Watching ${vm.server.name}")
                                vm.page = Page.NONE
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = OnAccent)
                ) { Text("Start watching", fontWeight = FontWeight.SemiBold) }
            }
            Text("Or type what the PC shows", color = Muted, fontSize = 13.sp)
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text("PC address") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.filter(Char::isDigit).take(6) },
                label = { Text("6-digit code") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = { connect(url, code) },
                enabled = !busy && code.length == 6,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Bright, contentColor = OnAccent)
            ) {
                Text("Connect", fontWeight = FontWeight.SemiBold)
            }
            if (busy) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { MorphingLoader(size = 40.dp) }
            error?.let { Text(it, color = androidx.compose.ui.graphics.Color(0xFFFF8A80), fontSize = 13.sp) }
        }
    }
}

/** Asks before obeying a pairing link from outside the app, which could point anywhere. */
@Composable
fun PairLinkDialog(vm: CloudViewModel) {
    val link = vm.pairLink ?: return
    val address = link.getQueryParameter("url")
    val code = link.getQueryParameter("code")
    if (address == null || code == null) {
        vm.pairLink = null
        return
    }
    ConfirmDialog(
        title = "Connect to this PC?",
        text = "$address\n\nOnly continue if this is your PC, or one a friend you trust is showing you. " +
            "Files you upload will go there.",
        confirm = "Connect",
        onConfirm = { vm.connectFromLink(address, code) },
        onDismiss = { vm.pairLink = null }
    )
}
