package com.armatuhandroll.data.notification

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.armatuhandroll.BuildConfig
import com.armatuhandroll.data.local.SharedPreferencesOrderHistoryStorage
import com.armatuhandroll.data.repository.GoogleSheetsOrderRepository
import com.armatuhandroll.domain.history.preferredOrderHistoryEntries
import com.armatuhandroll.domain.model.needsStatusRefresh
import kotlinx.coroutines.*

internal class OrderTokenSync : JobService() {
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        running = CoroutineScope(Dispatchers.Main).launch {
            val completed = runCatching {
                val token = FirebaseFcmTokenProvider().getToken().getOrThrow()
                withContext(Dispatchers.IO) {
                    val preferences = getSharedPreferences("order_notifications", MODE_PRIVATE)
                    val previous = preferences.getString("token", "").orEmpty()
                    val orders = preferredOrderHistoryEntries(SharedPreferencesOrderHistoryStorage(applicationContext).load())
                        .filter { it.needsStatusRefresh }
                    val numbers = orders.map { it.orderNumber }.toSet()
                    if (token != previous || preferences.getStringSet("orders", emptySet()) != numbers) {
                        GoogleSheetsOrderRepository().updateNotificationToken(token, previous, orders)
                        preferences.edit().putString("token", token).putStringSet("orders", numbers).apply()
                    }
                }
            }
            if (isActive) jobFinished(params, completed.isFailure)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return true
    }

    companion object {
        fun schedule(context: Context) {
            if (!BuildConfig.FIREBASE_PUSH_ENABLED) return
            val job = JobInfo.Builder(721, ComponentName(context, OrderTokenSync::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build()
            // A system job limit must never block checkout or prevent saving the cart.
            runCatching { context.getSystemService(JobScheduler::class.java)?.schedule(job) }
        }
    }
}
