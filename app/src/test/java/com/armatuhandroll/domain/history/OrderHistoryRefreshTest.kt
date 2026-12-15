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
        OrderHistoryManager.clear()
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
            OrderHistoryManager.clear()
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
