package com.armatuhandroll.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.navigation.compose.currentBackStackEntryAsState
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import android.widget.Toast
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.armatuhandroll.BuildConfig
import com.armatuhandroll.SplashScreen
import com.armatuhandroll.core.connectivity.ConnectivityObserver
import com.armatuhandroll.core.connectivity.ConnectivityStatus
import com.armatuhandroll.core.notification.FcmTokenProvider
import com.armatuhandroll.core.notification.OrderStatusNotifier
import com.armatuhandroll.data.notification.FirebaseFcmTokenProvider
import com.armatuhandroll.data.repository.FallbackOrderStatusRepository
import com.armatuhandroll.data.repository.AppsScriptAdminOrdersRepository
import com.armatuhandroll.data.local.AdminDeviceIdentity
import com.armatuhandroll.data.local.SharedPreferencesCartStorage
import com.armatuhandroll.data.repository.APPS_SCRIPT_ENDPOINT_URL
import com.armatuhandroll.data.repository.GoogleSheetsOrderRepository
import com.armatuhandroll.data.repository.TransferPriceChanged
import com.armatuhandroll.data.repository.TransferOrderNotSaved
import com.armatuhandroll.domain.cart.remainingCartItemsAfterPayment
import com.armatuhandroll.data.repository.LocalOrderStatusRepository
import com.armatuhandroll.data.repository.LocalProductRepository
import com.armatuhandroll.data.repository.RemoteOrderStatusRepository
import com.armatuhandroll.domain.cart.CartManager
import com.armatuhandroll.domain.history.OrderHistoryManager
import com.armatuhandroll.domain.model.OrderHistoryItem
import com.armatuhandroll.domain.model.needsStatusRefresh
import com.armatuhandroll.domain.model.OrderRequest
import com.armatuhandroll.domain.model.OrderStatus
import com.armatuhandroll.domain.model.ProductCustomizationConfig
import com.armatuhandroll.domain.order.generateOrderNumber
import com.armatuhandroll.domain.repository.OrderRepository
import com.armatuhandroll.domain.repository.OrderStatusRepository
import com.armatuhandroll.data.local.ProductCatalog
import com.armatuhandroll.ui.screens.cart.CartScreen
import com.armatuhandroll.domain.model.AdminOrder
import com.armatuhandroll.ui.screens.customization.CustomizedProductScreen
import com.armatuhandroll.ui.screens.customization.CustomizedProductSummaryScreen
import com.armatuhandroll.ui.screens.home.HomeScreen
import com.armatuhandroll.ui.screens.order.OrderConfirmationScreen
import com.armatuhandroll.ui.screens.order.OrderDetailScreen
import com.armatuhandroll.ui.screens.order.OrderHistoryScreen
import com.armatuhandroll.ui.util.customizationBackgroundRes
import com.armatuhandroll.ui.viewmodel.AppViewModel
import kotlinx.coroutines.delay
import com.armatuhandroll.ui.screens.admin.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.isActive

