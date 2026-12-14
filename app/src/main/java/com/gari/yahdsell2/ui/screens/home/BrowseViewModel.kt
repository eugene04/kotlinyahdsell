package com.gari.yahdsell2.ui.screens.home

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import com.gari.yahdsell2.data.Locator
import com.gari.yahdsell2.data.Session
import com.gari.yahdsell2.data.VisualSearch
import com.gari.yahdsell2.shared.api.ApiJson
import com.gari.yahdsell2.shared.api.YahdApi
import com.gari.yahdsell2.shared.model.GeoLocation
import com.gari.yahdsell2.shared.model.Product
import com.gari.yahdsell2.shared.model.ProductQuery
import com.gari.yahdsell2.shared.model.SearchCriteria
import com.gari.yahdsell2.shared.model.SortOption
import com.gari.yahdsell2.shared.search.SearchParser
import com.gari.yahdsell2.ui.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject

data class BrowseState(
    val queryText: String = "",
    val criteria: SearchCriteria = SearchCriteria(),
    val sort: String = SortOption.NEWEST,
    val near: GeoLocation? = null,
    val items: List<Product> = emptyList(),
    val categoryCounts: Map<String, Int> = emptyMap(),
    val total: Int = 0,
    val page: Int = 1,
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val refreshing: Boolean = false,
    val error: String? = null,
    val visualSearching: Boolean = false
) {
    val canLoadMore: Boolean get() = !loading && !loadingMore && items.size < total
    val hasFilters: Boolean get() = criteria.condition != null || criteria.minPriceCents != null || criteria.maxPriceCents != null
}

