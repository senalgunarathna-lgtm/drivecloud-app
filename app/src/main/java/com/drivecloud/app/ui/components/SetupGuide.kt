package com.drivecloud.app.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.Bright
import com.drivecloud.app.ui.theme.Muted
import com.drivecloud.app.ui.theme.OnAccent
import com.drivecloud.app.ui.theme.Panel2

private const val TAILSCALE = "com.tailscale.ipn"
private const val COMPUTER_APP = "https://senalgunarathna-lgtm.github.io/drivecloud-app/#download"

private fun hasTailscale(context: Context) =
    runCatching { context.packageManager.getPackageInfo(TAILSCALE, 0) }.isSuccess

/** The three things a new user has to do, in order, with a button for each. */
@Composable
fun SetupGuide(onPair: () -> Unit) {
    val context = LocalContext.current
    var tailscale by remember { mutableStateOf(hasTailscale(context)) }
    // coming back from the Play Store ticks the step off
    LifecycleResumeEffect(Unit) {
        tailscale = hasTailscale(context)
        onPauseOrDispose { }
    }
    fun open(address: String) =
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address))) }

    Text("Get started in three steps", color = Bright, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
    Spacer(Modifier.height(12.dp))
    Step(1, tailscale, "Install Tailscale", "It connects your phone and computer privately. Sign in with the same account on both.") {
        if (tailscale) {
            DcTextButton(onClick = {
                context.packageManager.getLaunchIntentForPackage(TAILSCALE)?.let(context::startActivity)
            }) { Text("Open Tailscale") }
        } else {
            DcButton(onClick = { open("market://details?id=$TAILSCALE") }) { Text("Get Tailscale") }
        }
    }
    Step(2, false, "Open Drive Cloud on your computer", "Tick the drive to share. No computer app yet? Get it from the website.") {
        DcTextButton(onClick = { open(COMPUTER_APP) }) { Text("Website") }
    }
    Step(3, false, "Pair this phone", "On the computer press “Pair my phone”, then scan the code.") {
        DcButton(onClick = onPair) { Text("Scan the code") }
    }
}

@Composable
private fun Step(number: Int, done: Boolean, title: String, detail: String, action: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Box(
            Modifier.size(28.dp).clip(CircleShape).background(if (done) Accent else Panel2),
            contentAlignment = Alignment.Center
        ) {
            if (done) Icon(Icons.Default.Check, contentDescription = "Done", tint = OnAccent, modifier = Modifier.size(18.dp))
            else Text("$number", color = Bright, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Bright, fontWeight = FontWeight.Medium)
            Text(detail, color = Muted, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            action()
        }
    }
}
