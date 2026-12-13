package com.drivecloud.app.ui.screens

import android.app.Activity
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.view.WindowManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.drivecloud.app.data.Entry
import com.drivecloud.app.data.SafeVault
import com.drivecloud.app.ui.CloudViewModel
import com.drivecloud.app.ui.Page
import com.drivecloud.app.ui.Photo
import com.drivecloud.app.ui.SafeState
import com.drivecloud.app.ui.ViewerState
import com.drivecloud.app.ui.components.*
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.Bright
import com.drivecloud.app.ui.theme.Muted

/** Asks for the fingerprint or screen lock. */
private fun askUnlock(context: Context, onOk: () -> Unit, onNo: (String) -> Unit) {
    val builder = BiometricPrompt.Builder(context).setTitle("Open the Safe")
    if (Build.VERSION.SDK_INT >= 30) {
        builder.setAllowedAuthenticators(
            BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        )
    } else {
        @Suppress("DEPRECATION")
        builder.setDeviceCredentialAllowed(true)
    }
    builder.build().authenticate(
        CancellationSignal(), context.mainExecutor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onOk()
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onNo(errString.toString())
        }
    )
}

/** Private files, encrypted on the drive. */
@Composable
fun SafePage(vm: CloudViewModel) {
    val context = LocalContext.current

    // No screenshots or screen recording of what is in here
    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    // Leaving the app locks it again, and closes anything opened from it
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) vm.lockSafe()
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            vm.lockSafe()
        }
    }

    LaunchedEffect(Unit) { vm.checkSafe() }

    PageFrame("Safe", onBack = { vm.page = Page.NONE }) {
        vm.safeStatus?.let {
            Text(it, color = Accent, fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp))
        }
        when (vm.safeState) {
            SafeState.CHECKING -> LoadingPattern("Opening the Safe…")
            SafeState.UNREACHABLE -> Text("Can't reach your PC", color = Muted)
            SafeState.NEW -> NewPassword(vm)
            SafeState.LOCKED -> Locked(vm)
            SafeState.OPEN -> Files(vm)
        }
    }
}

@Composable
private fun Password(value: String, label: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun NewPassword(vm: CloudViewModel) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
        Icon(Icons.Default.Shield, contentDescription = null, tint = Accent, modifier = Modifier.size(56.dp))
        Text("Choose a password for the Safe", color = Bright, fontWeight = FontWeight.SemiBold)
        Text(
            "Files are encrypted on your phone before they are saved to the drive. Nobody can reset this " +
                "password: if you forget it, the files in the Safe are lost.",
            color = Muted, fontSize = 13.sp, textAlign = TextAlign.Center
        )
        Password(first, "Password (8 or more characters)") { first = it }
        Password(second, "Type it again") { second = it }
        DcButton(
            onClick = { vm.createSafe(first) },
            enabled = first.length >= 8 && first == second && vm.safeStatus == null
        ) { Text("Create the Safe") }
    }
}

@Composable
private fun Locked(vm: CloudViewModel) {
    val context = LocalContext.current
    val feel = rememberFeel()
    var password by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    val remembered = remember { vm.safeRemembered() }

    fun ask() {
        message = ""
        askUnlock(context, onOk = {
            feel(Feel.SUCCESS)
            vm.unlockSafeWithPhone()
        }, onNo = { message = it })
    }
    LaunchedEffect(Unit) { if (remembered) ask() }

    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        Spacer(Modifier.height(20.dp))
        Icon(Icons.Default.Lock, contentDescription = null, tint = Accent, modifier = Modifier.size(60.dp))
        Text("The Safe is locked", color = Bright, fontWeight = FontWeight.SemiBold)
        if (message.isNotEmpty()) Text(message, color = Muted, fontSize = 13.sp)
        if (remembered) DcButton(onClick = { ask() }) { Text("Use fingerprint") }
        Password(password, "Safe password") { password = it }
        DcButton(
            onClick = { vm.unlockSafe(password) },
            enabled = password.isNotEmpty() && vm.safeStatus == null
        ) { Text("Unlock") }
    }
}

@Composable
private fun Files(vm: CloudViewModel) {
    val feel = rememberFeel()
    var removing by remember { mutableStateOf<Entry?>(null) }
    val list = vm.safeList
    val idle = vm.safeStatus == null

    Text(
        "Encrypted on the drive, and hidden from lists, search, friends and watch passes.",
        color = Muted, fontSize = 12.sp
    )
    Spacer(Modifier.height(10.dp))
    if (list.isEmpty()) {
        Text("Empty. In Files, hold a file to select it, then press “To Safe”.", color = Muted)
        return
    }
    fun show(entry: Entry) {
        vm.openFromSafe(entry) { path ->
            val name = SafeVault.plainName(entry.name)
            when {
                isImage(name) -> vm.viewer = ViewerState(listOf(Photo(name, path)), 0)
                isVideoFile(name) -> vm.video = path
                isPdf(name) -> vm.pdf = path
                else -> vm.showToast("Move it out of the Safe to use this kind of file")
            }
        }
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 30.dp)) {
        items(list, key = { it.name }) { entry ->
            val encrypted = SafeVault.isEncrypted(entry.name)
            Row(
                Modifier
                    .animateItem()
                    .fillMaxWidth()
                    .glass(RoundedCornerShape(18.dp))
                    .clickable(enabled = idle && encrypted) {
                        feel(Feel.CLICK)
                        show(entry)
                    }
                    .padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(SafeVault.plainName(entry.name), color = Bright, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (encrypted) formatSize(entry.size) else "Not encrypted yet",
                        color = if (encrypted) Muted else Accent, fontSize = 12.sp
                    )
                }
                if (!encrypted && !entry.isDirectory) {
                    DcTextButton(onClick = { vm.encryptInPlace(entry) }, enabled = idle) { Text("Encrypt") }
                }
                IconButton(onClick = { vm.takeOutOfSafe(entry) }, enabled = idle) {
                    Icon(Icons.Default.LockOpen, contentDescription = "Move out", tint = Accent)
                }
                IconButton(onClick = { removing = entry }, enabled = idle) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Muted)
                }
            }
        }
    }

    removing?.let { entry ->
        ConfirmDialog(
            title = "Move to trash?",
            text = "“${SafeVault.plainName(entry.name)}” goes to the trash on the drive. It stays encrypted there.",
            confirm = "Move to trash",
            onConfirm = { vm.deleteFromSafe(entry) },
            onDismiss = { removing = null }
        )
    }
}
