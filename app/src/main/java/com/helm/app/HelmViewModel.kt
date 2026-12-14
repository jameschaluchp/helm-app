package com.helm.app

import android.content.SharedPreferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

class HelmViewModel : ViewModel() {
    private val mutable = MutableStateFlow(HelmState())
    val state = mutable.asStateFlow()

    internal var bearerToken: String = ""
        private set

    private var prefsStore: SharedPreferences? = null
    private var teleopJob: Job? = null
    private var locationJob: Job? = null
    private var pingCounter = 0

    private val teleop = TeleopClient(
        onState = ::handleVehicleState,
        onConnectionChanged = { ok, err ->
            mutable.update {
                it.copy(
                    connected = ok,
                    hold = if (ok) it.hold else false,
                    statusBanner = if (ok) null else err,
                )
            }
        },
        onRttMs = { rtt -> mutable.update { it.copy(linkRttMs = rtt) } },
    )

    init {
        viewModelScope.launch {
            while (true) {
                delay(50) // 20 Hz dead-man command loop when connected
                tick20Hz()
            }
        }
    }

    fun attachPreferences(
        sp: SharedPreferences,
        defaults: ConnectionConfig = ConnectionConfig(),
        defaultToken: String = "",
    ) {
        if (prefsStore != null) return
        prefsStore = sp
        val loadedHud = loadHudPreferences(sp)
        mutable.update { it.copy(prefs = loadedHud) }

        val cfg = ConnectionConfig(
            baseUrl = sp.getString("base_url", null)?.takeIf { it.isNotBlank() } ?: defaults.baseUrl,
            frontWhepUrl = sp.getString("front_whep", null)?.takeIf { it.isNotBlank() } ?: defaults.frontWhepUrl,
            rearWhepUrl = sp.getString("rear_whep", null)?.takeIf { it.isNotBlank() } ?: defaults.rearWhepUrl,
        )
        applyConfig(cfg, defaultToken)
    }

    fun applyConfig(cfg: ConnectionConfig, token: String) {
        bearerToken = token.trim()
        prefsStore?.edit()
            ?.putString("base_url", cfg.baseUrl)
            ?.putString("front_whep", cfg.frontWhepUrl)
            ?.putString("rear_whep", cfg.rearWhepUrl)
            ?.apply()

        teleopJob?.cancel()
        locationJob?.cancel()
        teleop.disconnect()

        mutable.update {
            it.copy(
                config = cfg,
                connected = false,
                hold = false,
                joyX = 0f,
                joyY = 0f,
                linearMps = 0f,
                angularRps = 0f,
                frontFeed = if (cfg.frontWhepUrl.isBlank()) FeedStatus("Not configured") else FeedStatus("Connecting"),
                rearFeed = if (cfg.rearWhepUrl.isBlank()) FeedStatus("Not configured") else FeedStatus("Connecting"),
                statusBanner = if (!cfg.hasEndpoints) "Open Settings to configure vehicle URLs." else null,
            )
        }

        if (cfg.baseUrl.isNotBlank()) {
            val err = EndpointValidator.validateHttps(cfg.baseUrl)
            if (err != null) {
                mutable.update { it.copy(statusBanner = err) }
                return
            }
            teleopJob = viewModelScope.launch {
                teleop.connectLoop(cfg.baseUrl, bearerToken)
            }
            locationJob = viewModelScope.launch {
                teleop.pollLocationLoop(cfg.baseUrl, bearerToken) { loc ->
                    mutable.update { it.copy(location = loc) }
                    if (loc != null) {
                        updateHudPrefs { p ->
                            p.copy(mapLat = loc.latitude, mapLon = loc.longitude, mapZoom = p.mapZoom.coerceAtLeast(17.5))
                        }
                    }
                }
            }
        }
    }

    fun updateHudPrefs(transform: (HudPreferences) -> HudPreferences) {
        mutable.update { it.copy(prefs = transform(it.prefs)) }
        prefsStore?.let { saveHudPreferences(it, state.value.prefs) }
    }

    fun setLayoutEditing(editing: Boolean) {
        mutable.update {
            it.copy(
                layoutEditing = editing,
                settingsOpen = if (editing) false else it.settingsOpen,
                hold = if (editing) false else it.hold,
                joyX = if (editing) 0f else it.joyX,
                joyY = if (editing) 0f else it.joyY,
            )
        }
    }

    fun selectOverlay(id: OverlayId) = mutable.update { it.copy(selectedOverlay = id) }

    fun moveOverlay(id: OverlayId, dxDp: Float, dyDp: Float) {
        updateHudPrefs { p ->
            val cur = p.item(id)
            val next = cur.copy(
                offsetX = (cur.offsetX + dxDp).coerceIn(-600f, 600f),
                offsetY = (cur.offsetY + dyDp).coerceIn(-400f, 400f),
            )
            p.copy(overlays = p.overlays + (id to next))
        }
    }

