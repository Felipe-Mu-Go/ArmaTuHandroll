package com.armatuhandroll.domain.history

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import com.armatuhandroll.domain.model.OrderHistoryItem
import com.armatuhandroll.domain.model.OrderStatus
import com.armatuhandroll.domain.model.OrderStatusUpdate
import com.armatuhandroll.domain.model.canSendTransferProof
import com.armatuhandroll.domain.model.needsStatusRefresh

internal object OrderHistoryManager {
    private var storage: OrderHistoryStorage? = null
    private var initialized = false

    private val records = mutableStateListOf<OrderHistoryItem>()
    val items: List<OrderHistoryItem> by derivedStateOf { preferredOrderHistoryEntries(records) }

    @Synchronized
    fun initialize(storage: OrderHistoryStorage) {
        if (initialized) return

        this.storage = storage
        records.clear()
        records.addAll(storage.load())
        initialized = true
    }

    @Synchronized
    fun add(item: OrderHistoryItem) {
        if (records.any { it.orderNumber == item.orderNumber }) return
        storage?.saveImmediately(listOf(item) + records)
        records.add(0, item)
    }

    @Synchronized
    fun markTransferProofSent(orderNumber: String) {
        val item = items.firstOrNull { it.orderNumber == orderNumber } ?: return
        if (!item.canSendTransferProof) return

        val index = records.indexOf(item)
        val updated = item.copy(transferProofSent = true)
        storage?.saveImmediately(records.toMutableList().apply { set(index, updated) })
        records[index] = updated
    }

    @Synchronized
    fun updateStatus(orderNumber: String, status: OrderStatus): Boolean {
        val current = items.firstOrNull { it.orderNumber == orderNumber } ?: return false
        val terminal = setOf(OrderStatus.DELIVERED, OrderStatus.REJECTED, OrderStatus.CANCELLED)
        if (current.status in terminal || (status !in terminal && status.ordinal <= current.status.ordinal)) return false
        return updateStatus(orderNumber, OrderStatusUpdate(status, current.rejectionReason, current.rejectionDetail,
            current.paymentStatus, current.paymentMethod))
    }

    @Synchronized
    fun updateStatus(orderNumber: String, update: OrderStatusUpdate): Boolean {
        val currentItem = items.firstOrNull { it.orderNumber == orderNumber } ?: return false
        val terminal = setOf(OrderStatus.DELIVERED, OrderStatus.REJECTED, OrderStatus.CANCELLED)
        if (currentItem.status in terminal && currentItem.status != update.status) return false
        if (update.status !in terminal && update.status.ordinal < currentItem.status.ordinal) return false
        val paymentMethod = if (currentItem.paymentStatus == "confirmed" && update.paymentStatus != "confirmed") {
            currentItem.paymentMethod
        } else update.paymentMethod.ifBlank { currentItem.paymentMethod }
        val effectivePaymentStatus = preserveConfirmedPaymentStatus(
            currentItem.paymentStatus,
            update.paymentStatus
        )
        if (currentItem.status == update.status &&
            currentItem.rejectionReason == update.rejectionReason &&
            currentItem.rejectionDetail == update.rejectionDetail &&
            currentItem.paymentStatus == effectivePaymentStatus &&
            currentItem.paymentMethod == paymentMethod
        ) return false

        records[records.indexOf(currentItem)] = currentItem.copy(
            status = update.status,
            rejectionReason = update.rejectionReason,
            rejectionDetail = update.rejectionDetail,
            paymentStatus = effectivePaymentStatus,
            paymentMethod = paymentMethod
        )
        persist()
        return true
    }

    @Synchronized
    fun clearCompleted() {
        val completed = items.filterNot { it.needsStatusRefresh }.map { it.orderNumber }.toSet()
        val retained = records.filterNot { it.orderNumber in completed }
        storage?.save(retained)
        records.removeAll { it.orderNumber in completed }
    }

    private fun persist() {
        storage?.save(records.toList())
    }
}

// Old checkouts sometimes left one entry per payment attempt for the same order.
internal fun preferredOrderHistoryEntries(records: List<OrderHistoryItem>): List<OrderHistoryItem> =
    records.groupingBy { it.orderNumber }.reduce { _, current, candidate ->
        if (!current.paymentStatus.equals("confirmed", ignoreCase = true) &&
            candidate.paymentStatus.equals("confirmed", ignoreCase = true)
        ) candidate else current
    }.values.toList()

internal fun preserveConfirmedPaymentStatus(current: String, incoming: String): String =
    if (current.equals("confirmed", ignoreCase = true)) "confirmed" else incoming
