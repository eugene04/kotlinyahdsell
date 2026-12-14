package com.gari.yahdsell2.ui.components

import android.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.gari.yahdsell2.shared.model.GeoLocation
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

/** Free map tiles from OpenFreeMap: no API key and no account needed. */
const val FREE_MAP_STYLE = "https://tiles.openfreemap.org/styles/liberty"

data class MapPin(val id: String, val location: GeoLocation, val highlighted: Boolean = false)

private const val SOURCE_ID = "pins"
private const val LAYER_ID = "pins-layer"

/**
 * A MapLibre map showing pins. Calls [onPinClick] with a pin id, and [onAreaChanged] with
 * minLat, minLng, maxLat, maxLng whenever the user stops moving the map.
 */
@Composable
fun ProductMap(
    pins: List<MapPin>,
    modifier: Modifier = Modifier,
    center: GeoLocation? = null,
    zoom: Double = 11.0,
    interactive: Boolean = true,
    onPinClick: (String) -> Unit = {},
    onAreaChanged: ((List<Double>) -> Unit)? = null
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentPinClick by rememberUpdatedState(onPinClick)
    val currentArea by rememberUpdatedState(onAreaChanged)
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }

    val mapView = remember {
        MapView(context).apply {
            onCreate(null)
            getMapAsync { m ->
                map = m
                m.uiSettings.isRotateGesturesEnabled = false
                m.uiSettings.isTiltGesturesEnabled = false
                if (!interactive) m.uiSettings.setAllGesturesEnabled(false)
                m.setStyle(Style.Builder().fromUri(FREE_MAP_STYLE)) { s ->
                    s.addSource(GeoJsonSource(SOURCE_ID, FeatureCollection.fromFeatures(emptyList<Feature>())))
                    s.addLayer(
                        CircleLayer(LAYER_ID, SOURCE_ID).withProperties(
                            PropertyFactory.circleRadius(9f),
                            PropertyFactory.circleColor(Color.parseColor("#008080")),
                            PropertyFactory.circleStrokeWidth(2f),
                            PropertyFactory.circleStrokeColor(Color.WHITE)
                        )
                    )
                    style = s
                }
                m.addOnMapClickListener { latLng ->
                    val point = m.projection.toScreenLocation(latLng)
                    val hit = m.queryRenderedFeatures(point, LAYER_ID).firstOrNull()
                    val id = hit?.getStringProperty("id")
                    if (id != null) currentPinClick(id)
                    id != null
                }
                m.addOnCameraIdleListener {
                    val b = m.projection.visibleRegion.latLngBounds
                    currentArea?.invoke(listOf(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast))
                }
            }
        }
    }

    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        }
    }

    LaunchedEffect(map, center) {
        val m = map ?: return@LaunchedEffect
        val c = center ?: pins.firstOrNull()?.location ?: return@LaunchedEffect
        m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(c.lat, c.lng), zoom))
    }

    LaunchedEffect(style, pins) {
        val s = style ?: return@LaunchedEffect
        val features = pins.map { pin ->
            Feature.fromGeometry(Point.fromLngLat(pin.location.lng, pin.location.lat)).apply {
                addStringProperty("id", pin.id)
            }
        }
        s.getSourceAs<GeoJsonSource>(SOURCE_ID)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}
