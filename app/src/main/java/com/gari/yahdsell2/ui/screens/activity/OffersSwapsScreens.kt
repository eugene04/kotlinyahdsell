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
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.gari.yahdsell2.data.Session
import com.gari.yahdsell2.shared.api.YahdApi
import com.gari.yahdsell2.shared.model.Offer
import com.gari.yahdsell2.shared.model.OfferStatus
import com.gari.yahdsell2.shared.model.Swap
import com.gari.yahdsell2.ui.BaseViewModel
import com.gari.yahdsell2.ui.Format
import com.gari.yahdsell2.ui.components.EmptyState
import com.gari.yahdsell2.ui.components.LoadingBox
import com.gari.yahdsell2.ui.components.MessagesEffect
import com.gari.yahdsell2.ui.components.ScreenScaffold
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject

data class OffersState(
    val asSeller: Boolean = true,
    val received: List<Offer> = emptyList(),
    val sent: List<Offer> = emptyList(),
    val loading: Boolean = true,
    val busy: Boolean = false
)

@HiltViewModel
class OffersViewModel @Inject constructor(private val api: YahdApi, private val session: Session) : BaseViewModel() {
    private val _state = MutableStateFlow(OffersState())
    val state: StateFlow<OffersState> = _state.asStateFlow()
    val currency: String get() = session.config.value.currency

    init { load() }

    fun load() = launchSafely(finally = { _state.update { it.copy(loading = false) } }) {
        val received = api.myOffers("seller")
        val sent = api.myOffers("buyer")
        _state.update { it.copy(received = received, sent = sent) }
    }

    fun setTab(asSeller: Boolean) = _state.update { it.copy(asSeller = asSeller) }

    private fun act(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        launchSafely(finally = { _state.update { it.copy(busy = false) } }) { block(); load() }
    }

    fun respond(offer: Offer, accept: Boolean) = act {
        api.respondToOffer(offer.id, accept)
        say(if (accept) "Offer accepted. A chat with the buyer is open." else "Offer declined.")
    }

    fun withdraw(offer: Offer) = act { api.withdrawOffer(offer.id); say("Offer withdrawn.") }
}

@Composable
fun OffersScreen(onBack: () -> Unit, onProduct: (String) -> Unit, viewModel: OffersViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessagesEffect(viewModel.messages, snackbar)
    ScreenScaffold(title = "Offers", onBack = onBack, snackbar = snackbar) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            TabRow(selectedTabIndex = if (state.asSeller) 0 else 1) {
                Tab(selected = state.asSeller, onClick = { viewModel.setTab(true) }, text = { Text("Received") })
                Tab(selected = !state.asSeller, onClick = { viewModel.setTab(false) }, text = { Text("Sent") })
            }
            val list = if (state.asSeller) state.received else state.sent
            when {
                state.loading -> LoadingBox()
                list.isEmpty() -> EmptyState(
                    if (state.asSeller) "No offers yet" else "You haven't made any offers",
                    if (state.asSeller) "Offers on your listings show up here." else "Tap Offer on a listing to suggest a price.",
                    icon = Icons.Filled.LocalOffer
                )
                else -> LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(list, key = { it.id }) { o ->
                        Card(Modifier.fillMaxWidth().clickable { onProduct(o.productId) }) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                AsyncImage(o.productImageUrl, null, contentScale = ContentScale.Crop, modifier = Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)))
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(o.productName, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        (if (state.asSeller) "${o.buyerName} offered " else "You offered ") + Format.money(o.amountCents, viewModel.currency),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    if (o.message.isNotBlank()) Text("“${o.message}”", style = MaterialTheme.typography.bodySmall)
                                    Text("${o.status.replaceFirstChar { it.uppercase() }} · ${Format.timeAgo(o.createdAt)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                            if (o.status == OfferStatus.PENDING) Row(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (state.asSeller) {
                                    TextButton(onClick = { viewModel.respond(o, false) }, enabled = !state.busy) { Text("Decline") }
                                    Button(onClick = { viewModel.respond(o, true) }, enabled = !state.busy) { Text("Accept") }
                                } else {
                                    TextButton(onClick = { viewModel.withdraw(o) }, enabled = !state.busy) { Text("Withdraw") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

data class SwapsState(val swaps: List<Swap> = emptyList(), val loading: Boolean = true, val busy: Boolean = false)

@HiltViewModel
class SwapsViewModel @Inject constructor(private val api: YahdApi, private val session: Session) : BaseViewModel() {
    private val _state = MutableStateFlow(SwapsState())
    val state: StateFlow<SwapsState> = _state.asStateFlow()
    val myId: String? get() = session.user.value?.id
    val currency: String get() = session.config.value.currency

    init { load() }

    fun load() = launchSafely(finally = { _state.update { it.copy(loading = false) } }) {
        _state.update { it.copy(swaps = api.swaps()) }
    }

    fun respond(swap: Swap, accept: Boolean) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        launchSafely(finally = { _state.update { it.copy(busy = false) } }) {
            api.respondToSwap(swap.id, accept)
            say(if (accept) "Swap accepted. Both items are marked as swapped and a chat is open." else "Swap declined.")
            load()
        }
    }
}

@Composable
fun SwapsScreen(onBack: () -> Unit, onProduct: (String) -> Unit, viewModel: SwapsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessagesEffect(viewModel.messages, snackbar)
    ScreenScaffold(title = "Swaps", onBack = onBack, snackbar = snackbar) { padding ->
        when {
            state.loading -> LoadingBox(Modifier.padding(padding).fillMaxSize())
            state.swaps.isEmpty() -> EmptyState(
                "No swaps yet", "Tap Swap on a listing to offer one of your items in exchange.",
                icon = Icons.Filled.SwapHoriz, modifier = Modifier.padding(padding).fillMaxSize()
            )
            else -> LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.swaps, key = { it.id }) { s ->
                    val incoming = s.targetId == viewModel.myId
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                if (incoming) "${s.proposerName} wants to swap" else "You offered ${s.targetName} a swap",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SwapItem(s.proposerProductName, s.proposerProductImageUrl, Modifier.weight(1f)) { onProduct(s.proposerProductId) }
                                androidx.compose.material3.Icon(Icons.Filled.SwapHoriz, null, Modifier.padding(horizontal = 8.dp))
                                SwapItem(s.targetProductName, s.targetProductImageUrl, Modifier.weight(1f)) { onProduct(s.targetProductId) }
                            }
                            s.cashTopUpCents?.let { Text("Plus ${Format.money(it, viewModel.currency)} cash", style = MaterialTheme.typography.bodyMedium) }
                            Text("${s.status.replaceFirstChar { it.uppercase() }} · ${Format.timeAgo(s.createdAt)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            if (incoming && s.status == OfferStatus.PENDING) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { viewModel.respond(s, false) }, enabled = !state.busy) { Text("Decline") }
                                Button(onClick = { viewModel.respond(s, true) }, enabled = !state.busy) { Text("Accept swap") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SwapItem(name: String, image: String?, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        AsyncImage(image, null, contentScale = ContentScale.Crop, modifier = Modifier.size(80.dp).clip(RoundedCornerShape(8.dp)))
        Text(name, style = MaterialTheme.typography.bodySmall, maxLines = 2)
    }
}
