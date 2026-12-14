package com.gari.yahdsell2.ui.screens.map

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gari.yahdsell2.data.Locator
import com.gari.yahdsell2.shared.api.YahdApi
import com.gari.yahdsell2.shared.model.GeoLocation
import com.gari.yahdsell2.shared.model.Product
import com.gari.yahdsell2.shared.model.ProductQuery
import com.gari.yahdsell2.shared.model.SortOption
import com.gari.yahdsell2.ui.BaseViewModel
import com.gari.yahdsell2.ui.components.EmptyState
import com.gari.yahdsell2.ui.components.LoadingBox
import com.gari.yahdsell2.ui.components.MapPin
import com.gari.yahdsell2.ui.components.ProductCard
import com.gari.yahdsell2.ui.components.ProductGrid
import com.gari.yahdsell2.ui.components.ProductMap
import com.gari.yahdsell2.ui.components.ScreenScaffold
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject

/** Where the map opens before we know the user's location (Harare). */
val DEFAULT_CENTER = GeoLocation(-17.8292, 31.0522)

data class MapState(
    val center: GeoLocation = DEFAULT_CENTER,
    val items: List<Product> = emptyList(),
    val selectedId: String? = null,
    val loading: Boolean = false
) {
    val selected: Product? get() = items.firstOrNull { it.id == selectedId }
}

@HiltViewModel
class MapViewModel @Inject constructor(private val api: YahdApi, private val locator: Locator) : BaseViewModel() {
    private val _state = MutableStateFlow(MapState())
    val state: StateFlow<MapState> = _state.asStateFlow()
    private var job: Job? = null

    init { if (locator.hasPermission()) locate() }

    fun locate() = launchSafely(onError = {}) {
        locator.current()?.let { here -> _state.update { it.copy(center = here) } }
    }

    fun onArea(bounds: List<Double>) {
        job?.cancel()
        job = launchSafely(finally = { _state.update { it.copy(loading = false) } }) {
            delay(300)
            _state.update { it.copy(loading = true) }
            val items = api.products(ProductQuery(bounds = bounds, pageSize = 100)).items.filter { it.location != null }
            _state.update { s -> s.copy(items = items, selectedId = s.selectedId?.takeIf { id -> items.any { it.id == id } }) }
        }
    }

    fun select(id: String?) = _state.update { it.copy(selectedId = id) }
}

@Composable
fun MapScreen(onProduct: (String) -> Unit, onNearMe: () -> Unit, viewModel: MapViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) viewModel.locate()
    }
    ScreenScaffold(
        title = "Map",
        onBack = null,
        actions = { IconButton(onClick = onNearMe) { Icon(Icons.AutoMirrored.Filled.List, "Nearby list") } },
        floatingActionButton = {
            FloatingActionButton(onClick = {
                askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }) { Icon(Icons.Filled.MyLocation, "My location") }
        }
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            ProductMap(
                pins = state.items.map { MapPin(it.id, it.location!!) },
                center = state.center,
                modifier = Modifier.fillMaxSize(),
                onPinClick = viewModel::select,
                onAreaChanged = viewModel::onArea
            )
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
            Surface(
                shape = MaterialTheme.shapes.large, tonalElevation = 2.dp,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp)
            ) {
                Text("${state.items.size} listings in this area", Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge)
            }
            state.selected?.let { p ->
                Box(Modifier.align(Alignment.BottomStart).padding(12.dp).width(180.dp)) {
                    ProductCard(p, onClick = { onProduct(p.id) })
                }
            }
        }
    }
}

data class NearMeState(
    val here: GeoLocation? = null,
    val radiusKm: Int = 10,
    val items: List<Product> = emptyList(),
    val loading: Boolean = true,
    val noLocation: Boolean = false
)

@HiltViewModel
class NearMeViewModel @Inject constructor(private val api: YahdApi, private val locator: Locator) : BaseViewModel() {
    private val _state = MutableStateFlow(NearMeState())
    val state: StateFlow<NearMeState> = _state.asStateFlow()

    val hasPermission: Boolean get() = locator.hasPermission()

    fun start() {
        _state.update { it.copy(loading = true, noLocation = false) }
        launchSafely(finally = { _state.update { it.copy(loading = false) } }) {
            val here = locator.current()
            if (here == null) {
                _state.update { it.copy(noLocation = true) }
                return@launchSafely
            }
            _state.update { it.copy(here = here) }
            load()
        }
    }

    fun setRadius(km: Int) {
        _state.update { it.copy(radiusKm = km) }
        launchSafely { load() }
    }

    private suspend fun load() {
        val s = _state.value
        val here = s.here ?: return
        val items = api.products(ProductQuery(near = here, radiusKm = s.radiusKm.toDouble(), sort = SortOption.DISTANCE, pageSize = 60)).items
        _state.update { it.copy(items = items) }
    }
}

@Composable
fun NearMeScreen(onBack: () -> Unit, onProduct: (String) -> Unit, viewModel: NearMeViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) viewModel.start() else viewModel.start()
    }
    LaunchedEffect(Unit) {
        if (viewModel.hasPermission) viewModel.start()
        else askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }
    ScreenScaffold(title = "Near me", onBack = onBack) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            LazyRow(contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf(2, 5, 10, 25, 50, 100)) { km ->
                    FilterChip(selected = state.radiusKm == km, onClick = { viewModel.setRadius(km) }, label = { Text("$km km") })
                }
            }
            when {
                state.loading -> LoadingBox()
                state.noLocation -> EmptyState(
                    "Location is off", "Allow location access to see what's for sale near you.",
                    icon = Icons.Filled.LocationOff, actionLabel = "Try again",
                    onAction = { askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }
                )
                state.items.isEmpty() -> EmptyState("Nothing nearby yet", "Try a bigger distance.")
                else -> ProductGrid(state.items, onClick = { onProduct(it.id) }, modifier = Modifier.fillMaxSize())
            }
        }
    }
}
