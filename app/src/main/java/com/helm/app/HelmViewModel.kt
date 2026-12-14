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
import kotlin.math.cos
import kotlin.math.sin

class HelmViewModel : ViewModel() {
    private val mutable = MutableStateFlow(HelmState())
    val state = mutable.asStateFlow()

    internal var bearerToken: String = ""
        private set

    private var prefs: SharedPreferences? = null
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
                delay(50) // 20 Hz dead-man command / local demo tick
                tick20Hz()
            }
        }
    }

    fun attachPreferences(sp: SharedPreferences) {
        if (prefs != null) return
        prefs = sp
        val modeName = sp.getString("mode", DriveMode.OfflineDemo.name) ?: DriveMode.OfflineDemo.name
        val mode = runCatching { DriveMode.valueOf(modeName) }.getOrDefault(DriveMode.OfflineDemo)
        val cfg = ConnectionConfig(
            mode = mode,
            baseUrl = sp.getString("base_url", "https://192.0.2.10:8891") ?: "https://192.0.2.10:8891",
            frontWhepUrl = sp.getString("front_whep", "https://192.0.2.10:8889/front/whep") ?: "https://192.0.2.10:8889/front/whep",
            rearWhepUrl = sp.getString("rear_whep", "https://192.0.2.10:8889/rear/whep") ?: "https://192.0.2.10:8889/rear/whep",
        )
        applyConfig(cfg, "")
    }

    fun applyConfig(cfg: ConnectionConfig, token: String) {
        bearerToken = token.trim()
        prefs?.edit()
            ?.putString("mode", cfg.mode.name)
            ?.putString("base_url", cfg.baseUrl)
            ?.putString("front_whep", cfg.frontWhepUrl)
            ?.putString("rear_whep", cfg.rearWhepUrl)
            ?.apply()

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
                frontFeed = if (cfg.mode == DriveMode.OfflineDemo) FeedStatus("Simulated") else FeedStatus("Connecting"),
                rearFeed = if (cfg.mode == DriveMode.OfflineDemo) FeedStatus("Simulated") else FeedStatus("Connecting"),
                statusBanner = null,
            )
        }

        if (cfg.mode == DriveMode.LiveVehicle) {
            val err = EndpointValidator.validateHttps(cfg.baseUrl)
            if (err != null) {
                mutable.update { it.copy(statusBanner = err) }
                return
            }
            teleop.connect(cfg.baseUrl, bearerToken)
            locationJob = viewModelScope.launch {
                teleop.pollLocationLoop(cfg.baseUrl, bearerToken) { loc ->
                    mutable.update { it.copy(location = loc) }
                }
            }
        }
    }

    fun setForeground(active: Boolean) {
        mutable.update {
            if (active) it.copy(foreground = true)
            else it.copy(foreground = false, hold = false, joyX = 0f, joyY = 0f, linearMps = 0f, angularRps = 0f)
        }
        if (!active && state.value.config.mode == DriveMode.LiveVehicle) {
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

    fun swapCameras() = mutable.update { it.copy(rearMain = !it.rearMain) }
    fun selectMainCamera(rear: Boolean) = mutable.update { it.copy(rearMain = rear) }
    fun toggleDiagnostics() = mutable.update { it.copy(diagnosticsOpen = !it.diagnosticsOpen) }
    fun setSettingsOpen(open: Boolean) = mutable.update { it.copy(settingsOpen = open) }
    fun toggleMapExpanded() = mutable.update { it.copy(mapExpanded = !it.mapExpanded) }

    fun onFeedStatus(rear: Boolean, status: FeedStatus) {
        mutable.update { s -> if (rear) s.copy(rearFeed = status) else s.copy(frontFeed = status) }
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
                fault = obj.optString("fault", "none"),
            )
        }
    }

    private fun tick20Hz() {
        val s = state.value
        val targetLinear = if (s.canDrive && s.hold) (-s.joyY) * s.config.maxLinearMps else 0f
        val targetAngular = if (s.canDrive && s.hold) (-s.joyX) * s.config.maxAngularRps else 0f

        if (s.config.mode == DriveMode.OfflineDemo) {
            if (targetLinear == 0f && targetAngular == 0f && s.linearMps == 0f && s.angularRps == 0f && s.linkRttMs == 0) {
                return
            }
            val dt = 0.05f
            val nextYaw = s.simYaw + targetAngular * dt
            mutable.update {
                it.copy(
                    linearMps = targetLinear,
                    angularRps = targetAngular,
                    simX = s.simX + targetLinear * cos(nextYaw) * dt,
                    simY = s.simY + targetLinear * sin(nextYaw) * dt,
                    simYaw = nextYaw,
                    linkRttMs = 0,
                )
            }
        } else if (s.connected) {
            teleop.sendCmd(targetLinear, targetAngular, hold = s.hold && s.canDrive, brake = s.braking)
            pingCounter = (pingCounter + 1) % 20
            if (pingCounter == 0) teleop.sendPing()
        }
    }

    override fun onCleared() {
        teleop.sendCmd(0f, 0f, hold = false, brake = true)
        teleop.disconnect()
        super.onCleared()
    }
}
