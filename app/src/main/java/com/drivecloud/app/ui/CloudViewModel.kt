package com.drivecloud.app.ui

import org.json.JSONObject
import com.drivecloud.app.data.SafeVault
import com.drivecloud.app.data.Library
import androidx.compose.runtime.mutableIntStateOf
import com.drivecloud.app.data.SAFE_FOLDER
import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.drivecloud.app.data.ApiException
import com.drivecloud.app.data.CloudApi
import com.drivecloud.app.data.Entry
import com.drivecloud.app.data.MediaList
import com.drivecloud.app.data.OfflineCache
import com.drivecloud.app.data.SearchResult
import com.drivecloud.app.data.Server
import com.drivecloud.app.data.Servers
import com.drivecloud.app.data.Online
import com.drivecloud.app.smart.Category
import com.drivecloud.app.smart.SmartLibrary
import com.drivecloud.app.transfer.Camera
import com.drivecloud.app.transfer.Scheduler
import com.drivecloud.app.transfer.Transfer
import com.drivecloud.app.transfer.TransferState
import com.drivecloud.app.transfer.Transfers
import com.drivecloud.app.ui.components.clearPreviewCache
import com.drivecloud.app.ui.components.playDoneCue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class PingState { IDLE, TESTING, OK, FAIL }

data class Photo(val name: String, val path: String)

/** What the full-screen viewer is showing. [current] follows the pager. */
class ViewerState(val photos: List<Photo>, val start: Int) {
    var current by mutableStateOf(photos[start].path)
}

/** A full-screen page shown above the tabs. */
enum class SafeState { CHECKING, UNREACHABLE, NEW, LOCKED, OPEN }

enum class Page { NONE, SEARCH, TRASH, ACTIVITY, CONNECT, SAFE, ALBUMS, CLEAN }

class CloudViewModel(app: Application) : AndroidViewModel(app) {

    val prefs = AppPrefs(app)
    private val api = CloudApi { Servers.current }
    private val extra = app.getSharedPreferences("drivecloud_extra", Context.MODE_PRIVATE)
    private val context: Context get() = getApplication()

    val server: Server get() = Servers.current

    var page by mutableStateOf(Page.NONE)

    /** The selected dock tab. */
    var tab by mutableStateOf(0)

    /** All, photos, videos or PDFs, on the Files tab. */
    var filesFilter by mutableStateOf(0)

    /** Downloads, uploads or backup, on the Transfers tab. */
    var transferSection by mutableStateOf(0)

    /** A PDF open in the reader, or null. */
    var pdf by mutableStateOf<String?>(null)

    /** Path of the video being played, or null. */
    var video by mutableStateOf<String?>(null)

    var viewer by mutableStateOf<ViewerState?>(null)

    /** A pairing link opened from outside the app, waiting for the user to agree. */
    var pairLink by mutableStateOf<Uri?>(null)

    var path by mutableStateOf("")
        private set

    var entries by mutableStateOf<List<Entry>>(emptyList())
        private set

    /** Last known contents of every folder visited, so each page shows only its own files. */
    val listing = mutableStateMapOf<String, List<Entry>>()

    var loading by mutableStateOf(false)
        private set

    var online by mutableStateOf(false)
        private set

    var errorMessage by mutableStateOf<String?>(null)
        private set

    /** The PC refused this phone because it hasn't been paired (or was removed). */
    var needsPairing by mutableStateOf(false)
        private set

    /** When the list on screen was saved, if the PC can't be reached now. */
    var lastSeen by mutableStateOf<Long?>(null)
        private set

    var pingState by mutableStateOf(PingState.IDLE)
        private set

    var toast by mutableStateOf<String?>(null)
        private set

    val transfers get() = Transfers.items
    val doneCount get() = Transfers.doneCount
    val favorites = mutableStateListOf<String>()

    /** Every photo, video and PDF on the drive, for the tabs on the Files screen. */
    var media by mutableStateOf<MediaList?>(null)
        private set
    private var mediaJob: Job? = null

    /** The drive sorted into categories, for the Smart tab. */
    val library = SmartLibrary(app)
    var smartCategory by mutableStateOf<Category?>(null)
    private var sorting: Job? = null
    val recent = mutableStateListOf<String>()
    val selected = mutableStateListOf<String>()

