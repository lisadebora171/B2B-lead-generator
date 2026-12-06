package com.example.data

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.B2BCollectorApp
import com.example.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * WorkManager CoroutineWorker driving the persistent Room SQLite URL queue
 * with concurrent Kotlin coroutines using OkHttp + Jsoup adapters.
 * Supports safe pause, resume, stop, retry, restart recovery, and robots.txt compliance.
 */
class CollectionWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val jobId = inputData.getInt(KEY_JOB_ID, -1)
        if (jobId <= 0) return Result.failure()

        val container = (applicationContext as B2BCollectorApp).container
        val repository = container.repository
        val settings = container.preferences.getSnapshot()

        val concurrency = settings.concurrency.coerceIn(1, 6)
        val timeoutSec = settings.timeoutSec.coerceIn(5, 45)
        val retries = settings.retryAttempts.coerceIn(0, 3)
        val delayMs = settings.delayMs.coerceIn(0, 3000).toLong()
        val autoValidate = settings.autoValidateEmail
        val respectRobots = settings.respectRobotsTxt
        val autoRemoveDuplicates = settings.autoRemoveDuplicates

        repository.recoverInterruptedJobs()
        repository.setQueueState("RUNNING", jobId)

        runCatching {
            setForeground(createForegroundInfo("Starting B2B extraction job #$jobId...", 0, 100, true))
        }

        try {
            coroutineScope {
                val workers = (1..concurrency).map {
                    async(Dispatchers.IO) {
                        while (isActive && !isStopped) {
                            val state = repository.getQueueState()
                            if (state == "PAUSED" || state == "STOPPED") break

                            val (processed, reason) = repository.processNextUrl(
                                jobId = jobId,
                                timeoutSec = timeoutSec,
                                retries = retries,
                                autoValidateEmail = autoValidate,
                                respectRobots = respectRobots
                            )
                            if (!processed) {
                                if (reason == "EMPTY" || reason == "PAUSED" || reason == "STOPPED") {
                                    break
                                }
                            } else {
                                val job = runCatching { repository.getExtractionStatus().job }.getOrNull()
                                if (job != null && job.totalUrls > 0) {
                                    runCatching {
                                        setForeground(
                                            createForegroundInfo(
                                                text = "Processed ${job.processedUrls}/${job.totalUrls} URLs • ${job.emailsFound} emails",
                                                progress = job.processedUrls,
                                                max = job.totalUrls,
                                                indeterminate = false
                                            )
                                        )
                                    }
                                }
                                if (delayMs > 0) delay(delayMs)
                            }
                        }
                    }
                }
                workers.awaitAll()
            }

            repository.finalizeJobIfDone(jobId, autoRemoveDuplicates = autoRemoveDuplicates)
            return Result.success()
        } catch (_: Exception) {
            return if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    private fun createForegroundInfo(
        text: String,
        progress: Int,
        max: Int,
        indeterminate: Boolean
    ): ForegroundInfo {
        val notification = NotificationCompat.Builder(
            applicationContext,
            B2BCollectorApp.CHANNEL_COLLECTION_JOBS
        )
            .setContentTitle(applicationContext.getString(R.string.app_name))
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(max, progress, indeterminate)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val KEY_JOB_ID = "job_id"
        private const val UNIQUE_WORK_NAME = "b2b_active_collection_job"
        private const val NOTIFICATION_ID = 4201

        fun enqueue(context: Context, jobId: Int) {
            val req = OneTimeWorkRequestBuilder<CollectionWorker>()
                .setInputData(workDataOf(KEY_JOB_ID to jobId))
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.REPLACE, req)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(UNIQUE_WORK_NAME)
        }
    }
}
