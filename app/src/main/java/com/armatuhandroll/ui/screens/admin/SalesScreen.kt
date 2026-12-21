package com.armatuhandroll.ui.screens.admin

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.armatuhandroll.core.util.formatPrice
import com.armatuhandroll.data.repository.AppsScriptAdminOrdersRepository
import com.armatuhandroll.data.repository.SalesReport
import com.armatuhandroll.data.repository.exportExcel
import com.armatuhandroll.ui.AppBackground
import com.armatuhandroll.ui.components.IngredientGlassCard
import com.armatuhandroll.ui.theme.CreamText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class SalesView(val title: String) { SALES("Ventas"), REPORTS("Reportes"), CLOSE("Cierre de caja") }

@Composable
internal fun SalesScreen(repository: AppsScriptAdminOrdersRepository, view: SalesView, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var period by remember { mutableStateOf(if (view == SalesView.REPORTS) "month" else "day") }
    var offset by remember { mutableIntStateOf(0) }
    var reload by remember { mutableIntStateOf(0) }
    var report by remember { mutableStateOf<SalesReport?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val closing = view == SalesView.CLOSE
    val export = rememberLauncherForActivityResult(
        CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri ->
        val snapshot = report
        if (uri != null && snapshot != null) scope.launch {
            busy = true
            val saved = withContext(Dispatchers.IO) {
                runCatching { snapshot.exportExcel(checkNotNull(context.contentResolver.openOutputStream(uri))) }.isSuccess
            }
            message = if (saved) "Archivo guardado." else "No pudimos guardar el archivo."
            busy = false
        }
    }
    LaunchedEffect(period, offset, reload) {
        report = null
        message = null
        repository.getReport(period, offset).onSuccess { report = it }
            .onFailure { message = it.message ?: "No se pudo cargar el período." }
    }
    val data = report
    AppBackground(overlayAlpha = 0.74f) {
        LazyColumn(Modifier.fillMaxSize().safeDrawingPadding(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver", tint = CreamText) }
                    Text(view.title, color = CreamText, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = { reload++ }, enabled = !busy) { Text("Actualizar", color = CreamText) }
                }
                if (!closing) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        listOf("day" to "Día", "week" to "Semana", "month" to "Mes").forEach { (key, label) ->
                            FilterChip(period == key, onClick = { period = key; offset = 0 },
                                label = { Text(label) }, enabled = !busy)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { offset-- }, enabled = !busy && offset > -3650) { Text("‹ Anterior") }
                        TextButton(onClick = { offset = 0 }, enabled = !busy && offset != 0) { Text("Actual") }
                        TextButton(onClick = { offset++ }, enabled = !busy && offset < 0) { Text("Siguiente ›") }
                    }
                }
                if (message != null) Text(message.orEmpty(), color = CreamText)
                if (busy || (data == null && message == null)) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (data == null) return@LazyColumn
            item {
                IngredientGlassCard {
                    Text(data.range, color = CreamText)
                    Text(formatPrice(data.amount), style = MaterialTheme.typography.headlineMedium,
                        color = CreamText, fontWeight = FontWeight.Bold)
                    Text("Pagos confirmados  ·  ${data.sales.size}", color = CreamText)
                    if (data.sales.isNotEmpty()) Text("Promedio  ·  ${formatPrice(data.amount / data.sales.size)}", color = CreamText)
                    Text("Transferencias  ·  ${formatPrice(data.transfer)}", color = CreamText)
                    if (data.cash > 0) Text("Efectivo  ·  ${formatPrice(data.cash)}", color = CreamText)
                    if (data.webpay > 0) Text("Webpay  ·  ${formatPrice(data.webpay)}", color = CreamText)
                    if (data.closedAt.isNotEmpty()) Text("Cierre registrado  ·  ${data.closedAt}", color = CreamText)
                    if (data.previousClose) Text("Los pagos cambiaron desde el último cierre.", color = CreamText)
                }
            }
            if (closing && data.closedAt.isEmpty()) item {
                Button(onClick = { confirm = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text("Registrar cierre del día")
                }
            }
            if (view == SalesView.REPORTS) item {
                Button(onClick = { export.launch("Ventas_${data.start}_${data.end}.xlsx") },
                    enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Guardar en Excel") }
            }
            if (data.products.isNotEmpty()) item {
                IngredientGlassCard {
                    Text("Unidades vendidas", fontWeight = FontWeight.Bold, color = CreamText)
                    data.products.entries.sortedByDescending { it.value }.forEach {
                        Text("${it.value} × ${it.key}", color = CreamText)
                    }
                }
            }
            if (period != "day" && data.sales.isNotEmpty()) item {
                IngredientGlassCard {
                    Text("Ventas por día", fontWeight = FontWeight.Bold, color = CreamText)
                    data.sales.groupBy { it.date.take(10) }.forEach { (day, sales) ->
                        Text("$day  ·  ${formatPrice(sales.sumOf { it.amount })}", color = CreamText)
                    }
                }
            }
            items(data.sales) { sale ->
                IngredientGlassCard {
                    Text(sale.number, color = CreamText, fontWeight = FontWeight.Bold)
                    Text("${sale.date}  ·  ${sale.methodLabel}", color = CreamText)
                    Text(sale.products, color = CreamText)
                    Text(formatPrice(sale.amount), color = CreamText, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    if (confirm && data != null) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("¿Registrar el cierre?") },
        text = { Text("Total del ${data.start}  ·  ${formatPrice(data.amount)}. Pagos confirmados  ·  ${data.sales.size}. Si entran más pagos hoy, podrás actualizar el cierre. Para pausar los pedidos, usa el panel.") },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancelar") } },
        confirmButton = {
            Button(onClick = {
                confirm = false
                busy = true
                message = null
                scope.launch {
                    repository.closeCash(data.revision).onSuccess { report = it }
                        .onFailure { message = it.message ?: "Actualiza y revisa el cierre." }
                    busy = false
                }
            }) { Text("Registrar") }
        }
    )
}
