package com.drivecloud.app.ui.screens

import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.VpnLock
import com.drivecloud.app.ui.components.DcButton as Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.drivecloud.app.ui.components.DcTextButton as TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.drivecloud.app.R
import com.drivecloud.app.ui.components.AppBackground
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.Bright
import com.drivecloud.app.ui.theme.Muted
import com.drivecloud.app.ui.theme.OnAccent
import com.drivecloud.app.ui.theme.Panel2
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue

private class GuidePage(val icon: ImageVector?, val title: String, val text: String)

private val guide = listOf(
    GuidePage(null, "Drive Cloud", "Your computer's drive, on your phone, from anywhere."),
    GuidePage(
        Icons.Default.VpnLock, "Tailscale on both",
        "Install Tailscale on the PC and on this phone, and sign in with the same account. " +
            "It's the private network they talk over."
    ),
    GuidePage(
        Icons.Default.Computer, "Start the PC app",
        "Open Drive Cloud on the PC and tick the drive you want to share."
    ),
    GuidePage(
        Icons.Default.QrCodeScanner, "Pair this phone",
        "On the PC go to Phones, press “Pair my phone”, then scan the code from here."
    ),
    GuidePage(
        Icons.Default.CloudUpload, "Backup if you like",
        "Turn on camera backup in Settings and new photos copy themselves to your drive."
    )
)

/** Shown the first time the app is opened. */
@Composable
fun Guide(onDone: (connect: Boolean) -> Unit) {
    val pager = rememberPagerState(pageCount = { guide.size })
    val scope = rememberCoroutineScope()
    val last = pager.currentPage == guide.lastIndex

    Column(
        Modifier
            .fillMaxSize()
            .background(AppBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            TextButton(onClick = { onDone(false) }) { Text("Skip", color = Muted) }
        }
        HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { index ->
            val page = guide[index]
            Column(
                Modifier.fillMaxSize().graphicsLayer {
                    // Neighbouring pages fade and shrink as you swipe
                    val away = ((pager.currentPage - index) + pager.currentPageOffsetFraction).absoluteValue
                    alpha = 1f - away.coerceIn(0f, 1f)
                    val s = 1f - 0.15f * away.coerceIn(0f, 1f)
                    scaleX = s
                    scaleY = s
                },
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (page.icon == null) {
                    Image(
                        painterResource(R.drawable.ic_logo_mark),
                        contentDescription = null,
                        modifier = Modifier.height(260.dp)
                    )
                } else {
                    Box(
                        Modifier.size(132.dp).clip(RoundedCornerShape(40.dp)).background(Panel2),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(page.icon, contentDescription = null, tint = Accent, modifier = Modifier.size(60.dp))
                    }
                }
                Spacer(Modifier.height(32.dp))
                Text(page.title, style = MaterialTheme.typography.headlineMedium, color = Bright)
                Spacer(Modifier.height(12.dp))
                Text(page.text, color = Muted, textAlign = TextAlign.Center)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(guide.size) {
                Box(
                    Modifier
                        .height(8.dp)
                        .width(if (it == pager.currentPage) 24.dp else 8.dp)
                        .clip(CircleShape)
                        .background(if (it == pager.currentPage) Accent else Panel2)
                )
            }
        }
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = {
                if (last) onDone(true) else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
            },
            modifier = Modifier.fillMaxWidth().height(56.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = OnAccent)
        ) {
            Text(if (last) "Pair my PC" else "Next", fontWeight = FontWeight.SemiBold)
        }
    }
}

/** Covers the app until the fingerprint or screen lock is accepted. */
@Composable
fun LockScreen(onUnlocked: () -> Unit) {
    val context = LocalContext.current
    var message by remember { mutableStateOf("") }

    fun ask() {
        message = ""
        val builder = BiometricPrompt.Builder(context).setTitle("Unlock Drive Cloud")
        if (Build.VERSION.SDK_INT >= 30) {
            builder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
        } else {
            @Suppress("DEPRECATION")
            builder.setDeviceCredentialAllowed(true)
        }
        builder.build().authenticate(
            CancellationSignal(),
            context.mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onUnlocked()
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    message = errString.toString()
                }
            }
        )
    }

    LaunchedEffect(Unit) { ask() }

    Column(
        Modifier.fillMaxSize().background(AppBackground),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Default.Lock, contentDescription = null, tint = Accent, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(16.dp))
        Text("Drive Cloud is locked", color = Bright, fontWeight = FontWeight.SemiBold)
        if (message.isNotEmpty()) Text(message, color = Muted, modifier = Modifier.padding(16.dp))
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = { ask() },
            colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = OnAccent)
        ) {
            Text("Unlock")
        }
    }
}