    fun scaleOverlay(id: OverlayId, delta: Float) {
        updateHudPrefs { p ->
            val cur = p.item(id)
            val next = cur.copy(scale = (cur.scale + delta).coerceIn(0.65f, 1.45f))
            p.copy(overlays = p.overlays + (id to next))
        }
    }

    fun toggleOverlayVisible(id: OverlayId) {
        if (id.required) return
        updateHudPrefs { p ->
            val cur = p.item(id)
            p.copy(overlays = p.overlays + (id to cur.copy(visible = !cur.visible)))
        }
    }

    fun resetOverlay(id: OverlayId) {
        updateHudPrefs { p -> p.copy(overlays = p.overlays + (id to OverlayItemConfig())) }
    }

    fun resetAllOverlays() {
        updateHudPrefs { p ->
            p.copy(
                glassOpacity = 0.74f,
                overlays = OverlayId.entries.associateWith { OverlayItemConfig() },
            )
        }
    }

    fun setForeground(active: Boolean) {
        mutable.update {
            if (active) it.copy(foreground = true)
            else it.copy(foreground = false, hold = false, joyX = 0f, joyY = 0f, linearMps = 0f, angularRps = 0f)
        }
        if (!active && state.value.connected) {
            teleop.sendCmd(0f, 0f, hold = false, brake = true)
        }
    }

    fun setBrake(pressed: Boolean) {
        mutable.update {
            it.copy(
                braking = pressed,
                hold = if (pressed) false else it.hold,
                joyX = if (pressed) 0f else it.joyX,
                joyY = if (pressed) 0f else it.joyY,
            )
        }
    }

    fun updateJoystick(x: Float, y: Float, held: Boolean) {
        mutable.update {
            if (!held || !it.canDrive) it.copy(hold = false, joyX = 0f, joyY = 0f)
            else it.copy(hold = true, joyX = x.coerceIn(-1f, 1f), joyY = y.coerceIn(-1f, 1f))
        }
    }

    // Hold-to-test bench drive from Diagnostics (uses same 20 Hz dead-man loop & stops on release).
    fun setBenchDrive(joyX: Float, joyY: Float, active: Boolean) {
        mutable.update {
            if (!active || !it.foreground || !it.connected || it.braking) it.copy(hold = false, joyX = 0f, joyY = 0f)
            else it.copy(hold = true, joyX = joyX.coerceIn(-1f, 1f), joyY = joyY.coerceIn(-1f, 1f))
        }
    }

    fun saveMapViewport(lat: Double, lon: Double, zoom: Double) {
        updateHudPrefs { p ->
            p.copy(
                mapLat = lat.coerceIn(-85.0, 85.0),
                mapLon = lon.coerceIn(-180.0, 180.0),
                mapZoom = zoom.coerceIn(2.0, 20.0),
            )
        }
    }

    fun swapCameras() = mutable.update { it.copy(rearMain = !it.rearMain) }
    fun selectMainCamera(rear: Boolean) = mutable.update { it.copy(rearMain = rear) }
    fun setDiagnosticsFloating(open: Boolean) = mutable.update { it.copy(diagnosticsFloating = open, settingsOpen = if (open) false else it.settingsOpen) }
    fun setSettingsOpen(open: Boolean) = mutable.update { it.copy(settingsOpen = open) }
    fun toggleMapExpanded() = mutable.update { it.copy(mapExpanded = !it.mapExpanded) }

    fun onFeedStatus(rear: Boolean, status: FeedStatus) {
        mutable.update { s -> if (rear) s.copy(rearFeed = status) else s.copy(frontFeed = status) }
    }

    internal fun setConnectedForTest(connected: Boolean) {
        mutable.update { it.copy(connected = connected) }
    }

