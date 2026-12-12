package com.drivecloud.app.transfer

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import com.drivecloud.app.data.CloudApi
import com.drivecloud.app.data.Servers
import com.drivecloud.app.ui.AppPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.InetAddress
import java.net.ServerSocket

/** Looks whether the PC is there, and says so and starts backing up when it appears. */
object Watch {
    private const val QUIET_MS = 60_000L

    /**
     * [started] is true when the PC itself says its server has just started, so it counts as
     * news even if it was also reachable a moment ago.
     */
    @Synchronized
    fun check(context: Context, started: Boolean = false) {
        Transfers.init(context)
        val prefs = AppPrefs(context)
        // With backup on, the PC that matters is the one photos go to
        val server = (if (prefs.backupOn) Servers.find(prefs.backupServerId) else null) ?: Servers.current
        val reachable = CloudApi { server }.ping()
        val state = context.getSharedPreferences("drivecloud_watch", Context.MODE_PRIVATE)
        val before = state.getBoolean("reachable:${server.id}", true)
        state.edit().putBoolean("reachable:${server.id}", reachable).apply()

        Camera.scan(context)
        val pending = Transfers.all().count { it.source == "backup" && !it.done && !it.failed }
        val news = reachable && (started || !before)
        val recently = System.currentTimeMillis() - state.getLong("told", 0) < QUIET_MS
        if (news && !recently && prefs.connectAlerts) {
            state.edit().putLong("told", System.currentTimeMillis()).apply()
            when {
                prefs.backupOn && pending > 0 -> Notify.backingUp(context, server.name, pending)
                !prefs.backupOn && server.canWrite && server.token.isNotEmpty() ->
                    Notify.offerBackup(context, server.name)
                else -> Notify.connected(context, server.name)
            }
        }
        if (reachable) Scheduler.kick(context) else if (pending > 0) Scheduler.checkSoon(context)
    }
}

/**
 * Stays awake quietly so the phone hears the PC the moment its server starts. The PC connects to
 * a small listener here over Tailscale; a look every minute covers a message that got lost.
 */
class LinkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var listener: ServerSocket? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val shown = runCatching {
            startForeground(Notify.LINK, Notify.watching(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        }
        if (shown.isFailure) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (listener == null) {
            listen()
            scope.launch {
                while (true) {
                    runCatching { Watch.check(applicationContext) }
                    delay(60_000)
                }
            }
        }
        return START_STICKY
    }

    private fun listen() {
        val socket = runCatching { ServerSocket(PORT) }.getOrElse {
            Log.w("DriveCloud", "Can't listen for the PC", it)
            return
        }
        listener = socket
        scope.launch {
            while (!socket.isClosed) {
                val link = runCatching { socket.accept() }.getOrNull() ?: continue
                launch {
                    runCatching {
                        link.use {
                            it.soTimeout = 3_000
                            // Only the private network (or a cable) may wake us; what it says is not trusted
                            if (!allowed(it.inetAddress)) return@use
                            val line = it.getInputStream().bufferedReader().readLine().orEmpty()
                            it.getOutputStream().write("HTTP/1.1 204 No Content\r\n\r\n".toByteArray())
                            if (line.startsWith("POST /online")) {
                                // Give the PC a moment to finish starting
                                delay(800)
                                Watch.check(applicationContext, started = true)
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        runCatching { listener?.close() }
        listener = null
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val PORT = 8766

        private fun allowed(address: InetAddress): Boolean {
            if (address.isLoopbackAddress) return true
            val bytes = address.address
            // Tailscale's own ranges: 100.64.0.0/10 and fd7a:115c:a1e0::/48
            return if (bytes.size == 4) {
                bytes[0].toInt() == 100 && (bytes[1].toInt() and 0xC0) == 64
            } else {
                bytes.take(6).map { it.toInt() and 0xFF } == listOf(0xFD, 0x7A, 0x11, 0x5C, 0xA1, 0xE0)
            }
        }

        /** Starts or stops watching to match the settings. Safe to call at any time. */
        fun update(context: Context) {
            Servers.init(context)
            val wanted = AppPrefs(context).connectAlerts && Servers.all.any { it.token.isNotEmpty() }
            val intent = Intent(context, LinkService::class.java)
            runCatching {
                if (wanted) context.startForegroundService(intent) else context.stopService(intent)
            }.onFailure { Log.w("DriveCloud", "Can't start watching", it) }
        }
    }
}

/** After a restart or an app update: start watching again and carry on with waiting transfers. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        Transfers.init(context)
        LinkService.update(context)
        Scheduler.ensure(context)
        Scheduler.kick(context)
    }
}
