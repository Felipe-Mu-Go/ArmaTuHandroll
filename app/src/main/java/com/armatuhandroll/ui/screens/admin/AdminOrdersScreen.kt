package com.armatuhandroll.ui.screens.admin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.armatuhandroll.core.util.formatPrice
import com.armatuhandroll.domain.model.AdminOrder
import com.armatuhandroll.domain.model.OrderStatus
import com.armatuhandroll.ui.AppBackground
import com.armatuhandroll.ui.components.IngredientGlassCard
import com.armatuhandroll.ui.theme.CreamText

internal sealed interface AdminOrdersUiState {
    data object Loading : AdminOrdersUiState
    data object Error : AdminOrdersUiState
    data class Loaded(val orders: List<AdminOrder>) : AdminOrdersUiState
}

internal class OrderArrivalTracker {
    private var pending: Set<String>? = null

    fun hasNewOrders(orders: List<AdminOrder>): Boolean {
        val previous = pending
        val current = orders.filter { it.status == OrderStatus.PENDING_REVIEW }.map { it.orderNumber }.toSet()
        pending = current
        return previous != null && current.any { it !in previous }
    }
}

@Composable
internal fun AdminOrdersScreen(
    uiState: AdminOrdersUiState,
    onRetry: () -> Unit,
    onOrderClick: (AdminOrder) -> Unit,
    onBack: () -> Unit
) {
    val orders = (uiState as? AdminOrdersUiState.Loaded)?.orders.orEmpty()
    AppBackground {
        Scaffold(containerColor = Color.Transparent) { innerPadding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(innerPadding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.Default.ArrowBack, contentDescription = "Volver", tint = CreamText)
                        }
                        Text("Pedidos", style = MaterialTheme.typography.headlineMedium,
                            color = CreamText, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 7.dp))
                    }
                }
                if (uiState is AdminOrdersUiState.Loaded) {
                    item {
                        AdminSummaryCards(listOf(
                            "Nuevos" to orders.count { it.status == OrderStatus.PENDING_REVIEW }.toString(),
                            "En preparación" to orders.count { it.status == OrderStatus.PREPARING }.toString(),
                            "Listos" to orders.count { it.status == OrderStatus.READY_FOR_PICKUP }.toString()
                        ))
                    }
                }
                when (uiState) {
                    AdminOrdersUiState.Loading -> item { StatusMessage("Cargando pedidos...") }
                    AdminOrdersUiState.Error -> item {
                        IngredientGlassCard {
                            Text("No fue posible cargar los pedidos", color = CreamText)
                            Button(onClick = onRetry, modifier = Modifier.padding(top = 12.dp)) {
                                Text("Reintentar")
                            }
                        }
                    }
                    is AdminOrdersUiState.Loaded -> if (orders.isEmpty()) {
                        item { StatusMessage("No hay pedidos disponibles") }
                    } else {
                        items(orders, key = { it.orderNumber }) { OrderCard(it, onOrderClick) }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusMessage(message: String) = IngredientGlassCard { Text(message, color = CreamText) }

@Composable
private fun OrderCard(order: AdminOrder, onClick: (AdminOrder) -> Unit) {
    IngredientGlassCard(modifier = Modifier.clickable { onClick(order) }) {
        Text(order.orderNumber, color = CreamText, style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold)
        Text(order.status.displayName, color = when (order.status) {
            OrderStatus.PENDING_REVIEW -> Color(0xFFFFCE7F)
            OrderStatus.PREPARING -> Color(0xFF9CD6FF)
            OrderStatus.READY_FOR_PICKUP -> Color(0xFFAAE8B5)
            else -> CreamText
        }, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 4.dp))
        Text("Cliente: ${order.customerName}", color = CreamText)
        Text("Fecha: ${order.dateTime}", color = CreamText)
        Text("Productos: ${order.products}", color = CreamText)
        Text("Cantidad: ${order.totalQuantity}", color = CreamText)
        Text("Total: ${formatPrice(order.totalPaid)}", color = CreamText)
        Text("Tiempo estimado: ${order.estimatedTime}", color = CreamText)
        if (order.status == OrderStatus.REJECTED) {
            order.rejectionReason?.let { Text("Motivo: ${it.displayName}", color = CreamText) }
        }
    }
}

internal fun List<AdminOrder>.sortedForDisplay(): List<AdminOrder> = sortedWith(
    compareBy<AdminOrder> { STATUS_PRIORITY.getValue(it.status) }.thenByDescending { it.dateTime }
)

private val STATUS_PRIORITY = mapOf(
    OrderStatus.PENDING_REVIEW to 0,
    OrderStatus.ACCEPTED to 1,
    OrderStatus.PENDING_PAYMENT to 2,
    OrderStatus.PAYMENT_REPORTED to 3,
    OrderStatus.PAYMENT_CONFIRMED to 4,
    OrderStatus.PREPARING to 5,
    OrderStatus.READY_FOR_PICKUP to 6,
    OrderStatus.DELIVERED to 7,
    OrderStatus.REJECTED to 8,
    OrderStatus.CANCELLED to 9
)
