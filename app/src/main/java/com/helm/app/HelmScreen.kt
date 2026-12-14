package com.helm.app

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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private val Ink = Color(0xFF09121B)
private val GlassBg = Color(0xBF0F1C28)
private val GlassRim = Color(0x38FFFFFF)
private val TextPrimary = Color(0xFFF4F8FA)
private val TextMuted = Color(0xFFA8BAC8)
private val Mint = Color(0xFF6DE6C5)
private val Amber = Color(0xFFFFD082)

@Composable
fun HelmApp(viewModel: HelmViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Mint,
            onPrimary = Ink,
            background = Ink,
            surface = Color(0xFF132331),
            onSurface = TextPrimary,
        )
    ) {
        VideoSourceHost(state, viewModel) {
            DrivingHud(state, viewModel)
        }
    }
}

@Composable
private fun DrivingHud(state: HelmState, viewModel: HelmViewModel) {
    val cameras = LocalCameras.current
    val mainReceiver = if (state.rearMain) cameras.rear else cameras.front
    val insetReceiver = if (state.rearMain) cameras.front else cameras.rear

    Box(Modifier.fillMaxSize().background(Ink)) {
        if (state.config.mode == DriveMode.LiveVehicle && mainReceiver != null) {
            RemoteVideoSurface(mainReceiver, inset = false, modifier = Modifier.fillMaxSize())
        } else {
            SyntheticHorizonCanvas(state, rear = state.rearMain, modifier = Modifier.fillMaxSize())
        }

        Column(
            Modifier.align(Alignment.TopStart).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TelemetryCard(
                label = "Battery",
                value = state.batteryPct?.let { pct ->
                    state.batteryV?.let { v -> "$pct% · ${"%.1f".format(v)}V" } ?: "$pct%"
                } ?: "--"
            )
            TelemetryCard(
                label = "Temp",
                value = state.temperatureC?.let { "${"%.1f".format(it)} °C" } ?: "--"
            )
            TelemetryCard(
                label = "Ping",
                value = state.linkRttMs?.let { "$it ms" } ?: "--",
                accent = if ((state.linkRttMs ?: 999) < 80) Mint else Amber,
            )
            CameraModeToggle(rearMain = state.rearMain, onSelect = viewModel::selectMainCamera)
        }

        Box(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = 16.dp)
                .width(260.dp)
                .height(104.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(GlassBg)
                .border(1.5.dp, GlassRim, RoundedCornerShape(16.dp))
                .clickable { viewModel.swapCameras() }
        ) {
            if (state.config.mode == DriveMode.LiveVehicle && insetReceiver != null) {
                RemoteVideoSurface(insetReceiver, inset = true, modifier = Modifier.fillMaxSize())
            } else {
                SyntheticHorizonCanvas(state, rear = !state.rearMain, modifier = Modifier.fillMaxSize())
            }
            Text(
                text = if (state.rearMain) "FRONT · TAP TO SWAP" else "REAR · TAP TO SWAP",
                color = TextPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .background(Color(0x9909121B), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }

        VehicleMapWidget(
            state = state,
            modifier = Modifier.align(Alignment.TopEnd).padding(16.dp),
            onToggleExpand = viewModel::toggleMapExpanded,
        )

        state.statusBanner?.let { banner ->
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 130.dp)
                    .background(Color(0xDD1B2E3E), RoundedCornerShape(12.dp))
                    .border(1.dp, GlassRim, RoundedCornerShape(12.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(banner, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }

        VirtualJoystick(
            enabled = state.canDrive,
            joyX = state.joyX,
            joyY = state.joyY,
            modifier = Modifier.align(Alignment.BottomStart).padding(24.dp),
            onMove = viewModel::updateJoystick,
        )

        BrakeButton(
            braking = state.braking,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 28.dp, bottom = 104.dp),
            onBrakeChanged = viewModel::setBrake,
        )

        Row(
            Modifier.align(Alignment.BottomEnd).padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DockButton("Diagnostics", highlighted = state.diagnosticsOpen, onClick = viewModel::toggleDiagnostics)
            DockButton("Settings", highlighted = state.settingsOpen, onClick = { viewModel.setSettingsOpen(true) })
        }

        if (state.diagnosticsOpen) {
            FloatingDiagnosticsPanel(state, onClose = viewModel::toggleDiagnostics)
        }

        if (state.settingsOpen) {
            SettingsDialog(state, viewModel)
        }
    }
}

@Composable
private fun TelemetryCard(label: String, value: String, accent: Color = TextPrimary) {
    Row(
        Modifier
            .width(196.dp)
            .background(GlassBg, RoundedCornerShape(11.dp))
            .border(1.dp, GlassRim, RoundedCornerShape(11.dp))
            .padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = TextMuted, fontSize = 12.sp)
        Text(value, color = accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun CameraModeToggle(rearMain: Boolean, onSelect: (Boolean) -> Unit) {
    Row(
        Modifier
            .width(196.dp)
            .background(GlassBg, RoundedCornerShape(12.dp))
            .border(1.dp, GlassRim, RoundedCornerShape(12.dp))
            .padding(3.dp),
    ) {
        listOf(false to "Front", true to "Rear").forEach { (isRear, title) ->
            val selected = rearMain == isRear
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (selected) Mint.copy(alpha = 0.22f) else Color.Transparent)
                    .clickable { onSelect(isRear) }
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(title, color = if (selected) Mint else TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun VirtualJoystick(
    enabled: Boolean,
    joyX: Float,
    joyY: Float,
    modifier: Modifier = Modifier,
    onMove: (Float, Float, Boolean) -> Unit,
) {
    Box(
        modifier
            .size(168.dp)
            .clip(CircleShape)
            .background(GlassBg)
            .border(2.dp, if (enabled) Mint.copy(alpha = 0.6f) else GlassRim, CircleShape)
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
            val knobCenter = Offset(r + joyX * r * 0.58f, r + joyY * r * 0.58f)
            drawCircle(color = if (enabled) TextPrimary else TextMuted.copy(alpha = 0.45f), radius = r * 0.28f, center = knobCenter)
        }
    }
}

@Composable
private fun BrakeButton(braking: Boolean, modifier: Modifier = Modifier, onBrakeChanged: (Boolean) -> Unit) {
    Box(
        modifier
            .size(86.dp)
            .clip(CircleShape)
            .background(if (braking) Amber.copy(alpha = 0.35f) else GlassBg)
            .border(2.dp, if (braking) Amber else GlassRim, CircleShape)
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
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("(B)", color = if (braking) Amber else TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
            Text("BRAKE", color = TextMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun DockButton(label: String, highlighted: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(54.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (highlighted) Mint.copy(alpha = 0.24f) else GlassBg)
            .border(1.2.dp, if (highlighted) Mint else GlassRim, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (highlighted) Mint else TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun VehicleMapWidget(state: HelmState, modifier: Modifier = Modifier, onToggleExpand: () -> Unit) {
    val size = if (state.mapExpanded) 240.dp else 132.dp
    val shape = if (state.mapExpanded) RoundedCornerShape(20.dp) else CircleShape
    Box(
        modifier
            .size(size)
            .clip(shape)
            .background(Color(0xFF1A2D3C))
            .border(2.dp, GlassRim, shape)
            .clickable(onClick = onToggleExpand),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = this.size.width / 2f
            val cy = this.size.height / 2f
            for (step in -3..3) {
                drawLine(Color(0x22FFFFFF), Offset(0f, cy + step * 28f), Offset(this.size.width, cy + step * 28f))
                drawLine(Color(0x22FFFFFF), Offset(cx + step * 28f, 0f), Offset(cx + step * 28f, this.size.height))
            }
            val tip = Offset(cx + cos(state.simYaw) * 16f, cy - sin(state.simYaw) * 16f)
            drawCircle(Mint, radius = 8f, center = Offset(cx, cy))
            drawLine(Mint, Offset(cx, cy), tip, strokeWidth = 4f)
        }
        Text(
            text = state.location?.badgeText ?: if (state.config.mode == DriveMode.OfflineDemo) "DEMO POS" else "NO GNSS",
            color = Mint,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 8.dp)
                .background(Color(0xCC09121B), RoundedCornerShape(8.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun FloatingDiagnosticsPanel(state: HelmState, onClose: () -> Unit) {
    var offsetX by remember { mutableFloatStateOf(420f) }
    var offsetY by remember { mutableFloatStateOf(140f) }
    Column(
        Modifier
            .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
            .width(320.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xE0101E2B))
            .border(1.2.dp, GlassRim, RoundedCornerShape(18.dp))
            .pointerInput(Unit) {
                detectDragGestures { change, drag ->
                    change.consume()
                    offsetX = (offsetX + drag.x).coerceIn(16f, 900f)
                    offsetY = (offsetY + drag.y).coerceIn(16f, 450f)
                }
            }
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Diagnostics (drag to move)", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text("✕", color = TextMuted, fontSize = 16.sp, modifier = Modifier.clickable(onClick = onClose).padding(4.dp))
        }
        HorizontalDivider(color = GlassRim)
        DiagRow("Mode", state.config.mode.label)
        DiagRow("Link", if (state.config.mode == DriveMode.OfflineDemo) "Local" else if (state.connected) "Connected" else "Disconnected")
        DiagRow("Front video", "${state.frontFeed.phase} · ${state.frontFeed.fps} fps · ${state.frontFeed.kbps} kbps")
        DiagRow("Rear video", "${state.rearFeed.phase} · ${state.rearFeed.fps} fps · ${state.rearFeed.kbps} kbps")
        DiagRow("Watchdog", if (state.watchdogOk) "OK" else "Stopped")
        DiagRow("Cmd velocity", "${"%.2f".format(state.linearMps)} m/s · ${"%.2f".format(state.angularRps)} rad/s")
        DiagRow("GNSS", state.location?.let { "${"%.5f".format(it.latitude)}, ${"%.5f".format(it.longitude)}" } ?: "No fix")
    }
}

@Composable
private fun DiagRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = TextMuted, fontSize = 12.sp)
        Text(value, color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SettingsDialog(state: HelmState, viewModel: HelmViewModel) {
    var mode by remember(state.config) { mutableStateOf(state.config.mode) }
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
                .background(Color(0xFF132331))
                .border(1.dp, GlassRim, RoundedCornerShape(20.dp))
                .clickable(enabled = false) {}
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Connection Settings", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DriveMode.entries.forEach { m ->
                    FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m.label) })
                }
            }
            OutlinedTextField(baseUrl, { baseUrl = it }, label = { Text("Vehicle HTTPS Base URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(front, { front = it }, label = { Text("Front WHEP URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(rear, { rear = it }, label = { Text("Rear WHEP URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(token, { token = it }, label = { Text("Session Bearer Token (memory-only)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { viewModel.setSettingsOpen(false) }) { Text("Close") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = {
                    viewModel.applyConfig(
                        state.config.copy(mode = mode, baseUrl = baseUrl.trim(), frontWhepUrl = front.trim(), rearWhepUrl = rear.trim()),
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

@Composable
private fun SyntheticHorizonCanvas(state: HelmState, rear: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val horizonY = size.height * 0.48f
        drawRect(
            brush = Brush.verticalGradient(listOf(Color(0xFF1B3042), Color(0xFF395566))),
            size = androidx.compose.ui.geometry.Size(size.width, horizonY),
        )
        drawRect(
            brush = Brush.verticalGradient(listOf(Color(0xFF1A2B26), Color(0xFF0E1815))),
            topLeft = Offset(0f, horizonY),
            size = androidx.compose.ui.geometry.Size(size.width, size.height - horizonY),
        )
        val steerShift = (-state.joyX) * 60f * if (rear) -1f else 1f
        val road = Path().apply {
            moveTo(size.width * 0.38f + steerShift, horizonY)
            lineTo(size.width * 0.62f + steerShift, horizonY)
            lineTo(size.width * 0.85f, size.height)
            lineTo(size.width * 0.15f, size.height)
            close()
        }
        drawPath(road, Color(0xFF28363E))
    }
}
