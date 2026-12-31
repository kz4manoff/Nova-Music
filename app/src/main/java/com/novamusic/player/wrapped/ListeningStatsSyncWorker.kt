package com.novamusic.player.wrapped

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.novamusic.player.NovaMusicApplication
import java.util.concurrent.TimeUnit

/**
 * Automatic offline-capable WorkManager worker synchronizing pending listening events
 * and restoring permanent cloud statistics & Wrapped snapshots whenever connected.
 */
class ListeningStatsSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? NovaMusicApplication ?: return Result.failure()
        val uid = app.container.authManager.currentUid?.takeIf { it.isNotBlank() }
            ?: return Result.success()
        val result = app.container.wrappedRepository.syncAndRestoreForUid(uid)
        return if (result.success) Result.success() else Result.retry()
    }

    companion object {
        private const val IMMEDIATE_WORK_NAME = "nova_listening_stats_sync_once"
        private const val PERIODIC_WORK_NAME = "nova_listening_stats_sync_periodic"

        private fun connectedConstraints(): Constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        fun enqueueImmediate(context: Context) {
            runCatching {
                val req = OneTimeWorkRequestBuilder<ListeningStatsSyncWorker>()
                    .setConstraints(connectedConstraints())
                    .build()
                WorkManager.getInstance(context.applicationContext)
                    .enqueueUniqueWork(IMMEDIATE_WORK_NAME, ExistingWorkPolicy.KEEP, req)
            }
        }

        fun schedulePeriodic(context: Context) {
            runCatching {
                val req = PeriodicWorkRequestBuilder<ListeningStatsSyncWorker>(6, TimeUnit.HOURS)
                    .setConstraints(connectedConstraints())
                    .build()
                WorkManager.getInstance(context.applicationContext)
                    .enqueueUniquePeriodicWork(PERIODIC_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
            }
        }
    }
}
