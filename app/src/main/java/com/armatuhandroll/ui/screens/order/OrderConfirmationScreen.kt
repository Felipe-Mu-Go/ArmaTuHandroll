package com.armatuhandroll.ui.screens.order

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.armatuhandroll.core.util.formatPrice
import com.armatuhandroll.ui.AppBackground
import com.armatuhandroll.ui.components.IngredientGlassCard
import com.armatuhandroll.ui.components.ConnectivityBanner
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OrderConfirmationScreen(
    isConnected: Boolean,
    isConnectionAvailable: () -> Boolean,
    totalPaid: Int,
    totalProducts: Int,
    waitMinutes: Int,
    orderNumber: String,
    username: String,
    hasPendingSubmission: Boolean,
    onExit: () -> Unit,
    submitOrder: suspend () -> Result<Unit>,
    onOrderSaved: () -> Unit
) {
    val estimatedTimeMinutes = totalProducts * 5 + waitMinutes
    val scope = rememberCoroutineScope()
    var isSubmitting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    BackHandler(enabled = isSubmitting || hasPendingSubmission) { if (!isSubmitting) onExit() }

    AppBackground {
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = Color.White,
            topBar = {
                CenterAlignedTopAppBar(
                    colors = androidx.compose.material3.TopAppBarDefaults.centerAlignedTopAppBarColors(
                        containerColor = Color.Transparent,
                        titleContentColor = Color.White
                    ),
                    title = { Text("Confirmar pedido") }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ConnectivityBanner(isConnected = isConnected)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Spacer(modifier = Modifier.height(24.dp))
                    IngredientGlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 18.dp)
                    ) {
                    Text(
                        text = "Revisa los datos antes de confirmar tu pedido.",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Total a pagar: ${formatPrice(totalPaid)}",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF8BF6A0)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Número de pedido: $orderNumber",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Nombre: $username",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Preparación estimada tras verificar el pago: $estimatedTimeMinutes minutos",
                        style = MaterialTheme.typography.bodyLarge
                    )
                }

                    if (hasPendingSubmission && !isSubmitting) {
                        Text("Tu pedido está guardado en este teléfono. Puedes retomarlo desde el inicio cuando tengas conexión.", color = Color.White)
                        OutlinedButton(onClick = onExit) { Text("Volver al inicio") }
                    }
                    errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Button(
                    onClick = {
                        if (!isSubmitting && isConnected && isConnectionAvailable()) {
                            isSubmitting = true
                            errorMessage = null
                            scope.launch {
                                submitOrder().fold(
                                    onSuccess = { onOrderSaved() },
                                    onFailure = { errorMessage = it.message ?: "No se pudo guardar el pedido. Intenta de nuevo." }
                                )
                                isSubmitting = false
                            }
                        }
                    },
                    enabled = username.isNotBlank() && orderNumber.isNotBlank() && totalPaid > 0 &&
                        isConnected && !isSubmitting,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFE9D8B4),
                        contentColor = Color.Black
                    )
                    ) {
                            Text(
                                text = when {
                                    isSubmitting -> "Guardando pedido…"
                                    hasPendingSubmission -> "Reintentar el mismo pedido"
                                    else -> "Confirmar pedido"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                    }
                }
            }
        }
    }
}