    private fun handleVehicleState(obj: JSONObject) {
        mutable.update { s ->
            s.copy(
                watchdogOk = obj.optBoolean("watchdog_ok", s.watchdogOk),
                linearMps = obj.optDouble("linear_mps", 0.0).toFloat(),
                angularRps = obj.optDouble("angular_rps", 0.0).toFloat(),
                batteryV = if (obj.isNull("battery_v")) s.batteryV else obj.optDouble("battery_v"),
                batteryPct = if (obj.isNull("battery_pct")) s.batteryPct else obj.optInt("battery_pct"),
                temperatureC = if (obj.isNull("temperature_c")) s.temperatureC else obj.optDouble("temperature_c"),
                piCpuPct = if (obj.isNull("cpu_pct")) s.piCpuPct else obj.optDouble("cpu_pct"),
                piMemUsedMb = if (obj.isNull("mem_used_mb")) s.piMemUsedMb else obj.optInt("mem_used_mb"),
                piMemTotalMb = if (obj.isNull("mem_total_mb")) s.piMemTotalMb else obj.optInt("mem_total_mb"),
                gnssLabel = if (obj.isNull("gnss_label")) s.gnssLabel else obj.optString("gnss_label", s.gnssLabel),
                gnssSatellites = if (obj.isNull("gnss_satellites")) s.gnssSatellites else obj.optInt("gnss_satellites", s.gnssSatellites),
                gnssSatsInView = if (obj.isNull("gnss_sats_in_view")) s.gnssSatsInView else obj.optInt("gnss_sats_in_view", s.gnssSatsInView),
                gnssSource = if (obj.isNull("gnss_port")) s.gnssSource else obj.optString("gnss_port", "").takeIf { it.isNotBlank() },
                motorMode = obj.optString("motor_mode", s.motorMode),
                motorLeftPwm = obj.optInt("motor_left_pwm", s.motorLeftPwm),
                motorRightPwm = obj.optInt("motor_right_pwm", s.motorRightPwm),
                motorDirL = obj.optString("motor_dir_l", s.motorDirL),
                motorDirR = obj.optString("motor_dir_r", s.motorDirR),
                motorLog = obj.optJSONArray("motor_log")?.let { arr ->
                    List(arr.length()) { i -> arr.optString(i, "") }.filter { it.isNotBlank() }
                } ?: s.motorLog,
                fault = obj.optString("fault", "none"),
            )
        }
    }

    private fun tick20Hz() {
        val s = state.value
        if (!s.connected) return
        val targetLinear = if (s.canDrive && s.hold) (-s.joyY) * s.prefs.maxLinearMps else 0f
        val targetAngular = if (s.canDrive && s.hold) (-s.joyX) * s.prefs.maxAngularRps else 0f
        teleop.sendCmd(targetLinear, targetAngular, hold = s.hold && s.canDrive, brake = s.braking)
        pingCounter = (pingCounter + 1) % 20
        if (pingCounter == 0) teleop.sendPing()
    }

    override fun onCleared() {
        teleopJob?.cancel()
        locationJob?.cancel()
        teleop.sendCmd(0f, 0f, hold = false, brake = true)
        teleop.disconnect()
        super.onCleared()
    }

    private fun loadHudPreferences(sp: SharedPreferences): HudPreferences {
        val overlays = OverlayId.entries.associateWith { id ->
            OverlayItemConfig(
                offsetX = sp.getFloat("ov_${id.key}_x", 0f),
                offsetY = sp.getFloat("ov_${id.key}_y", 0f),
                scale = sp.getFloat("ov_${id.key}_s", 1f).coerceIn(0.65f, 1.45f),
                visible = if (id.required) true else sp.getBoolean("ov_${id.key}_v", true),
            )
        }
        return HudPreferences(
            glassOpacity = sp.getFloat("glass_opacity", 0.74f).coerceIn(0.20f, 0.95f),
            maxLinearMps = sp.getFloat("max_linear", 0.8f).coerceIn(0.2f, 1.0f),
            maxAngularRps = sp.getFloat("max_angular", 1.2f).coerceIn(0.4f, 1.5f),
            fitImage = sp.getBoolean("fit_image", false),
            keepAwake = sp.getBoolean("keep_awake", true),
            haptics = sp.getBoolean("haptics", true),
            mapLayer = MapLayer.fromKey(sp.getString("map_layer", MapLayer.Street.key)),
            customMapStyleUrl = sp.getString("custom_map_style", "") ?: "",
            mapLat = if (sp.contains("map_lat")) sp.getString("map_lat", null)?.toDoubleOrNull() else null,
            mapLon = if (sp.contains("map_lon")) sp.getString("map_lon", null)?.toDoubleOrNull() else null,
            mapZoom = sp.getFloat("map_zoom", 17.5f).toDouble().coerceIn(2.0, 20.0),
            overlays = overlays,
        )
    }

    private fun saveHudPreferences(sp: SharedPreferences, p: HudPreferences) {
        val ed = sp.edit()
            .putFloat("glass_opacity", p.glassOpacity)
            .putFloat("max_linear", p.maxLinearMps)
            .putFloat("max_angular", p.maxAngularRps)
            .putBoolean("fit_image", p.fitImage)
            .putBoolean("keep_awake", p.keepAwake)
            .putBoolean("haptics", p.haptics)
            .putString("map_layer", p.mapLayer.key)
            .putString("custom_map_style", p.customMapStyleUrl)
            .putFloat("map_zoom", p.mapZoom.toFloat())
        if (p.mapLat != null && p.mapLon != null) {
            ed.putString("map_lat", p.mapLat.toString())
            ed.putString("map_lon", p.mapLon.toString())
        }
        p.overlays.forEach { (id, item) ->
            ed.putFloat("ov_${id.key}_x", item.offsetX)
            ed.putFloat("ov_${id.key}_y", item.offsetY)
            ed.putFloat("ov_${id.key}_s", item.scale)
            ed.putBoolean("ov_${id.key}_v", item.visible)
        }
        ed.apply()
    }
}
