package com.helm.app

import android.os.BatteryManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private val BgInk = Color(0xFF0B141C)
private val TextPrimary = Color(0xFFF2F6F9)
private val TextMuted = Color(0xFFA6B9C7)
private val Mint = Color(0xFF5EE3BA)
private val Amber = Color(0xFFFFC168)
private val CardBorder = Color(0xFF283A48)

@Composable
fun HelmApp(viewModel: HelmViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Mint,
            onPrimary = BgInk,
            background = BgInk,
            surface = Color(0xFF12212E),
            onSurface = TextPrimary,
        )
    ) {
        VideoSourceHost(state, viewModel) {
            DrivingHud(state, viewModel)
        }
    }
}

@Composable
private fun GlassBox(
    modifier: Modifier = Modifier,
    radiusDp: Float = 16f,
    opacity: Float = 0.72f,
    highlighted: Boolean = false,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(radiusDp.dp)
    val topTint = if (highlighted) Color(0xFF4F877D) else Color(0xFF567588)
    val rimTop = if (highlighted) Mint.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.42f)
    val rimBottom = if (highlighted) Mint.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f)
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        topTint.copy(alpha = (opacity * 0.72f).coerceIn(0.1f, 0.95f)),
                        Color(0xFF07121B).copy(alpha = opacity.coerceIn(0.15f, 0.96f)),
                    )
                )
            )
            .border(1.2.dp, Brush.verticalGradient(listOf(rimTop, rimBottom)), shape),
        contentAlignment = contentAlignment,
        content = content,
    )
}