/** Listing search used by the home tab and by the search results screen. */
@HiltViewModel
class BrowseViewModel @Inject constructor(
    private val api: YahdApi,
    private val session: Session,
    private val visualSearch: VisualSearch,
    private val locator: Locator,
    savedState: SavedStateHandle
) : BaseViewModel() {
    private val _state = MutableStateFlow(BrowseState())
    val state: StateFlow<BrowseState> = _state.asStateFlow()
    private var loadJob: Job? = null

    init {
        val initial = savedState.get<String>("c")?.let { raw ->
            runCatching { ApiJson.decodeFromString(SearchCriteria.serializer(), raw) }.getOrNull()
                ?: runCatching { ApiJson.decodeFromString(SearchCriteria.serializer(), Uri.decode(raw)) }.getOrNull()
        }
        if (initial != null) _state.update { it.copy(criteria = initial, queryText = initial.query.orEmpty()) }
        load()
        if (locator.hasPermission()) launchSafely(onError = {}) {
            val here = locator.current()
            if (here != null) _state.update { it.copy(near = here) }
        }
    }

    fun onQueryText(text: String) = _state.update { it.copy(queryText = text) }

    /** Turns plain words like "iphone under 300 in good condition" into filters. */
    fun submitSearch() {
        val text = _state.value.queryText.trim()
        val parsed = if (text.isEmpty()) SearchCriteria() else SearchParser.parse(text)
        val current = _state.value.criteria
        _state.update {
            it.copy(
                criteria = SearchCriteria(
                    query = parsed.query,
                    category = parsed.category ?: current.category,
                    condition = parsed.condition ?: current.condition,
                    minPriceCents = parsed.minPriceCents ?: current.minPriceCents,
                    maxPriceCents = parsed.maxPriceCents ?: current.maxPriceCents
                )
            )
        }
        load()
    }

    fun clearQuery() {
        _state.update { it.copy(queryText = "", criteria = it.criteria.copy(query = null)) }
        load()
    }

    fun setCategory(category: String?) {
        _state.update { it.copy(criteria = it.criteria.copy(category = category)) }
        load()
    }

    fun applyFilters(condition: String?, minCents: Long?, maxCents: Long?, sort: String) {
        _state.update {
            it.copy(criteria = it.criteria.copy(condition = condition, minPriceCents = minCents, maxPriceCents = maxCents), sort = sort)
        }
        load()
    }

    fun clearAll() {
        _state.update { it.copy(queryText = "", criteria = SearchCriteria(), sort = SortOption.NEWEST) }
        load()
    }

    fun refresh() {
        _state.update { it.copy(refreshing = true) }
        load()
    }

    private var seenOnce = false

    /**
     * Called each time the screen comes back into view, e.g. after listing an item
     * and pressing back. The list was loaded when the screen was first opened, so
     * without this a new listing only appeared after restarting the app.
     */
    fun onScreenShown() {
        if (!seenOnce) { seenOnce = true; return }
        if (_state.value.loading) return
        reloadQuietly()
    }

    /** Fetches the first page again without the full-screen spinner, keeping the current list on screen. */
    private fun reloadQuietly() {
        loadJob?.cancel()
        loadJob = launchSafely(onError = {}) {
            val page = api.products(query(_state.value, 1))
            _state.update {
                it.copy(items = page.items, total = page.total, page = 1, categoryCounts = page.facets["category"].orEmpty(), error = null)
            }
        }
    }

    fun load() {
        loadJob?.cancel()
        _state.update { it.copy(loading = !it.refreshing, error = null, page = 1) }
        loadJob = launchSafely(
            onError = { msg -> _state.update { it.copy(error = msg) } },
            finally = { _state.update { it.copy(loading = false, refreshing = false) } }
        ) {
            val s = _state.value
            val page = api.products(query(s, 1))
            _state.update {
                it.copy(items = page.items, total = page.total, page = 1, categoryCounts = page.facets["category"].orEmpty())
            }
        }
    }

    fun loadMore() {
        val s = _state.value
        if (!s.canLoadMore) return
        _state.update { it.copy(loadingMore = true) }
        launchSafely(finally = { _state.update { it.copy(loadingMore = false) } }) {
            val next = s.page + 1
            val page = api.products(query(s, next))
            _state.update { st ->
                val seen = st.items.map { it.id }.toSet()
                st.copy(items = st.items + page.items.filter { it.id !in seen }, page = next, total = page.total)
            }
        }
    }

    private fun query(s: BrowseState, page: Int) = ProductQuery(
        criteria = s.criteria,
        near = s.near,
        sort = if (s.sort == SortOption.DISTANCE && s.near == null) SortOption.NEWEST else s.sort,
        page = page,
        pageSize = 20
    )

    /** Finds listings that look like a photo, using on-device image labels (free, works offline). */
    fun searchByPhoto(uri: Uri) {
        _state.update { it.copy(visualSearching = true) }
        launchSafely(finally = { _state.update { it.copy(visualSearching = false) } }) {
            val labels = visualSearch.labels(uri)
            if (labels.isEmpty()) {
                say("Couldn't tell what's in that photo. Try typing what you're looking for.")
                return@launchSafely
            }
            val category = SearchParser.categoryFromLabels(labels)
            val word = labels.first()
            _state.update {
                it.copy(queryText = word, criteria = SearchCriteria(query = if (category != null) null else word, category = category))
            }
            say("Showing results for: ${labels.take(3).joinToString(", ")}")
            load()
        }
    }

    fun saveSearch() {
        val criteria = _state.value.criteria
        if (criteria.isEmpty) {
            say("Search for something first, then save it.")
            return
        }
        launchSafely {
            api.saveSearch(criteria)
            say("Saved. You'll get a notification when new matches are listed.")
        }
    }

    fun toggleWishlist(product: Product) {
        if (session.user.value == null) return
        val adding = !product.isWishlisted
        setWishlisted(product.id, adding)
        launchSafely(onError = { setWishlisted(product.id, !adding); say(it) }) {
            if (adding) api.addToWishlist(product.id) else api.removeFromWishlist(product.id)
        }
    }

    private fun setWishlisted(id: String, value: Boolean) = _state.update { s ->
        s.copy(items = s.items.map { if (it.id == id) it.copy(isWishlisted = value) else it })
    }
}
