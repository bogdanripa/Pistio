package app.pistio.android.data

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.pistio.android.Diag
import java.util.concurrent.TimeUnit

/**
 * The logs that couldn't go when the app left the screen (no signal on the slope), once there's a connection. A few tries,
 * then they wait for the next open or the day's backup.
 */
class LogUpload(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = if (Diag.flush() || runAttemptCount >= 4) Result.success() else Result.retry()

    companion object {
        fun schedule(context: Context) {
            runCatching {
                WorkManager.getInstance(context).enqueueUniqueWork("log-upload", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<LogUpload>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES).build())
            }.onFailure { Diag.error("app", "log_upload_not_scheduled", it) }
        }
    }
}
