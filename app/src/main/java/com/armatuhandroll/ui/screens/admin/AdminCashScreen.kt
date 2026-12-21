package com.armatuhandroll.ui.screens.admin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.armatuhandroll.core.util.formatPrice
import com.armatuhandroll.domain.model.AdminCashSummary
import com.armatuhandroll.domain.repository.AdminOrdersRepository
import com.armatuhandroll.ui.AppBackground
import com.armatuhandroll.ui.components.IngredientGlassCard
import com.armatuhandroll.ui.theme.CreamText

@Composable
internal fun AdminCashScreen(ordersRepository: AdminOrdersRepository, onBack: () -> Unit, onClose: () -> Unit) {
    var result by remember { mutableStateOf<Result<AdminCashSummary>?>(null) }
    var reload by remember { mutableStateOf(0) }
    LaunchedEffect(ordersRepository, reload) {
        result = null
        result = ordersRepository.getCashSummary()
    }
    val summary = result?.getOrNull()
    val failure = result?.exceptionOrNull()

    AppBackground {
        LazyColumn(
            modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Volver", tint = CreamText) }
                Text("Caja", style = MaterialTheme.typography.headlineMedium, color = CreamText, fontWeight = FontWeight.Bold)
                Text("Resumen de hoy", color = CreamText)
            }
            if (summary == null) item {
                IngredientGlassCard {
                    Text(failure?.message ?: "Cargando ventas…", color = CreamText)
                    if (failure != null) Button(onClick = { reload++ }) { Text("Reintentar") }
                }
            }
            if (summary != null) item {
                IngredientGlassCard {
                    Text("Total vendido: ${formatPrice(summary.amount)}", color = CreamText)
                    Text("Efectivo: ${formatPrice(summary.cash)}", color = CreamText)
                    Text("Transferencias: ${formatPrice(summary.transfers)}", color = CreamText)
                    Text("Webpay: ${formatPrice(summary.webpay)}", color = CreamText)
                    if (summary.count == 0) Text("Hoy aún no hay ventas confirmadas.", color = CreamText)
                    if (summary.count > summary.recentPayments.size) Text("Abajo se muestran los pagos más recientes.", color = CreamText)
                    Text("Pagos: ${summary.count}", color = CreamText)
                }
            }
            if (summary != null) item { Button(onClick = onClose) { Text("Revisar cierre diario") } }
            items(summary?.recentPayments.orEmpty()) { payment ->
                IngredientGlassCard {
                    Text(payment.orderNumber, color = CreamText, fontWeight = FontWeight.Bold)
                    Text(payment.dateTime.substringAfter(" ").take(5), color = CreamText)
                    Text(payment.paymentMethod.displayName, color = CreamText)
                    Text(formatPrice(payment.amount), color = CreamText)
                }
            }
        }
    }
}
