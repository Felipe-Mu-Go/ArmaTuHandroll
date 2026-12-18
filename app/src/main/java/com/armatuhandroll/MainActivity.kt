package com.armatuhandroll

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import com.armatuhandroll.data.local.SharedPreferencesCartStorage
import com.armatuhandroll.data.local.SharedPreferencesOrderHistoryStorage
import com.armatuhandroll.data.connectivity.AndroidConnectivityObserver
import com.armatuhandroll.data.notification.AndroidOrderStatusNotifier
import com.armatuhandroll.data.notification.parseFcmOrderStatus
import com.armatuhandroll.domain.cart.CartManager
import com.armatuhandroll.domain.history.OrderHistoryManager
import com.armatuhandroll.navigation.AppNavigation
import com.armatuhandroll.navigation.PaymentReturnRequest
import com.armatuhandroll.ui.theme.ArmaTuHandrollTheme
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

internal const val EXTRA_OPEN_ORDER_HISTORY = "openOrderHistory"
internal const val EXTRA_ORDER_NUMBER = "orderNumber"
internal const val EXTRA_ORDER_STATUS = "status"

class MainActivity : ComponentActivity() {
    private companion object {
        const val FCM_LOG_TAG = "ArmaTuHandrollFCM"
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Permission denial does not affect the rest of the application. */ }

    private val openOrderHistoryEvents = Channel<Unit>(capacity = Channel.BUFFERED)
    private val paymentReturnEvents = Channel<PaymentReturnRequest>(capacity = Channel.BUFFERED)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (BuildConfig.FIREBASE_PUSH_ENABLED) {
            FirebaseMessaging.getInstance()
                .token
                .addOnCompleteListener { task ->
                    if (!task.isSuccessful) {
                        Log.w(
                            FCM_LOG_TAG,
                            "No fue posible obtener el token FCM.",
                            task.exception
                        )
                        return@addOnCompleteListener
                    }

                    val token = task.result
                    com.armatuhandroll.data.notification.OrderTokenSync.schedule(applicationContext)

                    Log.d(FCM_LOG_TAG, "Token FCM disponible: " + !token.isNullOrBlank())
                }
        }

        CartManager.initialize(
            SharedPreferencesCartStorage(applicationContext)
        )
        OrderHistoryManager.initialize(
            SharedPreferencesOrderHistoryStorage(applicationContext)
        )
        processNotificationIntent(intent)
        processPaymentReturnIntent(intent)
        val connectivityObserver = AndroidConnectivityObserver(applicationContext)
        val orderStatusNotifier = AndroidOrderStatusNotifier(applicationContext)
        orderStatusNotifier.createNotificationChannel()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent {
            ArmaTuHandrollTheme {
                AppNavigation(
                    connectivityObserver = connectivityObserver,
                    orderStatusNotifier = orderStatusNotifier,
                    openOrderHistoryEvents = openOrderHistoryEvents.receiveAsFlow(),
                    paymentReturnEvents = paymentReturnEvents.receiveAsFlow()
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        processNotificationIntent(intent)
        processPaymentReturnIntent(intent)
    }

    private fun processNotificationIntent(sourceIntent: Intent) {
        val orderNumber = sourceIntent.getStringExtra(EXTRA_ORDER_NUMBER)?.trim().orEmpty()
        val rawStatus = sourceIntent.getStringExtra(EXTRA_ORDER_STATUS)?.trim().orEmpty()
        val shouldOpenOrderHistory =
            sourceIntent.getBooleanExtra(EXTRA_OPEN_ORDER_HISTORY, false) ||
                (orderNumber.isNotEmpty() && rawStatus.isNotEmpty())

        sourceIntent.removeExtra(EXTRA_OPEN_ORDER_HISTORY)
        sourceIntent.removeExtra(EXTRA_ORDER_NUMBER)
        sourceIntent.removeExtra(EXTRA_ORDER_STATUS)

        if (orderNumber.isNotEmpty()) {
            parseFcmOrderStatus(rawStatus)?.let { status ->
                OrderHistoryManager.updateStatus(orderNumber, status)
            }
        }

        if (shouldOpenOrderHistory) {
            openOrderHistoryEvents.trySend(Unit)
        }
    }

    private fun processPaymentReturnIntent(sourceIntent: Intent) {
        val uri = sourceIntent.data ?: return
        if (uri.scheme != "armatuhandroll" || uri.host != "payment-return") return

        paymentReturnEvents.trySend(
            PaymentReturnRequest(uri.getQueryParameter("orderNumber")?.trim().orEmpty())
        )
        sourceIntent.data = null
    }
}
