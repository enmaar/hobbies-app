package com.hobbies.tracker.discovery

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.system.CrashLog
import java.util.concurrent.TimeUnit

/**
 * P7-01 (D273): one daily Discover refresh from the free sources, on an unmetered-or-any connection with the battery
 * not low. Real app only (Hobbies Test has no background work). Never paid, never AI, never a notification, never a
 * write to the library: it only refreshes the phone-only discovery file, and only once Discover was used by hand.
 */
class DiscoverWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        try { Discover.refreshInBackground(applicationContext) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }  // review B4: stopped by WorkManager, not a crash
        catch (e: Exception) { CrashLog.error(applicationContext, "discover refresh", e) }
        // A failed source is recorded in the file (honest "offline" line); no retry storm: the next day tries again.
        return Result.success()
    }

    companion object {
        const val WORK = "discover-daily"

        fun ensureScheduled(c: Context) {
            if (BuildConfig.IS_TEST) return
            val req = PeriodicWorkRequestBuilder<DiscoverWorker>(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build())
                .build()
            WorkManager.getInstance(c).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