@Composable
internal fun AppNavigation(
    connectivityObserver: ConnectivityObserver,
    orderStatusNotifier: OrderStatusNotifier,
    openOrderHistoryEvents: Flow<Unit>,
    paymentReturnEvents: Flow<PaymentReturnRequest>,
    orderRepository: OrderRepository = GoogleSheetsOrderRepository(),
    orderStatusRepository: OrderStatusRepository = FallbackOrderStatusRepository(
        remoteRepository = RemoteOrderStatusRepository(
            endpointUrl = APPS_SCRIPT_ENDPOINT_URL
        ),
        localRepository = LocalOrderStatusRepository()
    ),
    paymentReturnStatusRepository: OrderStatusRepository = RemoteOrderStatusRepository(
        endpointUrl = APPS_SCRIPT_ENDPOINT_URL
    )
) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val fcmTokenProvider: FcmTokenProvider = remember { FirebaseFcmTokenProvider() }
    val appViewModel: AppViewModel = viewModel()
    val adminDeviceIdentity = remember { AdminDeviceIdentity(context) }
    val adminInstallationId = remember { adminDeviceIdentity.getOrCreateInstallationId() }
    val adminOrdersRepository = remember(adminInstallationId) {
        AppsScriptAdminOrdersRepository(
            endpointUrl = APPS_SCRIPT_ENDPOINT_URL,
            installationId = adminInstallationId
        )
    }
    val adminSession by adminOrdersRepository.sessionState.collectAsState()
    val currentDestination by navController.currentBackStackEntryAsState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(adminSession, currentDestination) {
        val route = currentDestination?.destination?.route
        if (adminSession == null && route?.startsWith("admin_") == true && route != AppRoutes.ADMIN_LOGIN) {
            navController.navigateToHome()
        }
    }
    val uiState by appViewModel.uiState
    val transferStorage = remember { SharedPreferencesCartStorage(context) }
    var pendingTransfer by remember { mutableStateOf(transferStorage.pendingOrder()) }
    fun resumeTransfer(request: OrderRequest) {
        appViewModel.prepareOrder(request.expectedTotal, request.items.sumOf { it.quantity },
            request.orderNumber, request.items, request.username)
        navController.navigate(AppRoutes.ORDER_CONFIRMATION) { launchSingleTop = true }
    }
    LaunchedEffect(currentDestination) {
        if (currentDestination?.destination?.route == AppRoutes.ORDER_CONFIRMATION &&
            uiState.pendingOrderNumber.isBlank()) {
            val request = pendingTransfer
            if (request == null) navController.navigateToHome() else resumeTransfer(request)
        }
    }
    var selectedOrderNumber by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedAdminOrder by remember { mutableStateOf<AdminOrder?>(null) }
    val connectivityStatus by connectivityObserver.status.collectAsState(
        initial = if (connectivityObserver.isCurrentlyConnected()) {
            ConnectivityStatus.AVAILABLE
        } else {
            ConnectivityStatus.UNAVAILABLE
        }
    )
    val isConnected = connectivityStatus == ConnectivityStatus.AVAILABLE
    val adminPrefs = remember { context.getSharedPreferences("admin_options", android.content.Context.MODE_PRIVATE) }
    val inAdmin = currentDestination?.destination?.route?.startsWith("admin_") == true && adminSession != null
    var adminList by remember(adminSession) { mutableStateOf<AdminOrdersUiState>(AdminOrdersUiState.Loading) }
    var refresh by remember { mutableStateOf(0) }
    val arrivals = remember(adminSession) { OrderArrivalTracker() }
    LaunchedEffect(inAdmin, adminSession, refresh, isConnected) {
        if (!inAdmin) return@LaunchedEffect
        if (!isConnected) {
            adminList = AdminOrdersUiState.Error
            return@LaunchedEffect
        }
        while (isActive) {
            adminOrdersRepository.getOrders().fold(
                onSuccess = { orders ->
                    adminList = AdminOrdersUiState.Loaded(orders.distinctBy { it.orderNumber }.sortedForDisplay())
                    val selected = selectedAdminOrder?.orderNumber
                    if (selected != null) orders.firstOrNull { it.orderNumber == selected }?.let { selectedAdminOrder = it }
                    if (arrivals.hasNewOrders(orders) && adminPrefs.getBoolean("sound", true)) {
                        runCatching {
                            val uri = android.provider.Settings.System.DEFAULT_NOTIFICATION_URI
                            android.media.RingtoneManager.getRingtone(context, uri)?.play()
                        }
                    }
                },
                onFailure = { adminList = AdminOrdersUiState.Error }
            )
            delay(ADMIN_POLL_INTERVAL_MILLIS)
        }
    }
    var menu by remember { mutableStateOf(ProductCatalog.fallback) }
    var staleMenu by remember { mutableStateOf(true) }
    var menuReload by remember { mutableStateOf(0) }
    val productRepository = remember(menu) { LocalProductRepository(menu) }
    LaunchedEffect(currentDestination, isConnected, menuReload) {
        if (currentDestination?.destination?.route !in setOf(AppRoutes.HOME, AppRoutes.ADMIN_PANEL) || !isConnected) return@LaunchedEffect
        while (isActive) {
            orderRepository.getMenu().onSuccess {
                if (it.revision >= menu.revision) menu = it
                staleMenu = false
            }.onFailure { staleMenu = true }
            delay(60_000L)
        }
    }
    val checkoutRecoveryPreferences = remember {
        context.getSharedPreferences("checkout_recovery", android.content.Context.MODE_PRIVATE)
    }
    val checkoutCartSnapshotStorage = remember {
        SharedPreferencesCartStorage(
            context = context,
            preferencesName = "checkout_recovery",
            cartKey = "paid_cart_items"
        )
    }
    val paymentReturnCoordinator = remember(paymentReturnStatusRepository) {
        PaymentReturnCoordinator(paymentReturnStatusRepository)
    }

    LaunchedEffect(navController, openOrderHistoryEvents) {
        openOrderHistoryEvents.collect {
            navController.navigate(AppRoutes.ORDER_HISTORY) {
                launchSingleTop = true
            }
        }
    }

    LaunchedEffect(navController, paymentReturnEvents) {
        paymentReturnEvents.collect { request ->
            val orderNumber = correlatePaymentReturnOrder(
                requestedOrderNumber = request.orderNumber,
                recoveryOrderNumber = checkoutRecoveryPreferences.getString("webpay_order_number", "").orEmpty()
            ).getOrElse {
                Toast.makeText(context, it.message, Toast.LENGTH_LONG).show()
                return@collect
            }
            paymentReturnCoordinator.resolve(orderNumber).fold(
                onSuccess = { resolution ->
                    OrderHistoryManager.updateStatus(orderNumber, resolution.update)
                    when (resolution.outcome) {
                        PaymentReturnOutcome.CONFIRMED -> {
                            CartManager.removePaidItems(checkoutCartSnapshotStorage.loadItems())
                            checkoutCartSnapshotStorage.clear()
                            checkoutRecoveryPreferences.edit()
                                .remove("order_number")
                                .remove("webpay_order_number")
                                .apply()
                            appViewModel.clearOrder()
                            selectedOrderNumber = OrderHistoryManager.items.firstOrNull {
                                it.orderNumber == orderNumber
                            }?.orderNumber
                            val destination = if (selectedOrderNumber == null) {
                                AppRoutes.ORDER_HISTORY
                            } else {
                                AppRoutes.ORDER_DETAIL
                            }
                            navController.navigate(destination) {
                                popUpTo(navController.graph.startDestinationId) { inclusive = true }
                                launchSingleTop = true
                            }
                            Toast.makeText(context, "Pago confirmado", Toast.LENGTH_LONG).show()
                        }
                        PaymentReturnOutcome.PENDING -> Toast.makeText(
                            context,
                            "El pago sigue pendiente. Puedes volver a verificar su estado.",
                            Toast.LENGTH_LONG
                        ).show()
                        PaymentReturnOutcome.CANCELLED -> Toast.makeText(
                            context,
                            "El pago fue cancelado. Puedes realizar un nuevo intento.",
                            Toast.LENGTH_LONG
                        ).show()
                        PaymentReturnOutcome.FAILED -> Toast.makeText(
                            context,
                            "El pago no pudo completarse. Puedes realizar un nuevo intento.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                },
                onFailure = {
                    Toast.makeText(
                        context,
                        "No fue posible verificar el pago. Intenta nuevamente.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            )
        }
    }

    NavHost(navController = navController, startDestination = AppRoutes.SPLASH) {
        composable(AppRoutes.SPLASH) {
            SplashScreen(navController)
        }
        composable(AppRoutes.HOME) {
            HomeScreen(
                isConnected = isConnected,
                products = productRepository.getProducts(),
                staleMenu = staleMenu,
                menu = menu,
                cartItemCount = CartManager.items.sumOf { it.quantity },
                pendingOrder = pendingTransfer?.orderNumber,
                onCartClick = {
                    pendingTransfer?.let { resumeTransfer(it) } ?: navController.navigate(AppRoutes.CART)
                },
                onOrderHistoryClick = {
                    navController.navigate(AppRoutes.ORDER_HISTORY) {
                        launchSingleTop = true
                    }
                },
                onAdminAccessRequest = {
                    navController.navigate(AppRoutes.ADMIN_LOGIN) {
                        launchSingleTop = true
                    }
                },
                onProductClick = { product ->
                    if (CartManager.items.size >= 100) {
                        Toast.makeText(context, "El carrito ya tiene 100 líneas. Revisa tu pedido.", Toast.LENGTH_LONG).show()
                    } else if (productRepository.isCustomizable(product.name)) {
                        appViewModel.startNewCustomization(product)
                        navController.navigate(AppRoutes.customize(product.id))
                    } else {
                        CartManager.addProduct(product)
                    }
                }
            )
        }
        composable(AppRoutes.ADMIN_LOGIN) {
            AdminLoginScreen(
                installationId = adminInstallationId,
                signIn = adminOrdersRepository::signIn,
                onAccessGranted = {
                    navController.navigate(AppRoutes.ADMIN_PANEL) {
                        popUpTo(AppRoutes.ADMIN_LOGIN) { inclusive = true }
                        launchSingleTop = true
                    }
                },
                onCancel = { navController.navigateToHome() }
            )
        }
        composable(AppRoutes.ADMIN_PANEL) {
            AdminDashboardScreen(
                ordersRepository = adminOrdersRepository,
                orderState = adminList,
                menu = if (staleMenu || !isConnected) null else menu,
                onMenuChange = { updated ->
                    adminOrdersRepository.updateMenu(updated).onSuccess {
                        menu = it
                        menuReload++
                    }
                        .onFailure { menuReload++ }
                },
                onOpen = { navController.navigate(it) },
                onOrdersClick = { navController.navigate(AppRoutes.ADMIN_ORDERS) },
                onCashClick = { navController.navigate(AppRoutes.ADMIN_CASH) },
                onExit = {
                    scope.launch { adminOrdersRepository.signOut() }
                    navController.navigateToHome()
                }
            )
        }
        composable(AppRoutes.ADMIN_SETTINGS) {
            SettingsScreen(adminOrdersRepository, adminInstallationId, adminPrefs, orderRepository::getMenu) {
                navController.popBackStack()
            }
        }
        composable(AppRoutes.ADMIN_PRODUCTS) {
            ProductsScreen(orderRepository::getMenu, adminOrdersRepository::updateMenu,
                loadSold = { adminOrdersRepository.getReport("day", 0).map { it.products } }
            ) { navController.popBackStack() }
        }
        composable(AppRoutes.ADMIN_CASH) {
            AdminCashScreen(adminOrdersRepository, onBack = { navController.popBackStack() },
                onClose = { navController.navigate(AppRoutes.ADMIN_CLOSE) })
        }
        composable(AppRoutes.ADMIN_CLOSE) {
            SalesScreen(adminOrdersRepository, SalesView.CLOSE) { navController.popBackStack() }
        }
        composable(AppRoutes.ADMIN_SALES) {
            SalesScreen(adminOrdersRepository, SalesView.SALES) { navController.popBackStack() }
        }
        composable(AppRoutes.ADMIN_REPORTS) {
            SalesScreen(adminOrdersRepository, SalesView.REPORTS) { navController.popBackStack() }
        }
        composable(AppRoutes.ADMIN_ORDERS) {
            AdminOrdersScreen(
                uiState = adminList,
                onRetry = { refresh++ },
                onOrderClick = {
                    selectedAdminOrder = it
                    navController.navigate(AppRoutes.ADMIN_ORDER_DETAIL)
                },
                onBack = { navController.popBackStack() }
            )
        }
        composable(AppRoutes.ADMIN_ORDER_DETAIL) {
            val order = selectedAdminOrder
            if (order == null) {
                navController.popBackStack()
            } else {
                AdminOrderDetailScreen(
                    order = order,
                    ordersRepository = adminOrdersRepository,
                    onOrderUpdated = { updated ->
                        selectedAdminOrder = updated
                        val loaded = adminList as? AdminOrdersUiState.Loaded
                        if (loaded != null) adminList = AdminOrdersUiState.Loaded(
                            loaded.orders.map { if (it.orderNumber == updated.orderNumber) updated else it }.sortedForDisplay()
                        )
                        refresh++
                    },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable(AppRoutes.CUSTOMIZE) { backStackEntry ->
            val productId = backStackEntry.arguments?.getString("productId")?.toIntOrNull()
            val product = productRepository.getProductById(productId)
            val customizationConfig = product?.let { productRepository.getCustomizationConfig(it.name) }
            if (product == null || customizationConfig == null) {
                navController.popBackStack()
            } else {
                CustomizedProductScreen(
                    menu = menu,
                    product = product,
                    config = customizationConfig,
                    initialCustomization = null,
                    initialQuantity = 0,
                    isEditing = false,
                    proteinOptions = productRepository.getProteinOptions(),
                    baseOptions = productRepository.getBaseOptions(),
                    vegetableOptions = productRepository.getVegetableOptions(),
                    hasIncludedRemovableBases = productRepository.hasIncludedRemovableBases(product.name),
                    backgroundRes = product.customizationBackgroundRes(),
                    onFinishSelection = { customization, quantity ->
                        appViewModel.setPendingCustomization(product, customization, quantity, null)
                        navController.navigate(AppRoutes.CUSTOMIZED_SUMMARY)
                    },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable(AppRoutes.CUSTOMIZE_EDIT) { backStackEntry ->
            val productId = backStackEntry.arguments?.getString("productId")?.toIntOrNull()
            val editIndex = backStackEntry.arguments?.getString("editIndex")?.toIntOrNull()
            val product = productRepository.getProductById(productId)
            val cartItem = editIndex?.let { idx -> CartManager.items.getOrNull(idx) }
            val customizationConfig = product?.let { productRepository.getCustomizationConfig(it.name) }
            if (product == null || cartItem?.customization == null || customizationConfig == null) {
                navController.popBackStack()
            } else {
                CustomizedProductScreen(
                    menu = menu,
                    product = product,
                    config = customizationConfig,
                    initialCustomization = cartItem.customization,
                    initialQuantity = cartItem.quantity,
                    isEditing = true,
                    proteinOptions = productRepository.getProteinOptions(),
                    baseOptions = productRepository.getBaseOptions(),
                    vegetableOptions = productRepository.getVegetableOptions(),
                    hasIncludedRemovableBases = productRepository.hasIncludedRemovableBases(product.name),
                    backgroundRes = product.customizationBackgroundRes(),
                    onFinishSelection = { customization, quantity ->
                        appViewModel.setPendingCustomization(product, customization, quantity, editIndex)
                        navController.navigate(AppRoutes.CUSTOMIZED_SUMMARY)
                    },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable(AppRoutes.CUSTOMIZED_SUMMARY) {
            val customization = uiState.pendingCustomization
            val product = uiState.pendingProduct
            val editIndex = uiState.pendingEditIndex
            val quantity = uiState.pendingQuantity
            if (customization == null || product == null) {
                navController.navigateToHome()
            } else {
                val saveAction = {
                    val fixedIngredients = productRepository.getFixedIngredients(product, customization)
                    if (editIndex == null) {
                        CartManager.addCustomizedProduct(product, customization, quantity, fixedIngredients)
                    } else {
                        CartManager.updateCustomizedProduct(editIndex, product, customization, quantity, fixedIngredients)
                    }
                }
                CustomizedProductSummaryScreen(
                    product = product,
                    config = productRepository.getCustomizationConfig(product.name) ?: ProductCustomizationConfig(),
                    customization = customization,
                    quantity = quantity,
                    isEditing = editIndex != null,
                    fixedIngredients = productRepository.getFixedIngredients(product, customization),
                    hasIncludedRemovableBases = productRepository.hasIncludedRemovableBases(product.name),
                    onSaveAndGoToCart = {
                        saveAction()
                        navController.navigate(AppRoutes.CART) {
                            popUpTo(AppRoutes.CUSTOMIZED_SUMMARY) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                    onSaveAndContinueShopping = {
                        saveAction()
                        navController.navigateToHome()
                        appViewModel.clearPendingSelection()
                    }
                )
            }
        }
        composable(AppRoutes.CART) {
            CartScreen(
                isConnected = isConnected,
                cartItems = CartManager.items,
                total = CartManager.total(),
                onBack = { navController.popBackStack() },
                onEditItem = { index, item ->
                    val product = productRepository.getProductById(item.productId)
                    val customization = item.customization
                    if (product != null && customization != null) {
                        appViewModel.startEditingCustomization(index, product, customization, item.quantity)
                        navController.navigate(AppRoutes.customizeEdit(item.productId, index))
                    }
                },
                onRemoveItem = { index ->
                    CartManager.removeItem(index)
                },
                onCheckout = checkout@{ username ->
                    pendingTransfer?.let { resumeTransfer(it); return@checkout }
                    val items = CartManager.items.toList()
                    val total = items.sumOf { it.unitPrice * it.quantity }
                    val itemCount = items.sumOf { it.quantity }
                    val orderNumber = generateOrderNumber()
                    appViewModel.prepareOrder(total, itemCount, orderNumber, items, username)
                    navController.navigate(AppRoutes.ORDER_CONFIRMATION) {
                        launchSingleTop = true
                    }
                }
            )
        }
        composable(AppRoutes.ORDER_CONFIRMATION) {
            OrderConfirmationScreen(
                isConnected = isConnected,
                isConnectionAvailable = {
                    connectivityObserver.isCurrentlyConnected()
                },
                totalPaid = uiState.pendingOrderTotal,
                totalProducts = uiState.pendingOrderItemCount,
                waitMinutes = menu.waitMinutes,
                orderNumber = uiState.pendingOrderNumber,
                username = uiState.pendingOrderUsername,
                hasPendingSubmission = pendingTransfer != null,
                onExit = { navController.navigateToHome() },
                submitOrder = {
                    runCatching {
                        val pending = uiState
                        val request = pendingTransfer ?: OrderRequest(
                            orderNumber = pending.pendingOrderNumber,
                            items = pending.pendingOrderItems,
                            expectedTotal = pending.pendingOrderTotal,
                            username = pending.pendingOrderUsername,
                            fcmToken = if (BuildConfig.FIREBASE_PUSH_ENABLED) {
                                kotlinx.coroutines.withTimeoutOrNull(5_000L) { fcmTokenProvider.getToken().getOrNull() }
                            } else {
                                null
                            }
                        )
                        if (pendingTransfer == null) {
                            transferStorage.savePendingOrder(request)
                            pendingTransfer = request
                        }
                        val receipt = orderRepository.sendOrder(request).getOrElse { failure ->
                            if (failure is TransferPriceChanged || failure is TransferOrderNotSaved) {
                                transferStorage.discardPendingOrder()
                                pendingTransfer = null
                            }
                            if (failure is TransferPriceChanged) {
                                val updated = CartManager.requote(request.items, failure.unitPrices, failure.amount, failure.menu)
                                failure.menu?.let { menu = it }
                                appViewModel.prepareOrder(failure.amount, updated.sumOf { it.quantity }, request.orderNumber, updated, request.username)
                            }
                            throw failure
                        }
                        OrderHistoryManager.add(
                            OrderHistoryItem(
                                orderNumber = request.orderNumber,
                                productsSummary = receipt.products,
                                quantityTotal = receipt.quantity,
                                totalPaid = receipt.amount,
                                estimatedTimeMinutes = receipt.minutes,
                                username = request.username,
                                createdAt = System.currentTimeMillis(),
                                status = OrderStatus.PENDING_REVIEW,
                                paymentMethod = "transfer",
                                notificationKey = request.notificationKey
                            )
                        )
                        if (BuildConfig.FIREBASE_PUSH_ENABLED) {
                            com.armatuhandroll.data.notification.OrderTokenSync.schedule(context)
                        }
                        val remaining = remainingCartItemsAfterPayment(CartManager.items.toList(), request.items)
                        transferStorage.finishPendingOrder(remaining)
                        pendingTransfer = null
                        CartManager.reload()
                    }
                },
                onOrderSaved = {
                    selectedOrderNumber = uiState.pendingOrderNumber
                    appViewModel.clearOrder()
                    navController.navigate(AppRoutes.ORDER_HISTORY) {
                        popUpTo(AppRoutes.HOME) { inclusive = false }
                        launchSingleTop = true
                    }
                    navController.navigate(AppRoutes.ORDER_DETAIL) { launchSingleTop = true }
                }
            )
        }
        composable(AppRoutes.ORDER_HISTORY) {
            val activeOrderNumbers = OrderHistoryManager.items
                .filter { it.needsStatusRefresh }
                .map { it.orderNumber }

            LaunchedEffect(isConnected, activeOrderNumbers) {
                while (isActive && isConnected && activeOrderNumbers.isNotEmpty()) {
                    for (batch in activeOrderNumbers.chunked(50)) {
                        orderStatusRepository.getStatuses(batch).onSuccess { updates ->
                            for ((number, update) in updates) {
                                val previous = OrderHistoryManager.items.firstOrNull { it.orderNumber == number }
                                if (previous != null && (previous.status !in FINAL_ORDER_STATES || previous.status == update.status) &&
                                    OrderHistoryManager.updateStatus(number, update) && previous.status != update.status
                                ) {
                                    orderStatusNotifier.notifyStatusChange(number, update.status, update.rejectionReason)
                                }
                            }
                        }
                    }
                    delay(30_000L)
                }
            }

            OrderHistoryScreen(
                isConnected = isConnected,
                orders = OrderHistoryManager.items,
                onBack = { navController.popBackStack() },
                onClearHistory = { OrderHistoryManager.clearCompleted() },
                onOrderClick = { order ->
                    selectedOrderNumber = order.orderNumber
                    navController.navigate(AppRoutes.ORDER_DETAIL)
                }
            )
        }
        composable(AppRoutes.ORDER_DETAIL) {
            val order = OrderHistoryManager.items.firstOrNull { it.orderNumber == selectedOrderNumber }
            if (order == null) {
                navController.popBackStack()
            } else {
                val needsRefresh = order.needsStatusRefresh
                LaunchedEffect(order.orderNumber, isConnected, needsRefresh) {
                    while (isActive && isConnected && needsRefresh) {
                        if (isConnected) {
                            val result = try {
                                orderStatusRepository.getStatus(order.orderNumber)
                            } catch (exception: Exception) {
                                Result.failure(exception)
                            }

                            result.onSuccess { update ->
                                val previous = OrderHistoryManager.items.firstOrNull { it.orderNumber == order.orderNumber }
                                if (previous != null && (previous.status !in FINAL_ORDER_STATES || previous.status == update.status) &&
                                    OrderHistoryManager.updateStatus(order.orderNumber, update) && previous.status != update.status
                                ) {
                                    orderStatusNotifier.notifyStatusChange(
                                        orderNumber = order.orderNumber,
                                        newStatus = update.status,
                                        rejectionReason = update.rejectionReason
                                    )
                                }
                            }
                        }

                        delay(30_000L)
                    }
                }

                OrderDetailScreen(
                    isConnected = isConnected,
                    order = order,
                    loadTransferDetails = orderRepository::getTransferDetails,
                    onTransferProofSent = { OrderHistoryManager.markTransferProofSent(order.orderNumber) },
                    onBack = { navController.popBackStack() }
                )
            }
        }
    }
}


private fun NavHostController.navigateToHome() {
    navigate(AppRoutes.HOME) {
        popUpTo(AppRoutes.HOME) {
            inclusive = false
        }
        launchSingleTop = true
    }
}

private val FINAL_ORDER_STATES = setOf(OrderStatus.DELIVERED, OrderStatus.REJECTED, OrderStatus.CANCELLED)
