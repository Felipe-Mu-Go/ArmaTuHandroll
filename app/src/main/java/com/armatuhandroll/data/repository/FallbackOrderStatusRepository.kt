package com.armatuhandroll.data.repository

import com.armatuhandroll.domain.model.OrderStatusUpdate
import com.armatuhandroll.domain.repository.OrderStatusRepository

internal class FallbackOrderStatusRepository(
    private val remoteRepository: OrderStatusRepository,
    private val localRepository: OrderStatusRepository
) : OrderStatusRepository {

    override suspend fun getStatuses(orderNumbers: List<String>): Result<Map<String, OrderStatusUpdate>> {
        val remote = remoteRepository.getStatuses(orderNumbers)
        return if (remote.isSuccess) remote else localRepository.getStatuses(orderNumbers)
    }

    override suspend fun getStatus(
        orderNumber: String
    ): Result<OrderStatusUpdate> {
        val remoteResult = try {
            remoteRepository.getStatus(orderNumber)
        } catch (exception: Exception) {
            Result.failure(exception)
        }

        if (remoteResult.isSuccess) {
            return remoteResult
        }

        return try {
            localRepository.getStatus(orderNumber)
        } catch (exception: Exception) {
            Result.failure(exception)
        }
    }
}
