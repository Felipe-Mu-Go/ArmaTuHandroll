package com.armatuhandroll.domain.model

data class Product(
    val id: Int,
    val name: String,
    val price: Int,
    val description: String,
    val chargesExtraBases: Boolean
)
