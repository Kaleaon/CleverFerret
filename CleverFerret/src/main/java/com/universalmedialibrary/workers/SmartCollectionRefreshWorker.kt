package com.universalmedialibrary.workers

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.universalmedialibrary.services.collections.SmartCollectionEngine
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException

/**
 * Periodic background worker that refreshes stale smart collections whose refresh interval has elapsed.
 */
@HiltWorker
class SmartCollectionRefreshWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val smartCollectionEngine: SmartCollectionEngine
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        return try {
            smartCollectionEngine.refreshStaleCollections()
            Result.success()
        } catch (ce: CancellationException) {
            throw ce
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            Log.w(TAG, "Failed to refresh stale smart collections (attempt $runAttemptCount)", e)
            if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                Result.retry()
            } else {
                Result.failure()
            }
        }
    }

    companion object {
        private const val TAG = "SmartCollectionRefresh"
        const val UNIQUE_WORK_NAME = "smart_collection_refresh"
        const val TAG_SMART_COLLECTION_REFRESH = "smart_collection_refresh"
        const val DEFAULT_INTERVAL_MINUTES = 60L
        const val MIN_INTERVAL_MINUTES = 15L
        private const val MAX_RETRY_ATTEMPTS = 3
    }
}
