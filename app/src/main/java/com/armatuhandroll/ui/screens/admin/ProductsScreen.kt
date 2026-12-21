package com.armatuhandroll.ui.screens.admin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.armatuhandroll.data.local.ProductCatalog
import com.armatuhandroll.ui.AppBackground
import com.armatuhandroll.ui.components.IngredientGlassCard
import com.armatuhandroll.ui.theme.CreamText
import kotlinx.coroutines.launch

@Composable
internal fun AdminPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    AppBackground(overlayAlpha = 0.72f) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver", tint = CreamText) }
                Text(title, style = MaterialTheme.typography.headlineSmall, color = CreamText, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
        }
    }
}

@Composable
internal fun ToggleRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f), color = CreamText)
        Switch(checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun PriceField(label: String, price: Int, maximum: Int, enabled: Boolean, onPrice: (Int) -> Unit) {
    OutlinedTextField(
        value = if (price < 0) "" else price.toString(),
        onValueChange = { value ->
            if (value.isEmpty()) onPrice(-1)
            else if (value.all { it in '0'..'9' }) value.toIntOrNull()?.takeIf { it <= maximum }?.let(onPrice)
        },
        label = { Text(label) }, prefix = { Text("$") }, singleLine = true, enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
internal fun ProductsScreen(
    loadMenu: suspend () -> Result<ProductCatalog>,
    saveMenu: suspend (ProductCatalog) -> Result<ProductCatalog>,
    loadSold: suspend () -> Result<Map<String, Int>>,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var sold by remember { mutableStateOf<Map<String, Int>?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var draft by remember { mutableStateOf<ProductCatalog?>(null) }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(revision) {
        sold = null
        sold = loadSold().getOrNull()
    }
    LaunchedEffect(revision) {
        message = null
        draft = null
        loadMenu().onSuccess { draft = it }.onFailure { message = "No pudimos cargar el menú." }
    }
    AdminPage("Productos", onBack) {
        val menu = draft
        if (menu == null) {
            Text(message ?: "Cargando menú…", color = CreamText)
            if (message != null) Button(onClick = { revision++ }) { Text("Reintentar") }
            return@AdminPage
        }
        fun edit(updated: ProductCatalog) {
            draft = updated
            message = null
        }
        Text("Desactiva lo que se agotó. Los cambios se aplican a pedidos nuevos.", color = CreamText)
        val top = sold?.maxByOrNull { it.value }
        Text(when {
            sold == null -> "Ventas de hoy sin verificar"
            top == null -> "Todavía no hay unidades vendidas hoy."
            else -> "Más vendido hoy  ·  ${top.key} × ${top.value}"
        }, color = CreamText)
        menu.products.forEach { product ->
            IngredientGlassCard {
                ToggleRow(product.name, product.id !in menu.disabledProducts, !saving) { enabled ->
                    val disabled = if (enabled) menu.disabledProducts - product.id else menu.disabledProducts + product.id
                    edit(menu.copy(disabledProducts = disabled))
                }
                sold?.let { Text("Unidades vendidas hoy  ·  ${it[product.name] ?: 0}") }
                PriceField("Precio base", product.price, 100000, !saving) { price ->
                    edit(menu.copy(products = menu.products.map { if (it.id == product.id) it.copy(price = price) else it }))
                }
            }
        }
        IngredientGlassCard {
            Text("Ingredientes disponibles", fontWeight = FontWeight.Bold)
            (menu.proteinOptions + menu.baseOptions + menu.vegetableOptions).forEach { name ->
                ToggleRow(name, name !in menu.unavailable, !saving) { available ->
                    edit(menu.copy(unavailable = if (available) menu.unavailable - name else menu.unavailable + name))
                }
            }
        }
        IngredientGlassCard {
            Text("Precio por ingrediente adicional", fontWeight = FontWeight.Bold)
            PriceField("Proteína", menu.proteinExtra, 10000, !saving) { edit(menu.copy(proteinExtra = it)) }
            PriceField("Base del Handroll", menu.baseExtra, 10000, !saving) { edit(menu.copy(baseExtra = it)) }
            PriceField("Vegetal", menu.vegetableExtra, 10000, !saving) { edit(menu.copy(vegetableExtra = it)) }
        }
        val valid = menu.products.all { it.price > 0 } && minOf(menu.proteinExtra, menu.baseExtra, menu.vegetableExtra) >= 0
        if (!valid) Text("Completa los precios. Cada producto debe costar al menos $1.", color = MaterialTheme.colorScheme.error)
        message?.let { Text(it, color = CreamText) }
        Button(enabled = valid && !saving, modifier = Modifier.fillMaxWidth(), onClick = {
            saving = true
            scope.launch {
                saveMenu(menu).onSuccess {
                    draft = it
                    message = "Menú actualizado"
                }.onFailure { message = it.message ?: "No se pudo guardar." }
                saving = false
            }
        }) { Text(if (saving) "Guardando…" else "Guardar menú") }
        OutlinedButton(enabled = !saving, onClick = { revision++ }) { Text("Descartar cambios y recargar") }
    }
}
