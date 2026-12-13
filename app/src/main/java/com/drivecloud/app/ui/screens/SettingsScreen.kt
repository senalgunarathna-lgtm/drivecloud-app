package com.drivecloud.app.ui.screens

import com.drivecloud.app.ui.Creator
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateContentSize
import kotlinx.coroutines.launch
import com.drivecloud.app.ui.components.FreeUpSpaceControls
import com.drivecloud.app.data.Online
import android.Manifest
import android.app.KeyguardManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import com.drivecloud.app.ui.components.DcButton as Button
import androidx.compose.material3.ButtonDefaults
import com.drivecloud.app.ui.components.DcFilterChip as FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.drivecloud.app.ui.components.DcOutlinedButton as OutlinedButton
import androidx.compose.material3.OutlinedTextField
import com.drivecloud.app.ui.components.DcSwitch as Switch
import androidx.compose.material3.Text
import com.drivecloud.app.ui.components.DcTextButton as TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivecloud.app.auth.AuthManager
import com.drivecloud.app.data.Server
import com.drivecloud.app.data.Servers
import com.drivecloud.app.transfer.Camera
import com.drivecloud.app.ui.CloudViewModel
import com.drivecloud.app.transfer.LinkService
import com.drivecloud.app.ui.DownloadDest
import com.drivecloud.app.ui.HapticLevel
import com.drivecloud.app.ui.MotionLevel
import com.drivecloud.app.ui.Page
import com.drivecloud.app.ui.PingState
import com.drivecloud.app.ui.SortMode
import com.drivecloud.app.ui.ThumbQuality
import com.drivecloud.app.ui.components.ConfirmDialog
import com.drivecloud.app.ui.components.Feel
import com.drivecloud.app.ui.components.feel
import com.drivecloud.app.ui.components.rememberFeel
import com.drivecloud.app.ui.components.clearPreviewCache
import com.drivecloud.app.ui.components.glass
import com.drivecloud.app.ui.components.previewCacheKb
import com.drivecloud.app.ui.components.rememberRemoteImage
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.AccentChoice
import com.drivecloud.app.ui.theme.Look
import com.drivecloud.app.ui.theme.SpeedChoice
import com.drivecloud.app.ui.theme.ThemeChoice
import com.google.firebase.auth.FirebaseAuth
import com.drivecloud.app.ui.theme.AppBg
import com.drivecloud.app.ui.theme.Bright
import com.drivecloud.app.ui.theme.Muted

