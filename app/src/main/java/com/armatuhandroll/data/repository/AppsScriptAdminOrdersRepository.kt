package com.armatuhandroll.data.repository

import com.armatuhandroll.domain.model.AdminCashSummary
import com.armatuhandroll.domain.model.AdminOrder
import com.armatuhandroll.domain.model.AdminPayment
import com.armatuhandroll.domain.model.OrderStatus
import com.armatuhandroll.domain.model.PaymentMethod
import com.armatuhandroll.domain.model.RejectionReason
import com.armatuhandroll.domain.repository.AdminOrdersRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONArray
import com.armatuhandroll.data.local.ProductCatalog
import java.net.HttpURLConnection
import java.net.URL

internal class AppsScriptAdminOrdersRepository(
    private val endpointUrl: String,
    private val installationId: String
) : AdminOrdersRepository {
    private val session = MutableStateFlow<String?>(null)
    val sessionState = session.asStateFlow()


    suspend fun signIn(pin: String): Result<Unit> = execute("signInAdmin", JSONObject().put("pin", pin), null)
        .mapCatching { payload ->
            session.value = payload.getString("sessionToken")
        }

    suspend fun signOut() {
        val token = session.value
        session.value = null
        if (token != null) execute("signOutAdmin", JSONObject(), token)
    }

    suspend fun updateMenu(menu: ProductCatalog): Result<ProductCatalog> {
        val settings = JSONObject()
            .put("revision", menu.revision).put("enabled", menu.enabled)
            .put("start", menu.start).put("end", menu.end)
            .put("disabledProducts", JSONArray(menu.disabledProducts.toList()))
            .put("unavailable", JSONArray(menu.unavailable.toList()))
            .put("prices", JSONObject(menu.products.associate { it.id.toString() to it.price }))
            .put("proteinExtra", menu.proteinExtra).put("baseExtra", menu.baseExtra)
            .put("vegetableExtra", menu.vegetableExtra)
        return execute("updateMenu", JSONObject().put("menu", settings))
            .mapCatching { ProductCatalog.parse(it.getJSONObject("menu")) }
    }

    suspend fun getSettings() = execute("getSettings").mapCatching(AdminConfig::parse)

    suspend fun setDevice(device: AdminDevice, revision: String, pin: String) =
        execute("setDevice", JSONObject().put("id", device.id).put("label", device.label)
            .put("active", device.active).put("revision", revision).put("pin", pin)).mapCatching(AdminConfig::parse)

    suspend fun saveBank(bank: Map<String, String>, revision: String, pin: String) =
        execute("saveBank", JSONObject().put("account", JSONObject(bank)).put("revision", revision)
            .put("pin", pin)).mapCatching(AdminConfig::parse)

    suspend fun getReport(period: String, offset: Int) = execute(
        "salesReport", JSONObject().put("period", period).put("offset", offset)
    ).mapCatching { SalesReport.parse(it.getJSONObject("report")) }

    suspend fun closeCash(revision: String) = execute(
        "closeCash", JSONObject().put("revision", revision)
    ).mapCatching { SalesReport.parse(it.getJSONObject("report")) }

    override suspend fun getOrders(): Result<List<AdminOrder>> = execute("listOrders").mapCatching { payload ->
        val orders = payload.getJSONArray("orders")
        List(orders.length()) { orders.getJSONObject(it).toAdminOrder() }
    }

    override suspend fun getCashSummary(): Result<AdminCashSummary> = execute("listPayments").mapCatching { payload ->
        val payments = payload.getJSONArray("payments")
        val totals = payload.getJSONObject("todayTotals")
        val recent = buildList {
            for (index in 0 until payments.length()) {
                val payment = payments.getJSONObject(index)
                if (payment.getString("paymentStatus") == "confirmed" && payment.optBoolean("isToday")) {
                    runCatching { payment.toAdminPayment() }.getOrNull()?.let(::add)
                }
            }
        }
        AdminCashSummary(totals.getLong("amount"), totals.getLong("cash"), totals.getLong("transfer"),
            totals.getLong("webpay"), totals.getInt("count"), recent)
    }

    override suspend fun updateOrderStatus(orderNumber: String, newStatus: OrderStatus): Result<OrderStatus> {
        if (newStatus !in ADMINISTRATIVE_STATUSES) {
            return Result.failure(IllegalArgumentException("Estado administrativo no permitido"))
        }
        return execute("updateOrderStatus", JSONObject().put("orderNumber", orderNumber)
            .put("newStatus", newStatus.storageValue)).mapCatching { mapStatus(it.getString("status")) }
    }

    override suspend fun rejectOrder(orderNumber: String, reason: RejectionReason, detail: String): Result<OrderStatus> =
        execute("rejectOrder", JSONObject().put("orderNumber", orderNumber).put("reason", reason.storageValue)
            .put("detail", detail.trim())).mapCatching { mapStatus(it.getString("status")) }

    override suspend fun registerPayment(orderNumber: String, paymentMethod: PaymentMethod): Result<AdminPayment> =
        execute("registerPayment", JSONObject().put("orderNumber", orderNumber)
            .put("paymentMethod", paymentMethod.storageValue)).mapCatching { it.getJSONObject("payment").toAdminPayment() }

    override suspend fun confirmTransfer(
        orderNumber: String,
        proofReceived: Boolean,
        receivedAmount: Int,
        bankReference: String
    ): Result<AdminPayment> = execute("verifyTransferAndPrepare", JSONObject().put("orderNumber", orderNumber)
        .put("proofReceived", proofReceived).put("receivedAmount", receivedAmount).put("bankReference", bankReference))
        .mapCatching { payload ->
            check(payload.getString("status") == OrderStatus.PREPARING.storageValue) { "No se pudo iniciar la preparación" }
            payload.getJSONObject("payment").toAdminPayment()
        }

    private suspend fun execute(
        action: String,
        request: JSONObject = JSONObject(),
        token: String? = session.value
    ): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            val connection = URL(endpointUrl).openConnection() as HttpURLConnection
            try {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Accept", "application/json")
                connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                connection.connectTimeout = TIMEOUT_MILLIS
                connection.readTimeout = TIMEOUT_MILLIS
                request.put("action", action).put("installationId", installationId)
                if (token != null) request.put("sessionToken", token)
                connection.outputStream.use { it.write(request.toString().toByteArray(Charsets.UTF_8)) }
                check(connection.responseCode in 200..299) { "Error de conexión. HTTP ${connection.responseCode}" }
                val payload = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                if (payload.optString("code") == "ADMIN_SESSION_REQUIRED") session.compareAndSet(token, null)
                if (!payload.optBoolean("success")) {
                    throw AdminRequestException(payload.optString("code"), payload.optString("message", "La solicitud falló"))
                }
                payload
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun JSONObject.toAdminPayment() = AdminPayment(
        paymentId = getString("paymentId"), orderNumber = getString("orderNumber"),
        dateTime = getString("dateTime"), paymentMethod = PaymentMethod.fromStorageValue(getString("paymentMethod")),
        amount = optInt("amount"), paymentStatus = getString("paymentStatus"), isToday = optBoolean("isToday")
    )

    private fun JSONObject.toAdminOrder() = AdminOrder(
        orderNumber = getString("orderNumber").trim(),
        dateTime = getString("dateTime"),
        products = getString("products"),
        totalQuantity = optInt("totalQuantity"),
        totalPaid = optInt("totalPaid"),
        estimatedTime = getString("estimatedTime"),
        customerName = getString("customerName"),
        status = mapStatus(optString("status")),
        paymentStatus = optString("paymentStatus", "pending"),
        paymentMethod = optString("paymentMethod"),
        paidAmount = optInt("paidAmount"),
        rejectionReason = RejectionReason.fromStorageValue(optString("rejectionReason")),
        rejectionDetail = optString("rejectionDetail"),
        transferVerificationRequired = optBoolean("transferVerificationRequired")
    )

    private fun mapStatus(remoteStatus: String): OrderStatus {
        val normalizedStatus = if (remoteStatus.trim() == "ready") {
            "ready_for_pickup"
        } else {
            remoteStatus.trim()
        }
        return OrderStatus.values().firstOrNull { it.storageValue == normalizedStatus }
            ?: throw IllegalArgumentException("Estado de pedido desconocido: $remoteStatus")
    }

    private companion object {
        const val TIMEOUT_MILLIS = 15_000
        val ADMINISTRATIVE_STATUSES = setOf(
            OrderStatus.ACCEPTED,
            OrderStatus.PREPARING,
            OrderStatus.READY_FOR_PICKUP,
            OrderStatus.DELIVERED
        )
    }
}

internal class AdminRequestException(val code: String, message: String) : IllegalStateException(message)