@Composable
private fun DrivingHud(state: HelmState, viewModel: HelmViewModel) {
    val cameras = LocalCameras.current
    val mainReceiver = if (state.rearMain) cameras.rear else cameras.front
    val insetReceiver = if (state.rearMain) cameras.front else cameras.rear
    val mainStatus = if (state.rearMain) state.rearFeed else state.frontFeed
    val insetStatus = if (state.rearMain) state.frontFeed else state.rearFeed

    var glassOpacity by remember { mutableFloatStateOf(0.74f) }

    val context = LocalContext.current
    val tabletBattery by produceState<Int?>(null, state.foreground) {
        val bm = context.getSystemService(BatteryManager::class.java)
        while (state.foreground) {
            value = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
            delay(5000)
        }
    }

    Box(Modifier.fillMaxSize().background(BgInk)) {
        // 1. Full-bleed live camera feed
        if (mainReceiver != null) {
            RemoteVideoSurface(mainReceiver, inset = false, modifier = Modifier.fillMaxSize())
        }
        if (!mainStatus.live) {
            Box(Modifier.fillMaxSize().background(BgInk), contentAlignment = Alignment.Center) {
                GlassBox(Modifier.padding(horizontal = 24.dp, vertical = 14.dp), radiusDp = 18f, opacity = glassOpacity) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)) {
                        Text(
                            if (state.rearMain) "REAR CAMERA" else "FRONT CAMERA",
                            color = TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(mainStatus.phase, color = TextMuted, fontSize = 13.sp)
                    }
                }
            }
        }

        // 2. Top-left: Glossy Telemetry Pills + Segmented Front/Rear Switch
        Column(
            Modifier.align(Alignment.TopStart).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val batteryLabel = if (state.batteryPct != null) "Battery" else "Tablet battery"
            val batteryVal = state.batteryPct?.let { "$it%" } ?: tabletBattery?.let { "$it%" } ?: "—"
            TelemetryPill(
                label = batteryLabel,
                value = batteryVal,
                opacity = glassOpacity,
                icon = { BatteryIcon(Modifier.size(18.dp)) },
            )
            TelemetryPill(
                label = "Temperature",
                value = state.temperatureC?.let { String.format(Locale.US, "%.1f °C", it) } ?: "—",
                opacity = glassOpacity,
                icon = { TempIcon(Modifier.size(18.dp)) },
            )
            TelemetryPill(
                label = "Ping",
                value = state.linkRttMs?.let { "$it ms" } ?: "—",
                opacity = glassOpacity,
                valueColor = if ((state.linkRttMs ?: 999) < 80) Mint else TextPrimary,
                icon = { PingIcon(Modifier.size(18.dp)) },
            )
            Spacer(Modifier.height(4.dp))
            CameraSegmentToggle(
                rearMain = state.rearMain,
                opacity = glassOpacity,
                onSelect = viewModel::selectMainCamera,
            )
        }

        // 3. Top-center: Large Glossy 16:9 Rear/Front Inset (tap to swap)
        GlassBox(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 18.dp)
                .width(280.dp)
                .height(126.dp)
                .clickable { viewModel.swapCameras() },
            radiusDp = 18f,
            opacity = glassOpacity,
            contentAlignment = Alignment.TopStart,
        ) {
            if (insetReceiver != null) {
                RemoteVideoSurface(insetReceiver, inset = true, modifier = Modifier.fillMaxSize())
            }
            if (!insetStatus.live) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(insetStatus.phase, color = TextMuted, fontSize = 12.sp)
                }
            }
            Box(
                Modifier
                    .padding(10.dp)
                    .background(Color(0x9907121B), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    if (state.rearMain) "FRONT CAMERA" else "REAR CAMERA",
                    color = TextPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                )
            }
        }

        // 4. Top-right: Diagnostics Tile + Circular Map
        Row(
            Modifier.align(Alignment.TopEnd).padding(18.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            ToolTile(
                label = "Diagnostics",
                highlighted = state.diagnosticsOpen,
                opacity = glassOpacity,
                onClick = viewModel::toggleDiagnostics,
                icon = { PulseIcon(Modifier.size(22.dp), if (state.diagnosticsOpen) Mint else TextPrimary) },
            )
            CircularMapWidget(
                state = state,
                onToggleExpand = viewModel::toggleMapExpanded,
            )
        }

        // 5. Status banner (only shown on connection error / unconfigured)
        state.statusBanner?.let { banner ->
            GlassBox(
                Modifier.align(Alignment.TopCenter).padding(top = 154.dp),
                radiusDp = 12f,
                opacity = 0.88f,
            ) {
                Text(
                    banner,
                    color = Amber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        // 6. Bottom-left: Large Glossy Directional Joystick (with 4 chevrons + glowing white knob)
        DirectionalJoystick(
            enabled = state.canDrive,
            joyX = state.joyX,
            joyY = state.joyY,
            opacity = glassOpacity,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 24.dp, bottom = 22.dp),
            onMove = viewModel::updateJoystick,
        )

        // 7. Right: Glossy Concentric Hold-to-Brake + Bottom-right Settings Tile
        Column(
            Modifier.align(Alignment.BottomEnd).padding(end = 22.dp, bottom = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            HoldToBrakeControl(
                braking = state.braking,
                opacity = glassOpacity,
                onBrakeChanged = viewModel::setBrake,
            )
            ToolTile(
                label = "Preferences",
                highlighted = state.settingsOpen,
                opacity = glassOpacity,
                onClick = { viewModel.setSettingsOpen(true) },
                icon = { GearIcon(Modifier.size(22.dp), if (state.settingsOpen) Mint else TextPrimary) },
            )
        }

        // 8. Movable & Resizable Floating Non-Modal Diagnostics Panel
        if (state.diagnosticsOpen) {
            RichDiagnosticsPanel(
                state = state,
                glassOpacity = glassOpacity,
                onGlassChange = { glassOpacity = it },
                onClose = viewModel::toggleDiagnostics,
            )
        }

        // 9. Preferences / Connection Settings Dialog
        if (state.settingsOpen) {
            SettingsDialog(state, viewModel)
        }
    }
}

@Composable
private fun TelemetryPill(
    label: String,
    value: String,
    opacity: Float,
    valueColor: Color = TextPrimary,
    icon: @Composable () -> Unit,
) {
    GlassBox(Modifier.width(232.dp).height(38.dp), radiusDp = 14f, opacity = opacity, contentAlignment = Alignment.CenterStart) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            icon()
            Text(label, color = TextPrimary.copy(alpha = 0.9f), fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value, color = valueColor, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun CameraSegmentToggle(rearMain: Boolean, opacity: Float, onSelect: (Boolean) -> Unit) {
    GlassBox(Modifier.width(232.dp).height(44.dp), radiusDp = 16f, opacity = opacity) {
        Row(Modifier.fillMaxSize().padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(false to "Front view", true to "Rear view").forEach { (isRear, title) ->
                val active = rearMain == isRear
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (active) Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.24f), Color.White.copy(alpha = 0.08f)))
                            else Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
                        )
                        .border(
                            width = if (active) 1.dp else 0.dp,
                            color = if (active) Color.White.copy(alpha = 0.35f) else Color.Transparent,
                            shape = RoundedCornerShape(12.dp),
                        )
                        .clickable { onSelect(isRear) },
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        CameraIcon(Modifier.size(14.dp), if (active) TextPrimary else TextMuted)
                        Text(title, color = if (active) TextPrimary else TextMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolTile(
    label: String,
    highlighted: Boolean,
    opacity: Float,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    GlassBox(
        Modifier.width(88.dp).height(64.dp).clickable(onClick = onClick),
        radiusDp = 16f,
        opacity = opacity,
        highlighted = highlighted,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            icon()
            Text(label, color = if (highlighted) Mint else TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
private fun DirectionalJoystick(
    enabled: Boolean,
    joyX: Float,
    joyY: Float,
    opacity: Float,
    modifier: Modifier = Modifier,
    onMove: (Float, Float, Boolean) -> Unit,
) {
    Box(
        modifier
            .size(182.dp)
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    listOf(
                        Color(0xFF3E5A6C).copy(alpha = opacity * 0.68f),
                        Color(0xFF0A1620).copy(alpha = (opacity + 0.14f).coerceAtMost(0.95f)),
                    )
                )
            )
            .border(
                1.6.dp,
                Brush.verticalGradient(listOf(if (enabled) Color.White.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.10f))),
                CircleShape,
            )
            .pointerInput(enabled) {
                detectDragGestures(
                    onDragStart = { pos ->
                        if (!enabled) return@detectDragGestures
                        val r = size.width / 2f
                        onMove(((pos.x - r) / r).coerceIn(-1f, 1f), ((pos.y - r) / r).coerceIn(-1f, 1f), true)
                    },
                    onDragEnd = { onMove(0f, 0f, false) },
                    onDragCancel = { onMove(0f, 0f, false) },
                    onDrag = { change, _ ->
                        change.consume()
                        if (!enabled) return@detectDragGestures
                        val r = size.width / 2f
                        var dx = (change.position.x - r) / r
                        var dy = (change.position.y - r) / r
                        val mag = hypot(dx, dy)
                        if (mag > 1f) { dx /= mag; dy /= mag }
                        onMove(dx, dy, true)
                    }
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2f
            val c = Offset(r, r)
            val arrowColor = Color.White.copy(alpha = if (enabled) 0.82f else 0.42f)
            val stroke = Stroke(width = 3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val dist = r * 0.67f
            val s = r * 0.10f
            // Up chevron
            drawPath(Path().apply { moveTo(c.x - s, c.y - dist + s); lineTo(c.x, c.y - dist); lineTo(c.x + s, c.y - dist + s) }, arrowColor, style = stroke)
            // Down chevron
            drawPath(Path().apply { moveTo(c.x - s, c.y + dist - s); lineTo(c.x, c.y + dist); lineTo(c.x + s, c.y + dist - s) }, arrowColor, style = stroke)
            // Left chevron
            drawPath(Path().apply { moveTo(c.x - dist + s, c.y - s); lineTo(c.x - dist, c.y); lineTo(c.x - dist + s, c.y + s) }, arrowColor, style = stroke)
            // Right chevron
            drawPath(Path().apply { moveTo(c.x + dist - s, c.y - s); lineTo(c.x + dist, c.y); lineTo(c.x + dist - s, c.y + s) }, arrowColor, style = stroke)

            // Center glowing white thumb knob
            val knob = Offset(c.x + joyX * r * 0.50f, c.y + joyY * r * 0.50f)
            drawCircle(Color.White.copy(alpha = if (enabled) 0.20f else 0.08f), radius = r * 0.30f, center = knob)
            drawCircle(if (enabled) Color(0xFFF7FAFC) else Color(0xFFB5C4CE), radius = r * 0.23f, center = knob)
        }
    }
}

@Composable
private fun HoldToBrakeControl(braking: Boolean, opacity: Float, onBrakeChanged: (Boolean) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .size(92.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(
                            (if (braking) Amber else Color(0xFF4C6B7E)).copy(alpha = opacity * 0.72f),
                            Color(0xFF0A1620).copy(alpha = (opacity + 0.15f).coerceAtMost(0.95f)),
                        )
                    )
                )
                .border(
                    1.6.dp,
                    Brush.verticalGradient(listOf(if (braking) Amber else Color.White.copy(alpha = 0.5f), Color.White.copy(alpha = 0.12f))),
                    CircleShape,
                )
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown()
                        onBrakeChanged(true)
                        waitForUpOrCancellation()
                        onBrakeChanged(false)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(56.dp)) {
                val c = Offset(size.width / 2f, size.height / 2f)
                val col = if (braking) Amber else TextPrimary
                drawCircle(col, radius = size.minDimension * 0.32f, center = c, style = Stroke(width = 3.2f))
                drawArc(col, startAngle = -42f, sweepAngle = 84f, useCenter = false, style = Stroke(width = 3.2f, cap = StrokeCap.Round))
                drawArc(col, startAngle = 138f, sweepAngle = 84f, useCenter = false, style = Stroke(width = 3.2f, cap = StrokeCap.Round))
            }
            Text("B", color = if (braking) Amber else TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
        }
        Text("Hold to brake", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun CircularMapWidget(state: HelmState, onToggleExpand: () -> Unit) {
    val size = if (state.mapExpanded) 250.dp else 138.dp
    val shape = if (state.mapExpanded) RoundedCornerShape(22.dp) else CircleShape
    Box(
        Modifier
            .size(size)
            .clip(shape)
            .background(Color(0xFF1A2D3C))
            .border(1.8.dp, Color.White.copy(alpha = 0.35f), shape)
            .clickable(onClick = onToggleExpand),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = this.size.width / 2f
            val cy = this.size.height / 2f
            for (step in -4..4) {
                drawLine(Color(0x22FFFFFF), Offset(0f, cy + step * 26f), Offset(this.size.width, cy + step * 26f))
                drawLine(Color(0x22FFFFFF), Offset(cx + step * 26f, 0f), Offset(cx + step * 26f, this.size.height))
            }
            val rad = Math.toRadians((state.location?.bearingDeg ?: 0f).toDouble()).toFloat()
            val tip = Offset(cx + sin(rad) * 18f, cy - cos(rad) * 18f)
            val markerColor = if (state.location != null) Mint else TextMuted
            drawCircle(markerColor.copy(alpha = 0.25f), radius = 16f, center = Offset(cx, cy))
            drawCircle(markerColor, radius = 8f, center = Offset(cx, cy))
            drawLine(markerColor, Offset(cx, cy), tip, strokeWidth = 4f, cap = StrokeCap.Round)
        }
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 10.dp)
                .background(Color(0xCC09121B), RoundedCornerShape(10.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp)
        ) {
            Text(
                text = state.location?.badgeText ?: "NO GNSS",
                color = if (state.location != null) Mint else TextMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun RichDiagnosticsPanel(
    state: HelmState,
    glassOpacity: Float,
    onGlassChange: (Float) -> Unit,
    onClose: () -> Unit,
) {
    var offsetX by remember { mutableFloatStateOf(360f) }
    var offsetY by remember { mutableFloatStateOf(52f) }
    var panelWidth by remember { mutableFloatStateOf(390f) }
    val shape = RoundedCornerShape(20.dp)

    Column(
        Modifier
            .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
            .width(panelWidth.dp)
            .clip(shape)
            .background(Color(0xFF0D171F).copy(alpha = (glassOpacity + 0.14f).coerceIn(0.25f, 0.96f)))
            .border(1.4.dp, CardBorder, shape)
            .pointerInput(Unit) {
                detectDragGestures { change, drag ->
                    change.consume()
                    offsetX = (offsetX + drag.x).coerceIn(12f, 820f)
                    offsetY = (offsetY + drag.y).coerceIn(12f, 360f)
                }
            }
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Header
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PulseIcon(Modifier.size(20.dp), TextPrimary)
            Text("Diagnostics", color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text("✕", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable(onClick = onClose).padding(4.dp))
        }

        // Side-by-side Front & Rear Camera Cards
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CameraDiagCard("Front camera", state.frontFeed, Modifier.weight(1f))
            CameraDiagCard("Rear camera", state.rearFeed, Modifier.weight(1f))
        }

        // Connection Section
        DiagSectionCard(
            title = "Viewer connection",
            status = if (state.connected) "Connected" else if (state.frontFeed.live || state.rearFeed.live) "Video only" else "Offline",
            statusOk = state.connected || state.frontFeed.live,
            rows = listOf(
                "Video transport" to "WebRTC / WHEP",
                "Network round trip" to (state.linkRttMs?.let { "$it ms" } ?: "—"),
                "Motor watchdog" to if (state.watchdogOk) "Active" else "Idle / Stopped",
            ),
        )

        // Raspberry Pi Section
        DiagSectionCard(
            title = "Raspberry Pi 5",
            status = if (state.temperatureC != null) "Online" else "Waiting",
            statusOk = state.temperatureC != null,
            rows = listOf(
                "Pi temperature" to (state.temperatureC?.let { String.format(Locale.US, "%.1f °C", it) } ?: "—"),
                "Front decoder" to state.frontFeed.decoder,
                "GNSS" to (state.location?.badgeText ?: "No fix"),
            ),
        )

        // Glass opacity slider + corner resize handle
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Glass ${(glassOpacity * 100).toInt()}%", color = TextMuted, fontSize = 12.sp)
            Slider(
                value = glassOpacity,
                onValueChange = onGlassChange,
                valueRange = 0.25f..0.92f,
                modifier = Modifier.weight(1f).height(26.dp),
            )
            Box(
                Modifier
                    .size(28.dp)
                    .pointerInput(Unit) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            panelWidth = (panelWidth + drag.x * 0.5f).coerceIn(330f, 520f)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text("↘", color = TextMuted, fontSize = 16.sp)
            }
        }
    }
}

@Composable
private fun CameraDiagCard(title: String, feed: FeedStatus, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .clip(shape)
            .background(Color(0xFF121E28).copy(alpha = 0.7f))
            .border(1.dp, CardBorder, shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CameraIcon(Modifier.size(14.dp), TextPrimary)
            Text(title, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        Text(feed.phase, color = if (feed.live) Mint else Amber, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(2.dp))
        DiagKv("Received", if (feed.live) "${feed.fps} fps" else "0 fps")
        DiagKv("Bitrate", if (feed.live) "${feed.kbps} kb/s" else "0 kb/s")
        DiagKv("Resolution", if (feed.width > 0) "${feed.width}×${feed.height}" else "—")
    }
}

@Composable
private fun DiagSectionCard(title: String, status: String, statusOk: Boolean, rows: List<Pair<String, String>>) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color(0xFF121E28).copy(alpha = 0.7f))
            .border(1.dp, CardBorder, shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(status, color = if (statusOk) Mint else Amber, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        rows.forEach { (k, v) -> DiagKv(k, v) }
    }
}

@Composable
private fun DiagKv(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = TextMuted, fontSize = 11.sp, maxLines = 1)
        Text(value, color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, textAlign = TextAlign.End)
    }
}

@Composable
private fun SettingsDialog(state: HelmState, viewModel: HelmViewModel) {
    var baseUrl by remember(state.config) { mutableStateOf(state.config.baseUrl) }
    var front by remember(state.config) { mutableStateOf(state.config.frontWhepUrl) }
    var rear by remember(state.config) { mutableStateOf(state.config.rearWhepUrl) }
    var token by remember { mutableStateOf(viewModel.bearerToken) }

    Box(
        Modifier.fillMaxSize().background(Color(0x99000000)).clickable { viewModel.setSettingsOpen(false) },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .width(520.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF12212E))
                .border(1.dp, CardBorder, RoundedCornerShape(20.dp))
                .clickable(enabled = false) {}
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Preferences · Connections", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            OutlinedTextField(baseUrl, { baseUrl = it }, label = { Text("Vehicle HTTPS Base URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(front, { front = it }, label = { Text("Front WHEP URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(rear, { rear = it }, label = { Text("Rear WHEP URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(token, { token = it }, label = { Text("Session Bearer Token (memory-only)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { viewModel.setSettingsOpen(false) }) { Text("Close") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = {
                    viewModel.applyConfig(
                        state.config.copy(baseUrl = baseUrl.trim(), frontWhepUrl = front.trim(), rearWhepUrl = rear.trim()),
                        token,
                    )
                    viewModel.setSettingsOpen(false)
                }) {
                    Text("Apply & Connect")
                }
            }
        }
    }
}

// --- Original crisp vector HUD icons ---

@Composable
private fun BatteryIcon(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val s = Stroke(width = 1.8f)
        drawRoundRect(TextPrimary, Offset(1f, h * 0.22f), Size(w * 0.80f, h * 0.56f), CornerRadius(3f, 3f), style = s)
        drawRect(TextPrimary, Offset(w * 0.85f, h * 0.36f), Size(w * 0.12f, h * 0.28f))
        drawRect(Mint, Offset(4f, h * 0.32f), Size(w * 0.45f, h * 0.36f))
    }
}

@Composable
private fun TempIcon(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val cx = size.width / 2f; val h = size.height
        drawLine(TextPrimary, Offset(cx, h * 0.15f), Offset(cx, h * 0.65f), strokeWidth = 3f, cap = StrokeCap.Round)
        drawCircle(TextPrimary, radius = h * 0.19f, center = Offset(cx, h * 0.76f))
    }
}

@Composable
private fun PingIcon(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val st = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawLine(TextPrimary, Offset(w * 0.15f, h * 0.35f), Offset(w * 0.82f, h * 0.35f), strokeWidth = 1.8f, cap = StrokeCap.Round)
        drawPath(Path().apply { moveTo(w * 0.64f, h * 0.18f); lineTo(w * 0.84f, h * 0.35f); lineTo(w * 0.64f, h * 0.52f) }, TextPrimary, style = st)
        drawLine(TextPrimary, Offset(w * 0.85f, h * 0.68f), Offset(w * 0.18f, h * 0.68f), strokeWidth = 1.8f, cap = StrokeCap.Round)
        drawPath(Path().apply { moveTo(w * 0.36f, h * 0.52f); lineTo(w * 0.16f, h * 0.68f); lineTo(w * 0.36f, h * 0.84f) }, TextPrimary, style = st)
    }
}

@Composable
private fun CameraIcon(modifier: Modifier = Modifier, tint: Color = TextPrimary) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        drawRoundRect(tint, Offset(1f, h * 0.22f), Size(w * 0.66f, h * 0.56f), CornerRadius(3f, 3f), style = Stroke(1.8f))
        drawPath(Path().apply { moveTo(w * 0.68f, h * 0.42f); lineTo(w * 0.94f, h * 0.25f); lineTo(w * 0.94f, h * 0.75f); lineTo(w * 0.68f, h * 0.58f); close() }, tint, style = Stroke(1.8f, join = StrokeJoin.Round))
    }
}

@Composable
private fun PulseIcon(modifier: Modifier = Modifier, tint: Color = TextPrimary) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        drawPath(
            Path().apply {
                moveTo(w * 0.08f, h * 0.52f)
                lineTo(w * 0.30f, h * 0.52f)
                lineTo(w * 0.44f, h * 0.18f)
                lineTo(w * 0.60f, h * 0.84f)
                lineTo(w * 0.74f, h * 0.52f)
                lineTo(w * 0.92f, h * 0.52f)
            },
            tint,
            style = Stroke(width = 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
private fun GearIcon(modifier: Modifier = Modifier, tint: Color = TextPrimary) {
    Canvas(modifier) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val rOuter = size.minDimension * 0.36f
        val rInner = size.minDimension * 0.16f
        drawCircle(tint, radius = rOuter, center = c, style = Stroke(2.2f))
        drawCircle(tint, radius = rInner, center = c, style = Stroke(2.0f))
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0).toFloat()
            drawLine(
                tint,
                Offset(c.x + cos(a) * (rOuter - 1f), c.y + sin(a) * (rOuter - 1f)),
                Offset(c.x + cos(a) * (rOuter + 4.5f), c.y + sin(a) * (rOuter + 4.5f)),
                strokeWidth = 2.5f,
                cap = StrokeCap.Round,
            )
        }
    }
}
