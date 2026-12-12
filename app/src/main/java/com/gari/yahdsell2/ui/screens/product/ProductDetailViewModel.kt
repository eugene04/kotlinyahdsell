package com.gari.yahdsell2.ui.screens.product

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.gari.yahdsell2.data.Session
import com.gari.yahdsell2.shared.api.YahdApi
import com.gari.yahdsell2.shared.model.Bid
import com.gari.yahdsell2.shared.model.Offer
import com.gari.yahdsell2.shared.model.OfferStatus
import com.gari.yahdsell2.shared.model.PaymentPurpose
import com.gari.yahdsell2.shared.model.Product
import com.gari.yahdsell2.ui.BaseViewModel
import com.gari.yahdsell2.ui.Format
import com.gari.yahdsell2.ui.UiEvent
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ProductDetailState(
    val product: Product? = null,
    val bids: List<Bid> = emptyList(),
    val offers: List<Offer> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    val busy: Boolean = false
)

@HiltViewModel
class ProductDetailViewModel @Inject constructor(
    private val api: YahdApi,
    private val session: Session,
    savedState: SavedStateHandle
) : BaseViewModel() {
    private val productId: String = checkNotNull(savedState["id"])
    private val _state = MutableStateFlow(ProductDetailState())
    val state: StateFlow<ProductDetailState> = _state.asStateFlow()
    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    val myId: String? get() = session.user.value?.id
    val signedIn: Boolean get() = session.user.value != null
    val fees get() = session.config.value.fees

    init {
        load()
        // Keep an auction's price and timer fresh while the screen is open.
        viewModelScope.launch {
            while (isActive) {
                delay(15_000)
                val p = _state.value.product
                if (p?.isAuction == true && p.isActive) runCatching { refreshQuietly() }
            }
        }
    }

    fun load() {
        _state.update { it.copy(loading = it.product == null, error = null) }
        launchSafely(
            onError = { msg -> _state.update { it.copy(error = msg) } },
            finally = { _state.update { it.copy(loading = false) } }
        ) { refreshQuietly() }
    }

    private suspend fun refreshQuietly() {
        val p = api.product(productId)
        val bids = if (p.isAuction) runCatching { api.bids(productId) }.getOrDefault(emptyList()) else emptyList()
        val offers = if (p.sellerId == myId) runCatching { api.offersForProduct(productId) }.getOrDefault(emptyList()) else emptyList()
        _state.update { it.copy(product = p, bids = bids, offers = offers) }
    }

    private fun act(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        launchSafely(finally = { _state.update { it.copy(busy = false) } }) { block() }
    }

    fun toggleWishlist() {
        val p = _state.value.product ?: return
        val adding = !p.isWishlisted
        _state.update { it.copy(product = p.copy(isWishlisted = adding)) }
        launchSafely(onError = { _state.update { s -> s.copy(product = s.product?.copy(isWishlisted = !adding)) }; say(it) }) {
            if (adding) api.addToWishlist(p.id) else api.removeFromWishlist(p.id)
        }
    }

    fun makeOffer(cents: Long, message: String) = act {
        api.makeOffer(productId, cents, message)
        say("Offer sent. You'll be told when the seller answers.")
    }

    fun placeBid(cents: Long) = act {
        val updated = api.placeBid(productId, cents)
        _state.update { it.copy(product = updated) }
        refreshQuietly()
        say("Your bid of ${Format.money(cents, updated.currency)} is in.")
    }

    fun message() = act {
        val p = _state.value.product ?: return@act
        val chat = api.openChat(p.sellerId, p.id)
        _events.emit(UiEvent.OpenChat(chat.id))
    }

    fun report(reason: String) = act {
        api.reportProduct(productId, reason)
        say("Thanks. An admin will look at this listing.")
    }

    fun markSold() = act {
        _state.update { it.copy(product = api.markSold(productId)) }
        say("Marked as sold.")
    }

    fun relist() = act {
        val res = api.relist(productId)
        _state.update { it.copy(product = res.product) }
        if (res.paymentRequired) pay(PaymentPurpose.LISTING) else say("Listed again.")
    }

    fun delete() = act {
        api.deleteProduct(productId)
        say("Listing deleted.")
        _events.emit(UiEvent.Back)
    }

    fun promote(purpose: String) = act { pay(purpose) }

    private suspend fun pay(purpose: String) {
        val res = api.checkout(productId, purpose)
        if (res.free || res.checkoutUrl == null) {
            refreshQuietly()
            say(
                when (purpose) {
                    PaymentPurpose.BUMP -> "Moved to the top of the list."
                    PaymentPurpose.FEATURE -> "Your listing is featured."
                    else -> "Your listing is live."
                }
            )
        } else {
            _events.emit(UiEvent.OpenCheckout(res.checkoutUrl!!))
        }
    }

    fun respond(offer: Offer, accept: Boolean) = act {
        val updated = api.respondToOffer(offer.id, accept)
        _state.update { s -> s.copy(offers = s.offers.map { if (it.id == updated.id) updated else it }) }
        refreshQuietly()
        say(if (accept) "Offer accepted. A chat with the buyer is open." else "Offer declined.")
    }

    val pendingOffers: List<Offer> get() = _state.value.offers.filter { it.status == OfferStatus.PENDING }
}
