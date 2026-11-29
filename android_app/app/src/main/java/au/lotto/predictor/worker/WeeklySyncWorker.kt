package au.lotto.predictor.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import au.lotto.predictor.data.LottoRepository

/**
 * Periodic 12-hour WorkManager job keeping Tuesday Oz Lotto & Thursday Powerball
 * draw histories and upcoming-draw predictions automatically updated in the background.
 */
class WeeklySyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return runCatching {
            val repo = LottoRepository(applicationContext)
            repo.syncLiveAndRecompute(forceRecompute = false)
        }.fold(
            onSuccess = { Result.success() },
            onFailure = { Result.retry() }
        )
    }
}
