package com.gari.yahdsell2.ui.screens.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gari.yahdsell2.shared.model.Catalog
import com.gari.yahdsell2.shared.model.Product
import com.gari.yahdsell2.shared.model.SortOption
import com.gari.yahdsell2.ui.Format
import com.gari.yahdsell2.ui.components.EmptyState
import com.gari.yahdsell2.ui.components.ErrorState
import com.gari.yahdsell2.ui.components.LoadingBox
import com.gari.yahdsell2.ui.components.MessagesEffect
import com.gari.yahdsell2.ui.components.ProductGrid

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowseScreen(
    isHome: Boolean,
    signedIn: Boolean,
    unreadNotifications: Int,
    onProduct: (Product) -> Unit,
    onNotifications: () -> Unit,
    onAssistant: () -> Unit,
    onSell: () -> Unit,
    onSignIn: () -> Unit,
    onBack: () -> Unit = {},
    viewModel: BrowseViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessagesEffect(viewModel.messages, snackbar)
    // Reload when coming back to this screen, so a just-listed item shows up.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onScreenShown() }
    val focus = LocalFocusManager.current
    var showFilters by rememberSaveable { mutableStateOf(false) }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) viewModel.searchByPhoto(uri)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (isHome) "YahdSell" else "Search results") },
                navigationIcon = {
                    if (!isHome) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    IconButton(onClick = onAssistant) { Icon(Icons.Filled.SmartToy, "Ask the assistant") }
                    if (isHome) {
                        IconButton(onClick = { if (signedIn) onNotifications() else onSignIn() }) {
                            BadgedBox(badge = { if (unreadNotifications > 0) Badge { Text(if (unreadNotifications > 99) "99+" else "$unreadNotifications") } }) {
                                Icon(Icons.Filled.Notifications, "Notifications")
                            }
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            if (isHome) ExtendedFloatingActionButton(
                onClick = { if (signedIn) onSell() else onSignIn() },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("Sell") }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            OutlinedTextField(
                value = state.queryText,
                onValueChange = viewModel::onQueryText,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                placeholder = { Text("Try \"phones under 200\"") },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = {
                    Row {
                        if (state.queryText.isNotEmpty()) IconButton(onClick = viewModel::clearQuery) { Icon(Icons.Filled.Close, "Clear") }
                        if (state.visualSearching) {
                            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
                        } else {
                            IconButton(onClick = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                                Icon(Icons.Filled.PhotoCamera, "Search with a photo")
                            }
                        }
                    }
                },
                singleLine = true,
                shape = MaterialTheme.shapes.extraLarge,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus(); viewModel.submitSearch() })
            )
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    FilterChip(
                        selected = state.hasFilters || state.sort != SortOption.NEWEST,
                        onClick = { showFilters = true },
                        label = { Text("Filters") },
                        leadingIcon = { Icon(Icons.Filled.Tune, null, Modifier.size(18.dp)) }
                    )
                }
                item {
                    FilterChip(selected = state.criteria.category == null, onClick = { viewModel.setCategory(null) }, label = { Text("All") })
                }
                items(Catalog.categories) { c ->
                    val count = state.categoryCounts[c]
                    FilterChip(
                        selected = state.criteria.category == c,
                        onClick = { viewModel.setCategory(if (state.criteria.category == c) null else c) },
                        label = { Text(if (count != null && count > 0) "$c ($count)" else c) }
                    )
                }
            }
            if (!state.criteria.isEmpty) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "${state.total} result${if (state.total == 1) "" else "s"}",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    if (signedIn) TextButton(onClick = viewModel::saveSearch) {
                        Icon(Icons.Filled.BookmarkAdd, null, Modifier.size(18.dp)); Spacer(Modifier.size(4.dp)); Text("Save search")
                    }
                    TextButton(onClick = viewModel::clearAll) { Text("Clear") }
                }
            }
            PullToRefreshBox(isRefreshing = state.refreshing, onRefresh = viewModel::refresh, modifier = Modifier.weight(1f)) {
                when {
                    state.loading -> LoadingBox()
                    state.error != null && state.items.isEmpty() -> ErrorState(state.error!!, viewModel::load)
                    state.items.isEmpty() -> EmptyState(
                        if (state.criteria.isEmpty) "Nothing listed yet" else "No matches",
                        if (state.criteria.isEmpty) "Be the first to list something." else "Try fewer words or clear the filters.",
                        icon = Icons.Filled.SearchOff,
                        actionLabel = if (state.criteria.isEmpty) null else "Clear filters",
                        onAction = if (state.criteria.isEmpty) null else viewModel::clearAll
                    )
                    else -> ProductGrid(
                        products = state.items,
                        onClick = onProduct,
                        modifier = Modifier.fillMaxSize(),
                        onToggleWishlist = { p -> if (signedIn) viewModel.toggleWishlist(p) else onSignIn() },
                        canLoadMore = state.canLoadMore,
                        loadingMore = state.loadingMore,
                        onLoadMore = viewModel::loadMore,
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 88.dp)
                    )
                }
            }
        }
    }

    if (showFilters) {
        FilterSheet(
            condition = state.criteria.condition,
            minCents = state.criteria.minPriceCents,
            maxCents = state.criteria.maxPriceCents,
            sort = state.sort,
            canSortByDistance = state.near != null,
            onApply = { c, min, max, sort -> viewModel.applyFilters(c, min, max, sort); showFilters = false },
            onDismiss = { showFilters = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterSheet(
    condition: String?,
    minCents: Long?,
    maxCents: Long?,
    sort: String,
    canSortByDistance: Boolean,
    onApply: (String?, Long?, Long?, String) -> Unit,
    onDismiss: () -> Unit
) {
    var cond by remember { mutableStateOf(condition) }
    var min by remember { mutableStateOf(Format.centsToInput(minCents)) }
    var max by remember { mutableStateOf(Format.centsToInput(maxCents)) }
    var sortBy by remember { mutableStateOf(sort) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Filters", style = MaterialTheme.typography.titleLarge)
            Text("Condition", style = MaterialTheme.typography.titleSmall)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(selected = cond == null, onClick = { cond = null }, label = { Text("Any") }) }
                items(Catalog.conditions) { c -> FilterChip(selected = cond == c, onClick = { cond = c }, label = { Text(c) }) }
            }
            Text("Price", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = min, onValueChange = { min = it.filter { ch -> ch.isDigit() || ch == '.' } },
                    label = { Text("Min") }, prefix = { Text("$") }, singleLine = true, modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                OutlinedTextField(
                    value = max, onValueChange = { max = it.filter { ch -> ch.isDigit() || ch == '.' } },
                    label = { Text("Max") }, prefix = { Text("$") }, singleLine = true, modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
            }
            Text("Sort by", style = MaterialTheme.typography.titleSmall)
            val sorts = buildList {
                add(SortOption.NEWEST to "Newest")
                add(SortOption.PRICE_ASC to "Lowest price")
                add(SortOption.PRICE_DESC to "Highest price")
                if (canSortByDistance) add(SortOption.DISTANCE to "Nearest")
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(sorts) { (key, label) -> FilterChip(selected = sortBy == key, onClick = { sortBy = key }, label = { Text(label) }) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { cond = null; min = ""; max = ""; sortBy = SortOption.NEWEST }, modifier = Modifier.weight(1f)) { Text("Reset") }
                Button(onClick = { onApply(cond, Format.parseCents(min), Format.parseCents(max), sortBy) }, modifier = Modifier.weight(1f)) { Text("Show results") }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
