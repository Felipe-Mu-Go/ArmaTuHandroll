package com.armatuhandroll.ui.screens.order

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.armatuhandroll.core.util.formatPrice
import com.armatuhandroll.domain.model.BankTransferDetails
import com.armatuhandroll.domain.model.OrderHistoryItem
import com.armatuhandroll.domain.model.OrderStatus
import com.armatuhandroll.domain.model.canSendTransferProof
import com.armatuhandroll.ui.AppBackground
import com.armatuhandroll.ui.components.IngredientGlassCard
import com.armatuhandroll.ui.components.ConnectivityBanner
import java.net.URLEncoder
import kotlinx.coroutines.launch

private const val BUSINESS_WHATSAPP_NUMBER = "56957348131"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OrderDetailScreen(
    isConnected: Boolean,
    order: OrderHistoryItem,
    loadTransferDetails: suspend (String) -> Result<BankTransferDetails>,
    onTransferProofSent: () -> Unit,
    onBack: () -> Unit
) {
    var reviewingProof by rememberSaveable(order.orderNumber) { mutableStateOf(false) }
    val status = order.status
    val snackbar = remember { SnackbarHostState() }
    AppBackground {
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = Color.White,
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                CenterAlignedTopAppBar(
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                        containerColor = Color.Transparent,
                        titleContentColor = Color.White,
                        navigationIconContentColor = Color.White
                    ),
                    title = { Text("Detalle del pedido") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Text("←", style = MaterialTheme.typography.headlineSmall)
                        }
                    }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
            ) {
                ConnectivityBanner(isConnected = isConnected)
                IngredientGlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 18.dp)
                ) {
                    Text(
                        text = "Detalle del pedido",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    DetailField("Número de pedido", order.orderNumber)
                    DetailField(
                        label = "Estado",
                        value = status.displayName,
                        valueColor = Color(0xFFFFC857)
                    )
                    when {
                        order.paymentStatus == "confirmed" -> DetailField("Pago", "Pago confirmado", Color(0xFF8BF6A0))
                        status == OrderStatus.PENDING_REVIEW && order.transferProofSent ->
                            DetailField("Pago", "Comprobante enviado\nEsperando verificación del abono", Color(0xFFFFC857))
                        order.paymentStatus == "reported" ->
                            DetailField("Pago", "Transferencia informada\nEsperando verificación", Color(0xFFFFC857))
                    }
                    if (status == OrderStatus.REJECTED) {
                        order.rejectionReason?.let { DetailField("Motivo", it.displayName) }
                        if (order.rejectionDetail.isNotBlank()) {
                            DetailField("Detalle", order.rejectionDetail)
                        }
                    }
                    DetailField("Fecha", formatOrderDate(order.createdAt))
                    DetailField("Nombre", order.username)
                    DetailField("Cantidad", order.quantityTotal.toString())
                    DetailField("Tiempo estimado", "${order.estimatedTimeMinutes} minutos")
                    DetailField(
                        label = "Total",
                        value = formatPrice(order.totalPaid),
                        valueColor = Color(0xFF8BF6A0)
                    )
                    DetailField("Productos", order.productsSummary)
                }
                val canReview = status == OrderStatus.PENDING_REVIEW && order.paymentMethod == "transfer" &&
                    order.transferProofSent && order.paymentStatus != "confirmed"
                if (canReview) {
                    OutlinedButton(
                        onClick = { reviewingProof = !reviewingProof },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    ) {
                        Text(if (reviewingProof) "Ocultar datos" else "Ver datos o reenviar comprobante")
                    }
                }
                if (order.canSendTransferProof || (canReview && reviewingProof)) {
                    TransferInstructions(order, isConnected, loadTransferDetails, {
                        onTransferProofSent()
                        reviewingProof = false
                    }, snackbar)
                }
            }
        }
    }
}

