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
import androidx.compose.ui.text.font.FontFamily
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
import kotlin.math.abs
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
    val a = (opacity + 0.10f).coerceIn(0.35f, 0.96f)
    val topTint = if (highlighted) Color(0xFF1F3836) else Color(0xFF172936)
    val rimTop = if (highlighted) Mint.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.28f)
    val rimBottom = if (highlighted) Mint.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.08f)
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        topTint.copy(alpha = a),
                        Color(0xFF0A141C).copy(alpha = (a + 0.04f).coerceAtMost(0.98f)),
                    )
                )
            )
            .border(1.1.dp, Brush.verticalGradient(listOf(rimTop, rimBottom)), shape),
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

        // 2. Top-left: Unified Frosted Telemetry Panel + Front/Rear Switch (total height = 192dp)
        Column(
            Modifier.align(Alignment.TopStart).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OverlayContainer(OverlayId.Telemetry, state, viewModel) {
                val batteryLabel = if (state.batteryPct != null) "Battery" else "Tablet battery"
                val batteryVal = state.batteryPct?.let { "$it%" } ?: tabletBattery?.let { "$it%" } ?: "—"
                val tempVal = state.temperatureC?.let { String.format(Locale.US, "%.1f °C", it) } ?: "—"
                val pingVal = state.linkRttMs?.let { "$it ms" } ?: "—"
                GlassBox(Modifier.width(268.dp).height(140.dp), radiusDp = 16f, opacity = opacity, contentAlignment = Alignment.Center) {
                    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 6.dp), verticalArrangement = Arrangement.SpaceEvenly) {
                        TelemetryRow(batteryLabel, batteryVal) { BatteryIcon(Modifier.size(16.dp)) }
                        HorizontalDivider(color = CardBorder.copy(alpha = 0.55f))
                        TelemetryRow("Temperature", tempVal) { TempIcon(Modifier.size(16.dp)) }
                        HorizontalDivider(color = CardBorder.copy(alpha = 0.55f))
                        TelemetryRow(
                            "Ping",
                            pingVal,
                            valueColor = if ((state.linkRttMs ?: 999) < 80) Mint else TextPrimary,
                        ) { PingIcon(Modifier.size(16.dp)) }
                    }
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

        // 3. Top-center: Curved 16:9 Rear/Front Inset (height = 192dp, matching left & right)
        OverlayContainer(
            id = OverlayId.RearInset,
            state = state,
            viewModel = viewModel,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 22.dp),
            editShape = RoundedCornerShape(18.dp),
        ) {
            val insetShape = RoundedCornerShape(18.dp)
            Box(
                Modifier
                    .width(352.dp)
                    .height(192.dp)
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
                        cornerRadiusDp = 18f,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (!insetStatus.live) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(insetStatus.phase, color = TextMuted, fontSize = 13.sp)
                    }
                }
                // Crisp rounded rim matching Settings/Diagnostics glass border
                Box(
                    Modifier
                        .matchParentSize()
                        .border(
                            1.2.dp,
                            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.08f))),
                            insetShape,
                        )
                )
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xC40A141C))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        if (state.rearMain) "FRONT CAMERA" else "REAR CAMERA",
                        color = TextPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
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
                    Modifier.align(Alignment.TopCenter).padding(top = 228.dp),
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

        // 7a. Bottom-right driving zone: Hold-to-Brake (clean circular glass button, no label)
        OverlayContainer(
            id = OverlayId.Brake,
            state = state,
            viewModel = viewModel,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 56.dp, bottom = 108.dp),
            editShape = CircleShape,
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

        // 7b. Bottom-right corner: Clean circular frosted glass Settings icon button (no label)
        OverlayContainer(
            id = OverlayId.SettingsBtn,
            state = state,
            viewModel = viewModel,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 26.dp, bottom = 26.dp),
            editShape = CircleShape,
        ) {
            FloatingSettingsButton(
                highlighted = state.settingsOpen,
                opacity = opacity,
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
                onBenchDrive = viewModel::setBenchDrive,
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
    val barAlpha = (state.prefs.glassOpacity + 0.16f).coerceIn(0.45f, 0.96f)
    Column(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xFF172936).copy(alpha = barAlpha),
                        Color(0xFF0A141C).copy(alpha = (barAlpha + 0.04f).coerceAtMost(0.98f)),
                    )
                )
            )
            .border(
                1.2.dp,
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.34f), Color.White.copy(alpha = 0.10f))),
                RoundedCornerShape(18.dp),
            )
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
private fun TelemetryRow(
    label: String,
    value: String,
    valueColor: Color = TextPrimary,
    icon: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(38.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        icon()
        Text(label, color = TextMuted, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, color = valueColor, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun CameraSegmentToggle(rearMain: Boolean, opacity: Float, onSelect: (Boolean) -> Unit) {
    GlassBox(Modifier.width(268.dp).height(44.dp), radiusDp = 14f, opacity = opacity) {
        Row(Modifier.fillMaxSize().padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(false to "Front view", true to "Rear view").forEach { (isRear, title) ->
                val active = rearMain == isRear
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (active) Color.White.copy(alpha = 0.13f) else Color.Transparent)
                        .clickable { onSelect(isRear) },
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        CameraIcon(Modifier.size(14.dp), if (active) TextPrimary else TextMuted)
                        Text(title, color = if (active) TextPrimary else TextMuted, fontSize = 13.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingSettingsButton(
    highlighted: Boolean,
    opacity: Float,
    onClick: () -> Unit,
) {
    val a = (opacity + 0.10f).coerceIn(0.35f, 0.96f)
    Box(
        Modifier
            .size(56.dp)
            .clip(CircleShape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        (if (highlighted) Color(0xFF1F3836) else Color(0xFF172936)).copy(alpha = a),
                        Color(0xFF0A141C).copy(alpha = (a + 0.04f).coerceAtMost(0.98f)),
                    )
                )
            )
            .border(
                1.2.dp,
                Brush.verticalGradient(
                    listOf(
                        if (highlighted) Mint.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.28f),
                        Color.White.copy(alpha = 0.08f),
                    )
                ),
                CircleShape,
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        GearIcon(Modifier.size(26.dp), if (highlighted) Mint else TextPrimary)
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
    val a = (opacity + 0.10f).coerceIn(0.35f, 0.96f)
    Box(
        modifier
            .size(214.dp)
            .clip(CircleShape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xFF172936).copy(alpha = a),
                        Color(0xFF0A141C).copy(alpha = (a + 0.04f).coerceAtMost(0.98f)),
                    )
                )
            )
            .border(
                1.2.dp,
                Brush.verticalGradient(listOf(if (enabled) Color.White.copy(alpha = 0.30f) else Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.08f))),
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
    val a = (opacity + 0.10f).coerceIn(0.35f, 0.96f)
    Box(
        Modifier
            .size(142.dp)
            .clip(CircleShape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        (if (braking) Color(0xFF3A2A14) else Color(0xFF172936)).copy(alpha = a),
                        Color(0xFF0A141C).copy(alpha = (a + 0.04f).coerceAtMost(0.98f)),
                    )
                )
            )
            .border(
                1.2.dp,
                Brush.verticalGradient(listOf(if (braking) Amber.copy(alpha = 0.8f) else Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0.08f))),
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
        Canvas(Modifier.size(82.dp)) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val col = if (braking) Amber else TextPrimary
            drawCircle(col, radius = size.minDimension * 0.32f, center = c, style = Stroke(width = 4.2f))
            drawArc(col, startAngle = -42f, sweepAngle = 84f, useCenter = false, style = Stroke(width = 4.2f, cap = StrokeCap.Round))
            drawArc(col, startAngle = 138f, sweepAngle = 84f, useCenter = false, style = Stroke(width = 4.2f, cap = StrokeCap.Round))
        }
        Text("B", color = if (braking) Amber else TextPrimary, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
private fun DiagnosticsContent(
    state: HelmState,
    onBenchDrive: (Float, Float, Boolean) -> Unit,
) {
    val memText = if (state.piMemUsedMb != null && state.piMemTotalMb != null) {
        "${state.piMemUsedMb} / ${state.piMemTotalMb} MB"
    } else "—"
    val gnssStatusColor = when {
        state.location != null -> Mint
        state.gnssSatsInView > 0 -> Amber
        else -> TextMuted
    }
    val linkStatus = if (state.connected) "Connected" else if (state.frontFeed.live || state.rearFeed.live) "Video only" else "Offline"

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Cameras
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("CAMERAS", color = TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.9.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                CameraDiagColumn("Front", state.frontFeed, Modifier.weight(1f))
                Box(Modifier.width(1.dp).height(76.dp).background(CardBorder.copy(alpha = 0.65f)))
                CameraDiagColumn("Rear", state.rearFeed, Modifier.weight(1f))
            }
        }

        HorizontalDivider(color = CardBorder.copy(alpha = 0.65f))

        // Onboard System
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("SYSTEM", color = TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.9.sp)
                Text(
                    if (state.temperatureC != null) "Online" else "Waiting",
                    color = if (state.temperatureC != null) Mint else Amber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    DiagKv("CPU", state.piCpuPct?.let { String.format(Locale.US, "%.0f%%", it) } ?: "—")
                    DiagKv("Temperature", state.temperatureC?.let { String.format(Locale.US, "%.1f °C", it) } ?: "—")
                    DiagKv("Decoder", state.frontFeed.decoder.substringAfterLast('.'))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    DiagKv("Memory", memText)
                    DiagKv("Watchdog", if (state.watchdogOk) "Active" else "Idle")
                    val driveText = when {
                        state.motorMode != "arduino" -> "Dry run"
                        state.motorLeftPwm == 0 && state.motorRightPwm == 0 -> "Arduino · Stop"
                        else -> "L:${state.motorDirL}${abs(state.motorLeftPwm)} R:${state.motorDirR}${abs(state.motorRightPwm)}"
                    }
                    DiagKv(
                        "Drive output",
                        driveText,
                        valueColor = if (state.motorMode == "arduino" && (state.motorLeftPwm != 0 || state.motorRightPwm != 0)) Mint else TextPrimary,
                    )
                }
            }
        }

        HorizontalDivider(color = CardBorder.copy(alpha = 0.65f))

        // Link & GNSS
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("LINK & GNSS", color = TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.9.sp)
                Text(
                    linkStatus,
                    color = if (state.connected) Mint else Amber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    DiagKv("Round trip", state.linkRttMs?.let { "$it ms" } ?: "—")
                    DiagKv("Video transport", "WebRTC / WHEP")
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    DiagKv(
                        "GNSS",
                        state.location?.badgeText ?: state.gnssLabel,
                        valueColor = gnssStatusColor,
                    )
                    DiagKv("Satellites", "${state.gnssSatellites} used · ${state.gnssSatsInView} view")
                }
            }
            if (state.location != null) {
                DiagKv("Coordinates", String.format(Locale.US, "%.6f, %.6f", state.location.latitude, state.location.longitude))
            }
        }

        HorizontalDivider(color = CardBorder.copy(alpha = 0.65f))

        // Live Motor Test & Real-Time Arduino TX/RX Log
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("MOTOR TEST & LOG", color = TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.9.sp)
                Text(
                    if (state.motorMode == "arduino") "Hold to test" else "Controller offline",
                    color = if (state.motorMode == "arduino") Mint else TextMuted,
                    fontSize = 11.sp,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BenchHoldButton("Fwd", state.connected, Modifier.weight(1f)) { onBenchDrive(0f, -0.65f, it) }
                BenchHoldButton("Rev", state.connected, Modifier.weight(1f)) { onBenchDrive(0f, 0.65f, it) }
                BenchHoldButton("Left", state.connected, Modifier.weight(1f)) { onBenchDrive(-0.65f, 0f, it) }
                BenchHoldButton("Right", state.connected, Modifier.weight(1f)) { onBenchDrive(0.65f, 0f, it) }
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .border(1.dp, CardBorder.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                        .clickable { onBenchDrive(0f, 0f, false) }
                        .padding(vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Stop", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0x88070F16))
                    .border(1.dp, CardBorder.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                if (state.motorLog.isEmpty()) {
                    Text(
                        "Waiting for serial frames...",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                } else {
                    state.motorLog.takeLast(5).forEach { line ->
                        val lineColor = when {
                            line.contains("E-STOP") || line.contains("Error") || line.contains("No reply") -> Amber
                            line.contains("Forward") || line.contains("Reverse") || line.contains("Turn") || line.contains("Fwd ") -> Mint
                            else -> TextPrimary.copy(alpha = 0.85f)
                        }
                        Text(
                            line,
                            color = lineColor,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BenchHoldButton(
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onActiveChange: (Boolean) -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (pressed) Mint.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.06f))
            .border(1.dp, if (pressed) Mint else CardBorder.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown()
                    pressed = true
                    onActiveChange(true)
                    waitForUpOrCancellation()
                    pressed = false
                    onActiveChange(false)
                }
            }
            .padding(vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (!enabled) TextMuted else if (pressed) Mint else TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun CameraDiagColumn(title: String, feed: FeedStatus, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(feed.phase, color = if (feed.live) Mint else Amber, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
        DiagKv("Rate", if (feed.live) "${feed.fps} fps" else "0 fps")
        DiagKv("Bitrate", if (feed.live) "${feed.kbps} kb/s" else "0 kb/s")
        DiagKv("Size", if (feed.width > 0) "${feed.width}×${feed.height}" else "—")
    }
}

@Composable
private fun FloatingDiagnosticsCard(
    state: HelmState,
    glassOpacity: Float,
    onBenchDrive: (Float, Float, Boolean) -> Unit,
    onClose: () -> Unit,
) {
    var compact by remember { mutableStateOf(false) }
    var offsetX by remember { mutableFloatStateOf(300f) }
    var offsetY by remember { mutableFloatStateOf(36f) }
    val density = LocalDensity.current.density

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cardW = if (compact) 430.dp else 460.dp
        val maxX = ((maxWidth - cardW - 12.dp).value * density).coerceAtLeast(24f)
        val maxY = ((maxHeight - (if (compact) 80.dp else 480.dp)).value * density).coerceAtLeast(24f)
        val shape = RoundedCornerShape(18.dp)
        val alpha = (glassOpacity + 0.14f).coerceIn(0.42f, 0.96f)

        Column(
            Modifier
                .offset { IntOffset(offsetX.coerceIn(12f, maxX).roundToInt(), offsetY.coerceIn(12f, maxY).roundToInt()) }
                .width(cardW)
                .clip(shape)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF172936).copy(alpha = alpha),
                            Color(0xFF0A141C).copy(alpha = (alpha + 0.04f).coerceAtMost(0.98f)),
                        )
                    )
                )
                .border(
                    1.2.dp,
                    Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.34f), Color.White.copy(alpha = 0.10f))),
                    shape,
                )
                .pointerInput(maxX, maxY) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        offsetX = (offsetX + drag.x).coerceIn(12f, maxX)
                        offsetY = (offsetY + drag.y).coerceIn(12f, maxY)
                    }
                }
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.width(36.dp).height(3.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.24f)))
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Diagnostics", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(
                    if (compact) "Expand" else "Compact",
                    color = Mint,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.clickable { compact = !compact }.padding(horizontal = 6.dp, vertical = 2.dp),
                )
                Text(
                    "✕",
                    color = TextMuted,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable(onClick = onClose).padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }

            if (compact) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    CompactStat("FRONT", "${state.frontFeed.fps} fps", state.frontFeed.live)
                    CompactStat("REAR", "${state.rearFeed.fps} fps", state.rearFeed.live)
                    CompactStat("CPU", state.piCpuPct?.let { "${it.roundToInt()}%" } ?: "—", true)
                    CompactStat("TEMP", state.temperatureC?.let { "${it.roundToInt()}°C" } ?: "—", true)
                    CompactStat("PING", state.linkRttMs?.let { "${it}ms" } ?: "—", state.connected)
                    CompactStat("GNSS", if (state.location != null) "FIX" else "${state.gnssSatsInView} sat", state.location != null)
                }
            } else {
                Column(Modifier.heightIn(max = 490.dp).verticalScroll(rememberScrollState())) {
                    DiagnosticsContent(state, onBenchDrive)
                }
            }
        }
    }
}

