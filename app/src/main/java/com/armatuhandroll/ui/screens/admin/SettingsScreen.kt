package com.armatuhandroll.ui.screens.admin

import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.armatuhandroll.data.local.ProductCatalog
import com.armatuhandroll.data.repository.AdminConfig
import com.armatuhandroll.data.repository.AdminDevice
import com.armatuhandroll.data.repository.AppsScriptAdminOrdersRepository
import com.armatuhandroll.ui.components.IngredientGlassCard
import com.armatuhandroll.ui.theme.CreamText
import kotlinx.coroutines.launch

private val bankLabels = mapOf(
    "bank" to "Banco", "accountType" to "Tipo de cuenta", "accountNumber" to "Número de cuenta",
    "holder" to "Titular", "holderRut" to "RUT del titular", "email" to "Correo opcional"
)

private data class SettingsChange(val summary: String, val save: suspend (String) -> Result<AdminConfig>)

@Composable
internal fun SettingsScreen(
    repository: AppsScriptAdminOrdersRepository,
    installationId: String,
    preferences: SharedPreferences,
    loadMenu: suspend () -> Result<ProductCatalog>,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var reload by remember { mutableIntStateOf(0) }
    var config by remember { mutableStateOf<AdminConfig?>(null) }
    var menu by remember { mutableStateOf<ProductCatalog?>(null) }
    var failed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var change by remember { mutableStateOf<SettingsChange?>(null) }
    var pin by remember(change) { mutableStateOf("") }
    var sound by remember { mutableStateOf(preferences.getBoolean("sound", true)) }
    var print by remember { mutableStateOf(preferences.getBoolean("print", true)) }

    LaunchedEffect(reload) {
        menu = null
        config = null
        failed = false
        menu = loadMenu().getOrNull()
        config = repository.getSettings().getOrNull()
        failed = menu == null || config == null
    }
    Box(Modifier.fillMaxSize()) {
        AdminPage("Configuración", onBack) {
            IngredientGlassCard {
                Text("Este dispositivo", fontWeight = FontWeight.Bold)
                ToggleRow("Sonido de pedidos en el panel", sound) {
                    sound = it
                    preferences.edit().putBoolean("sound", it).apply()
                }
                ToggleRow("Mostrar impresión de comandas", print) {
                    print = it
                    preferences.edit().putBoolean("print", it).apply()
                }
                Text("Android permite elegir impresora o guardar un PDF al imprimir.", style = MaterialTheme.typography.bodySmall)
            }
            if (failed) Text("Faltan datos. Comprueba la conexión y la versión de Apps Script.", color = CreamText)
            else if (config == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            OutlinedButton(onClick = { reload++ }, enabled = !saving && (config != null || failed)) {
                Text("Volver a cargar ajustes")
            }
            menu?.let { current ->
                var open by remember(current) { mutableStateOf(current.start) }
                var close by remember(current) { mutableStateOf(current.end) }
                val pattern = Regex("([01][0-9]|2[0-3]):[0-5][0-9]")
                val valid = (open.isBlank() && close.isBlank()) ||
                    (pattern.matches(open) && pattern.matches(close) && open != close)
                IngredientGlassCard {
                    Text("Horario diario", fontWeight = FontWeight.Bold)
                    Text("Usa la hora local en formato 24 h. Deja ambos campos vacíos para abrir sin horario. La pausa manual sigue vigente.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(open, { if (it.length <= 5) open = it.trim() }, Modifier.weight(1f),
                            label = { Text("Desde") }, placeholder = { Text("12:00") }, enabled = !saving, singleLine = true)
                        OutlinedTextField(close, { if (it.length <= 5) close = it.trim() }, Modifier.weight(1f),
                            label = { Text("Hasta") }, placeholder = { Text("22:00") }, enabled = !saving, singleLine = true)
                    }
                    if (!valid) Text("Usa dos horas distintas, por ejemplo 12:00 y 22:00.", color = MaterialTheme.colorScheme.error)
                    Button(enabled = !saving && valid && (open != current.start || close != current.end), onClick = {
                        saving = true
                        scope.launch {
                            val result = repository.updateMenu(current.copy(start = open, end = close))
                            result.onSuccess { menu = it }
                            saving = false
                            snackbar.showSnackbar(result.exceptionOrNull()?.message ?: "Horario guardado")
                        }
                    }) { Text("Guardar horario") }
                }
            }
            val state = config ?: return@AdminPage
            var bank by remember(state) { mutableStateOf(state.bank) }
            var editBank by remember(state) { mutableStateOf(false) }
            IngredientGlassCard {
                Text("Cuenta de transferencias", fontWeight = FontWeight.Bold)
                Text("${state.bank["bank"]}  ·  ••••${state.bank["accountNumber"].orEmpty().takeLast(4)}")
                TextButton(onClick = { editBank = !editBank; bank = state.bank }, enabled = !saving) {
                    Text(if (editBank) "Cancelar edición" else "Revisar o editar cuenta")
                }
                if (editBank) {
                    bankLabels.forEach { (key, label) ->
                        OutlinedTextField(bank[key].orEmpty(), { if (it.length <= 120) bank = bank + (key to it) },
                            Modifier.fillMaxWidth(), label = { Text(label) }, enabled = !saving, singleLine = true)
                    }
                    Button(enabled = !saving && bank != state.bank && bank.all { it.key == "email" || it.value.isNotBlank() },
                        onClick = {
                            val account = bank.mapValues { it.value.trim() }
                            val details = bankLabels.entries.joinToString("\n") { "${it.value}  ·  ${account[it.key]}" }
                            change = SettingsChange("Los próximos clientes verán esta cuenta. Verifica cada dato.\n\n$details") {
                                repository.saveBank(account, state.revision, it)
                            }
                        }) { Text("Revisar y guardar") }
                }
            }
            var id by remember(state) { mutableStateOf("") }
            var label by remember(state) { mutableStateOf("") }
            IngredientGlassCard {
                Text("Acceso al panel", fontWeight = FontWeight.Bold)
                Text("Autoriza solo equipos de confianza. Necesitarán el PIN del local.")
                state.devices.distinctBy { it.id }.forEach { device ->
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    Text(device.label, fontWeight = FontWeight.Bold)
                    Text(device.id, style = MaterialTheme.typography.bodySmall)
                    if (device.id == installationId) Text("Este equipo")
                    else TextButton(enabled = !saving, onClick = {
                        val verb = if (device.active) "Revocar el acceso de" else "Autorizar a"
                        change = SettingsChange("$verb ${device.label}\n${device.id}") {
                            repository.setDevice(device.copy(active = !device.active), state.revision, it)
                        }
                    }) { Text(if (device.active) "Revocar acceso" else "Volver a autorizar") }
                }
                HorizontalDivider(Modifier.padding(vertical = 10.dp))
                OutlinedTextField(label, { if (it.length <= 60) label = it }, Modifier.fillMaxWidth(),
                    label = { Text("Nombre del nuevo equipo") }, enabled = !saving, singleLine = true)
                OutlinedTextField(id, { id = it.trim().lowercase() }, Modifier.fillMaxWidth(),
                    label = { Text("ID del nuevo equipo") }, enabled = !saving)
                Button(enabled = !saving && label.isNotBlank() && id.length == 36 && state.devices.none { it.id == id },
                    onClick = {
                        val device = AdminDevice(id, label.trim(), true)
                        change = SettingsChange("Autorizar a ${device.label}\n${device.id}") {
                            repository.setDevice(device, state.revision, it)
                        }
                    }) { Text("Agregar equipo") }
            }
            Spacer(Modifier.height(44.dp))
        }
        SnackbarHost(snackbar, Modifier.align(androidx.compose.ui.Alignment.BottomCenter).safeDrawingPadding())
    }
    change?.let { action ->
        AlertDialog(onDismissRequest = { change = null }, title = { Text("Confirmar cambio") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(action.summary)
                    OutlinedTextField(pin, { if (it.length <= 8 && it.all { c -> c in '0'..'9' }) pin = it },
                        label = { Text("PIN de administrador") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        visualTransformation = PasswordVisualTransformation())
                }
            }, dismissButton = { TextButton(onClick = { change = null }) { Text("Cancelar") } },
            confirmButton = {
                Button(enabled = !saving && pin.length == 8, onClick = {
                    val supplied = pin
                    pin = ""
                    change = null
                    saving = true
                    scope.launch {
                        val result = action.save(supplied)
                        result.onSuccess { config = it }
                        saving = false
                        snackbar.showSnackbar(result.exceptionOrNull()?.message ?: "Cambio guardado")
                    }
                }) { Text("Confirmar") }
            })
    }
}
