package com.armatuhandroll.ui.screens.admin

import com.armatuhandroll.domain.model.AdminOrder
import com.armatuhandroll.domain.model.OrderStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OrderArrivalTrackerTest {
    @Test
    fun `sound only on arrivals after the initial load, even when the count stays the same`() {
        val tracker = OrderArrivalTracker()
        val first = AdminOrder("A", "", "", 1, 3500, "", "", OrderStatus.PENDING_REVIEW, "pending", "transfer", 0)
        assertFalse(tracker.hasNewOrders(listOf(first)))
        assertFalse(tracker.hasNewOrders(listOf(first)))
        val second = first.copy(orderNumber = "B")
        assertTrue(tracker.hasNewOrders(listOf(first.copy(status = OrderStatus.PREPARING), second)))
        assertFalse(tracker.hasNewOrders(listOf(second)))
    }
}
