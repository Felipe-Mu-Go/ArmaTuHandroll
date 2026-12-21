package com.armatuhandroll.ui.screens.admin

import androidx.compose.ui.Alignment
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.PointOfSale
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.armatuhandroll.core.util.formatPrice
import com.armatuhandroll.data.local.ProductCatalog
import com.armatuhandroll.navigation.AppRoutes
import com.armatuhandroll.domain.model.OrderStatus
import com.armatuhandroll.domain.repository.AdminOrdersRepository
import com.armatuhandroll.ui.AppBackground
import com.armatuhandroll.ui.components.IngredientGlassCard
import com.armatuhandroll.ui.theme.CreamText
import com.armatuhandroll.ui.theme.DeepBrown
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Composable
internal fun AdminDashboardScreen(
    ordersRepository: AdminOrdersRepository,
    orderState: AdminOrdersUiState,
    menu: ProductCatalog?,
    onMenuChange: suspend (ProductCatalog) -> Result<ProductCatalog>,
    onOpen: (String) -> Unit,
    onOrdersClick: () -> Unit,
    onCashClick: () -> Unit,
    onExit: () -> Unit
) {
    val orders = (orderState as? AdminOrdersUiState.Loaded)?.orders
    val ordersUnavailable = orderState == AdminOrdersUiState.Error
    var saving by remember { mutableStateOf(false) }
    var confirmedSalesToday by remember { mutableStateOf<Long?>(null) }
    var cashUnavailable by remember { mutableStateOf(false) }

    LaunchedEffect(ordersRepository) {
        do {
            ordersRepository.getCashSummary().onSuccess {
                confirmedSalesToday = it.amount
                cashUnavailable = false
            }.onFailure {
                confirmedSalesToday = null
                cashUnavailable = true
            }
            delay(ADMIN_POLL_INTERVAL_MILLIS)
        } while (isActive)
    }

    fun count(status: OrderStatus) = orders?.count { it.status == status }?.toString()
        ?: if (ordersUnavailable) "Sin datos" else "Cargando…"
    val summary = listOf(
        "Pedidos nuevos" to count(OrderStatus.PENDING_REVIEW),
        "En preparación" to count(OrderStatus.PREPARING),
        "Listos" to count(OrderStatus.READY_FOR_PICKUP),
        "Ventas de hoy" to (confirmedSalesToday?.let(::formatPrice) ?: if (cashUnavailable) "Sin conexión a Caja" else "Cargando…")
    )
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    AppBackground {
        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { innerPadding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(innerPadding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    Text("Panel administrador", style = MaterialTheme.typography.headlineMedium,
                        color = CreamText, fontWeight = FontWeight.Bold)
                    Text("Arma Tu Handroll", style = MaterialTheme.typography.titleMedium, color = CreamText)
                    Spacer(Modifier.height(8.dp))
                }
                item {
                    IngredientGlassCard {
                        Text(when {
                            menu == null -> "Disponibilidad sin verificar"
                            menu.open -> "Local abierto"
                            menu.enabled -> "Fuera de horario"
                            else -> "Recepción de pedidos pausada"
                        }, color = CreamText, fontWeight = FontWeight.Bold)
                        if (menu != null) {
                            if (menu.start.isNotEmpty()) Text("Horario de ${menu.start} a ${menu.end}")
                            Button(enabled = !saving, onClick = {
                                saving = true
                                scope.launch {
                                    val result = onMenuChange(menu.copy(enabled = !menu.enabled))
                                    saving = false
                                    result.exceptionOrNull()?.let {
                                        snackbarHostState.showSnackbar(it.message ?: "No se pudo cambiar la recepción")
                                    }
                                }
                            }) {
                                Text(if (menu.enabled) "Pausar pedidos" else "Habilitar pedidos")
                            }
                        }
                    }
                }
                if (ordersUnavailable) item {
                    Text("No se pudieron actualizar los pedidos. Reintentando…", color = MaterialTheme.colorScheme.error)
                }
                item { AdminSummaryCards(summary) }
                item { DashboardCard("Pedidos", "Ver y gestionar pedidos", Icons.Default.ReceiptLong, onOrdersClick) }
                item { DashboardCard("Caja", "Pagos confirmados del día", Icons.Default.PointOfSale, onCashClick) }
                item { DashboardCard("Ventas", "Día, semana y mes", Icons.Default.TrendingUp) { onOpen(AppRoutes.ADMIN_SALES) } }
                item { DashboardCard("Productos", "Precios y disponibilidad", Icons.Default.Inventory2) { onOpen(AppRoutes.ADMIN_PRODUCTS) } }
                item { DashboardCard("Reportes", "Historial y Excel", Icons.Default.Assessment) { onOpen(AppRoutes.ADMIN_REPORTS) } }
                item { DashboardCard("Configuración", "Horario, cuenta y dispositivos", Icons.Default.Settings) { onOpen(AppRoutes.ADMIN_SETTINGS) } }
                item {
                    Button(
                        onClick = onExit,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = DeepBrown, contentColor = CreamText)
                    ) { Text("Salir del panel", fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

@Composable
internal fun AdminSummaryCards(summary: List<Pair<String, String>>) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        summary.chunked(2).forEach { entries ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                entries.forEach { (label, value) ->
                    IngredientGlassCard(modifier = Modifier.weight(1f), contentPadding = PaddingValues(12.dp)) {
                        Text(label, color = CreamText)
                        Text(value, color = CreamText, style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardCard(title: String, description: String, icon: ImageVector, onClick: () -> Unit) {
    IngredientGlassCard(
        modifier = Modifier.clickable(onClick = onClick),
        contentPadding = PaddingValues(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(icon, contentDescription = null, tint = CreamText)
            Column(Modifier.weight(1f)) {
                Text(title, color = CreamText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(description, color = CreamText.copy(alpha = 0.82f), style = MaterialTheme.typography.bodyMedium)
            }
            Text("›", color = CreamText, style = MaterialTheme.typography.headlineSmall)
        }
    }
}

internal const val ADMIN_POLL_INTERVAL_MILLIS = 10_000L
