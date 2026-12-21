package com.armatuhandroll.domain.history

import com.armatuhandroll.data.notification.parseFcmOrderStatus
import com.armatuhandroll.domain.model.OrderHistoryItem
import com.armatuhandroll.domain.model.OrderStatus
import com.armatuhandroll.domain.model.OrderStatusUpdate
import com.armatuhandroll.domain.model.RejectionReason
import com.armatuhandroll.domain.model.canSendTransferProof
import com.armatuhandroll.domain.model.needsStatusRefresh
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal class OrderHistoryRefreshTest {
    @After
    fun clearHistory() {
        OrderHistoryManager.items.toList().forEach {
            OrderHistoryManager.updateStatus(it.orderNumber, OrderStatus.CANCELLED)
        }
        OrderHistoryManager.clearCompleted()
    }

    @Test
    fun `delivered notification leaves the order eligible until the server confirms the payment`() {
        for (initialPayment in listOf("pending", "reported")) {
            val order = order(paymentStatus = initialPayment)
            OrderHistoryManager.add(order)
            val delivered = requireNotNull(parseFcmOrderStatus("delivered"))

            assertTrue(OrderHistoryManager.updateStatus(order.orderNumber, delivered))
            assertEquals(OrderStatus.DELIVERED, OrderHistoryManager.items.single().status)
            assertEquals(initialPayment, OrderHistoryManager.items.single().paymentStatus)
            assertTrue(OrderHistoryManager.items.single().needsStatusRefresh)

            assertTrue(OrderHistoryManager.updateStatus(
                order.orderNumber, OrderStatusUpdate(delivered, paymentStatus = "confirmed", paymentMethod = "transfer")
            ))

            val refreshed = OrderHistoryManager.items.single()
            assertEquals(OrderStatus.DELIVERED, refreshed.status)
            assertEquals("confirmed", refreshed.paymentStatus)
            assertEquals("transfer", refreshed.paymentMethod)
            assertFalse(refreshed.needsStatusRefresh)
            OrderHistoryManager.clearCompleted()
        }
    }

    @Test
    fun `active orders and rejections without a reason still need refresh`() {
        val active = order()
        val rejected = active.copy(status = OrderStatus.REJECTED)
        assertTrue(active.needsStatusRefresh)
        assertTrue(rejected.needsStatusRefresh)
        assertFalse(rejected.copy(rejectionReason = RejectionReason.OTHER).needsStatusRefresh)
        assertFalse(active.copy(status = OrderStatus.CANCELLED).needsStatusRefresh)
        assertFalse(active.copy(status = OrderStatus.DELIVERED, paymentStatus = "confirmed").needsStatusRefresh)
    }

    @Test
    fun `a pending server refresh does not prompt for proof the customer already sent`() {
        val order = order()
        OrderHistoryManager.add(order)
        assertTrue(order.canSendTransferProof)

        OrderHistoryManager.markTransferProofSent(order.orderNumber)
        assertFalse(OrderHistoryManager.items.single().canSendTransferProof)

        OrderHistoryManager.updateStatus(order.orderNumber, OrderStatusUpdate(
            status = OrderStatus.PENDING_REVIEW,
            paymentStatus = "pending",
            paymentMethod = "transfer",
            rejectionDetail = ""
        ))
        val pending = OrderHistoryManager.items.single()
        assertTrue(pending.transferProofSent)
        assertFalse(pending.canSendTransferProof)
        assertTrue(pending.needsStatusRefresh)
        assertEquals("pending", pending.paymentStatus)

        OrderHistoryManager.updateStatus(order.orderNumber, OrderStatusUpdate(
            status = OrderStatus.PREPARING,
            paymentStatus = "confirmed",
            paymentMethod = "transfer"
        ))
        val preparing = OrderHistoryManager.items.single()
        assertEquals("confirmed", preparing.paymentStatus)
        assertFalse(preparing.canSendTransferProof)
    }

    @Test
    fun `legacy payment attempts display one order with the confirmed payment`() {
        val pendingWebpay = order().copy(paymentMethod = "webpay")
        val confirmedTransfer = order(paymentStatus = "confirmed").copy(status = OrderStatus.DELIVERED)
        val otherOrder = order().copy(orderNumber = "PED-OTHER")
        val records = listOf(otherOrder, pendingWebpay, confirmedTransfer)

        assertEquals(listOf(otherOrder, confirmedTransfer), preferredOrderHistoryEntries(records))
        assertEquals(
            listOf(otherOrder, confirmedTransfer),
            preferredOrderHistoryEntries(listOf(otherOrder, confirmedTransfer, pendingWebpay))
        )
    }

    @Test
    fun `saving the same order again preserves its existing payment and proof state`() {
        val first = order(paymentStatus = "confirmed").copy(
            status = OrderStatus.PREPARING,
            transferProofSent = true
        )
        val otherOrder = order().copy(orderNumber = "PED-OTHER")
        OrderHistoryManager.add(first)
        OrderHistoryManager.add(otherOrder)
        OrderHistoryManager.add(order(paymentStatus = "confirmed"))

        assertEquals(listOf(otherOrder, first), OrderHistoryManager.items)
    }

    @Test
    fun `clearing history keeps active orders and payments awaiting synchronization`() {
        OrderHistoryManager.add(order())
        OrderHistoryManager.add(order().copy(orderNumber = "SYNC", status = OrderStatus.DELIVERED))
        OrderHistoryManager.add(order("confirmed").copy(orderNumber = "DONE", status = OrderStatus.DELIVERED))
        OrderHistoryManager.clearCompleted()
        assertEquals(listOf("SYNC", "PED-TESTFCM"), OrderHistoryManager.items.map { it.orderNumber })
        OrderHistoryManager.updateStatus("SYNC", OrderStatusUpdate(OrderStatus.DELIVERED, paymentStatus = "confirmed"))
    }

    @Test
    fun `late polling cannot undo ready or replace a confirmed payment method`() {
        val ready = order("confirmed").copy(status = OrderStatus.READY_FOR_PICKUP)
        OrderHistoryManager.add(ready)
        assertFalse(OrderHistoryManager.updateStatus(ready.orderNumber,
            OrderStatusUpdate(OrderStatus.PREPARING, paymentMethod = "webpay")))
        assertFalse(OrderHistoryManager.updateStatus(ready.orderNumber,
            OrderStatusUpdate(OrderStatus.READY_FOR_PICKUP)))
        assertEquals(ready, OrderHistoryManager.items.single())
    }

    private fun order(paymentStatus: String = "pending") = OrderHistoryItem(
        orderNumber = "PED-TESTFCM",
        productsSummary = "Handroll x1",
        quantityTotal = 1,
        totalPaid = 4500,
        estimatedTimeMinutes = 5,
        username = "Cliente de prueba",
        createdAt = 0L,
        status = OrderStatus.PENDING_REVIEW,
        paymentStatus = paymentStatus,
        paymentMethod = "transfer"
    )
}
