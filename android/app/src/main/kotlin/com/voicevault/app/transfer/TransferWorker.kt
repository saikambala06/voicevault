package com.voicevault.app.transfer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.voicevault.app.MainActivity
import com.voicevault.app.R
import com.voicevault.app.VaultApp
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Keeps transfers going while the app is in the background.
 * Android 14 and later have a kind of job made for this, which may run as long as the transfer takes.
 * Older versions, and any case where Android refuses that job, use WorkManager.
 */
object BackgroundTransfers {
    private const val WORK = "transfers"
    private const val JOB = 1
    const val NOTIFICATION = 1

    fun start(app: VaultApp) {
        val wifiOnly = app.preferences.wifiOnly.value
        if (Build.VERSION.SDK_INT >= 34 && scheduleTransferJob(app, wifiOnly)) return
        val request = OneTimeWorkRequestBuilder<TransferWorker>()
            .setConstraints(Constraints(requiredNetworkType = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, request)
    }

    fun stop(context: Context) {
        context.getSystemService<JobScheduler>()?.cancel(JOB)
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
    }

    @RequiresApi(34)
    private fun scheduleTransferJob(app: VaultApp, wifiOnly: Boolean): Boolean {
        val waiting = app.transfers.items.value.filter { it.status == Transfer.Status.WAITING }
        val (up, down) = waiting.partition { it.isUpload }.let { (up, down) -> up.sumOf { maxOf(it.size, 0) } to down.sumOf { maxOf(it.size, 0) } }
        val job = JobInfo.Builder(JOB, ComponentName(app, TransferJobService::class.java))
            .setUserInitiated(true)
            .setRequiredNetworkType(if (wifiOnly) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY)
            .setEstimatedNetworkBytes(down, up)
            .setBackoffCriteria(15_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            .build()
        // Android only accepts this while the app is on screen.
        return runCatching { app.getSystemService<JobScheduler>()!!.schedule(job) }.getOrNull() == JobScheduler.RESULT_SUCCESS
    }
}

class TransferWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app = context.applicationContext as VaultApp

    override suspend fun doWork(): Result = withProgress(app, { notification ->
        // Android may refuse a foreground start from the background. The work still runs, only for less long.
        runCatching { setForeground(foreground(notification)) }
    }) {
        if (app.runner.run()) Result.success() else Result.retry()
    }

    override suspend fun getForegroundInfo() = foreground(TransferNotification.build(app))

    private fun foreground(notification: Notification) =
        if (Build.VERSION.SDK_INT < 29) ForegroundInfo(BackgroundTransfers.NOTIFICATION, notification)
        else ForegroundInfo(BackgroundTransfers.NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
}

@RequiresApi(34)
class TransferJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as VaultApp
        show(params, TransferNotification.build(app)) // Android expects this right away.
        work = scope.launch {
            val finished = withProgress(app, { show(params, it) }) { app.runner.run() }
            jobFinished(params, /* wantsReschedule = */ !finished)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true // Continue when the connection is back.
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun show(params: JobParameters, notification: Notification) =
        setNotification(params, BackgroundTransfers.NOTIFICATION, notification, JOB_END_NOTIFICATION_POLICY_REMOVE)
}

/** Runs [work] and keeps the notification up to date, at most once a second. */
private suspend fun <T> withProgress(app: VaultApp, show: suspend (Notification) -> Unit, work: suspend () -> T): T = coroutineScope {
    val progress = launch {
        combine(app.transfers.items, app.transfers.moved, TransferNotification::describe).distinctUntilChanged().conflate().collect { (title, percent) ->
            show(TransferNotification.build(app, title, percent))
            delay(1_000)
        }
    }
    try {
        work()
    } finally {
        progress.cancel()
    }
}

object TransferNotification {
    private const val CHANNEL = "transfers"

    fun createChannel(context: Context) {
        context.getSystemService<NotificationManager>()?.createNotificationChannel(
            NotificationChannel(CHANNEL, "Saving and downloading files", NotificationManager.IMPORTANCE_LOW),
        )
    }

    /** The title and the overall progress in percent. */
    fun describe(items: List<Transfer>, moved: Map<String, Long>): Pair<String, Int> {
        val open = items.filter { it.isOpen }
        val running = open.filter { it.status == Transfer.Status.RUNNING && it.size > 0 }
        val verb = if (open.any { it.isUpload } || open.isEmpty()) "Saving" else "Downloading"
        val title = when (open.size) {
            0 -> verb
            1 -> "$verb ${open.first().name}"
            else -> "$verb ${open.size} files"
        }
        val percent = 100 * running.sumOf { moved[it.id] ?: 0 } / running.sumOf { it.size }.coerceAtLeast(1)
        return title to percent.toInt().coerceIn(0, 100)
    }

    fun build(app: VaultApp): Notification =
        describe(app.transfers.items.value, app.transfers.moved.value).let { (title, percent) -> build(app, title, percent) }

    fun build(context: Context, title: String, percent: Int): Notification {
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_SHOW_TRANSFERS),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_cloud_upload)
            .setContentTitle(title)
            .setProgress(100, percent, percent == 0)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }
}
