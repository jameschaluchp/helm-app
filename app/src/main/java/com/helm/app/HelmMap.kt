package com.helm.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Point
import java.util.Locale

private const val STREET_STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"

private val SATELLITE_STYLE_JSON = """
{
  "version": 8,
  "sources": {
    "esri-sat": {
      "type": "raster",
      "tiles": [
        "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"
      ],
      "tileSize": 256,
      "maxzoom": 19
    }
  },
  "layers": [
    {
      "id": "esri-sat-layer",
      "type": "raster",
      "source": "esri-sat"
    }
  ]
}
""".trimIndent()

private const val VEHICLE_SOURCE_ID = "helm-vehicle-pos"
private const val VEHICLE_HALO_LAYER = "helm-vehicle-halo"
private const val VEHICLE_DOT_LAYER = "helm-vehicle-dot"

private fun buildMapStyle(layer: MapLayer, customUrl: String): Style.Builder? = when (layer) {
    MapLayer.Street -> Style.Builder().fromUri(STREET_STYLE_URL)
    MapLayer.Satellite -> Style.Builder().fromJson(SATELLITE_STYLE_JSON)
    MapLayer.Custom -> customUrl.trim().takeIf { it.isNotBlank() && EndpointValidator.validateHttps(it) == null }?.let {
        Style.Builder().fromUri(it)
    }
}

@Composable
internal fun HelmMapCanvas(
    state: HelmState,
    interactive: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val styleBuilder = remember(state.prefs.mapLayer, state.prefs.customMapStyleUrl) {
        buildMapStyle(state.prefs.mapLayer, state.prefs.customMapStyleUrl)
    }
    if (styleBuilder == null) {
        OfflineMapGrid(modifier, label = "Set Custom HTTPS Style URL")
        return
    }

    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var failed by remember { mutableStateOf(false) }

    val mapView = remember(interactive) {
        MapLibre.getInstance(context)
        MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true)).apply {
            onCreate(null)
            addOnDidFailLoadingMapListener { failed = true }
            getMapAsync { ready ->
                ready.uiSettings.apply {
                    setAllGesturesEnabled(interactive)
                    isCompassEnabled = interactive
                    isLogoEnabled = interactive
                    isAttributionEnabled = interactive
                }
                map = ready
            }
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(mapView, lifecycle) {
        var started = false
        fun resume() {
            if (!started) {
                mapView.onStart()
                mapView.onResume()
                started = true
            }
        }
        fun pause() {
            if (started) {
                mapView.onPause()
                mapView.onStop()
                started = false
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resume()
            if (event == Lifecycle.Event.ON_PAUSE) pause()
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) resume()
        onDispose {
            lifecycle.removeObserver(observer)
            pause()
            map = null
            mapView.onDestroy()
        }
    }

    LaunchedEffect(map, state.prefs.mapLayer, state.prefs.customMapStyleUrl) {
        val ready = map ?: return@LaunchedEffect
        failed = false
        ready.setStyle(styleBuilder) { style ->
            style.addSource(GeoJsonSource(VEHICLE_SOURCE_ID))
            style.addLayer(
                CircleLayer(VEHICLE_HALO_LAYER, VEHICLE_SOURCE_ID).withProperties(
                    circleColor("#5EE3BA"),
                    circleRadius(18f),
                    circleOpacity(0.24f),
                )
            )
            style.addLayer(
                CircleLayer(VEHICLE_DOT_LAYER, VEHICLE_SOURCE_ID).withProperties(
                    circleColor("#5EE3BA"),
                    circleRadius(7f),
                    circleStrokeColor("#FFFFFF"),
                    circleStrokeWidth(2.2f),
                )
            )
            val loc = state.location
            val target = if (loc != null) LatLng(loc.latitude, loc.longitude) else LatLng(0.0, 0.0)
            val zoom = if (loc != null) 18.5 else 1.5
            ready.moveCamera(CameraUpdateFactory.newLatLngZoom(target, zoom))
        }
    }

    LaunchedEffect(map, state.location?.latitude, state.location?.longitude) {
        val ready = map ?: return@LaunchedEffect
        val loc = state.location ?: return@LaunchedEffect
        ready.style?.getSourceAs<GeoJsonSource>(VEHICLE_SOURCE_ID)
            ?.setGeoJson(Point.fromLngLat(loc.longitude, loc.latitude))
        ready.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(loc.latitude, loc.longitude), 18.5), 400)
    }

    Box(modifier) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
        if (failed) {
            OfflineMapGrid(Modifier.fillMaxSize(), label = "Map offline")
        }
    }
}

