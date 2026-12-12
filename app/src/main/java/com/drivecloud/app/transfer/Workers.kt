package com.drivecloud.app.transfer

import android.content.Context
import android.provider.MediaStore
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.drivecloud.app.ui.AppPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** Asks Android to run the background jobs. */
object Scheduler {
    private const val QUEUE = "transfers"
    private const val WATCH = "watch"
    private const val TRIGGER = "camera-trigger"

    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Starts working through the queue, unless that is already happening. */
    fun kick(context: Context) {
        synchronized(Transfers) {
            if (Transfers.workerActive || !Transfers.items.any {
                    it.state == TransferState.QUEUED || it.state == TransferState.WAITING
                }
            ) return
        }
        val request = OneTimeWorkRequestBuilder<TransferWorker>()
            .setConstraints(online)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .build()
        Log.i("DriveCloud", "queue: starting a worker ${request.id}")
        WorkManager.getInstance(context).enqueueUniqueWork(QUEUE, ExistingWorkPolicy.REPLACE, request)
    }

    /** The regular check (every 15 minutes, the fastest Android allows), plus camera watching. */
    fun ensure(context: Context) {
        val watch = PeriodicWorkRequestBuilder<WatchWorker>(15, TimeUnit.MINUTES).setConstraints(online).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WATCH, ExistingPeriodicWorkPolicy.KEEP, watch)
        if (AppPrefs(context).backupOn) watchCamera(context, ExistingWorkPolicy.KEEP)
    }

    /** Runs soon after a photo or video is added. */
    fun watchCamera(context: Context, policy: ExistingWorkPolicy) {
        val constraints = Constraints.Builder()
            .addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
            .addContentUriTrigger(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
            .setTriggerContentUpdateDelay(5, TimeUnit.SECONDS)
            .setTriggerContentMaxDelay(60, TimeUnit.SECONDS)
            .build()
        val request = OneTimeWorkRequestBuilder<CameraWorker>().setConstraints(constraints).build()
        WorkManager.getInstance(context).enqueueUniqueWork(TRIGGER, policy, request)
    }

    /** While backups wait for the PC, look again in a few minutes rather than fifteen. */
    fun checkSoon(context: Context) {
        val request = OneTimeWorkRequestBuilder<WatchWorker>()
            .setConstraints(online)
            .setInitialDelay(5, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("watch-soon", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    fun stopCamera(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(TRIGGER)
    }
}

/** Works through the queue, with a progress notification, even with the app closed. */
class TransferWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo = Notify.foreground(applicationContext)

    override suspend fun doWork(): Result {
        Transfers.init(applicationContext)
        synchronized(Transfers) {
            Transfers.workerActive = true
            Transfers.requeueStalled()
            Transfers.finishedInBatch = 0
        }
        // Android may refuse the notification when started from the background; the work still runs
        runCatching { setForeground(Notify.foreground(applicationContext)) }

        Log.i("DriveCloud", "queue: worker $id running")
        var waiting = false
        var finished = 0
        try {
            do {
                coroutineScope {
                    val notifier = launch {
                        while (isActive) {
                            Notify.update(applicationContext)
                            delay(800)
                        }
                    }
                    val runners = List(2) {
                        launch(Dispatchers.IO) {
                            while (isActive) {
                                val t = Transfers.claim()
                                if (t == null) {
                                    // Stay around: something may be added while the other one is busy
                                    if (!Transfers.hasRunning() && !Transfers.hasQueued()) break
                                    delay(1_000)
                                    continue
                                }
                                try {
                                    if (!Runner.run(applicationContext, t) { isStopped }) waiting = true
                                } finally {
                                    Transfers.letGo(t)
                                }
                                if (t.done) {
                                    finished++
                                    synchronized(Transfers) { Transfers.finishedInBatch++ }
                                }
                            }
                        }
                    }
                    runners.joinAll()
                    notifier.cancel()
                }
                val more = synchronized(Transfers) {
                    Transfers.hasQueued().also { if (!it) Transfers.workerActive = false }
                }
            } while (more)
        } finally {
            synchronized(Transfers) { Transfers.workerActive = false }
            Log.i("DriveCloud", "queue: worker $id ending, stopped=$isStopped waiting=$waiting")
            Transfers.saveNow(applicationContext)
            Notify.clear(applicationContext)
        }
        if (waiting) Scheduler.checkSoon(applicationContext)
        if (finished > 0) Notify.finished(applicationContext, finished)
        return if (waiting) Result.retry() else Result.success()
    }
}

/**
 * Runs every 15 minutes, and sooner while files are waiting: notices the PC coming online,
 * picks up new photos and restarts the queue.
 */
class WatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        Watch.check(applicationContext)
        LinkService.update(applicationContext)
        return Result.success()
    }
}

class CameraWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        Transfers.init(context)
        Camera.scan(context)
        Scheduler.kick(context)
        // A content trigger fires once, so line up the next one
        if (AppPrefs(context).backupOn) Scheduler.watchCamera(context, ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Result.success()
    }
}
