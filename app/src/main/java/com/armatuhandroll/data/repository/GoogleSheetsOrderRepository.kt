package com.armatuhandroll.data.repository

import com.armatuhandroll.BuildConfig
import com.armatuhandroll.data.local.ProductCatalog
import com.armatuhandroll.domain.model.BankTransferDetails
import com.armatuhandroll.domain.model.OrderRequest
import com.armatuhandroll.domain.model.TransferOrderReceipt
import com.armatuhandroll.domain.repository.OrderRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

internal val APPS_SCRIPT_ENDPOINT_URL: String = BuildConfig.APPS_SCRIPT_OVERRIDE.ifEmpty {
    "https://script.google.com/macros/s/AKfycbzuA1_DjOwtrn0vl9pPEsfXExNFaLfW3akImx_Fd_nDMSxyTxYwRBOAk9sIMH4mbkPz7g/exec"
}

internal class TransferOrderNotSaved(message: String) : IllegalStateException(message)

internal class TransferPriceChanged(val amount: Int, val unitPrices: List<Int>, val menu: ProductCatalog?) :
    IllegalStateException("El total cambió. Revisa el nuevo importe y vuelve a confirmar.")

internal class GoogleSheetsOrderRepository : OrderRepository {
    override suspend fun getMenu() = withContext(Dispatchers.IO) {
        runCatching {
            ProductCatalog.parse(
                request("$APPS_SCRIPT_ENDPOINT_URL?action=menu").getJSONObject("menu")
            )
        }
    }

    override suspend fun sendOrder(order: OrderRequest): Result<TransferOrderReceipt> = withContext(Dispatchers.IO) {
        runCatching {
            val items = JSONArray()
            order.items.forEach { item ->
                val customization = item.customization
                items.put(JSONObject()
                    .put("productId", item.productId)
                    .put("quantity", item.quantity)
                    .put("proteins", JSONArray(customization?.proteins.orEmpty()))
                    .put("bases", JSONArray(customization?.bases.orEmpty()))
                    .put("vegetables", JSONArray(customization?.vegetables.orEmpty())))
            }
            val orderData = JSONObject()
                .put("pedido_numero", order.orderNumber)
                .put("items", items)
                .put("expectedTotal", order.expectedTotal)
                .put("nombre_usuario", order.username.trim())
                .put("fcm_token", order.fcmToken.orEmpty())
                .put("notificationKey", order.notificationKey)
            val response = request(APPS_SCRIPT_ENDPOINT_URL, JSONObject()
                .put("action", "createTransferOrder")
                .put("order", orderData))
            check(response.optBoolean("transferCheckout") &&
                response.optString("orderNumber") == order.orderNumber) {
                "El servicio de pedidos aún no está listo para recibir transferencias."
            }
            TransferOrderReceipt(response.getInt("amount"), response.getString("products"), response.getInt("quantity"),
                response.optInt("minutes", response.getInt("quantity") * 5))
        }
    }

    override suspend fun getTransferDetails(orderNumber: String): Result<BankTransferDetails> =
        withContext(Dispatchers.IO) {
            runCatching {
                val encodedOrder = URLEncoder.encode(orderNumber, "UTF-8")
                val response = request("$APPS_SCRIPT_ENDPOINT_URL?action=transferDetails&orderNumber=$encodedOrder")
                val account = response.getJSONObject("account")
                BankTransferDetails(
                    amount = response.getInt("amount"),
                    bank = account.getString("bank"),
                    accountType = account.getString("accountType"),
                    accountNumber = account.getString("accountNumber"),
                    holder = account.getString("holder"),
                    holderRut = account.getString("holderRut"),
                    email = account.optString("email")
                )
            }
        }

    fun updateNotificationToken(token: String, previousToken: String, orders: List<com.armatuhandroll.domain.model.OrderHistoryItem>) {
        orders.chunked(50).forEach { batch ->
            val keys = JSONArray()
            batch.forEach { keys.put(JSONObject().put("number", it.orderNumber).put("key", it.notificationKey)) }
            request(APPS_SCRIPT_ENDPOINT_URL, JSONObject().put("action", "refreshOrderNotifications")
                .put("token", token).put("previousToken", previousToken).put("orders", keys))
        }
    }

    private fun request(url: String, payload: JSONObject? = null): JSONObject {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.setRequestProperty("Accept", "application/json")
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            if (payload != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            }
            check(connection.responseCode in 200..299) { "No se pudo conectar con el servicio de pedidos" }
            val response = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            if (response.optString("code") == "PRICE_CHANGED") {
                val prices = response.getJSONArray("unitPrices")
                throw TransferPriceChanged(response.getInt("amount"), List(prices.length()) { prices.getInt(it) },
                    response.optJSONObject("menu")?.let { ProductCatalog.parse(it) })
            }
            if (response.optString("code") == "ORDER_NOT_SAVED") {
                throw TransferOrderNotSaved(response.getString("message"))
            }
            check(response.optBoolean("success")) {
                response.optString("message", "No fue posible procesar el pedido")
            }
            return response
        } finally {
            connection.disconnect()
        }
    }
}