    /** Files copied or cut, waiting to be pasted. */
    var clipboard by mutableStateOf<List<String>>(emptyList())
        private set
    var clipboardIsCut = false
        private set

    var galleryOpen by mutableStateOf(false)

    var albums by mutableStateOf(Library())
        private set
    /** During a review: what this guest has marked. */
    var myPicks by mutableStateOf<Set<String>>(emptySet())
        private set

    private fun showLibrary(library: Library) {
        albums = library
        favorites.clear()
        favorites.addAll(library.favorites)
    }

    fun loadLibrary() {
        val from = server
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    if (from.isPass) null to api.picks() else {
                        // pins made on this phone before they were kept on the drive go up once
                        val key = "moved-${from.id}-${from.drive}"
                        val local = readList(listKey("favorites"))
                        if (!extra.getBoolean(key, false) && local.isNotEmpty()) api.changeLibrary("favorite", local)
                        extra.edit().putBoolean(key, true).apply()
                        api.library() to emptyList()
                    }
                }
            }.onSuccess { (library, picks) ->
                if (from.id != server.id || from.drive != server.drive) return@onSuccess
                if (library != null) showLibrary(library) else myPicks = picks.toSet()
            }
        }
    }

    fun changeLibrary(done: String, action: String, paths: List<String> = emptyList(), name: String = "") {
        selected.clear()
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { api.changeLibrary(action, paths, name) } }
                .onSuccess {
                    showLibrary(it)
                    showToast(done)
                }
                .onFailure { showToast(it.message ?: "That didn't work") }
        }
    }

    fun togglePick(filePath: String) {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { api.togglePick(filePath) } }
                .onSuccess { myPicks = it.toSet() }
                .onFailure { showToast(it.message ?: "Couldn't save your pick") }
        }
    }

    fun sortByDate(folder: String, project: String) {
        viewModelScope.launch {
            showToast("Sorting…")
            runCatching { withContext(Dispatchers.IO) { api.organize(folder, project) } }
                .onSuccess { (moved, folders) -> showToast("Moved $moved files into $folders day folders") }
                .onFailure { showToast(it.message ?: "That didn't work") }
            media = null
            refresh()
        }
    }


    private var toastJob: Job? = null

    init {
        Transfers.init(app)
        loadLists()
        refresh()
        refreshInfo()
        Scheduler.ensure(app)
        Scheduler.kick(app)
        viewModelScope.launch(Dispatchers.IO) {
            Camera.scan(app)
            Scheduler.kick(app)
        }
        // Each finished transfer: sound, message, recent list and a fresh folder
        viewModelScope.launch {
            snapshotFlow { Transfers.doneCount }.drop(1).collect {
                playDoneCue()
                val done = Transfers.all().filter { it.done && it.source != "backup" }
                done.firstOrNull()?.let { t ->
                    showToast(if (t.isUpload) "Uploaded ${t.name}" else "Saved ${t.name}")
                }
                done.filterNot { it.isUpload }.forEach { rememberRecent(it.remotePath) }
                if (done.any { it.isUpload }) refresh()
            }
        }
    }

    // ---- connection

    private fun listKey(name: String) = "$name:${server.id}:${server.drive}"

    private fun readList(key: String): List<String> =
        extra.getString(key, "").orEmpty().split("\n").filter { it.isNotBlank() }

    private fun saveList(name: String, list: List<String>) {
        extra.edit().putString(listKey(name), list.joinToString("\n")).apply()
    }

    private fun loadLists() {
        favorites.clear()
        favorites.addAll(readList(listKey("favorites")))
        recent.clear()
        recent.addAll(readList(listKey("recent")))
    }

    fun refresh() {
        val target = path
        val from = server
        viewModelScope.launch {
            loading = true
            try {
                val list = withContext(Dispatchers.IO) {
                    api.list(target).also { OfflineCache.saveListing(context, from, target, it) }
                }
                // A slow answer for a folder we already left must not replace the current one
                if (from.id != server.id || from.drive != server.drive) return@launch
                listing[target] = list
                if (target == path) {
                    entries = list
                    online = true
                    errorMessage = null
                    needsPairing = false
                    lastSeen = null
                }
            } catch (e: Exception) {
                if (from.id != server.id || from.drive != server.drive || target != path) return@launch
                online = false
                needsPairing = e is ApiException && e.code == 401
                errorMessage = e.message ?: "Cannot reach your PC"
                val saved = withContext(Dispatchers.IO) { OfflineCache.loadListing(context, from, target) }
                if (saved != null && !needsPairing) {
                    listing[target] = saved.entries
                    entries = saved.entries
                    lastSeen = saved.savedAt
                } else {
                    lastSeen = null
                }
            } finally {
                if (target == path) loading = false
            }
        }
    }

    /** Learns the PC's name, its drives and what this phone is allowed to do. */
    private fun refreshInfo() {
        val from = server
        viewModelScope.launch {
            val info = withContext(Dispatchers.IO) { runCatching { api.info() }.getOrNull() } ?: return@launch
            needsPairing = !info.paired
            if (!info.paired) return@launch
            loadLibrary()
            val drive = info.drives.firstOrNull { it.id == from.drive }?.id
                ?: info.drives.firstOrNull()?.id.orEmpty()
            val latest = Servers.find(from.id) ?: return@launch
            Servers.save(latest.copy(name = info.name, role = info.role, drives = info.drives, drive = drive))
            // The drive we were showing is gone, so list the one we switched to
            if (latest.id == server.id && drive != from.drive) refresh()
        }
    }

    /** While the app is open: notices the PC going away and coming back. */
    suspend fun watchConnection() {
        var wasReachable: Boolean? = null  // unknown until the first check
        // the home screen widget is brought up to date whenever the app is opened
        withContext(Dispatchers.IO) { runCatching { com.drivecloud.app.DriveWidget.refresh(context) } }
        while (true) {
            delay(20_000)
            val reachable = withContext(Dispatchers.IO) { api.ping() }
            if (reachable && wasReachable == false) {
                showToast("${server.name}: drive connected")
                if (prefs.backupOn) scanBackup()
                refreshInfo()
                Scheduler.kick(context)
            }
            if (reachable != online && !needsPairing) refresh()
            // Uploads waiting for a drive that is back should not sit out Android's retry delay
            if (reachable && Transfers.all().any { it.state == TransferState.WAITING }) Scheduler.kick(context)
            wasReachable = reachable
        }
    }

    fun onAppResumed() {
        refresh()
        refreshInfo()
        Scheduler.kick(context)
        viewModelScope.launch(Dispatchers.IO) {
            Camera.scan(context)
            Scheduler.kick(context)
        }
    }

    private fun startOver() {
        path = ""
        entries = emptyList()
        listing.clear()
        selected.clear()
        online = false
        errorMessage = null
        lastSeen = null
        needsPairing = false
        sorting?.cancel()
        mediaJob?.cancel()
        media = null
        smartCategory = null
        loadLists()
        clearPreviewCache()
        refresh()
        refreshInfo()
    }

    fun switchServer(id: String) {
        if (id == server.id) return
        Servers.select(id)
        startOver()
    }

    fun switchDrive(drive: String) {
        if (drive == server.drive) return
        Servers.save(server.copy(drive = drive))
        startOver()
    }

    fun removeServer(id: String) {
        Servers.remove(id)
        startOver()
    }

    fun saveServerUrl(url: String) {
        val clean = url.trim()
        if (clean.isEmpty()) return
        Servers.save(server.copy(url = if ("://" in clean) clean else "http://$clean"))
        startOver()
    }

    fun testConnection() {
        viewModelScope.launch {
            pingState = PingState.TESTING
            pingState = if (withContext(Dispatchers.IO) { api.ping() }) PingState.OK else PingState.FAIL
        }
    }

    /**
     * Pairs with a PC using the code it is showing. Returns null on success, or what went wrong.
     */
    /** Joins a friend's drive with the short code of a watch pass. */
    suspend fun watch(code: String): String? {
        val pass = Online.lookUp(code) ?: return "That code is not valid any more"
        return pair(pass.url, pass.pin)
    }

    /** Takes a finished watch pass off the phone, with what was cached from it. */
    fun endPassIfOver() {
        val current = server
        if (!current.isPass || current.expiresAt == 0L || System.currentTimeMillis() < current.expiresAt) return
        video = null
        viewer = null
        pdf = null
        clearPreviewCache()
        removeServer(current.id)
        showToast("Watch time is over")
    }

    suspend fun pair(url: String, code: String): String? {
        var address = url.trim().trimEnd('/')
        if (address.isEmpty()) return "Enter the PC address"
        if ("://" !in address) address = "http://$address"
        // A pass link is a normal secure web address; only a PC on the private network needs the port
        if (address.startsWith("http://") && address.count { it == ':' } < 2) address += ":8080"
        // The same PC again replaces its old entry, as does the never-paired starting one
        val existing = Servers.all.firstOrNull { it.url == address }
            ?: Servers.all.firstOrNull { it.id == "default" && it.token.isEmpty() }
        val draft = Server(id = existing?.id ?: Servers.newId(), name = existing?.name ?: "PC", url = address)
        return try {
            val paired = withContext(Dispatchers.IO) {
                CloudApi { draft }.pair(code.filter(Char::isDigit), "${Build.MANUFACTURER} ${Build.MODEL}")
            }
            Servers.save(paired)
            Servers.select(paired.id)
            startOver()
            null
        } catch (e: ApiException) {
            e.message
        } catch (e: Exception) {
            "Can't reach $address. Turn off airplane mode, check that Tailscale is on here and on the PC, and that both use the same account."
        }
    }

    /** Pairs from a link. Runs here so it outlives the dialog that asked. */
    fun connectFromLink(url: String, code: String) {
        viewModelScope.launch {
            val error = pair(url, code)
            showToast(error ?: "Connected to ${server.name}")
        }
    }

    fun loadMedia() {
        if (mediaJob?.isActive == true) return
        val from = server
        mediaJob = viewModelScope.launch {
            val found = withContext(Dispatchers.IO) { runCatching { api.media() }.getOrNull() }
            if (found != null && from.id == server.id && from.drive == server.drive) media = found
        }
    }

    fun sortLibrary() {
        if (sorting?.isActive == true) return
        val from = server
        sorting = viewModelScope.launch {
            library.run(
                from,
                current = { server },
                list = { withContext(Dispatchers.IO) { api.media() } },
                sorting = { withContext(Dispatchers.IO) { api.smart() } }
            )
        }
    }

    // ---- browsing

    private fun moveTo(target: String) {
        selected.clear()
        path = target
        entries = listing[target].orEmpty()
        refresh()
    }

    fun openFolder(entry: Entry) = moveTo(join(path, entry.name))

    /** Jumps straight to a folder, from search results or the biggest files list. */
    fun openPath(target: String) {
        page = Page.NONE
        tab = 0
        moveTo(target)
    }

    fun goUp(): Boolean {
        if (path.isEmpty()) return false
        moveTo(path.substringBeforeLast('/', ""))
        return true
    }

    /** Jumps to a breadcrumb level. 0 is the drive root. */
    fun jumpTo(depth: Int) = moveTo(crumbs().take(depth).joinToString("/"))

    fun crumbs(): List<String> = path.split("/").filter { it.isNotEmpty() }

    fun pathOf(entry: Entry): String = join(path, entry.name)

    fun join(a: String, b: String): String = if (a.isEmpty()) b else "$a/$b"

    fun toggleFavorite(filePath: String) {
        val on = filePath !in favorites
        if (on) favorites.add(filePath) else favorites.remove(filePath)
        saveList("favorites", favorites.toList())
        val name = filePath.substringAfterLast('/')
        showToast(if (on) "Added $name to favorites" else "Removed $name from favorites")
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { api.changeLibrary("favorite", listOf(filePath), on = on) } }
                .onSuccess { showLibrary(it) }
        }
    }

    fun toggleSelect(filePath: String) {
        if (filePath in selected) selected.remove(filePath) else selected.add(filePath)
    }

    fun clearSelection() = selected.clear()

    suspend fun search(query: String, kind: String = ""): Pair<SearchResult, Boolean> = withContext(Dispatchers.IO) {
        try {
            api.search(query, kind) to false
        } catch (e: Exception) {
            // Offline: look through the folders opened before
            SearchResult(OfflineCache.search(context, server, query), false) to true
        }
    }

    // ---- managing files

    private fun manage(done: String, action: (CloudApi) -> Unit) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    action(api)
                    OfflineCache.clearThumbs(context)
                }
                showToast(done)
            } catch (e: Exception) {
                showToast(e.message ?: "That didn't work")
            }
            clearPreviewCache()
            listing.keys.filter { it != path }.forEach { listing.remove(it) }
            media = null
            refresh()
        }
    }

    private fun forget(paths: List<String>) {
        selected.removeAll(paths)
        favorites.removeAll(paths)
        recent.removeAll(paths)
        saveList("favorites", favorites.toList())
        saveList("recent", recent.toList())
    }

    fun newFolder(name: String) {
        val parent = path
        manage("Folder created") { it.newFolder(parent, name) }
    }

    fun rename(filePath: String, newName: String) {
        forget(listOf(filePath))
        manage("Renamed") { it.rename(filePath, newName) }
    }

    fun move(paths: List<String>, folder: String) {
        val items = paths.toList()
        forget(items)
        manage("Moved") { api -> items.forEach { api.move(it, folder) } }
    }

    fun delete(paths: List<String>) {
        val items = paths.toList()
        forget(items)
        manage("Moved to trash") { api ->
            items.forEach { api.delete(it) }
        }
    }

    // ---- copy, cut and paste

    fun copyToClipboard(paths: List<String>, cut: Boolean) {
        clipboard = paths.toList()
        clipboardIsCut = cut
        selected.clear()
        showToast("${paths.size} ${if (cut) "cut" else "copied"}. Open a folder and press Paste.")
    }

    fun clearClipboard() {
        clipboard = emptyList()
    }

    fun paste() {
        val items = clipboard
        val cut = clipboardIsCut
        val into = path
        if (items.isEmpty()) return
        if (cut) {
            forget(items)
            clipboard = emptyList()
        }
        manage(if (cut) "Moved here" else "Pasted") { api ->
            items.forEach { if (cut) api.move(it, into) else api.copy(it, into) }
        }
    }

    // ---- the Safe

    var safeState by mutableStateOf(SafeState.CHECKING)
        private set
    var safeList by mutableStateOf<List<Entry>>(emptyList())
        private set
    /** What the Safe is busy with, or null. One thing at a time. */
    var safeStatus by mutableStateOf<String?>(null)
        private set
    private var safeKey: ByteArray? = null
    private var safeSettings: JSONObject? = null

    private fun safeId() = "${server.id}-${server.drive}"

    fun safeRemembered() = SafeVault.remembered(context, safeId()) != null

    fun lockSafe() {
        safeKey = null
        safeList = emptyList()
        if (safeState == SafeState.OPEN) safeState = SafeState.LOCKED
        if (viewer?.current?.startsWith("safe:") == true) viewer = null
        if (video?.startsWith("safe:") == true) video = null
        if (pdf?.startsWith("safe:") == true) pdf = null
        SafeVault.wipe(context)
    }

    fun checkSafe() {
        safeState = SafeState.CHECKING
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { SafeVault.settings(context, api) } }
                .onSuccess {
                    safeSettings = it
                    safeState = if (it == null) SafeState.NEW else SafeState.LOCKED
                }
                .onFailure { safeState = SafeState.UNREACHABLE }
        }
    }

    /** Runs one Safe job, showing what it is doing. */
    private fun safeJob(done: String?, job: (step: (String) -> Unit) -> Unit) {
        if (safeStatus != null) {
            showToast("Wait for the Safe to finish")
            return
        }
        safeStatus = "Working…"
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { job { safeStatus = it } }
                done?.let(::showToast)
            } catch (e: Exception) {
                showToast(e.message ?: "That didn't work")
            } finally {
                safeStatus = null
                if (safeKey != null) safeList = safeFiles()
                listing.clear()
                media = null
                refresh()
            }
        }
    }

    private fun opened(key: ByteArray) {
        safeKey = key
        SafeVault.remember(context, safeId(), key)
        safeState = SafeState.OPEN
        viewModelScope.launch { safeList = safeFiles() }
    }

    fun createSafe(password: String) = safeJob("The Safe is ready") {
        val key = SafeVault.create(context, api, password)
        safeSettings = SafeVault.settings(context, api)
        viewModelScope.launch { opened(key) }
    }

    fun unlockSafe(password: String) = safeJob(null) {
        val key = safeSettings?.let { settings -> SafeVault.unlock(settings, password) }
            ?: throw java.io.IOException("Wrong password")
        viewModelScope.launch { opened(key) }
    }

    /** After the fingerprint: the key kept in the phone's secure hardware. */
    fun unlockSafeWithPhone() {
        val key = SafeVault.remembered(context, safeId())
        if (key == null) showToast("Type the password once") else opened(key)
    }

    private suspend fun safeFiles(): List<Entry> = withContext(Dispatchers.IO) {
        runCatching { api.list(SAFE_FOLDER) }.getOrDefault(emptyList()).filterNot { SafeVault.isHidden(it.name) }
    }

    /** From the Files screen: encrypt these and take the originals away. */
    fun moveToSafe(paths: List<String>) {
        val key = safeKey ?: SafeVault.remembered(context, safeId())
        if (key == null) {
            showToast("Open the Safe first, to set or type its password")
            page = Page.SAFE
            return
        }
        val sizes = entries.associateBy({ pathOf(it) }, { it })
        val items = paths.filter { sizes[it]?.isDirectory != true }
        if (items.size < paths.size) showToast("Folders can't go in the Safe; open them and pick files")
        if (items.isEmpty()) return
        forget(items)
        safeJob("Moved to the Safe") { step ->
            items.forEach { SafeVault.putIn(context, api, key, it, sizes[it]?.size ?: 0, step) }
            OfflineCache.clearThumbs(context)
        }
    }

    fun encryptInPlace(entry: Entry) {
        val key = safeKey ?: return
        safeJob("Encrypted") { SafeVault.putIn(context, api, key, "$SAFE_FOLDER/${entry.name}", entry.size, it) }
    }

    fun openFromSafe(entry: Entry, show: (String) -> Unit) {
        val key = safeKey ?: return
        safeJob(null) { step ->
            val file = SafeVault.open(context, api, key, entry.name, entry.size, step)
            viewModelScope.launch { show("safe:${file.absolutePath}") }
        }
    }

    fun takeOutOfSafe(entry: Entry) {
        if (!SafeVault.isEncrypted(entry.name)) {
            safeJob("Moved back to the drive") { api.move("$SAFE_FOLDER/${entry.name}", "") }
            return
        }
        val key = safeKey ?: return
        safeJob("Moved back to the drive") { SafeVault.takeOut(context, api, key, entry.name, entry.size, it) }
    }

    fun deleteFromSafe(entry: Entry) = safeJob("Moved to trash") { api.delete("$SAFE_FOLDER/${entry.name}") }

    fun restore(id: String, after: () -> Unit) = manage("Restored") {
        it.restore(id)
        viewModelScope.launch { after() }
    }

    fun erase(id: String?, after: () -> Unit) = manage("Deleted for good") {
        it.erase(id)
        viewModelScope.launch { after() }
    }

    suspend fun <T> load(block: (CloudApi) -> T): Result<T> = withContext(Dispatchers.IO) {
        runCatching { block(api) }
    }

    // ---- pictures

    /** Names a picture uniquely across PCs and drives, for the memory cache. */
    fun imageKey(kind: String, filePath: String) = "$kind:${server.id}:${server.drive}:$filePath"

    suspend fun thumbAt(filePath: String): ByteArray? = withContext(Dispatchers.IO) {
        val from = server
        if (filePath.startsWith("safe:")) return@withContext runCatching { java.io.File(filePath.removePrefix("safe:")).readBytes() }.getOrNull()
        OfflineCache.thumb(context, from, filePath)
            ?: runCatching { api.thumb(filePath) }.getOrNull()
                ?.also { OfflineCache.saveThumb(context, from, filePath, it) }
    }

    suspend fun fullImageAt(filePath: String): ByteArray? = withContext(Dispatchers.IO) {
        if (filePath.startsWith("safe:")) return@withContext runCatching { java.io.File(filePath.removePrefix("safe:")).readBytes() }.getOrNull()
        // Formats a phone can't open itself are turned into a picture by the computer
        val camera = filePath.substringAfterLast('.').lowercase() in
            setOf("dng", "arw", "cr2", "cr3", "nef", "orf", "rw2", "raf", "heic", "heif", "tif", "tiff")
        runCatching { if (camera) api.preview(filePath) else api.view(filePath) }.getOrNull()
    }

    fun mediaUrl(filePath: String) =
        if (filePath.startsWith("safe:")) android.net.Uri.fromFile(java.io.File(filePath.removePrefix("safe:"))).toString()
        else api.mediaUrl(filePath)

    fun mediaHeaders() = api.headers()

    // ---- transfers

    private fun watchOnly(): Boolean {
        if (server.isPass) showToast("A watch pass is for watching, not downloading")
        return server.isPass
    }

    fun download(filePath: String, dest: DownloadDest = prefs.downloadDest) =
        if (filePath.startsWith("safe:")) showToast("Move it out of the Safe first")
        else if (watchOnly()) Unit else
        Transfers.download(context, filePath, dest)

    fun downloadSelected(dest: DownloadDest = prefs.downloadDest) {
        // Selected files may come from several folders; only folders are left out
        val folders = entries.filter { it.isDirectory }.map { pathOf(it) }.toSet()
        selected.filter { it !in folders }.forEach { download(it, dest) }
        selected.clear()
    }

    fun downloadFor(filePath: String): Transfer? =
        transfers.firstOrNull { !it.isUpload && it.remotePath == filePath && it.serverId == server.id }

    fun upload(uris: List<Uri>, source: String = "manual") {
        if (!server.canWrite) {
            showToast("You have read-only access to this drive")
            return
        }
        Transfers.upload(context, uris, prefs.uploadFolder, source)
    }

    fun cancel(t: Transfer) = Transfers.cancel(context, t)

    fun pause(t: Transfer) = Transfers.pause(context, t)

    fun resume(t: Transfer) = Transfers.resume(context, t)

    // ---- camera backup

    /** Set when a notification asks to start backup, so the question is shown again. */
    var offerBackup by mutableStateOf(false)

    /** Turns backup on. [everything] includes photos already on the phone. */
    fun startBackup(everything: Boolean) {
        val since = if (everything) 0 else System.currentTimeMillis() / 1000
        if (everything) Camera.reset(context)
        prefs.setBackupAsked()
        // Keep the place the user chose; otherwise it goes to the PC and drive in use
        val chosen = Servers.find(prefs.backupServerId)?.takeIf { it.canWrite }
        val target = chosen ?: server
        prefs.startBackup(target.id, if (chosen != null) prefs.backupDrive else server.drive, since)
        Scheduler.watchCamera(context, androidx.work.ExistingWorkPolicy.REPLACE)
        scanBackup()
    }

    private fun scanBackup() {
        viewModelScope.launch(Dispatchers.IO) {
            Camera.scan(context)
            Scheduler.kick(context)
        }
    }

    /** Sends backups to [folder] on a drive of the PC in use. Files not yet sent follow it there. */
    fun setBackupLocation(drive: String, folder: String) {
        val queued = Transfers.all().filter { it.source == "backup" && !it.done }
        Camera.forget(context, queued.map { it.localUri.substringAfterLast('/') })
        queued.forEach { cancel(it) }
        prefs.setBackupTarget(server.id, drive, folder)
        showToast("Backups go to ${folder.ifEmpty { "the top of the drive" }}")
        if (prefs.backupOn) scanBackup()
    }

    fun setBackupCameraOnly(cameraOnly: Boolean) {
        prefs.setBackupCameraOnly(cameraOnly)
        if (cameraOnly) {
            // Drop what is waiting from other albums; the next scan picks up the camera ones again
            val queued = Transfers.all().filter { it.source == "backup" && !it.done }
            Camera.forget(context, queued.map { it.localUri.substringAfterLast('/') })
            queued.forEach { cancel(it) }
        }
        if (prefs.backupOn) scanBackup()
    }

    fun stopBackup() {
        prefs.stopBackup()
        Scheduler.stopCamera(context)
        Transfers.all().filter { it.source == "backup" && !it.done }.forEach { cancel(it) }
    }

    // ---- recent files and messages

    private fun rememberRecent(remotePath: String) {
        recent.remove(remotePath)
        recent.add(0, remotePath)
        while (recent.size > 20) recent.removeAt(recent.lastIndex)
        saveList("recent", recent.toList())
    }

    fun showToast(message: String) {
        toast = message
        toastJob?.cancel()
        toastJob = viewModelScope.launch {
            delay(2200)
            toast = null
        }
    }
}
