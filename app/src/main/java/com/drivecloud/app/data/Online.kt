package com.drivecloud.app.data

import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

/**
 * The parts of the app that talk to the internet rather than to your PC: the live user count,
 * short watch-pass codes and new versions from GitHub.
 *
 * Where the database lives is read from config.json on the project website, so it can be set up
 * or moved without releasing the app again.
 */
object Online {
    private const val REPO = "senalgunarathna-lgtm/drivecloud-app"
    private const val CONFIG_URL = "https://senalgunarathna-lgtm.github.io/drivecloud-app/config.json"

    data class Update(val version: String, val apkUrl: String, val sha256: String)
    data class Pass(val url: String, val pin: String)

    /** People using Drive Cloud right now, or null when that is not known. */
    var usersNow by mutableStateOf<Int?>(null)
        private set
    var update by mutableStateOf<Update?>(null)
        private set

    private var config = JSONObject()
    private var configAt = 0L
    private var counted = false

    private fun request(url: String, method: String = "GET", body: String? = null): ByteArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 60_000
            conn.requestMethod = method
            conn.setRequestProperty("User-Agent", "DriveCloud")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            if (conn.responseCode !in 200..299) throw java.io.IOException("Error ${conn.responseCode}")
            conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    private fun text(url: String, method: String = "GET", body: String? = null) =
        String(request(url, method, body))

    private fun database(): String {
        if (System.currentTimeMillis() - configAt > 10 * 60_000) {
            runCatching { config = JSONObject(text(CONFIG_URL)) }
            configAt = System.currentTimeMillis()
        }
        return config.optString("database").trimEnd('/').takeIf { it.startsWith("https://") }.orEmpty()
    }

    // ---- live count

    private fun prefs(context: Context) = context.getSharedPreferences("drivecloud_online", Context.MODE_PRIVATE)

    fun counting(context: Context) = prefs(context).getBoolean("share", true)

    fun setCounting(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("share", on).apply()
        if (!on) usersNow = null
    }

    /** A random number made on this phone, and nothing that says who the phone belongs to. */
    private fun installId(context: Context): String {
        prefs(context).getString("id", null)?.let { return it }
        val bytes = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val id = bytes.joinToString("") { "%02x".format(it) }
        prefs(context).edit().putString("id", id).apply()
        return id
    }

    private fun country(context: Context): String {
        val network = context.getSystemService(TelephonyManager::class.java)?.networkCountryIso.orEmpty()
        return network.ifBlank { Locale.getDefault().country }.uppercase().takeIf { it.length == 2 } ?: "??"
    }

    /** Says "a copy of Drive Cloud is open" and counts the others. */
    suspend fun beat(context: Context) = withContext(Dispatchers.IO) {
        runCatching {
            val base = if (counting(context)) database() else ""
            if (base.isEmpty()) {
                usersNow = null
                return@runCatching
            }
            val me = installId(context)
            val mine = JSONObject().put("t", JSONObject().put(".sv", "timestamp"))
                .put("p", "android").put("c", country(context))
            val now = JSONObject(text("$base/live/$me.json", "PUT", mine.toString())).getLong("t")
            if (!counted) {
                // Already written is refused, so each phone is counted as installed once
                runCatching {
                    request(
                        "$base/installs/$me.json", "PUT",
                        JSONObject().put("p", "android").put("c", country(context)).toString()
                    )
                }
                counted = true
            }
            val everyone = JSONObject(text("$base/live.json"))
            usersNow = everyone.keys().asSequence().count {
                now - (everyone.optJSONObject(it)?.optLong("t") ?: 0L) < 150_000
            }
        }.onFailure { usersNow = null }
    }

    // ---- watch passes

    /** Finds where a short pass code leads. Null if there is no such pass any more. */
    suspend fun lookUp(code: String): Pass? = withContext(Dispatchers.IO) {
        val clean = code.uppercase().filter { it.isLetterOrDigit() }
        val base = database()
        if (base.isEmpty() || clean.length != 8) return@withContext null
        runCatching {
            val o = JSONObject(text("$base/passes/$clean.json"))
            if (o.getLong("until") < System.currentTimeMillis()) null
            else Pass(o.getString("url"), o.getString("pin"))
                .takeIf { Regex("""https://[a-z0-9-]+\.trycloudflare\.com""").matches(it.url) }
        }.getOrNull()
    }

    // ---- updates

    private fun numbers(version: String) =
        Regex("""\d+""").findAll(version).map { it.value.toInt() }.toList()

    private fun newer(latest: String, mine: String): Boolean {
        val a = numbers(latest)
        val b = numbers(mine)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    fun version(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0"

    /** Looks on GitHub for a newer version. False when it could not be asked. */
    suspend fun checkForUpdate(context: Context): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val release = JSONObject(text("https://api.github.com/repos/$REPO/releases/latest"))
            val latest = release.getString("tag_name").trimStart('v', 'V')
            val assets = release.getJSONArray("assets")
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.getString("name") == "DriveCloud.apk" }
            update = if (apk != null && newer(latest, version(context))) {
                Update(latest, apk.getString("browser_download_url"), apk.optString("digest").removePrefix("sha256:"))
            } else {
                null
            }
        }.isSuccess
    }

    /** Downloads the new version, checks it, and hands it to Android's installer. */
    suspend fun install(context: Context, found: Update): String? = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = request(found.apkUrl)
            val sum = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            if (found.sha256.isEmpty() || sum != found.sha256) return@withContext "The download was damaged"
            val file = File(context.cacheDir, "update").apply { mkdirs() }.resolve("DriveCloud.apk")
            file.writeBytes(bytes)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            context.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
            null
        }.getOrElse { "Could not download the update" }
    }
}