@Composable
private fun OfflineMapGrid(modifier: Modifier = Modifier, label: String? = null) {
    Box(modifier.background(Color(0xFF162734)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            for (step in -5..5) {
                drawLine(Color(0x22FFFFFF), Offset(0f, cy + step * 28f), Offset(size.width, cy + step * 28f))
                drawLine(Color(0x22FFFFFF), Offset(cx + step * 28f, 0f), Offset(cx + step * 28f, size.height))
            }
        }
        if (label != null) {
            Text(label, color = Color(0xFFA6B9C7), fontSize = 11.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
internal fun CircularMapPreview(state: HelmState, onOpenExpanded: () -> Unit) {
    Box(
        Modifier
            .size(214.dp)
            .clip(CircleShape)
            .background(Color(0xFF162734))
            .border(2.dp, Color.White.copy(alpha = 0.42f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        HelmMapCanvas(state = state, interactive = false, modifier = Modifier.fillMaxSize())
        // Tap interceptor over non-interactive preview to open expanded map
        Box(Modifier.fillMaxSize().clickable(onClick = onOpenExpanded))
        val badge = when {
            state.location != null -> state.location.badgeText
            state.gnssSatsInView > 0 -> "${state.gnssLabel.uppercase(Locale.US)} · ${state.gnssSatsInView} SATS"
            else -> state.gnssLabel.uppercase(Locale.US)
        }
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp)
                .background(Color(0xCC0A141D), RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Text(
                badge,
                color = when {
                    state.location != null -> Color(0xFF5EE3BA)
                    state.gnssSatsInView > 0 -> Color(0xFFFFC168)
                    else -> Color(0xFFF2F6F9)
                },
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun ExpandedMapModal(state: HelmState, viewModel: HelmViewModel) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xA6000000))
            .clickable { viewModel.toggleMapExpanded() },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .fillMaxWidth(0.76f)
                .fillMaxHeight(0.80f)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xFF101D28))
                .border(1.4.dp, Color(0xFF283A48), RoundedCornerShape(22.dp))
                .clickable(enabled = false) {}
        ) {
            HelmMapCanvas(state = state, interactive = true, modifier = Modifier.fillMaxSize())

            // Layer switcher pills (top-left)
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(16.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xD90D171F))
                    .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(14.dp))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                MapLayer.entries.forEach { layer ->
                    val active = state.prefs.mapLayer == layer
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (active) Color(0x385EE3BA) else Color.Transparent)
                            .border(
                                width = if (active) 1.dp else 0.dp,
                                color = if (active) Color(0xFF5EE3BA) else Color.Transparent,
                                shape = RoundedCornerShape(10.dp),
                            )
                            .clickable { viewModel.updateHudPrefs { it.copy(mapLayer = layer) } }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Text(
                            layer.label,
                            color = if (active) Color(0xFF5EE3BA) else Color(0xFFF2F6F9),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            // Close button (top-right)
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(16.dp)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color(0xD90D171F))
                    .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape)
                    .clickable { viewModel.toggleMapExpanded() },
                contentAlignment = Alignment.Center,
            ) {
                Text("✕", color = Color(0xFFF2F6F9), fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }

            // Live GNSS coordinates pill (bottom-right so it never overlaps MapLibre attribution)
            val loc = state.location
            val gnssSummary = when {
                loc != null -> "${loc.badgeText} · ${String.format(Locale.US, "%.6f, %.6f", loc.latitude, loc.longitude)} · ${state.gnssSatellites} used / ${state.gnssSatsInView} in view"
                state.gnssSatsInView > 0 -> "${state.gnssLabel} · ${state.gnssSatsInView} sats in view"
                else -> "${state.gnssLabel} · 0 sats"
            }
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xD90D171F))
                    .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text(
                    gnssSummary,
                    color = when {
                        loc != null -> Color(0xFF5EE3BA)
                        state.gnssSatsInView > 0 -> Color(0xFFFFC168)
                        else -> Color(0xFFF2F6F9)
                    },
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
