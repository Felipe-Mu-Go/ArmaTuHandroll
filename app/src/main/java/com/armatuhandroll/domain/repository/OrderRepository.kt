package com.armatuhandroll.domain.repository

import com.armatuhandroll.domain.model.BankTransferDetails
import com.armatuhandroll.domain.model.OrderRequest
import com.armatuhandroll.domain.model.TransferOrderReceipt

internal interface OrderRepository {
    suspend fun sendOrder(order: OrderRequest): Result<TransferOrderReceipt>
    suspend fun getTransferDetails(orderNumber: String): Result<BankTransferDetails>
}
