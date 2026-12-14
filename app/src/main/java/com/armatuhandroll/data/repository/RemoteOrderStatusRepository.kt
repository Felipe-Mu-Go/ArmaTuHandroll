package com.armatuhandroll.data.repository

import android.util.Log
import com.armatuhandroll.domain.model.OrderStatus
import com.armatuhandroll.domain.model.OrderStatusUpdate
import com.armatuhandroll.domain.model.RejectionReason
import com.armatuhandroll.domain.repository.OrderStatusRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

internal class RemoteOrderStatusRepository(
    private val endpointUrl: String
) : OrderStatusRepository {

    override suspend fun getStatus(
        orderNumber: String
    ): Result<OrderStatusUpdate> {
        if (endpointUrl.isBlank()) {
            Log.e(TAG, "Error consultando estado remoto: endpoint no configurado")
            return Result.failure(
                IllegalStateException(
                    "El endpoint remoto de estados no está configurado"
                )
            )
        }

        return withContext(Dispatchers.IO) {
            runCatching {
                Log.d(TAG, "Inicio consulta remota de estado: $orderNumber")

                val encodedOrderNumber = URLEncoder.encode(
                    orderNumber,
                    StandardCharsets.UTF_8.toString()
                )
                val separator = if (endpointUrl.contains("?")) "&" else "?"
                val requestUrl =
                    "$endpointUrl${separator}orderNumber=$encodedOrderNumber"

                var connection: HttpURLConnection? = null

                try {
                    connection = (URL(requestUrl).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        setRequestProperty("Accept", "application/json")
                        connectTimeout = CONNECTION_TIMEOUT_MILLIS
                        readTimeout = READ_TIMEOUT_MILLIS
                    }

                    val responseCode = connection.responseCode
                    Log.d(TAG, "Respuesta HTTP $responseCode: $orderNumber")

                    if (responseCode !in 200..299) {
                        connection.errorStream?.bufferedReader()?.use { reader ->
                            reader.readText()
                        }
                        throw IllegalStateException(
                            "Error consultando estado. HTTP $responseCode"
                        )
                    }

                    val responseBody = connection.inputStream.bufferedReader().use { reader ->
                        reader.readText()
                    }
                    val payload = JSONObject(responseBody)
                    payload.toStatusUpdate()
                } finally {
                    connection?.disconnect()
                }
            }.onFailure {
                Log.e(TAG, "Error consultando estado remoto: $orderNumber")
            }
        }
    }

    override suspend fun getStatuses(orderNumbers: List<String>): Result<Map<String, OrderStatusUpdate>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val connection = URL(endpointUrl).openConnection() as HttpURLConnection
                try {
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.connectTimeout = CONNECTION_TIMEOUT_MILLIS
                    connection.readTimeout = READ_TIMEOUT_MILLIS
                    connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    val request = JSONObject().put("action", "listOrderStatuses")
                        .put("orderNumbers", JSONArray(orderNumbers))
                    connection.outputStream.use { it.write(request.toString().toByteArray(Charsets.UTF_8)) }
                    check(connection.responseCode in 200..299)
                    val payload = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                    check(payload.getBoolean("success"))
                    val orders = payload.getJSONArray("orders")
                    buildMap {
                        for (index in 0 until orders.length()) {
                            val order = orders.getJSONObject(index)
                            runCatching { order.toStatusUpdate() }.getOrNull()?.let { update ->
                                put(order.getString("orderNumber"), update)
                            }
                        }
                    }
                } finally {
                    connection.disconnect()
                }
            }
        }

    private fun JSONObject.toStatusUpdate(): OrderStatusUpdate {
        val remote = getString("status").trim()
        val status = if (remote == "ready") OrderStatus.READY_FOR_PICKUP else OrderStatus.values().firstOrNull {
            it.storageValue == remote || it.displayName.equals(remote, ignoreCase = true)
        } ?: error("La respuesta remota contiene un estado desconocido")
        return OrderStatusUpdate(
            status = status,
            rejectionReason = RejectionReason.fromStorageValue(optString("rejectionReason")),
            rejectionDetail = optString("rejectionDetail").trim(),
            paymentStatus = optString("paymentStatus", "pending"),
            paymentMethod = optString("paymentMethod")
        )
    }

    private companion object {
        const val TAG = "OrderStatusRemote"
        const val CONNECTION_TIMEOUT_MILLIS = 15_000
        const val READ_TIMEOUT_MILLIS = 15_000
    }
}
