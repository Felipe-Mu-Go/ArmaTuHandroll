package com.armatuhandroll.ui.screens.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.armatuhandroll.domain.model.Product
import com.armatuhandroll.ui.AnimatedBrandTitle
import com.armatuhandroll.ui.AppBackground
import com.armatuhandroll.ui.components.IngredientGlassCard
import com.armatuhandroll.ui.components.ConnectivityBanner
import com.armatuhandroll.ui.components.ProductCard

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HomeScreen(
    isConnected: Boolean,
    products: List<Product>,
    staleMenu: Boolean,
    menu: com.armatuhandroll.data.local.ProductCatalog,
    cartItemCount: Int,
    pendingOrder: String?,
    onCartClick: () -> Unit,
    onOrderHistoryClick: () -> Unit,
    onAdminAccessRequest: () -> Unit,
    onProductClick: (Product) -> Unit
) {

    AppBackground {
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = Color.White,
            topBar = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IngredientGlassCard(
                        modifier = Modifier
                            .weight(1f)
                            .combinedClickable(
                                onClick = {},
                                onLongClick = onAdminAccessRequest
                            ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        AnimatedBrandTitle(
                            textSize = 18.sp,
                            logoSize = 24.dp
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    TextButton(
                        onClick = onOrderHistoryClick,
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Text(
                            text = "Mis pedidos",
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Box(modifier = Modifier.size(48.dp)) {
                        IngredientGlassCard(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            IconButton(onClick = onCartClick) {
                                Icon(Icons.Default.ShoppingCart, contentDescription = "Abrir carrito")
                            }
                        }
                        if (cartItemCount > 0) Badge(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 4.dp, end = 4.dp)
                        ) {
                            Text(text = cartItemCount.toString())
                        }
                    }
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                ConnectivityBanner(isConnected = isConnected)
                LazyColumn(
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        if (!staleMenu && isConnected) {
                            val message = when {
                                !menu.open -> "Local cerrado · puedes consultar tus pedidos"
                                menu.waitMinutes > 0 -> "Atendiendo · ${menu.waitMinutes} min de espera más la preparación"
                                else -> "Recibimos pedidos"
                            }
                            Text(message, color = if (menu.open) Color(0xFFA7E3B1) else Color(0xFFFFCF86),
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                            if (menu.start.isNotBlank()) Text("Horario de ${menu.start} a ${menu.end}", Modifier.padding(horizontal = 16.dp))
                        }
                        if (staleMenu) Text("Menú guardado · verificaremos el precio al confirmar", Modifier.padding(horizontal = 16.dp))
                        if (pendingOrder != null) {
                            Button(onClick = onCartClick, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                                Text("Retomar pedido $pendingOrder")
                            }
                        }
                        Text(
                            text = "Nuestro menú",
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                        )
                    }
                    items(products, key = { it.id }) { product ->
                        Box(Modifier.padding(horizontal = 16.dp)) {
                            ProductCard(
                                product = product,
                                available = product.id !in menu.disabledProducts,
                                open = menu.open || staleMenu,
                                onAdd = { onProductClick(product) }
                            )
                        }
                    }
                }
            }
        }
    }
}
