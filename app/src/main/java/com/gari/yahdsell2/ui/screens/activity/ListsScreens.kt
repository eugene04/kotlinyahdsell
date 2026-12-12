package com.gari.yahdsell2.ui.screens.activity

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.gari.yahdsell2.data.DeepLinks
import com.gari.yahdsell2.data.Session
import com.gari.yahdsell2.shared.api.YahdApi
import com.gari.yahdsell2.shared.model.AppNotification
import com.gari.yahdsell2.shared.model.ListingAnalytics
import com.gari.yahdsell2.shared.model.Product
import com.gari.yahdsell2.shared.model.SavedSearch
import com.gari.yahdsell2.shared.model.SearchCriteria
import com.gari.yahdsell2.ui.BaseViewModel
import com.gari.yahdsell2.ui.Format
import com.gari.yahdsell2.ui.components.EmptyState
import com.gari.yahdsell2.ui.components.LoadingBox
import com.gari.yahdsell2.ui.components.MessagesEffect
import com.gari.yahdsell2.ui.components.ProductGrid
import com.gari.yahdsell2.ui.components.ScreenScaffold
import com.gari.yahdsell2.ui.components.statusLabel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject

/** A list loaded from the server, shared by the simple screens below. */
data class ListState<T>(val items: List<T> = emptyList(), val loading: Boolean = true)

// ---------- Notifications ----------

@HiltViewModel
class NotificationsViewModel @Inject constructor(
    private val api: YahdApi,
    private val session: Session,
    private val deepLinks: DeepLinks
) : BaseViewModel() {
    private val _state = MutableStateFlow(ListState<AppNotification>())
    val state: StateFlow<ListState<AppNotification>> = _state.asStateFlow()

    init { load() }

    fun load() = launchSafely(finally = { _state.update { it.copy(loading = false) } }) {
        _state.update { it.copy(items = api.notifications()) }
    }

    fun open(n: AppNotification) {
        if (!n.isRead) launchSafely(onError = {}) {
            api.markNotificationRead(n.id)
            _state.update { s -> s.copy(items = s.items.map { if (it.id == n.id) it.copy(isRead = true) else it }) }
            session.refreshCounts()
        }
        val d = n.data
        val target = when {
            d["chatId"] != null -> DeepLinks.Target.Chat(d["chatId"]!!)
            n.type == "swap" -> DeepLinks.Target.Swaps
            n.type == "offer" && d["productId"] == null -> DeepLinks.Target.Offers
            d["productId"] != null -> DeepLinks.Target.Product(d["productId"]!!)
            d["userId"] != null -> DeepLinks.Target.User(d["userId"]!!)
            else -> null
        }
        target?.let(deepLinks::open)
    }

    fun markAllRead() = launchSafely {
        api.markAllNotificationsRead()
        _state.update { s -> s.copy(items = s.items.map { it.copy(isRead = true) }) }
        session.refreshCounts()
    }

    fun clear() = launchSafely {
        api.clearNotifications()
        _state.update { it.copy(items = emptyList()) }
        session.refreshCounts()
    }
}

