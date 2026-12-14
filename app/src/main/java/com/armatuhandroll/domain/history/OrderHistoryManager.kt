package com.armatuhandroll.domain.history

import androidx.compose.runtime.mutableStateListOf
import com.armatuhandroll.domain.model.OrderHistoryItem
import com.armatuhandroll.domain.model.OrderStatus
import com.armatuhandroll.domain.model.OrderStatusUpdate
import com.armatuhandroll.domain.model.canSendTransferProof

internal object OrderHistoryManager {
    private var storage: OrderHistoryStorage? = null
    private var initialized = false

    val items = mutableStateListOf<OrderHistoryItem>()

    fun initialize(storage: OrderHistoryStorage) {
        if (initialized) return

        this.storage = storage
        items.clear()
        items.addAll(storage.load())
        initialized = true
    }

    fun add(item: OrderHistoryItem) {
        storage?.saveImmediately(listOf(item) + items)
        items.add(0, item)
    }

    fun markTransferProofSent(orderNumber: String) {
        val index = items.indexOfFirst { it.orderNumber == orderNumber }
        if (index == -1) return
        val item = items[index]
        if (!item.canSendTransferProof) return

        val updated = item.copy(transferProofSent = true)
        storage?.saveImmediately(items.toMutableList().apply { set(index, updated) })
        items[index] = updated
    }

    fun updateStatus(orderNumber: String, status: OrderStatus): Boolean {
        val current = items.firstOrNull { it.orderNumber == orderNumber } ?: return false
        val terminal = setOf(OrderStatus.DELIVERED, OrderStatus.REJECTED, OrderStatus.CANCELLED)
        if (current.status in terminal || (status !in terminal && status.ordinal <= current.status.ordinal)) return false
        return updateStatus(orderNumber, OrderStatusUpdate(status, current.rejectionReason, current.rejectionDetail,
            current.paymentStatus, current.paymentMethod))
    }

    fun updateStatus(orderNumber: String, update: OrderStatusUpdate): Boolean {
        val index = items.indexOfFirst { item -> item.orderNumber == orderNumber }
        if (index == -1) return false

        val currentItem = items[index]
        val effectivePaymentStatus = preserveConfirmedPaymentStatus(
            currentItem.paymentStatus,
            update.paymentStatus
        )
        if (currentItem.status == update.status &&
            currentItem.rejectionReason == update.rejectionReason &&
            currentItem.rejectionDetail == update.rejectionDetail &&
            currentItem.paymentStatus == effectivePaymentStatus &&
            currentItem.paymentMethod == update.paymentMethod
        ) return false

        items[index] = currentItem.copy(
            status = update.status,
            rejectionReason = update.rejectionReason,
            rejectionDetail = update.rejectionDetail,
            paymentStatus = effectivePaymentStatus,
            paymentMethod = update.paymentMethod
        )
        persist()
        return true
    }

    fun clear() {
        items.clear()
        storage?.clear()
    }

    private fun persist() {
        storage?.save(items.toList())
    }
}

internal fun preserveConfirmedPaymentStatus(current: String, incoming: String): String =
    if (current.equals("confirmed", ignoreCase = true)) "confirmed" else incoming
