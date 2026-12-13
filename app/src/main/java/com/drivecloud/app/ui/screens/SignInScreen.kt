package com.drivecloud.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import com.drivecloud.app.ui.components.DcButton as Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivecloud.app.auth.AuthManager
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.AppBg
import com.drivecloud.app.ui.theme.Bright
import com.drivecloud.app.ui.theme.Muted
import com.drivecloud.app.ui.theme.OnAccent
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.common.api.ApiException

@Composable
fun SignInScreen(onSignedIn: () -> Unit) {
    val context = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
        try {
            val account = task.getResult(ApiException::class.java)
            busy = true
            AuthManager.finishSignIn(account) { ok, message ->
                busy = false
                if (ok) onSignedIn() else error = message ?: "Sign-in failed"
            }
        } catch (e: ApiException) {
            error = "Sign-in was cancelled or failed (code ${e.statusCode})"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppBg)
            .padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(com.drivecloud.app.R.drawable.ic_logo_mark),
            contentDescription = null,
            modifier = Modifier.height(220.dp).padding(bottom = 20.dp)
        )
        Text("Drive Cloud", color = Bright, fontSize = 34.sp, fontWeight = FontWeight.Bold)
        Text(
            "Sign in to reach your drive from any Wi‑Fi.",
            color = Muted,
            fontSize = 14.sp,
            modifier = Modifier.padding(top = 8.dp, bottom = 32.dp)
        )

        if (busy) {
            CircularProgressIndicator(color = Accent)
        } else {
            Button(
                onClick = { launcher.launch(AuthManager.client(context).signInIntent) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = OnAccent)
            ) {
                Text("Sign in with Google", fontWeight = FontWeight.SemiBold)
            }
        }

        error?.let {
            Text(it, color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 16.dp))
        }
    }
}
