package com.armatuhandroll.domain.model

internal data class AdminCashSummary(
    val amount: Long,
    val cash: Long,
    val transfers: Long,
    val webpay: Long,
    val count: Int,
    val recentPayments: List<AdminPayment>
)