@Composable
private fun CompactStat(label: String, value: String, ok: Boolean) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = TextMuted, fontSize = 9.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.5.sp)
        Text(value, color = if (ok) TextPrimary else Amber, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun DiagKv(label: String, value: String, valueColor: Color = TextPrimary) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = TextMuted, fontSize = 12.sp, maxLines = 1)
        Spacer(Modifier.width(8.dp))
        Text(value, color = valueColor, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
    }
}

private enum class SettingsTab(val label: String, val subtitle: String) {
    Connections("Connections", "Vehicle endpoints, camera feeds, and session token"),
    Overlay("Overlay & Map", "HUD positions, glass opacity, and map layers"),
    Controls("Controls", "Speed limits, camera framing, and feedback"),
    Diagnostics("Diagnostics", "Video streams, onboard system, and GNSS"),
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

    val panelAlpha = (state.prefs.glassOpacity + 0.14f).coerceIn(0.45f, 0.96f)

    Box(
        Modifier.fillMaxSize().background(Color(0x99040A0F)).clickable { viewModel.setSettingsOpen(false) },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .width(800.dp)
                .fillMaxHeight(0.82f)
                .clip(RoundedCornerShape(22.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF172936).copy(alpha = panelAlpha),
                            Color(0xFF0A141C).copy(alpha = (panelAlpha + 0.04f).coerceAtMost(0.98f)),
                        )
                    )
                )
                .border(1.2.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.34f), Color.White.copy(alpha = 0.10f))), RoundedCornerShape(22.dp))
                .clickable(enabled = false) {},
        ) {
            // Left navigation rail
            Column(
                Modifier
                    .width(204.dp)
                    .fillMaxHeight()
                    .background(Color(0xFF09121A).copy(alpha = (panelAlpha * 0.85f).coerceIn(0.35f, 0.92f)))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
                    Text("Settings", color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("Helm", color = TextMuted, fontSize = 12.sp)
                }
                Spacer(Modifier.height(8.dp))

                SettingsTab.entries.forEach { tab ->
                    val selected = activeTab == tab
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) Color.White.copy(alpha = 0.10f) else Color.Transparent)
                            .clickable { activeTab = tab }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier
                                .width(3.dp)
                                .height(15.dp)
                                .clip(CircleShape)
                                .background(if (selected) Mint else Color.Transparent)
                        )
                        Text(
                            tab.label,
                            color = if (selected) TextPrimary else TextMuted,
                            fontSize = 14.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }

                Spacer(Modifier.weight(1f))

                // Subtle vehicle connection footer (no hardware brand name)
                val liveCount = (if (state.frontFeed.live) 1 else 0) + (if (state.rearFeed.live) 1 else 0)
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(if (state.connected) Mint else Amber))
                        Text(
                            if (state.connected) "Vehicle online" else "Connecting",
                            color = TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Text(
                        "$liveCount/2 feeds · ${state.linkRttMs?.let { "$it ms" } ?: "—"}",
                        color = TextMuted,
                        fontSize = 11.sp,
                    )
                }
            }

            Box(Modifier.width(1.dp).fillMaxHeight().background(CardBorder.copy(alpha = 0.7f)))

            // Right detail pane
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(activeTab.label, color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text(activeTab.subtitle, color = TextMuted, fontSize = 12.sp)
                    }
                    if (activeTab == SettingsTab.Diagnostics) {
                        OutlinedButton(onClick = { viewModel.setDiagnosticsFloating(true) }) {
                            Text("Float over video")
                        }
                    }
                    Text(
                        "✕",
                        color = TextMuted,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { viewModel.setSettingsOpen(false) }.padding(6.dp),
                    )
                }

                HorizontalDivider(color = CardBorder.copy(alpha = 0.7f))

                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    when (activeTab) {
                        SettingsTab.Connections -> {
                            SettingsGroup("QUICK FILL") {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    OutlinedTextField(
                                        quickHost,
                                        { quickHost = it },
                                        label = { Text("Host or IP (e.g. 192.0.2.10)") },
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
                            }

                            HorizontalDivider(color = CardBorder.copy(alpha = 0.65f))

                            SettingsGroup("ENDPOINTS & SESSION AUTH") {
                                OutlinedTextField(baseUrl, { baseUrl = it }, label = { Text("Vehicle HTTPS Base URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(front, { front = it }, label = { Text("Front Camera WHEP URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(rear, { rear = it }, label = { Text("Rear Camera WHEP URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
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
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.clickable { showToken = !showToken }.padding(horizontal = 10.dp),
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { viewModel.setSettingsOpen(false) }) { Text("Cancel") }
                                Spacer(Modifier.width(8.dp))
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
                            SettingsGroup("ON-SCREEN LAYOUT") {
                                Text("Drag or resize HUD elements directly over live video. Driving locks while editing.", color = TextMuted, fontSize = 12.sp)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Button(onClick = { viewModel.setLayoutEditing(true) }, modifier = Modifier.weight(1f)) {
                                        Text("Move / resize on screen")
                                    }
                                    OutlinedButton(onClick = viewModel::resetAllOverlays) {
                                        Text("Reset layout")
                                    }
                                }
                            }

                            HorizontalDivider(color = CardBorder.copy(alpha = 0.65f))

                            SettingsGroup("APPEARANCE & MAP") {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Glass opacity", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Text("${(state.prefs.glassOpacity * 100).roundToInt()}%", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Slider(
                                    value = state.prefs.glassOpacity,
                                    onValueChange = { v -> viewModel.updateHudPrefs { it.copy(glassOpacity = v) } },
                                    valueRange = 0.25f..0.95f,
                                )
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Map layer", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Row(
                                        Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Color.White.copy(alpha = 0.06f))
                                            .border(1.dp, CardBorder.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                                            .padding(3.dp),
                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        MapLayer.entries.forEach { layer ->
                                            val active = state.prefs.mapLayer == layer
                                            Box(
                                                Modifier
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(if (active) Color.White.copy(alpha = 0.14f) else Color.Transparent)
                                                    .clickable { viewModel.updateHudPrefs { it.copy(mapLayer = layer) } }
                                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    layer.label,
                                                    color = if (active) TextPrimary else TextMuted,
                                                    fontSize = 12.sp,
                                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                                )
                                            }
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
                            }

                            HorizontalDivider(color = CardBorder.copy(alpha = 0.65f))

                            SettingsGroup("VISIBLE OVERLAYS") {
                                OverlayId.entries.chunked(2).forEach { pair ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                                        pair.forEach { id ->
                                            val item = state.prefs.item(id)
                                            Row(
                                                Modifier.weight(1f).padding(vertical = 2.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Column(Modifier.weight(1f)) {
                                                    Text(id.title, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    if (id.required) Text("Required", color = TextMuted, fontSize = 10.sp)
                                                }
                                                Switch(
                                                    checked = item.visible,
                                                    enabled = !id.required,
                                                    onCheckedChange = { viewModel.toggleOverlayVisible(id) },
                                                )
                                            }
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }

                        SettingsTab.Controls -> {
                            SettingsGroup("LIMITS") {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Max forward speed", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Text("${String.format(Locale.US, "%.2f", state.prefs.maxLinearMps)} m/s", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Slider(
                                    value = state.prefs.maxLinearMps,
                                    onValueChange = { v -> viewModel.updateHudPrefs { it.copy(maxLinearMps = v) } },
                                    valueRange = 0.2f..1.0f,
                                )
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Max turn rate", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Text("${String.format(Locale.US, "%.2f", state.prefs.maxAngularRps)} rad/s", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Slider(
                                    value = state.prefs.maxAngularRps,
                                    onValueChange = { v -> viewModel.updateHudPrefs { it.copy(maxAngularRps = v) } },
                                    valueRange = 0.4f..1.5f,
                                )
                            }

                            HorizontalDivider(color = CardBorder.copy(alpha = 0.65f))

                            SettingsGroup("DISPLAY & FEEDBACK") {
                                SettingSwitchRow(
                                    label = "Fit full camera frame",
                                    helper = "Show full 16:9 image without edge cropping",
                                    checked = state.prefs.fitImage,
                                ) { v -> viewModel.updateHudPrefs { it.copy(fitImage = v) } }
                                SettingSwitchRow(
                                    label = "Keep screen awake",
                                    helper = "Prevent tablet sleep while driving HUD is open",
                                    checked = state.prefs.keepAwake,
                                ) { v -> viewModel.updateHudPrefs { it.copy(keepAwake = v) } }
                                SettingSwitchRow(
                                    label = "Haptic feedback",
                                    helper = "Vibrate on camera switch and hold-to-brake",
                                    checked = state.prefs.haptics,
                                ) { v -> viewModel.updateHudPrefs { it.copy(haptics = v) } }
                            }
                        }

                        SettingsTab.Diagnostics -> {
                            DiagnosticsContent(state, viewModel::setBenchDrive)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.9.sp)
        content()
    }
}

@Composable
private fun SettingSwitchRow(label: String, helper: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(helper, color = TextMuted, fontSize = 11.sp)
        }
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
