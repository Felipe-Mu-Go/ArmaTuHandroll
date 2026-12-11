package com.armatuhandroll.domain.model

internal data class OrderRequest(
    val orderNumber: String,
    val items: List<CartItem>,
    val expectedTotal: Int,
    val username: String,
    val fcmToken: String?
)

internal data class TransferOrderReceipt(
    val amount: Int,
    val products: String,
    val quantity: Int
)
