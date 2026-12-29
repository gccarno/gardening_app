package com.gardenapp.core.offline

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.gardenapp.SERVER_URL_KEY
import com.gardenapp.core.dataStore
import com.gardenapp.core.network.AuthConfig
import com.gardenapp.core.network.ServerConfig
import com.gardenapp.feature.auth.AUTH_TOKEN_KEY
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/** Sends waiting changes once there is signal, even if the app has been closed. */
@HiltWorker
class OutboxWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val outbox: Outbox,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        // As in GardenNotificationWorker: nothing else has loaded these yet.
        val prefs = applicationContext.dataStore.data.first()
        val token = prefs[AUTH_TOKEN_KEY] ?: return Result.success() // signed out
        prefs[SERVER_URL_KEY]?.let { ServerConfig.baseUrl = it }
        AuthConfig.token = token
        return if (outbox.flush()) Result.success() else Result.retry()
    }
}

class OutboxScheduler @Inject constructor(@ApplicationContext private val context: Context) {
    fun schedule() {
        val request = OneTimeWorkRequestBuilder<OutboxWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        // Replace, so a new change isn't left behind a long wait between retries. A send
        // this interrupts is simply sent again.
        WorkManager.getInstance(context).enqueueUniqueWork("send_changes", ExistingWorkPolicy.REPLACE, request)
    }
}
