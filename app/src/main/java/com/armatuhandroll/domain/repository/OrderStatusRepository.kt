package com.armatuhandroll.domain.repository

import com.armatuhandroll.domain.model.OrderStatusUpdate

internal interface OrderStatusRepository {

    suspend fun getStatuses(orderNumbers: List<String>): Result<Map<String, OrderStatusUpdate>> = runCatching {
        orderNumbers.associateWith { getStatus(it).getOrThrow() }
    }

    suspend fun getStatus(
        orderNumber: String
    ): Result<OrderStatusUpdate>
}