@Composable
fun SettingsScreen(vm: CloudViewModel) {
    val prefs = vm.prefs
    val context = LocalContext.current
    val view = LocalView.current
    val uriHandler = LocalUriHandler.current
    var urlDraft by remember(vm.server.id, vm.server.url) { mutableStateOf(vm.server.url) }
    var folderDraft by remember(prefs.uploadFolder) { mutableStateOf(prefs.uploadFolder) }
    var cacheKb by remember { mutableIntStateOf(previewCacheKb()) }
    var removing by remember { mutableStateOf<Server?>(null) }

    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) vm.showToast("Notifications are off in Android settings")
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 190.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium, color = Bright)

        Profile(vm)

        Online.update?.let { found ->
            Section("Update ready") {
                val scope = rememberCoroutineScope()
                Text("Version ${found.version} is ready on GitHub.", color = Bright, fontSize = 14.sp)
                Primary("Update now") {
                    vm.showToast("Downloading the update")
                    scope.launch { Online.install(context, found)?.let(vm::showToast) }
                }
            }
        }

        Group("Backup and space", "What gets copied, and freeing room", Icons.Default.CloudUpload) {
            Section("Backup") {
                BackupControls(vm)
            }

            Section("Free up space") {
                FreeUpSpaceControls()
            }

            Section("Notifications") {
                Toggle("Tell me when my PC starts sharing", prefs.connectAlerts) { on ->
                    prefs.setConnectAlerts(on)
                    LinkService.update(context)
                    if (on && Build.VERSION.SDK_INT >= 33) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                Text(
                    "Arrives within seconds. Android shows a quiet ongoing notice while the app listens.",
                    color = Muted,
                    fontSize = 12.sp
                )
            }

            Section("Upload") {
                OutlinedTextField(
                    value = folderDraft,
                    onValueChange = { folderDraft = it },
                    label = { Text("Upload folder on the drive") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (folderDraft != prefs.uploadFolder) {
                    Primary("Save folder") {
                        prefs.setUploadFolder(folderDraft)
                        folderDraft = prefs.uploadFolder
                    }
                }
            }

            Section("Downloads") {
                Text("Save location", color = Bright)
                ChoiceRow(
                    options = DownloadDest.entries.map { it to it.label },
                    selected = prefs.downloadDest,
                    onSelect = { prefs.setDownloadDest(it) }
                )
            }
        }

        Group("Computers and friends", "Pair, switch, or watch a friend's drive", Icons.Default.Devices) {
            Section("Your PCs") {
                Servers.all.forEach { server ->
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.switchServer(server.id) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                            if (server.id == vm.server.id) {
                                Icon(Icons.Default.Check, contentDescription = "In use", tint = Accent)
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(server.name, color = Bright, fontWeight = FontWeight.Medium)
                            Text(
                                server.url.removePrefix("http://") + when {
                                    server.token.isEmpty() -> " · not paired"
                                    !server.canWrite -> " · read-only"
                                    else -> ""
                                },
                                color = Muted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = { removing = server }) {
                            Icon(Icons.Default.Delete, contentDescription = "Remove", tint = Muted)
                        }
                    }
                }
                Primary("Connect a PC (QR code)") { vm.page = Page.CONNECT }
                Primary("Watch a friend's drive (QR or pass code)") { vm.page = Page.CONNECT }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val dot = when (vm.pingState) {
                        PingState.OK -> Color(0xFF6EE7A0)
                        PingState.TESTING -> Color(0xFFFFD166)
                        PingState.FAIL -> Color(0xFFFF6B6B)
                        PingState.IDLE -> Muted
                    }
                    Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        when (vm.pingState) {
                            PingState.OK -> "Reachable"
                            PingState.TESTING -> "Testing…"
                            PingState.FAIL -> "Not reachable"
                            PingState.IDLE -> if (vm.online) "Connected" else "Not tested"
                        },
                        color = Bright,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(onClick = { vm.testConnection() }) { Text("Test") }
                }
                OutlinedTextField(
                    value = urlDraft,
                    onValueChange = { urlDraft = it },
                    label = { Text("Address of the PC in use") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (urlDraft.trim() != vm.server.url) Primary("Save address") { vm.saveServerUrl(urlDraft) }
            }
        }

        Group("Look and feel", "Theme, colors, motion and vibration", Icons.Default.Palette) {
            Section("Appearance") {
                Text("Theme", color = Bright)
                ChoiceRow(
                    options = ThemeChoice.entries.map { it to it.label },
                    selected = Look.theme,
                    onSelect = { Look.set(context, theme = it) }
                )
                Text("Accent color", color = Bright)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AccentChoice.entries.forEach { choice ->
                        val color = if (Look.colors.light) choice.light else choice.dark
                        Box(
                            Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(color)
                                .clickable {
                                    view.feel(Feel.TICK, prefs.haptics)
                                    Look.set(context, accent = choice)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (Look.accent == choice) {
                                Icon(Icons.Default.Check, contentDescription = choice.label, tint = Look.colors.onAccent)
                            }
                        }
                    }
                }
                Text("Animation speed", color = Bright)
                ChoiceRow(
                    options = SpeedChoice.entries.map { it to it.label },
                    selected = Look.speed,
                    onSelect = { Look.set(context, speed = it) }
                )
                Toggle("Frosted glass bars", Look.blur) { Look.set(context, blur = it) }
            }

            Section("Motion and touch") {
                ChoiceRow(
                    options = listOf(
                        MotionLevel.FULL to "Full",
                        MotionLevel.REDUCED to "Reduced",
                        MotionLevel.OFF to "Off"
                    ),
                    selected = prefs.motion,
                    onSelect = { prefs.setMotion(it) }
                )
                Text("Vibration", color = Bright)
                ChoiceRow(
                    options = HapticLevel.entries.map { it to it.label },
                    selected = prefs.haptics,
                    onSelect = {
                        prefs.setHaptics(it)
                        view.feel(Feel.SUCCESS, it)  // a sample of the new setting
                    }
                )
            }
        }

        Group("Files and security", "Sorting, previews and app lock", Icons.Default.Lock) {
            Section("Files") {
                Text("Sort by", color = Bright)
                ChoiceRow(
                    options = listOf(
                        SortMode.NAME to "Name",
                        SortMode.DATE to "Date",
                        SortMode.SIZE to "Size",
                        SortMode.TYPE to "Type"
                    ),
                    selected = prefs.sortMode,
                    onSelect = { prefs.setSortMode(it) }
                )
                Toggle("Descending", prefs.sortDesc) { prefs.setSortDesc(it) }
                Text("Thumbnail quality", color = Bright)
                ChoiceRow(
                    options = ThumbQuality.entries.map { it to it.label },
                    selected = prefs.thumbQuality,
                    onSelect = { prefs.setThumbQuality(it) }
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Preview cache: ${if (cacheKb < 1024) "$cacheKb KB" else "%.1f MB".format(cacheKb / 1024f)}",
                        color = Muted,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(onClick = {
                        clearPreviewCache()
                        cacheKb = previewCacheKb()
                    }) {
                        Text("Clear")
                    }
                }
            }

            Section("Security") {
                Toggle("Lock with fingerprint or screen lock", prefs.appLock) { on ->
                    val secured = context.getSystemService(KeyguardManager::class.java).isDeviceSecure
                    if (on && !secured) vm.showToast("Set a screen lock in Android settings first")
                    else prefs.setAppLock(on)
                }
            }
        }

        Group("App", "Updates, Creator mode and about", Icons.Default.Info) {
            Section("Creator mode") {
                Toggle("Tools for photographers and video makers", Creator.on) { Creator.set(context, it) }
                Text(
                    "Camera details in the photo viewer, and sorting a folder into one folder per day.",
                    color = Muted,
                    fontSize = 12.sp
                )
            }

            Section("App updates") {
                val context = androidx.compose.ui.platform.LocalContext.current
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                var status by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
                Text("You have Drive Cloud ${Online.version(context)}", color = Bright, fontSize = 14.sp)
                val found = Online.update
                if (found != null) {
                    Text("Version ${found.version} is ready on GitHub.", color = Accent, fontSize = 14.sp)
                    Primary("Update to ${found.version}") {
                        status = "Downloading…"
                        scope.launch { status = Online.install(context, found) ?: "Follow Android's install screen" }
                    }
                } else {
                    Primary("Check for updates") {
                        status = "Checking…"
                        scope.launch {
                            status = if (!Online.checkForUpdate(context)) "Couldn't check. Is the internet on?"
                            else if (Online.update == null) "You have the latest version" else ""
                        }
                    }
                }
                if (status.isNotEmpty()) Text(status, color = Muted, fontSize = 13.sp)
            }

            Section("About") {
                val context = androidx.compose.ui.platform.LocalContext.current
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                var counted by androidx.compose.runtime.remember {
                    androidx.compose.runtime.mutableStateOf(Online.counting(context))
                }
                Online.usersNow?.let { Text("$it using Drive Cloud now", color = Accent, fontSize = 14.sp) }
                Toggle("Count me in the anonymous user total", counted) {
                    counted = it
                    Online.setCounting(context, it)
                }
                Text("Drive Cloud for Android 3.4", color = Bright)
                Text("Made by Aveesha Senevirathne and Senal Gunarathna with Claude", color = Bright, fontSize = 14.sp)
                OutlinedButton(onClick = { uriHandler.openUri("https://x.com/AveeshaSen") }) {
                    Text("@AveeshaSen on X")
                }
                Text("Geist font is licensed under the SIL Open Font License.", color = Muted, fontSize = 12.sp)
            }
        }
    }

    removing?.let { server ->
        ConfirmDialog(
            title = "Remove ${server.name}?",
            text = "This phone will forget it. To block the phone, also remove it on the PC.",
            confirm = "Remove",
            onConfirm = { vm.removeServer(server.id) },
            onDismiss = { removing = null }
        )
    }
}

/** The Google account this phone is signed in with. */
@Composable
private fun Profile(vm: CloudViewModel) {
    val context = LocalContext.current
    val user = remember { FirebaseAuth.getInstance().currentUser } ?: return
    var leaving by remember { mutableStateOf(false) }
    val photoUrl = user.photoUrl?.toString()
    val photo = if (photoUrl == null) null else rememberRemoteImage(key = "profile:$photoUrl") {
        runCatching { java.net.URL(photoUrl.replace("=s96-c", "=s256-c")).openStream().use { it.readBytes() } }
            .getOrNull()
    }

    Row(
        Modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(64.dp).clip(CircleShape).background(Accent),
            contentAlignment = Alignment.Center
        ) {
            if (photo != null) {
                Image(photo, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Text(
                    (user.displayName ?: user.email ?: "?").take(1).uppercase(),
                    color = Look.colors.onAccent,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                user.displayName ?: "Signed in",
                color = Bright,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(user.email.orEmpty(), color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        TextButton(onClick = { leaving = true }) { Text("Sign out", color = Accent) }
    }

    if (leaving) {
        ConfirmDialog(
            title = "Sign out?",
            text = "You'll need to sign in with Google again to use the app. Your paired PCs stay on this phone.",
            confirm = "Sign out",
            onConfirm = {
                AuthManager.signOut(context)
                (context as? android.app.Activity)?.recreate()
            },
            onDismiss = { leaving = false }
        )
    }
}

@Composable
private fun Toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val feel = rememberFeel()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Bright, modifier = Modifier.weight(1f).padding(end = 8.dp))
        Switch(
            checked = checked,
            onCheckedChange = {
                feel(if (it) Feel.SWITCH_ON else Feel.SWITCH_OFF)
                onChange(it)
            }
        )
    }
}

@Composable
private fun Primary(label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(containerColor = Bright, contentColor = AppBg)
    ) {
        Text(label, fontWeight = FontWeight.SemiBold)
    }
}

/** A row that opens to show its settings, so the page stays short and easy to scan. */
@Composable
private fun Group(
    title: String,
    line: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable ColumnScope.() -> Unit
) {
    var open by rememberSaveable(title) { mutableStateOf(false) }
    val feel = rememberFeel()
    val turn by animateFloatAsState(if (open) 180f else 0f, spring(0.7f, 400f), label = "chevron")
    Column(Modifier.animateContentSize(spring(0.85f, 420f)), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .glass(RoundedCornerShape(28.dp))
                .clickable {
                    feel(Feel.CLICK)
                    open = !open
                }
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = Accent)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = Bright, fontWeight = FontWeight.SemiBold)
                Text(line, color = Muted, fontSize = 12.sp)
            }
            Icon(
                Icons.Default.ExpandMore, contentDescription = if (open) "Close" else "Open", tint = Muted,
                modifier = Modifier.graphicsLayer { rotationZ = turn }
            )
        }
        if (open) content()
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .glass(RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = {
            Text(title, color = Bright, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            content()
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChoiceRow(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    val feel = rememberFeel()
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { (value, label) ->
            FilterChip(
                selected = selected == value,
                onClick = {
                    feel(Feel.TICK)
                    onSelect(value)
                },
                label = { Text(label) }
            )
        }
    }
}
