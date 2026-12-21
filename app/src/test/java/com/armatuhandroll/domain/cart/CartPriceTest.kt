package com.armatuhandroll.domain.cart

import com.armatuhandroll.data.local.ProductCatalog
import com.armatuhandroll.domain.model.CartItem
import com.armatuhandroll.domain.model.IngredientCustomization
import com.armatuhandroll.domain.model.Product
import org.junit.Assert.*
import org.junit.Test

class CartPriceTest {
    private val item = CartItem(1, "Handroll", 4500, 2, IngredientCustomization(
        listOf("Pollo", "Carne"), listOf("Palta"), emptyList(), true, 1000, 1000, 500
    ))
    private val catalog = ProductCatalog(
        listOf(Product(1, "Handroll", 3500, "", true)), emptyList(), emptyList(), emptyList(),
        1500, 1000, 500, 1, true, emptySet(), emptySet(), true, "", "", 0
    )

    @Test fun newExtraIsReflectedInDetailsAndOtherItemsStayInCart() {
        val original = listOf(item)
        val unrelated = item.copy(productId = 2)
        CartManager.items.add(unrelated)
        try {
            val updated = CartManager.requote(original, listOf(5000), 10000, catalog).single()
            assertEquals(5000, updated.unitPrice)
            assertEquals(1500, updated.customization?.totalExtra)
            assertEquals(2, updated.quantity)
            assertEquals(listOf(unrelated), CartManager.items.toList())
        } finally {
            CartManager.items.clear()
        }
    }

    @Test(expected = IllegalStateException::class)
    fun invalidQuoteMustNotReplaceCart() {
        CartManager.requote(listOf(item), listOf(5000), 5000, catalog)
    }
}
