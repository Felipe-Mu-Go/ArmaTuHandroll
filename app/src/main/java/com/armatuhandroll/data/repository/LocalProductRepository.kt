package com.armatuhandroll.data.repository

import com.armatuhandroll.data.local.ProductCatalog
import com.armatuhandroll.domain.model.IngredientCustomization
import com.armatuhandroll.domain.model.Product
import com.armatuhandroll.domain.model.ProductCustomizationConfig
import com.armatuhandroll.domain.repository.ProductRepository

internal class LocalProductRepository(private val menu: ProductCatalog) : ProductRepository {
    override fun getProducts(): List<Product> = menu.products

    override fun getProductById(productId: Int?): Product? =
        menu.products.firstOrNull { it.id == productId }

    override fun getProteinOptions(): List<String> = menu.proteinOptions.filterNot { it in menu.unavailable }

    override fun getBaseOptions(): List<String> = menu.baseOptions.filterNot { it in menu.unavailable }

    override fun getVegetableOptions(): List<String> = menu.vegetableOptions.filterNot { it in menu.unavailable }

    override fun getCustomizationConfig(productName: String): ProductCustomizationConfig? =
        menu.customizableProductsConfig[productName]

    override fun isCustomizable(productName: String): Boolean =
        menu.customizableProductsConfig.containsKey(productName)

    override fun hasIncludedRemovableBases(productName: String): Boolean =
        menu.products.any { it.name == productName && !it.chargesExtraBases }

    override fun getFixedIngredients(
        product: Product,
        customization: IngredientCustomization
    ): List<String> = menu.customizableProductsConfig[product.name]?.fixedIngredients.orEmpty()
}
