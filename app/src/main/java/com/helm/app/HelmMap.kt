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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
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
    onMapReady: ((MapLibreMap) -> Unit)? = null,
    onViewportChanged: ((Double, Double, Double) -> Unit)? = null,
) {
    val context = LocalContext.current
    val styleBuilder = remember(state.prefs.mapLayer, state.prefs.customMapStyleUrl) {
        buildMapStyle(state.prefs.mapLayer, state.prefs.customMapStyleUrl)
    }
    if (styleBuilder == null) {
        RadarPlaceholder(modifier, hint = "Set Custom HTTPS URL")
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
                    isLogoEnabled = false
                    isAttributionEnabled = false
                }
                if (interactive && onViewportChanged != null) {
                    ready.addOnCameraIdleListener {
                        val pos = ready.cameraPosition
                        val t = pos.target
                        if (t != null && pos.zoom >= 3.5) {
                            onViewportChanged(t.latitude, t.longitude, pos.zoom)
                        }
                    }
                }
                map = ready
                onMapReady?.invoke(ready)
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
            val savedLat = state.prefs.mapLat
            val savedLon = state.prefs.mapLon
            when {
                loc != null -> {
                    style.getSourceAs<GeoJsonSource>(VEHICLE_SOURCE_ID)
                        ?.setGeoJson(Point.fromLngLat(loc.longitude, loc.latitude))
                    ready.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(loc.latitude, loc.longitude), state.prefs.mapZoom.coerceAtLeast(17.5)))
                }
                savedLat != null && savedLon != null -> {
                    ready.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(savedLat, savedLon), state.prefs.mapZoom))
                }
                else -> {
                    ready.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(13.75, 100.50), 11.0))
                }
            }
        }
    }

    // Keep preview synced to saved viewport or live GNSS updates
    LaunchedEffect(map, state.location?.latitude, state.location?.longitude, state.prefs.mapLat, state.prefs.mapLon, state.prefs.mapZoom) {
        val ready = map ?: return@LaunchedEffect
        val loc = state.location
        if (loc != null) {
            ready.style?.getSourceAs<GeoJsonSource>(VEHICLE_SOURCE_ID)
                ?.setGeoJson(Point.fromLngLat(loc.longitude, loc.latitude))
            ready.animateCamera(
                CameraUpdateFactory.newLatLngZoom(LatLng(loc.latitude, loc.longitude), state.prefs.mapZoom.coerceAtLeast(17.5)),
                350,
            )
        } else if (!interactive && state.prefs.mapLat != null && state.prefs.mapLon != null) {
            ready.moveCamera(
                CameraUpdateFactory.newLatLngZoom(LatLng(state.prefs.mapLat, state.prefs.mapLon), state.prefs.mapZoom)
            )
        }
    }

    Box(modifier) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
        if (failed) {
            RadarPlaceholder(Modifier.fillMaxSize(), hint = "Map offline")
        }
    }
}

@Composable
private fun RadarPlaceholder(modifier: Modifier = Modifier, hint: String? = null) {
    Box(modifier.background(Color(0xFF0E1B26)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val r = size.minDimension / 2f
            drawCircle(Color(0x285EE3BA), radius = r * 0.78f, center = c, style = Stroke(1.5f))
            drawCircle(Color(0x225EE3BA), radius = r * 0.48f, center = c, style = Stroke(1.5f))
            drawLine(Color(0x22FFFFFF), Offset(c.x, 12f), Offset(c.x, size.height - 12f), strokeWidth = 1.2f)
            drawLine(Color(0x22FFFFFF), Offset(12f, c.y), Offset(size.width - 12f, c.y), strokeWidth = 1.2f)
            drawCircle(Color(0x335EE3BA), radius = 14f, center = c)
            drawCircle(Color(0xFF5EE3BA), radius = 5f, center = c)
        }
        if (hint != null) {
            Text(
                hint,
                color = Color(0xFFA6B9C7),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 24.dp),
            )
        }
    }
}

