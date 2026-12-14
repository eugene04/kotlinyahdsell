package com.gari.yahdsell2.ui.screens.sell

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import com.gari.yahdsell2.data.Locator
import com.gari.yahdsell2.data.MediaUploader
import com.gari.yahdsell2.data.Session
import com.gari.yahdsell2.shared.api.YahdApi
import com.gari.yahdsell2.shared.model.Catalog
import com.gari.yahdsell2.shared.model.CreateProductRequest
import com.gari.yahdsell2.shared.model.GeoLocation
import com.gari.yahdsell2.shared.model.PaymentPurpose
import com.gari.yahdsell2.shared.model.ProductQuery
import com.gari.yahdsell2.shared.model.SearchCriteria
import com.gari.yahdsell2.shared.model.UpdateProductRequest
import com.gari.yahdsell2.shared.search.SearchParser
import com.gari.yahdsell2.ui.BaseViewModel
import com.gari.yahdsell2.ui.Format
import com.gari.yahdsell2.ui.UiEvent
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject

/** A photo already on the server ([url]) or one just picked on the phone ([uri]). */
data class Photo(val url: String? = null, val uri: Uri? = null) {
    val model: Any? get() = uri ?: url
}

data class SellState(
    val editing: Boolean = false,
    val loading: Boolean = false,
    val photos: List<Photo> = emptyList(),
    val videoUrl: String? = null,
    val videoUri: Uri? = null,
    val name: String = "",
    val description: String = "",
    val price: String = "",
    val category: String = "",
    val categoryTouched: Boolean = false,
    val condition: String = Catalog.conditions[1],
    val isAuction: Boolean = false,
    val auctionDays: Int = 7,
    val location: GeoLocation? = null,
    val address: String = "",
    val locating: Boolean = false,
    val priceHint: String? = null,
    val saving: Boolean = false,
    val progress: String? = null
) {
    val hasVideo: Boolean get() = videoUri != null || videoUrl != null
}

