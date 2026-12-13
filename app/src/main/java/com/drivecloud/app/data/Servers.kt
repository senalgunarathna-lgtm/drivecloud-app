package com.drivecloud.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class Drive(val id: String, val label: String)

/** A PC (or Mac) this phone knows. */
data class Server(
    val id: String,
    val name: String,
    val url: String,
    val token: String = "",
    val role: String = "owner",
    val drive: String = "",
    val drives: List<Drive> = emptyList(),
    /** For a watch pass: when it ends, in milliseconds. 0 means it does not end. */
    val expiresAt: Long = 0
) {
    /** False for a friend who was invited with read-only access. */
    val canWrite: Boolean get() = role == "owner"
    /** True when this is someone else's drive, open for a limited time, to watch only. */
    val isPass: Boolean get() = role == "guest"
}

/** The saved PCs and which one is in use. */
object Servers {

    private lateinit var sp: SharedPreferences

    var all by mutableStateOf<List<Server>>(emptyList())
        private set

    private var currentId by mutableStateOf("")

    val current: Server
        get() = all.firstOrNull { it.id == currentId } ?: all.first()

    @Synchronized
    fun init(context: Context) {
        if (::sp.isInitialized) return
        sp = context.applicationContext.getSharedPreferences("drivecloud_servers", Context.MODE_PRIVATE)
        val saved = sp.getString("servers", null)?.let { text ->
            runCatching {
                val array = JSONArray(text)
                List(array.length()) { fromJson(array.getJSONObject(it)) }
            }.getOrNull()
        }
        all = if (saved.isNullOrEmpty()) listOf(firstServer(context)) else saved
        currentId = sp.getString("current", all.first().id) ?: all.first().id
    }

    /** Carries over the address typed into the first version of the app. */
    private fun firstServer(context: Context): Server {
        val old = context.getSharedPreferences("drivecloud", Context.MODE_PRIVATE).getString("url", null)
        // A home-network address is refused by the PC app, so it is not worth keeping
        val url = if (old == null || old.contains("192.168.")) "" else old
        return Server(id = "default", name = "My PC", url = url)
    }

    fun find(id: String): Server? = all.firstOrNull { it.id == id }

    fun newId(): String = UUID.randomUUID().toString().take(8)

    @Synchronized
    fun save(server: Server) {
        all = if (all.any { it.id == server.id }) all.map { if (it.id == server.id) server else it }
        else all + server
        persist()
    }

    @Synchronized
    fun select(id: String) {
        currentId = id
        persist()
    }

    @Synchronized
    fun remove(id: String) {
        val rest = all.filterNot { it.id == id }
        all = rest.ifEmpty { listOf(Server(id = newId(), name = "My PC", url = "")) }
        if (currentId == id) currentId = all.first().id
        persist()
    }

    private fun persist() {
        val array = JSONArray()
        all.forEach { array.put(toJson(it)) }
        sp.edit().putString("servers", array.toString()).putString("current", currentId).apply()
    }

    private fun toJson(s: Server) = JSONObject()
        .put("id", s.id).put("name", s.name).put("url", s.url).put("token", s.token)
        .put("role", s.role).put("drive", s.drive).put("expiresAt", s.expiresAt)
        .put("drives", JSONArray().also { a ->
            s.drives.forEach { a.put(JSONObject().put("id", it.id).put("label", it.label)) }
        })

    private fun fromJson(o: JSONObject): Server {
        val drives = o.optJSONArray("drives") ?: JSONArray()
        return Server(
            id = o.getString("id"),
            name = o.getString("name"),
            url = o.getString("url"),
            token = o.optString("token"),
            role = o.optString("role", "owner"),
            drive = o.optString("drive"),
            expiresAt = o.optLong("expiresAt"),
            drives = List(drives.length()) {
                drives.getJSONObject(it).let { d -> Drive(d.getString("id"), d.getString("label")) }
            }
        )
    }
}