@Composable
private fun TransferInstructions(
    order: OrderHistoryItem,
    isConnected: Boolean,
    loadTransferDetails: suspend (String) -> Result<BankTransferDetails>,
    onTransferProofSent: () -> Unit,
    snackbar: SnackbarHostState
) {
    val clipboard = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var details by remember(order.orderNumber) { mutableStateOf<BankTransferDetails?>(null) }
    var failed by remember(order.orderNumber) { mutableStateOf(false) }
    var retry by remember(order.orderNumber) { mutableStateOf(0) }
    var openedWhatsApp by rememberSaveable(order.orderNumber) { mutableStateOf(false) }
    LaunchedEffect(order.orderNumber, isConnected, retry) {
        if (!isConnected) return@LaunchedEffect
        failed = false
        loadTransferDetails(order.orderNumber).fold(
            onSuccess = {
                details = it.takeIf { account -> account.amount == order.totalPaid }
                failed = details == null
            },
            onFailure = { details = null; failed = true }
        )
    }

    IngredientGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
        Text("Transferencia bancaria", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text("Revisaremos el abono antes de preparar tu pedido.")
        val account = details
        when {
            !isConnected -> Text("Conéctate para consultar los datos de transferencia.")
            account != null -> {
                DetailField("Monto exacto", formatPrice(account.amount))
                DetailField("Banco", account.bank)
                DetailField("Tipo de cuenta", account.accountType)
                DetailField("Número de cuenta", account.accountNumber)
                DetailField("Titular", account.holder)
                DetailField("RUT", account.holderRut)
                if (account.email.isNotBlank()) DetailField("Correo", account.email)
                OutlinedButton(onClick = {
                    clipboard.setText(AnnotatedString(account.accountNumber))
                    scope.launch { snackbar.showSnackbar("Número de cuenta copiado") }
                }) { Text("Copiar cuenta") }
                OutlinedButton(onClick = {
                    clipboard.setText(AnnotatedString(account.holderRut))
                    scope.launch { snackbar.showSnackbar("RUT copiado") }
                }) { Text("Copiar RUT") }
                OutlinedButton(onClick = {
                    clipboard.setText(AnnotatedString(account.amount.toString()))
                    scope.launch { snackbar.showSnackbar("Monto copiado") }
                }) { Text("Copiar monto") }
            }
            failed -> {
                Text("Los datos bancarios no están disponibles.")
                OutlinedButton(onClick = { retry++ }) { Text("Reintentar") }
            }
            else -> Text("Consultando datos bancarios…")
        }
        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            enabled = isConnected,
            onClick = {
                val message = "Hola, adjunto el comprobante de mi pedido ${order.orderNumber} por ${formatPrice(order.totalPaid)}."
                val encodedMessage = URLEncoder.encode(message, "UTF-8").replace("+", "%20")
                runCatching { uriHandler.openUri("https://wa.me/$BUSINESS_WHATSAPP_NUMBER?text=$encodedMessage") }
                    .onSuccess { openedWhatsApp = true }
                    .onFailure { scope.launch { snackbar.showSnackbar("No pudimos abrir WhatsApp. Escríbenos al +$BUSINESS_WHATSAPP_NUMBER.") } }
            }
        ) { Text(if (openedWhatsApp) "Volver a WhatsApp" else "Enviar comprobante por WhatsApp") }
        if (!order.transferProofSent) Text("Cuando hayas enviado el comprobante en WhatsApp, confirma aquí.")
        Button(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                runCatching(onTransferProofSent).onFailure {
                    scope.launch { snackbar.showSnackbar("No pudimos guardar la confirmación. Inténtalo otra vez.") }
                }
            }
        ) { Text(if (order.transferProofSent) "Cerrar datos" else "Ya envié el comprobante") }
    }
}

@Composable
private fun DetailField(
    label: String,
    value: String,
    valueColor: Color = Color.White
) {
    Column(
        modifier = Modifier.padding(top = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge,
            color = valueColor
        )
    }
}