@Composable
fun NotificationsScreen(onBack: () -> Unit, viewModel: NotificationsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessagesEffect(viewModel.messages, snackbar)
    ScreenScaffold(
        title = "Notifications", onBack = onBack, snackbar = snackbar,
        actions = {
            if (state.items.isNotEmpty()) {
                TextButton(onClick = viewModel::markAllRead) { Text("Mark all read") }
                IconButton(onClick = viewModel::clear) { Icon(Icons.Filled.Delete, "Clear all") }
            }
        }
    ) { padding ->
        when {
            state.loading -> LoadingBox(Modifier.padding(padding).fillMaxSize())
            state.items.isEmpty() -> EmptyState("You're all caught up", "Offers, bids, swaps and matches show up here.", icon = Icons.Filled.Notifications, modifier = Modifier.padding(padding).fillMaxSize())
            else -> LazyColumn(Modifier.padding(padding).fillMaxSize()) {
                items(state.items, key = { it.id }) { n ->
                    ListItem(
                        headlineContent = { Text(n.title, fontWeight = if (n.isRead) FontWeight.Normal else FontWeight.Bold) },
                        supportingContent = { Text(n.body) },
                        trailingContent = { Text(Format.timeAgo(n.createdAt), style = MaterialTheme.typography.labelSmall) },
                        leadingContent = {
                            Icon(Icons.Filled.Notifications, null, tint = if (n.isRead) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary)
                        },
                        modifier = Modifier.clickable { viewModel.open(n) }
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

// ---------- Wishlist ----------

@HiltViewModel
class WishlistViewModel @Inject constructor(private val api: YahdApi) : BaseViewModel() {
    private val _state = MutableStateFlow(ListState<Product>())
    val state: StateFlow<ListState<Product>> = _state.asStateFlow()

    fun load() = launchSafely(finally = { _state.update { it.copy(loading = false) } }) {
        _state.update { it.copy(items = api.wishlist()) }
    }

    fun remove(p: Product) = launchSafely {
        api.removeFromWishlist(p.id)
        _state.update { s -> s.copy(items = s.items.filter { it.id != p.id }) }
    }
}

@Composable
fun WishlistScreen(onBack: () -> Unit, onProduct: (String) -> Unit, viewModel: WishlistViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessagesEffect(viewModel.messages, snackbar)
    androidx.compose.runtime.LaunchedEffect(Unit) { viewModel.load() }
    ScreenScaffold(title = "Wishlist", onBack = onBack, snackbar = snackbar) { padding ->
        when {
            state.loading -> LoadingBox(Modifier.padding(padding).fillMaxSize())
            state.items.isEmpty() -> EmptyState("Nothing saved yet", "Tap the heart on a listing to keep it here.", icon = Icons.Filled.Favorite, modifier = Modifier.padding(padding).fillMaxSize())
            else -> ProductGrid(state.items, onClick = { onProduct(it.id) }, modifier = Modifier.padding(padding).fillMaxSize(), onToggleWishlist = viewModel::remove)
        }
    }
}

// ---------- Saved searches ----------

@HiltViewModel
class SavedSearchesViewModel @Inject constructor(private val api: YahdApi) : BaseViewModel() {
    private val _state = MutableStateFlow(ListState<SavedSearch>())
    val state: StateFlow<ListState<SavedSearch>> = _state.asStateFlow()

    init { load() }

    fun load() = launchSafely(finally = { _state.update { it.copy(loading = false) } }) {
        _state.update { it.copy(items = api.savedSearches()) }
    }

    fun delete(s: SavedSearch) = launchSafely {
        api.deleteSavedSearch(s.id)
        _state.update { st -> st.copy(items = st.items.filter { it.id != s.id }) }
    }
}

fun describe(c: SearchCriteria): String = buildList {
    c.query?.takeIf { it.isNotBlank() }?.let { add("“$it”") }
    c.category?.let { add(it) }
    c.condition?.let { add(it) }
    when {
        c.minPriceCents != null && c.maxPriceCents != null -> add("${Format.money(c.minPriceCents!!)} to ${Format.money(c.maxPriceCents!!)}")
        c.maxPriceCents != null -> add("under ${Format.money(c.maxPriceCents!!)}")
        c.minPriceCents != null -> add("over ${Format.money(c.minPriceCents!!)}")
    }
}.joinToString(" · ").ifEmpty { "Everything" }

@Composable
fun SavedSearchesScreen(onBack: () -> Unit, onRun: (SearchCriteria) -> Unit, viewModel: SavedSearchesViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessagesEffect(viewModel.messages, snackbar)
    ScreenScaffold(title = "Saved searches", onBack = onBack, snackbar = snackbar) { padding ->
        when {
            state.loading -> LoadingBox(Modifier.padding(padding).fillMaxSize())
            state.items.isEmpty() -> EmptyState(
                "No saved searches", "Search for something on the home screen and tap Save search. We'll tell you when new matches are listed.",
                icon = Icons.Filled.Bookmark, modifier = Modifier.padding(padding).fillMaxSize()
            )
            else -> LazyColumn(Modifier.padding(padding).fillMaxSize()) {
                items(state.items, key = { it.id }) { s ->
                    ListItem(
                        headlineContent = { Text(describe(s.criteria)) },
                        supportingContent = { Text("Saved ${Format.timeAgo(s.createdAt)}") },
                        trailingContent = { IconButton(onClick = { viewModel.delete(s) }) { Icon(Icons.Filled.Delete, "Delete") } },
                        modifier = Modifier.clickable { onRun(s.criteria) }
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

// ---------- Analytics ----------

@HiltViewModel
class AnalyticsViewModel @Inject constructor(private val api: YahdApi) : BaseViewModel() {
    private val _state = MutableStateFlow(ListState<ListingAnalytics>())
    val state: StateFlow<ListState<ListingAnalytics>> = _state.asStateFlow()

    init {
        launchSafely(finally = { _state.update { it.copy(loading = false) } }) { _state.update { it.copy(items = api.myAnalytics()) } }
    }
}

@Composable
fun AnalyticsScreen(onBack: () -> Unit, onProduct: (String) -> Unit, viewModel: AnalyticsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ScreenScaffold(title = "Listing stats", onBack = onBack) { padding ->
        when {
            state.loading -> LoadingBox(Modifier.padding(padding).fillMaxSize())
            state.items.isEmpty() -> EmptyState("No listings yet", "Stats for your listings show up here.", icon = Icons.Filled.BarChart, modifier = Modifier.padding(padding).fillMaxSize())
            else -> LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    val views = state.items.sumOf { it.viewCount }
                    val offers = state.items.sumOf { it.offerCount }
                    val chats = state.items.sumOf { it.chatCount }
                    Text("$views views · $offers offers · $chats chats in total", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 4.dp))
                }
                items(state.items, key = { it.productId }) { a ->
                    Card(Modifier.fillMaxWidth().clickable { onProduct(a.productId) }) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            AsyncImage(a.imageUrl, null, contentScale = ContentScale.Crop, modifier = Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(a.name, style = MaterialTheme.typography.titleSmall)
                                Text("${a.viewCount} views · ${a.wishlistCount} saved · ${a.offerCount} offers · ${a.chatCount} chats", style = MaterialTheme.typography.bodySmall)
                                Text(statusLabel(a.status) ?: "Active", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        }
    }
}
