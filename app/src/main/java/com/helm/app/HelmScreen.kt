package com.helm.app

import android.app.Activity
import android.os.BatteryManager
import android.view.WindowManager
import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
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
private val PanelSurface = Color(0xFF101D28)
private val SubCardSurface = Color(0xFF152431)
private val TextPrimary = Color(0xFFF2F6F9)
private val TextMuted = Color(0xFFA6B9C7)
private val Mint = Color(0xFF5EE3BA)
private val Amber = Color(0xFFFFC168)
private val CardBorder = Color(0xFF283A48)

@Composable
fun HelmApp(viewModel: HelmViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    DisposableEffect(state.prefs.keepAwake) {
        val window = (context as? Activity)?.window
        if (state.prefs.keepAwake) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {}
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Mint,
            onPrimary = BgInk,
            background = BgInk,
            surface = PanelSurface,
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
    opacity: Float = 0.74f,
    highlighted: Boolean = false,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(radiusDp.dp)
    val topTint = if (highlighted) Color(0xFF4F877D) else Color(0xFF567588)
    val rimTop = if (highlighted) Mint.copy(alpha = 0.75f) else Color.White.copy(alpha = 0.42f)
    val rimBottom = if (highlighted) Mint.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.09f)
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        topTint.copy(alpha = (opacity * 0.72f).coerceIn(0.10f, 0.95f)),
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
private fun OverlayContainer(
    id: OverlayId,
    state: HelmState,
    viewModel: HelmViewModel,
    modifier: Modifier = Modifier,
    editShape: Shape = RoundedCornerShape(16.dp),
    content: @Composable () -> Unit,
) {
    val item = state.prefs.item(id)
    if (!item.visible && !state.layoutEditing) return
    val density = LocalDensity.current.density
    val editing = state.layoutEditing
    val selected = editing && state.selectedOverlay == id

    Box(
        modifier = modifier
            .offset(item.offsetX.dp, item.offsetY.dp)
            .graphicsLayer {
                scaleX = item.scale
                scaleY = item.scale
                alpha = if (!item.visible && editing) 0.42f else 1f
            }
            .then(
                if (editing) {
                    Modifier
                        .border(
                            width = if (selected) 2.dp else 1.dp,
                            color = if (selected) Mint else Color.White.copy(alpha = 0.45f),
                            shape = editShape,
                        )
                        .pointerInput(id) {
                            detectDragGestures(
                                onDragStart = { viewModel.selectOverlay(id) },
                            ) { change, drag ->
                                change.consume()
                                viewModel.moveOverlay(id, drag.x / density, drag.y / density)
                            }
                        }
                        .clickable { viewModel.selectOverlay(id) }
                } else {
                    Modifier
                }
            )
    ) {
        content()
    }
}

@Composable
private fun DrivingHud(state: HelmState, viewModel: HelmViewModel) {
    val cameras = LocalCameras.current
    val mainReceiver = if (state.rearMain) cameras.rear else cameras.front
    val insetReceiver = if (state.rearMain) cameras.front else cameras.rear
    val mainStatus = if (state.rearMain) state.rearFeed else state.frontFeed
    val insetStatus = if (state.rearMain) state.frontFeed else state.rearFeed
    val opacity = state.prefs.glassOpacity
    val haptics = LocalHapticFeedback.current

    val context = LocalContext.current
    val tabletBattery by produceState<Int?>(null, state.foreground) {
        val bm = context.getSystemService(BatteryManager::class.java)
        while (state.foreground) {
            value = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
            delay(5000)
        }
    }

    BackHandler(state.settingsOpen || state.layoutEditing || state.diagnosticsFloating || state.mapExpanded) {
        when {
            state.settingsOpen -> viewModel.setSettingsOpen(false)
            state.layoutEditing -> viewModel.setLayoutEditing(false)
            state.diagnosticsFloating -> viewModel.setDiagnosticsFloating(false)
            state.mapExpanded -> viewModel.toggleMapExpanded()
        }
    }

    Box(Modifier.fillMaxSize().background(BgInk)) {
        // 1. Full-bleed primary camera
        if (mainReceiver != null) {
            RemoteVideoSurface(
                receiver = mainReceiver,
                inset = false,
                fitImage = state.prefs.fitImage,
                cornerRadiusDp = 0f,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (!mainStatus.live) {
            Box(Modifier.fillMaxSize().background(BgInk), contentAlignment = Alignment.Center) {
                GlassBox(radiusDp = 18f, opacity = opacity) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 28.dp, vertical = 14.dp),
                    ) {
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

        // 2. Top-left: Telemetry Pills + Front/Rear Switch
        Column(
            Modifier.align(Alignment.TopStart).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OverlayContainer(OverlayId.Telemetry, state, viewModel) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val batteryLabel = if (state.batteryPct != null) "Battery" else "Tablet battery"
                    val batteryVal = state.batteryPct?.let { "$it%" } ?: tabletBattery?.let { "$it%" } ?: "—"
                    TelemetryPill(batteryLabel, batteryVal, opacity) { BatteryIcon(Modifier.size(18.dp)) }
                    TelemetryPill(
                        "Temperature",
                        state.temperatureC?.let { String.format(Locale.US, "%.1f °C", it) } ?: "—",
                        opacity,
                    ) { TempIcon(Modifier.size(18.dp)) }
                    TelemetryPill(
                        "Ping",
                        state.linkRttMs?.let { "$it ms" } ?: "—",
                        opacity,
                        valueColor = if ((state.linkRttMs ?: 999) < 80) Mint else TextPrimary,
                    ) { PingIcon(Modifier.size(18.dp)) }
                }
            }

            OverlayContainer(OverlayId.CameraSwitch, state, viewModel) {
                CameraSegmentToggle(
                    rearMain = state.rearMain,
                    opacity = opacity,
                    onSelect = { rear ->
                        if (!state.layoutEditing) {
                            if (state.prefs.haptics) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.selectMainCamera(rear)
                        }
                    },
                )
            }
        }

        // 3. Top-center: Curved 16:9 Rear/Front Inset
        OverlayContainer(
            id = OverlayId.RearInset,
            state = state,
            viewModel = viewModel,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 22.dp),
            editShape = RoundedCornerShape(20.dp),
        ) {
            val insetShape = RoundedCornerShape(20.dp)
            Box(
                Modifier
                    .width(424.dp)
                    .height(238.dp)
                    .clip(insetShape)
                    .background(Color(0xFF0A141D))
                    .clickable(enabled = !state.layoutEditing) {
                        if (state.prefs.haptics) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        viewModel.swapCameras()
                    }
            ) {
                if (insetReceiver != null) {
                    RemoteVideoSurface(
                        receiver = insetReceiver,
                        inset = true,
                        fitImage = false,
                        cornerRadiusDp = 20f,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (!insetStatus.live) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(insetStatus.phase, color = TextMuted, fontSize = 13.sp)
                    }
                }
                // Crisp rounded rim drawn over the clipped surface
                Box(
                    Modifier
                        .matchParentSize()
                        .border(
                            1.6.dp,
                            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.45f), Color.White.copy(alpha = 0.12f))),
                            insetShape,
                        )
                )
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp)
                        .background(Color(0xA807121B), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        if (state.rearMain) "FRONT CAMERA" else "REAR CAMERA",
                        color = TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                    )
                }
            }
        }

        // 4. Top-right: Circular MapLibre Map (Diagnostics lives inside Settings)
        OverlayContainer(
            id = OverlayId.Map,
            state = state,
            viewModel = viewModel,
            modifier = Modifier.align(Alignment.TopEnd).padding(22.dp),
            editShape = CircleShape,
        ) {
            CircularMapPreview(
                state = state,
                onOpenExpanded = { if (!state.layoutEditing) viewModel.toggleMapExpanded() },
            )
        }

        // 5. Connection error banner (hidden while editing layout)
        if (!state.layoutEditing) {
            state.statusBanner?.let { banner ->
                GlassBox(
                    Modifier.align(Alignment.TopCenter).padding(top = 274.dp),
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
        }

        // 6. Bottom-left: Directional Joystick
        OverlayContainer(
            id = OverlayId.Joystick,
            state = state,
            viewModel = viewModel,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 36.dp, bottom = 36.dp),
            editShape = CircleShape,
        ) {
            DirectionalJoystick(
                enabled = state.canDrive,
                joyX = state.joyX,
                joyY = state.joyY,
                opacity = opacity,
                onMove = viewModel::updateJoystick,
            )
        }

        // 7a. Bottom-right driving zone: Hold-to-Brake (aligned with Joystick, independent of Settings)
        OverlayContainer(
            id = OverlayId.Brake,
            state = state,
            viewModel = viewModel,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 56.dp, bottom = 132.dp),
            editShape = RoundedCornerShape(24.dp),
        ) {
            HoldToBrakeControl(
                braking = state.braking,
                enabled = !state.layoutEditing,
                opacity = opacity,
                onBrakeChanged = { pressed ->
                    if (pressed && state.prefs.haptics) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    viewModel.setBrake(pressed)
                },
            )
        }

        // 7b. Bottom-right corner: Clean floating Settings button (no box around it)
        OverlayContainer(
            id = OverlayId.SettingsBtn,
            state = state,
            viewModel = viewModel,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 28.dp, bottom = 22.dp),
            editShape = RoundedCornerShape(14.dp),
        ) {
            FloatingSettingsButton(
                highlighted = state.settingsOpen,
                onClick = { if (!state.layoutEditing) viewModel.setSettingsOpen(true) },
            )
        }

        // 8. On-Screen Overlay Layout Editor Bar
        if (state.layoutEditing) {
            LayoutEditorBar(
                state = state,
                viewModel = viewModel,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp),
            )
        }

        // 9. Optional Floating Diagnostics Card (launched from Settings -> Diagnostics)
        if (state.diagnosticsFloating) {
            FloatingDiagnosticsCard(
                state = state,
                glassOpacity = opacity,
                onGlassChange = { v -> viewModel.updateHudPrefs { it.copy(glassOpacity = v) } },
                onClose = { viewModel.setDiagnosticsFloating(false) },
            )
        }

        // 9b. Expanded interactive MapLibre modal
        if (state.mapExpanded) {
            ExpandedMapModal(state, viewModel)
        }

        // 10. Tabbed Settings / Preferences Sheet
        if (state.settingsOpen) {
            SettingsSheet(state, viewModel)
        }
    }
}

