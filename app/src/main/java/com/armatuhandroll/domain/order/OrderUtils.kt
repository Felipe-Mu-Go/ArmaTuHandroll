package com.armatuhandroll.domain.order

import java.util.Locale
import java.util.UUID

internal fun generateOrderNumber(): String {
    val code = UUID.randomUUID().toString().substringAfterLast('-').uppercase(Locale.ROOT)
    return "PED-$code"
}
