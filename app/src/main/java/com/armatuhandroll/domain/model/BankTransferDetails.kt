package com.armatuhandroll.domain.model

internal data class BankTransferDetails(
    val amount: Int,
    val bank: String,
    val accountType: String,
    val accountNumber: String,
    val holder: String,
    val holderRut: String,
    val email: String
)
