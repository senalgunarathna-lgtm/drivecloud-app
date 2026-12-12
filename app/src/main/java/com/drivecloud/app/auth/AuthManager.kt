package com.drivecloud.app.auth

import android.content.Context
import com.drivecloud.app.R
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider

/** Google sign-in through Firebase Authentication. */
object AuthManager {

    private val auth: FirebaseAuth get() = FirebaseAuth.getInstance()

    val signedIn: Boolean get() = auth.currentUser != null

    val email: String? get() = auth.currentUser?.email

    fun client(context: Context): GoogleSignInClient {
        val options = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestIdToken(context.getString(R.string.default_web_client_id))
            .build()
        return GoogleSignIn.getClient(context, options)
    }

    /** Exchanges the Google account for a Firebase session. Calls [onDone] on the main thread. */
    fun finishSignIn(account: GoogleSignInAccount, onDone: (ok: Boolean, error: String?) -> Unit) {
        val token = account.idToken
        if (token == null) {
            onDone(false, "Google did not return a sign-in token")
            return
        }
        auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null))
            .addOnCompleteListener { task ->
                onDone(task.isSuccessful, task.exception?.message)
            }
    }

    fun signOut(context: Context) {
        auth.signOut()
        client(context).signOut()
    }
}
