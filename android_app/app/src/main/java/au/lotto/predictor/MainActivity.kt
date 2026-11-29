package au.lotto.predictor

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import au.lotto.predictor.ui.LottoAppRoot
import au.lotto.predictor.ui.MainViewModel
import au.lotto.predictor.ui.theme.AULottoTheme
import au.lotto.predictor.worker.WeeklySyncWorker
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        scheduleWeeklyBackgroundSync()
        setContent {
            AULottoTheme {
                val vm: MainViewModel = viewModel()
                LottoAppRoot(vm)
            }
        }
    }

    private fun scheduleWeeklyBackgroundSync() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<WeeklySyncWorker>(6, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(applicationContext).enqueueUniquePeriodicWork(
            "weekly_au_lotto_sync",
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }
}