@Composable
internal fun CircularMapPreview(state: HelmState, onOpenExpanded: () -> Unit) {
    val hasLocalArea = state.location != null || state.prefs.hasSavedMapCenter
    Box(
        Modifier
            .size(204.dp)
            .clip(CircleShape)
            .background(Color(0xFF0E1B26))
            .border(
                1.2.dp,
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0.08f))),
                CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (hasLocalArea) {
            HelmMapCanvas(state = state, interactive = false, modifier = Modifier.fillMaxSize())
        } else {
            RadarPlaceholder(Modifier.fillMaxSize(), hint = "Tap to set map")
        }
        // Tap interceptor over preview to open expanded interactive map
        Box(Modifier.fillMaxSize().clickable(onClick = onOpenExpanded))
        val badge = when {
            state.location != null -> state.location.badgeText
            state.gnssSatsInView > 0 -> "${state.gnssLabel.uppercase(Locale.US)} · ${state.gnssSatsInView} SATS"
            else -> state.gnssLabel.uppercase(Locale.US)
        }
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 14.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xD40A141C))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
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
    var mapRef by remember { mutableStateOf<MapLibreMap?>(null) }
    val glassAlpha = (state.prefs.glassOpacity + 0.14f).coerceIn(0.42f, 0.94f)
    val glassBg = Brush.verticalGradient(
        listOf(
            Color(0xFF1A2D3B).copy(alpha = glassAlpha),
            Color(0xFF0A141C).copy(alpha = (glassAlpha + 0.04f).coerceAtMost(0.96f)),
        )
    )
    val glassBorder = Brush.verticalGradient(
        listOf(Color.White.copy(alpha = 0.34f), Color.White.copy(alpha = 0.10f))
    )

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xA6040A0F))
            .clickable { viewModel.toggleMapExpanded() },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .fillMaxWidth(0.78f)
                .fillMaxHeight(0.82f)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xFF0D1822))
                .border(1.4.dp, glassBorder, RoundedCornerShape(22.dp))
                .clickable(enabled = false) {}
        ) {
            HelmMapCanvas(
                state = state,
                interactive = true,
                modifier = Modifier.fillMaxSize(),
                onMapReady = { mapRef = it },
                onViewportChanged = { lat, lon, zoom -> viewModel.saveMapViewport(lat, lon, zoom) },
            )

            // Layer switcher pills (top-left)
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(16.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(glassBg)
                    .border(1.dp, glassBorder, RoundedCornerShape(14.dp))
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
                    .background(glassBg)
                    .border(1.dp, glassBorder, CircleShape)
                    .clickable { viewModel.toggleMapExpanded() },
                contentAlignment = Alignment.Center,
            ) {
                Text("✕", color = Color(0xFFF2F6F9), fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }

            // Zoom + / - and Recenter controls (center-right)
            Column(
                Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf("+" to 1.5, "−" to -1.5).forEach { (sym, delta) ->
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(glassBg)
                            .border(1.dp, glassBorder, CircleShape)
                            .clickable {
                                val m = mapRef ?: return@clickable
                                val nextZoom = (m.cameraPosition.zoom + delta).coerceIn(3.0, 20.0)
                                m.animateCamera(CameraUpdateFactory.zoomTo(nextZoom), 250)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(sym, color = Color(0xFFF2F6F9), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(glassBg)
                        .border(1.dp, glassBorder, CircleShape)
                        .clickable {
                            val m = mapRef ?: return@clickable
                            val loc = state.location
                            if (loc != null) {
                                m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(loc.latitude, loc.longitude), 18.5), 350)
                            } else {
                                m.animateCamera(CameraUpdateFactory.zoomTo(17.5), 350)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("◎", color = Color(0xFF5EE3BA), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }

            // Live GNSS status pill (bottom-right, clear of MapLibre logo)
            val loc = state.location
            val gnssSummary = when {
                loc != null -> "${loc.badgeText} · ${String.format(Locale.US, "%.6f, %.6f", loc.latitude, loc.longitude)} · ${state.gnssSatellites} used"
                state.gnssSatsInView > 0 -> "${state.gnssLabel} · ${state.gnssSatsInView} sats in view · Pan & zoom to set site"
                else -> "${state.gnssLabel} · Pan & zoom to set site"
            }
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(glassBg)
                    .border(1.dp, glassBorder, RoundedCornerShape(12.dp))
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
