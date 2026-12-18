package com.armatuhandroll.domain.model

data class IngredientCustomization(
    val proteins: List<String>,
    val bases: List<String>,
    val vegetables: List<String>,
    val chargeBaseExtras: Boolean,
    val proteinPrice: Int,
    val basePrice: Int,
    val vegetablePrice: Int
) {
    val proteinExtra: Int
        get() = (proteins.size - 1).coerceAtLeast(0) * proteinPrice

    val baseExtra: Int
        get() = if (chargeBaseExtras) (bases.size - 1).coerceAtLeast(0) * basePrice else 0

    val vegetableExtra: Int
        get() = (vegetables.size - 1).coerceAtLeast(0) * vegetablePrice

    val totalExtra: Int
        get() = proteinExtra + baseExtra + vegetableExtra
}
