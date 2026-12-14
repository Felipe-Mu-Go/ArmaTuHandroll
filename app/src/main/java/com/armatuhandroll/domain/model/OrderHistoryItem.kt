package com.armatuhandroll.domain.model

internal data class OrderHistoryItem(
    val orderNumber: String,
    val productsSummary: String,
    val quantityTotal: Int,
    val totalPaid: Int,
    val estimatedTimeMinutes: Int,
    val username: String,
    val createdAt: Long,
    val status: OrderStatus,
    val rejectionReason: RejectionReason? = null,
    val rejectionDetail: String = "",
    val paymentStatus: String = "pending",
    val paymentMethod: String = ""
)

internal val OrderHistoryItem.needsStatusRefresh: Boolean
    get() = when (status) {
        OrderStatus.DELIVERED -> !paymentStatus.equals("confirmed", ignoreCase = true)
        OrderStatus.REJECTED -> rejectionReason == null
        OrderStatus.CANCELLED -> false
        else -> true
    }
