package com.armatuhandroll.navigation

internal object AppRoutes {
    const val SPLASH = "splash"
    const val HOME = "home"
    const val ADMIN_LOGIN = "admin_login"
    const val ADMIN_PANEL = "admin_panel"
    const val ADMIN_ORDERS = "admin_orders"
    const val ADMIN_ORDER_DETAIL = "admin_order_detail"
    const val ADMIN_CLOSE = "admin_close"
    const val ADMIN_CASH = "admin_cash"
    const val ADMIN_PRODUCTS = "admin_products"
    const val ADMIN_SETTINGS = "admin_settings"
    const val ADMIN_SALES = "admin_sales"
    const val ADMIN_REPORTS = "admin_reports"
    const val CART = "cart"
    const val CUSTOMIZED_SUMMARY = "customized_summary"
    const val ORDER_CONFIRMATION = "order_confirmation"
    const val ORDER_HISTORY = "order_history"
    const val ORDER_DETAIL = "order_detail"
    const val CUSTOMIZE = "customize/{productId}"
    const val CUSTOMIZE_EDIT = "customize/{productId}/{editIndex}"

    fun customize(productId: Int): String = "customize/$productId"

    fun customizeEdit(productId: Int, editIndex: Int): String =
        "customize/$productId/$editIndex"
}
