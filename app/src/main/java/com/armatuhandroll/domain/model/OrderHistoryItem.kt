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
    val paymentMethod: String = "",
    val transferProofSent: Boolean = false,
    val notificationKey: String = ""
)

internal val OrderHistoryItem.canSendTransferProof: Boolean
    get() = status == OrderStatus.PENDING_REVIEW && paymentMethod == "transfer" &&
        paymentStatus != "confirmed" && paymentStatus != "reported" && !transferProofSent

internal val OrderHistoryItem.needsStatusRefresh: Boolean
    get() = when (status) {
        OrderStatus.DELIVERED -> !paymentStatus.equals("confirmed", ignoreCase = true)
        OrderStatus.REJECTED -> rejectionReason == null
        OrderStatus.CANCELLED -> false
        else -> true
    }