@HiltViewModel
class SellViewModel @Inject constructor(
    private val api: YahdApi,
    private val session: Session,
    private val uploader: MediaUploader,
    private val locator: Locator,
    savedState: SavedStateHandle
) : BaseViewModel() {
    private val productId: String? = savedState.get<String>("productId")?.takeIf { it.isNotBlank() }
    private val _state = MutableStateFlow(SellState(editing = productId != null, loading = productId != null))
    val state: StateFlow<SellState> = _state.asStateFlow()
    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()
    private var hintJob: Job? = null

    val listingFeeCents: Long get() = session.config.value.fees.listingFeeCents
    val currency: String get() = session.config.value.currency

    init {
        if (productId != null) {
            launchSafely(finally = { _state.update { it.copy(loading = false) } }) {
                val p = api.product(productId)
                _state.update {
                    it.copy(
                        photos = p.imageUrls.map { u -> Photo(url = u) }, videoUrl = p.videoUrl,
                        name = p.name, description = p.description, price = Format.centsToInput(p.priceCents),
                        category = p.category, categoryTouched = true, condition = p.condition,
                        isAuction = p.isAuction, location = p.location, address = p.address.orEmpty()
                    )
                }
            }
        } else if (locator.hasPermission()) {
            useMyLocation()
        }
    }

    fun setName(v: String) {
        _state.update { s ->
            val suggestion = if (!s.categoryTouched) SearchParser.suggestCategory(v) else null
            s.copy(name = v.take(80), category = suggestion ?: s.category)
        }
        updatePriceHint()
    }
    fun setDescription(v: String) = _state.update { it.copy(description = v.take(4000)) }
    fun setPrice(v: String) = _state.update { it.copy(price = v.filter { c -> c.isDigit() || c == '.' }.take(12)) }
    fun setCategory(v: String) { _state.update { it.copy(category = v, categoryTouched = true) }; updatePriceHint() }
    fun setCondition(v: String) = _state.update { it.copy(condition = v) }
    fun setAuction(v: Boolean) = _state.update { it.copy(isAuction = v) }
    fun setAuctionDays(v: Int) = _state.update { it.copy(auctionDays = v) }
    fun setAddress(v: String) = _state.update { it.copy(address = v.take(200)) }

    fun addPhotos(uris: List<Uri>) {
        val room = (MAX_PHOTOS - _state.value.photos.size).coerceAtLeast(0)
        if (uris.size > room) say("You can add up to $MAX_PHOTOS photos.")
        _state.update { s -> s.copy(photos = (s.photos + uris.take(room).map { Photo(uri = it) }).take(MAX_PHOTOS)) }
    }
    fun removePhoto(index: Int) = _state.update { s -> s.copy(photos = s.photos.filterIndexed { i, _ -> i != index }) }
    fun makeCover(index: Int) = _state.update { s ->
        val p = s.photos.getOrNull(index) ?: return@update s
        s.copy(photos = listOf(p) + s.photos.filterIndexed { i, _ -> i != index })
    }
    fun setVideo(uri: Uri?) = _state.update { it.copy(videoUri = uri, videoUrl = if (uri == null) null else it.videoUrl) }

    fun useMyLocation() {
        _state.update { it.copy(locating = true) }
        launchSafely(finally = { _state.update { it.copy(locating = false) } }) {
            val here = locator.current()
            if (here == null) {
                say("Couldn't find your location. Type a town or area instead.")
                return@launchSafely
            }
            val address = locator.addressFor(here)
            _state.update { it.copy(location = here, address = address ?: it.address) }
        }
    }

    fun findAddress() {
        val text = _state.value.address.trim()
        if (text.isEmpty()) return say("Type a town, suburb or street first.")
        _state.update { it.copy(locating = true) }
        launchSafely(finally = { _state.update { it.copy(locating = false) } }) {
            val found = locator.search(text)
            if (found == null) say("Couldn't find that place. Try adding the city.") else {
                _state.update { it.copy(location = found) }
                say("Location set.")
            }
        }
    }

    /** Looks at similar listings and shows their typical price, to help pick a fair one. */
    private fun updatePriceHint() {
        hintJob?.cancel()
        hintJob = launchSafely(onError = {}) {
            delay(700)
            val s = _state.value
            val words = s.name.trim()
            if (words.length < 3 || s.category.isBlank()) {
                _state.update { it.copy(priceHint = null) }
                return@launchSafely
            }
            val similar = api.products(ProductQuery(criteria = SearchCriteria(query = words, category = s.category), pageSize = 30)).items
                .filter { it.id != productId }.map { it.priceCents }.sorted()
            val hint = if (similar.size < 2) null else {
                "Similar items list for ${Format.money(similar[similar.size / 4], currency)} to ${Format.money(similar[(similar.size * 3) / 4], currency)}."
            }
            _state.update { it.copy(priceHint = hint) }
        }
    }

    fun submit() {
        val s = _state.value
        val price = Format.parseCents(s.price)
        val problem = when {
            s.photos.isEmpty() -> "Add at least one photo."
            s.name.trim().length < 2 -> "Give your item a name."
            price == null || price <= 0 -> "Enter a price."
            s.category.isBlank() -> "Choose a category."
            s.location == null -> "Set where the item is, so nearby buyers can find it."
            else -> null
        }
        if (problem != null) return say(problem)
        if (s.saving) return
        _state.update { it.copy(saving = true) }
        launchSafely(finally = { _state.update { it.copy(saving = false, progress = null) } }) {
            val urls = s.photos.mapIndexed { i, photo ->
                photo.url ?: run {
                    _state.update { it.copy(progress = "Uploading photo ${i + 1} of ${s.photos.size}…") }
                    uploader.uploadImage(photo.uri!!)
                }
            }
            val videoUrl = s.videoUri?.let {
                _state.update { st -> st.copy(progress = "Uploading video…") }
                uploader.uploadVideo(it)
            } ?: s.videoUrl
            _state.update { it.copy(progress = "Saving…") }
            if (productId != null) {
                api.updateProduct(
                    productId,
                    UpdateProductRequest(s.name.trim(), s.description.trim(), price!!, s.category, s.condition, urls, videoUrl, s.location!!, s.address.trim().ifEmpty { null })
                )
                say("Changes saved.")
                _events.emit(UiEvent.Back)
            } else {
                val res = api.createProduct(
                    CreateProductRequest(
                        s.name.trim(), s.description.trim(), price!!, s.category, s.condition, urls, videoUrl,
                        s.location!!, s.address.trim().ifEmpty { null }, s.isAuction, s.auctionDays
                    )
                )
                if (res.paymentRequired) {
                    val checkout = api.checkout(res.product.id, PaymentPurpose.LISTING)
                    checkout.checkoutUrl?.let { _events.emit(UiEvent.OpenCheckout(it)) }
                }
                _events.emit(UiEvent.OpenProduct(res.product.id))
            }
        }
    }

    companion object { const val MAX_PHOTOS = 8 }
}
