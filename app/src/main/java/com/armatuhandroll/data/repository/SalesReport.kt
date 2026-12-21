package com.armatuhandroll.data.repository

import org.json.JSONObject

internal data class Sale(
    val number: String, val date: String, val method: String, val amount: Long, val products: String
) {
    val methodLabel: String get() = when (method) {
        "transfer" -> "Transferencia"
        "webpay" -> "Webpay"
        "cash" -> "Efectivo"
        else -> method
    }
}

internal data class SalesReport(
    val start: String, val end: String, val amount: Long, val transfer: Long, val cash: Long, val webpay: Long,
    val revision: String, val closedAt: String, val previousClose: Boolean,
    val products: Map<String, Int>, val sales: List<Sale>
) {
    val range get() = if (start == end) start else "$start al $end"

    companion object {
        fun parse(report: JSONObject): SalesReport {
            val totals = report.getJSONObject("totals")
            val counts = report.getJSONObject("products")
            val rows = report.getJSONArray("sales")
            val sales = List(rows.length()) { i ->
                val row = rows.getJSONObject(i)
                Sale(row.getString("number"), row.getString("date"), row.getString("method"),
                    row.getLong("amount"), row.getString("products"))
            }
            check(sales.size == totals.getInt("count") && sales.sumOf { it.amount } == totals.getLong("amount")) {
                "El detalle de ventas está incompleto. Actualiza e inténtalo nuevamente."
            }
            return SalesReport(report.getString("start"), report.getString("end"), totals.getLong("amount"),
                totals.getLong("transfer"), totals.getLong("cash"), totals.getLong("webpay"),
                report.getString("revision"), report.getString("closedAt"), report.optBoolean("previousClose"),
                counts.keys().asSequence().associateWith { counts.getInt(it) }, sales)
        }
    }
}
