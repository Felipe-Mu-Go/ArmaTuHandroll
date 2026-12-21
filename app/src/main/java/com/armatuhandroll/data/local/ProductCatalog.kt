package com.armatuhandroll.data.local

import com.armatuhandroll.BuildConfig
import com.armatuhandroll.domain.model.Product
import com.armatuhandroll.domain.model.ProductCustomizationConfig
import org.json.JSONArray
import org.json.JSONObject

internal fun JSONArray.strings() = List(length()) { getString(it) }

internal data class ProductCatalog(
    val products: List<Product>,
    val proteinOptions: List<String>,
    val baseOptions: List<String>,
    val vegetableOptions: List<String>,
    val proteinExtra: Int,
    val baseExtra: Int,
    val vegetableExtra: Int,
    val revision: Int,
    val open: Boolean,
    val unavailable: Set<String>,
    val disabledProducts: Set<Int>,
    val enabled: Boolean,
    val start: String,
    val end: String,
    val waitMinutes: Int
) {
    val customizableProductsConfig = products.associate {
        it.name to ProductCustomizationConfig(if (it.id == 4) listOf("Arroz") else emptyList())
    }

    companion object {
        val fallback by lazy { parse(JSONObject(BuildConfig.OFFLINE_MENU)) }

        fun parse(json: JSONObject): ProductCatalog {
            val products = json.getJSONArray("products")
            val disabled = json.optJSONArray("disabledProducts") ?: JSONArray()
            return ProductCatalog(
                List(products.length()) { index ->
                    val item = products.getJSONObject(index)
                    Product(item.getInt("id"), item.getString("name"), item.getInt("price"),
                        item.getString("description"), item.getBoolean("chargesExtraBases"))
                },
                json.getJSONArray("proteins").strings(), json.getJSONArray("bases").strings(),
                json.getJSONArray("vegetables").strings(), json.getInt("proteinExtra"),
                json.getInt("baseExtra"), json.getInt("vegetableExtra"), json.optInt("revision"),
                json.optBoolean("open", true), json.optJSONArray("unavailable")?.strings().orEmpty().toSet(),
                List(disabled.length()) { disabled.getInt(it) }.toSet(), json.optBoolean("enabled", true),
                json.optString("start"), json.optString("end"),
                json.optInt("waitMinutes")
            )
        }
    }
}
