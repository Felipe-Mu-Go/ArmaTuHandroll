package com.armatuhandroll.data.repository

import org.json.JSONObject

internal data class AdminDevice(val id: String, val label: String, val active: Boolean)

internal data class AdminConfig(val revision: String, val devices: List<AdminDevice>, val bank: Map<String, String>) {
    companion object {
        val bankFields = listOf("bank", "accountType", "accountNumber", "holder", "holderRut", "email")

        fun parse(response: JSONObject): AdminConfig {
            val account = response.optJSONObject("account")
            val rows = response.getJSONArray("devices")
            return AdminConfig(
                response.getString("revision"),
                List(rows.length()) { index ->
                    val row = rows.getJSONObject(index)
                    AdminDevice(row.getString("id"), row.getString("label"), row.getBoolean("active"))
                },
                bankFields.associateWith { account?.optString(it).orEmpty() }
            )
        }
    }
}
