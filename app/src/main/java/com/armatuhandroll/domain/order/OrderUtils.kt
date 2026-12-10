package com.armatuhandroll.domain.order

import com.armatuhandroll.domain.model.CartItem
import java.util.Locale
import java.util.UUID

internal fun generateOrderNumber(): String {
    val code = UUID.randomUUID().toString().substringAfterLast('-').uppercase(Locale.ROOT)
    return "PED-$code"
}

internal fun formatProductsForSheet(items: List<CartItem>): String {
    return items.joinToString(separator = " | ") { item ->
        "${item.name} x${item.quantity}"
    }
}