@Composable
private fun LayoutEditorBar(state: HelmState, viewModel: HelmViewModel, modifier: Modifier = Modifier) {
    val selected = state.selectedOverlay
    val item = state.prefs.item(selected)
    Column(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xF20D171F))
            .border(1.2.dp, Mint, RoundedCornerShape(18.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Editing: ${selected.title} (${(item.scale * 100).roundToInt()}%)",
                color = TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
            TextButton(onClick = { viewModel.scaleOverlay(selected, -0.08f) }) { Text("Smaller") }
            TextButton(onClick = { viewModel.scaleOverlay(selected, 0.08f) }) { Text("Larger") }
            if (!selected.required) {
                TextButton(onClick = { viewModel.toggleOverlayVisible(selected) }) {
                    Text(if (item.visible) "Hide" else "Show")
                }
            }
            TextButton(onClick = { viewModel.resetOverlay(selected) }) { Text("Reset") }
            Button(onClick = { viewModel.setLayoutEditing(false) }) { Text("Done") }
        }
        Text("Tap any overlay to select · Drag to reposition · Driving is locked while editing", color = TextMuted, fontSize = 11.sp)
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
    GlassBox(Modifier.width(250.dp).height(42.dp), radiusDp = 15f, opacity = opacity, contentAlignment = Alignment.CenterStart) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            icon()
            Text(label, color = TextPrimary.copy(alpha = 0.9f), fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value, color = valueColor, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun CameraSegmentToggle(rearMain: Boolean, opacity: Float, onSelect: (Boolean) -> Unit) {
    GlassBox(Modifier.width(250.dp).height(48.dp), radiusDp = 16f, opacity = opacity) {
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
                        CameraIcon(Modifier.size(15.dp), if (active) TextPrimary else TextMuted)
                        Text(title, color = if (active) TextPrimary else TextMuted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingSettingsButton(
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val textShadow = Shadow(color = Color(0xCC000000), offset = Offset(0f, 1.5f), blurRadius = 6f)
    Column(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(if (highlighted) Mint.copy(alpha = 0.22f) else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            GearIcon(Modifier.size(30.dp), if (highlighted) Mint else TextPrimary)
        }
        Text(
            "Settings",
            color = if (highlighted) Mint else TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            style = androidx.compose.ui.text.TextStyle(shadow = textShadow),
            maxLines = 1,
        )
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
            .size(214.dp)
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
            drawPath(Path().apply { moveTo(c.x - s, c.y - dist + s); lineTo(c.x, c.y - dist); lineTo(c.x + s, c.y - dist + s) }, arrowColor, style = stroke)
            drawPath(Path().apply { moveTo(c.x - s, c.y + dist - s); lineTo(c.x, c.y + dist); lineTo(c.x + s, c.y + dist - s) }, arrowColor, style = stroke)
            drawPath(Path().apply { moveTo(c.x - dist + s, c.y - s); lineTo(c.x - dist, c.y); lineTo(c.x - dist + s, c.y + s) }, arrowColor, style = stroke)
            drawPath(Path().apply { moveTo(c.x + dist - s, c.y - s); lineTo(c.x + dist, c.y); lineTo(c.x + dist - s, c.y + s) }, arrowColor, style = stroke)

            val knob = Offset(c.x + joyX * r * 0.50f, c.y + joyY * r * 0.50f)
            drawCircle(Color.White.copy(alpha = if (enabled) 0.20f else 0.08f), radius = r * 0.30f, center = knob)
            drawCircle(if (enabled) Color(0xFFF7FAFC) else Color(0xFFB5C4CE), radius = r * 0.23f, center = knob)
        }
    }
}

@Composable
private fun HoldToBrakeControl(braking: Boolean, enabled: Boolean, opacity: Float, onBrakeChanged: (Boolean) -> Unit) {
    val labelShadow = Shadow(color = Color(0xCC000000), offset = Offset(0f, 1.5f), blurRadius = 6f)
    Column(
        Modifier.padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .size(134.dp)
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
                    1.8.dp,
                    Brush.verticalGradient(listOf(if (braking) Amber else Color.White.copy(alpha = 0.5f), Color.White.copy(alpha = 0.12f))),
                    CircleShape,
                )
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    awaitEachGesture {
                        awaitFirstDown()
                        onBrakeChanged(true)
                        waitForUpOrCancellation()
                        onBrakeChanged(false)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(78.dp)) {
                val c = Offset(size.width / 2f, size.height / 2f)
                val col = if (braking) Amber else TextPrimary
                drawCircle(col, radius = size.minDimension * 0.32f, center = c, style = Stroke(width = 4.2f))
                drawArc(col, startAngle = -42f, sweepAngle = 84f, useCenter = false, style = Stroke(width = 4.2f, cap = StrokeCap.Round))
                drawArc(col, startAngle = 138f, sweepAngle = 84f, useCenter = false, style = Stroke(width = 4.2f, cap = StrokeCap.Round))
            }
            Text("B", color = if (braking) Amber else TextPrimary, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
        }
        Text(
            "Hold to brake",
            color = TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            style = androidx.compose.ui.text.TextStyle(shadow = labelShadow),
        )
    }
}

@Composable
private fun DiagnosticsContent(state: HelmState) {
    val piLoadText = buildString {
        state.piCpuPct?.let { append(String.format(Locale.US, "%.0f%% CPU", it)) }
        if (state.piMemUsedMb != null && state.piMemTotalMb != null) {
            if (isNotEmpty()) append(" · ")
            append("${state.piMemUsedMb}/${state.piMemTotalMb} MB")
        }
    }.ifBlank { "—" }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CameraDiagCard("Front camera", state.frontFeed, Modifier.weight(1f))
            CameraDiagCard("Rear camera", state.rearFeed, Modifier.weight(1f))
        }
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
        DiagSectionCard(
            title = "Raspberry Pi 5",
            status = if (state.temperatureC != null) "Online" else "Waiting",
            statusOk = state.temperatureC != null,
            rows = listOf(
                "CPU / Memory" to piLoadText,
                "Temperature" to (state.temperatureC?.let { String.format(Locale.US, "%.1f °C", it) } ?: "—"),
                "Front decoder" to state.frontFeed.decoder,
                "GNSS" to (state.location?.badgeText ?: "${state.gnssLabel} (${state.gnssSatellites} sats)"),
            ),
        )
    }
}

@Composable
private fun FloatingDiagnosticsCard(
    state: HelmState,
    glassOpacity: Float,
    onGlassChange: (Float) -> Unit,
    onClose: () -> Unit,
) {
    var offsetX by remember { mutableFloatStateOf(260f) }
    var offsetY by remember { mutableFloatStateOf(28f) }
    val shape = RoundedCornerShape(20.dp)

    Column(
        Modifier
            .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
            .width(420.dp)
            .heightIn(max = 520.dp)
            .clip(shape)
            .background(Color(0xFF0D171F).copy(alpha = (glassOpacity + 0.14f).coerceIn(0.30f, 0.96f)))
            .border(1.4.dp, CardBorder, shape)
            .pointerInput(Unit) {
                detectDragGestures { change, drag ->
                    change.consume()
                    offsetX = (offsetX + drag.x).coerceIn(12f, 820f)
                    offsetY = (offsetY + drag.y).coerceIn(12f, 260f)
                }
            }
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PulseIcon(Modifier.size(20.dp), Mint)
            Text("Diagnostics", color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text("✕", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable(onClick = onClose).padding(6.dp))
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            DiagnosticsContent(state)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Glass ${(glassOpacity * 100).roundToInt()}%", color = TextMuted, fontSize = 12.sp)
            Slider(
                value = glassOpacity,
                onValueChange = onGlassChange,
                valueRange = 0.25f..0.95f,
                modifier = Modifier.weight(1f).height(26.dp),
            )
        }
    }
}

@Composable
private fun CameraDiagCard(title: String, feed: FeedStatus, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .clip(shape)
            .background(SubCardSurface.copy(alpha = 0.85f))
            .border(1.dp, CardBorder, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CameraIcon(Modifier.size(14.dp), TextPrimary)
            Text(title, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        Text(feed.phase, color = if (feed.live) Mint else Amber, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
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
            .background(SubCardSurface.copy(alpha = 0.85f))
            .border(1.dp, CardBorder, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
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
        Text(label, color = TextMuted, fontSize = 12.sp, maxLines = 1)
        Spacer(Modifier.width(8.dp))
        Text(value, color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
    }
}

private enum class SettingsTab(val label: String) {
    Connections("Connections"),
    Overlay("Overlay"),
    Controls("Controls"),
    Diagnostics("Diagnostics"),
}

@Composable
private fun SettingsSheet(state: HelmState, viewModel: HelmViewModel) {
    var activeTab by remember { mutableStateOf(SettingsTab.Connections) }
    var quickHost by remember { mutableStateOf("") }
    var baseUrl by remember(state.config) { mutableStateOf(state.config.baseUrl) }
    var front by remember(state.config) { mutableStateOf(state.config.frontWhepUrl) }
    var rear by remember(state.config) { mutableStateOf(state.config.rearWhepUrl) }
    var token by remember { mutableStateOf(viewModel.bearerToken) }
    var showToken by remember { mutableStateOf(false) }

    Box(
        Modifier.fillMaxSize().background(Color(0xA6000000)).clickable { viewModel.setSettingsOpen(false) },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .width(620.dp)
                .fillMaxHeight(0.88f)
                .clip(RoundedCornerShape(22.dp))
                .background(PanelSurface)
                .border(1.2.dp, CardBorder, RoundedCornerShape(22.dp))
                .clickable(enabled = false) {}
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Settings", color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("✕", color = TextMuted, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { viewModel.setSettingsOpen(false) }.padding(6.dp))
            }

            // Tab bar
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsTab.entries.forEach { tab ->
                    val selected = activeTab == tab
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) Mint.copy(alpha = 0.22f) else SubCardSurface)
                            .border(1.dp, if (selected) Mint else CardBorder, RoundedCornerShape(12.dp))
                            .clickable { activeTab = tab }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(tab.label, color = if (selected) Mint else TextMuted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // Tab body
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (activeTab) {
                    SettingsTab.Connections -> {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                quickHost,
                                { quickHost = it },
                                label = { Text("Quick Host / IP (e.g. raspberrypi.local)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedButton(onClick = {
                                val filled = EndpointValidator.fillFromHost(quickHost)
                                if (filled.hasEndpoints) {
                                    baseUrl = filled.baseUrl
                                    front = filled.frontWhepUrl
                                    rear = filled.rearWhepUrl
                                }
                            }) { Text("Fill URLs") }
                        }
                        OutlinedTextField(baseUrl, { baseUrl = it }, label = { Text("Vehicle HTTPS Base URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(front, { front = it }, label = { Text("Front WHEP URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(rear, { rear = it }, label = { Text("Rear WHEP URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(
                            token,
                            { token = it },
                            label = { Text("Session Bearer Token (memory-only)") },
                            singleLine = true,
                            visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                Text(
                                    if (showToken) "Hide" else "Show",
                                    color = Mint,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clickable { showToken = !showToken }.padding(horizontal = 10.dp),
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Button(onClick = {
                                viewModel.applyConfig(
                                    ConnectionConfig(baseUrl.trim(), front.trim(), rear.trim()),
                                    token,
                                )
                                viewModel.setSettingsOpen(false)
                            }) { Text("Apply & Connect") }
                        }
                    }

                    SettingsTab.Overlay -> {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = { viewModel.setLayoutEditing(true) }, modifier = Modifier.weight(1f)) {
                                Text("Move / resize on screen")
                            }
                            OutlinedButton(onClick = viewModel::resetAllOverlays) {
                                Text("Reset layout")
                            }
                        }
                        Column {
                            Text("Glass opacity: ${(state.prefs.glassOpacity * 100).roundToInt()}%", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Slider(
                                value = state.prefs.glassOpacity,
                                onValueChange = { v -> viewModel.updateHudPrefs { it.copy(glassOpacity = v) } },
                                valueRange = 0.25f..0.95f,
                            )
                        }
                        HorizontalDivider(color = CardBorder)
                        Text("Map layer", color = TextMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MapLayer.entries.forEach { layer ->
                                val active = state.prefs.mapLayer == layer
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (active) Mint.copy(alpha = 0.22f) else SubCardSurface)
                                        .border(1.dp, if (active) Mint else CardBorder, RoundedCornerShape(10.dp))
                                        .clickable { viewModel.updateHudPrefs { it.copy(mapLayer = layer) } }
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(layer.label, color = if (active) Mint else TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        if (state.prefs.mapLayer == MapLayer.Custom) {
                            OutlinedTextField(
                                value = state.prefs.customMapStyleUrl,
                                onValueChange = { url -> viewModel.updateHudPrefs { it.copy(customMapStyleUrl = url) } },
                                label = { Text("Custom HTTPS Map Style URL") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        HorizontalDivider(color = CardBorder)
                        Text("Visible HUD overlays", color = TextMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        OverlayId.entries.forEach { id ->
                            val item = state.prefs.item(id)
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column {
                                    Text(id.title, color = TextPrimary, fontSize = 14.sp)
                                    if (id.required) Text("Always visible", color = TextMuted, fontSize = 11.sp)
                                }
                                Switch(
                                    checked = item.visible,
                                    enabled = !id.required,
                                    onCheckedChange = { viewModel.toggleOverlayVisible(id) },
                                )
                            }
                        }
                    }

                    SettingsTab.Controls -> {
                        Column {
                            Text("Max forward speed: ${String.format(Locale.US, "%.2f", state.prefs.maxLinearMps)} m/s", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Slider(
                                value = state.prefs.maxLinearMps,
                                onValueChange = { v -> viewModel.updateHudPrefs { it.copy(maxLinearMps = v) } },
                                valueRange = 0.2f..1.0f,
                            )
                        }
                        Column {
                            Text("Max turn rate: ${String.format(Locale.US, "%.2f", state.prefs.maxAngularRps)} rad/s", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Slider(
                                value = state.prefs.maxAngularRps,
                                onValueChange = { v -> viewModel.updateHudPrefs { it.copy(maxAngularRps = v) } },
                                valueRange = 0.4f..1.5f,
                            )
                        }
                        HorizontalDivider(color = CardBorder)
                        SettingSwitchRow("Fit full camera frame (no crop)", state.prefs.fitImage) { v ->
                            viewModel.updateHudPrefs { it.copy(fitImage = v) }
                        }
                        SettingSwitchRow("Keep screen awake while driving", state.prefs.keepAwake) { v ->
                            viewModel.updateHudPrefs { it.copy(keepAwake = v) }
                        }
                        SettingSwitchRow("Haptic feedback", state.prefs.haptics) { v ->
                            viewModel.updateHudPrefs { it.copy(haptics = v) }
                        }
                    }

                    SettingsTab.Diagnostics -> {
                        DiagnosticsContent(state)
                        Spacer(Modifier.height(4.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            OutlinedButton(onClick = { viewModel.setDiagnosticsFloating(true) }) {
                                Text("Float over video")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = TextPrimary, fontSize = 14.sp)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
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
        val rOuter = size.minDimension * 0.34f
        val rInner = size.minDimension * 0.14f
        val toothLen = size.minDimension * 0.13f
        val stroke = (size.minDimension * 0.085f).coerceAtLeast(2.2f)

        fun drawGear(center: Offset, color: Color, width: Float) {
            drawCircle(color, radius = rOuter, center = center, style = Stroke(width))
            drawCircle(color, radius = rInner, center = center, style = Stroke(width * 0.9f))
            for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0).toFloat()
                drawLine(
                    color,
                    Offset(center.x + cos(a) * (rOuter - width * 0.25f), center.y + sin(a) * (rOuter - width * 0.25f)),
                    Offset(center.x + cos(a) * (rOuter + toothLen), center.y + sin(a) * (rOuter + toothLen)),
                    strokeWidth = width * 1.15f,
                    cap = StrokeCap.Round,
                )
            }
        }
        drawGear(c + Offset(0f, 1.5f), Color(0x99000000), stroke + 2f)
        drawGear(c, tint, stroke)
    }
}
