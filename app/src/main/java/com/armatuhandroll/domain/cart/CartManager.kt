package com.armatuhandroll.domain.cart

import androidx.compose.runtime.mutableStateListOf
import com.armatuhandroll.core.util.formatPrice
import com.armatuhandroll.data.local.ProductCatalog
import com.armatuhandroll.domain.model.CartItem
import com.armatuhandroll.domain.model.IngredientCustomization
import com.armatuhandroll.domain.model.Product

internal object CartManager {
    val items = mutableStateListOf<CartItem>()

    private var storage: CartStorage? = null
    private var initialized = false

    fun initialize(cartStorage: CartStorage) {
        if (initialized) return

        storage = cartStorage
        items.clear()
        items.addAll(cartStorage.loadItems())
        initialized = true
    }

    fun addProduct(product: Product, quantity: Int = 1) {
        items.add(CartItem(productId = product.id, name = product.name, unitPrice = product.price, quantity = quantity))
        persist()
    }

    private fun customizedCartItem(
        product: Product,
        customization: IngredientCustomization,
        quantity: Int,
        fixedIngredients: List<String> = emptyList()
    ): CartItem {
        val finalPrice = product.price + customization.totalExtra
        val fixedIngredientsLine = if (fixedIngredients.isNotEmpty()) {
            listOf("Base fija: ${fixedIngredients.joinToString()}")
        } else {
            emptyList()
        }
        val baseDetailLines = if (!product.chargesExtraBases) {
            listOf(
                "Palta: ${if (customization.bases.contains("Palta")) "Con palta" else "Sin palta"}",
                "Queso crema: ${if (customization.bases.contains("Queso crema")) "Con queso crema" else "Sin queso crema"}"
            )
        } else {
            listOf("Bases: ${customization.bases.joinToString().ifEmpty { "Sin selección" }}")
        }
        val detailLines = fixedIngredientsLine + listOf(
            "Proteínas: ${customization.proteins.joinToString().ifEmpty { "Sin selección" }}"
        ) + baseDetailLines + listOf(
            "Vegetales: ${customization.vegetables.joinToString().ifEmpty { "Sin selección" }}",
            "Extra proteínas: ${formatPrice(customization.proteinExtra)}",
            "Extra bases: ${formatPrice(customization.baseExtra)}",
            "Extra vegetales: ${formatPrice(customization.vegetableExtra)}",
            "Total adicional: ${formatPrice(customization.totalExtra)}"
        )
        return CartItem(
            productId = product.id,
            name = product.name,
            unitPrice = finalPrice,
            quantity = quantity,
            customization = customization,
            fixedIngredients = fixedIngredients,
            details = detailLines
        )
    }

    fun addCustomizedProduct(
        product: Product,
        customization: IngredientCustomization,
        quantity: Int,
        fixedIngredients: List<String> = emptyList()
    ) {
        items.add(customizedCartItem(product, customization, quantity, fixedIngredients))
        persist()
    }

    fun updateCustomizedProduct(
        index: Int,
        product: Product,
        customization: IngredientCustomization,
        quantity: Int,
        fixedIngredients: List<String> = emptyList()
    ) {
        if (index in items.indices) {
            items[index] = customizedCartItem(product, customization, quantity, fixedIngredients)
            persist()
        }
    }

    fun requote(original: List<CartItem>, prices: List<Int>, total: Int, menu: ProductCatalog?): List<CartItem> {
        require(prices.size == original.size && prices.all { it > 0 })
        val updated = original.zip(prices) { item, price ->
            val product = menu?.products?.find { it.id == item.productId }
            if (item.customization == null || product == null) item.copy(unitPrice = price)
            else {
                val options = item.customization.copy(
                    proteinPrice = menu.proteinExtra, basePrice = menu.baseExtra, vegetablePrice = menu.vegetableExtra,
                    chargeBaseExtras = product.chargesExtraBases
                )
                customizedCartItem(product, options, item.quantity, item.fixedIngredients).also { check(it.unitPrice == price) }
            }
        }
        check(updated.sumOf { it.unitPrice.toLong() * it.quantity } == total.toLong())
        if (items.toList() == original) {
            items.clear()
            items.addAll(updated)
            persist()
        }
        return updated
    }

    fun reload() {
        val savedItems = storage?.loadItems().orEmpty()
        items.clear()
        items.addAll(savedItems)
    }

    fun total(): Int = items.sumOf { it.unitPrice * it.quantity }

    fun removeItem(index: Int) {
        if (index in items.indices) {
            items.removeAt(index)
            persist()
        }
    }

    fun clear() {
        items.clear()
        storage?.clear()
    }

    fun removePaidItems(paidItems: List<CartItem>) {
        if (paidItems.isEmpty()) return
        val remainingItems = remainingCartItemsAfterPayment(items.toList(), paidItems)
        items.clear()
        items.addAll(remainingItems)
        persist()
    }

    private fun persist() {
        storage?.saveItems(items.toList())
    }
}
