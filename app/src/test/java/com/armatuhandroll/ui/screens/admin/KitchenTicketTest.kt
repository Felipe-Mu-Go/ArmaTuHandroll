package com.armatuhandroll.ui.screens.admin

import com.armatuhandroll.domain.model.AdminOrder
import com.armatuhandroll.domain.model.OrderStatus
import org.junit.Assert.*
import org.junit.Test

class KitchenTicketTest {
    @Test fun kitchenReceivesEachItemAndInstructionsWithoutPaymentData() {
        val ticket = AdminOrder("PED-12345", "2026-09-08 13:21", "Handroll x1 (Pollo) | Gohan x1 (Palta)",
            2, 10000, "10 minutos", "Cliente", OrderStatus.PREPARING, "confirmed", "transfer", 10000).ticketText()
        assertTrue(ticket.contains("PED-12345"))
        assertTrue(ticket.contains("Handroll x1 (Pollo)\n\nGohan x1 (Palta)"))
        assertFalse(ticket.contains("10000"))
        assertFalse(ticket.contains("transfer"))
    }
}
