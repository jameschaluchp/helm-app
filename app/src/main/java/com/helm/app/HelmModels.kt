package com.helm.app

import org.json.JSONObject
import java.net.URI
import kotlin.math.abs

data class ConnectionConfig(
    val baseUrl: String = "",
    val frontWhepUrl: String = "",
    val rearWhepUrl: String = "",
) {
    val hasEndpoints: Boolean get() = baseUrl.isNotBlank() || frontWhepUrl.isNotBlank() || rearWhepUrl.isNotBlank()
}

data class OverlayItemConfig(
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val scale: Float = 1f,
    val visible: Boolean = true,
)

enum class OverlayId(val key: String, val title: String, val required: Boolean = false) {
    Telemetry("telemetry", "Telemetry pills"),
    CameraSwitch("camera_switch", "Front / Rear switch"),
    RearInset("rear_inset", "Rear camera inset"),
    Map("map", "Map widget"),
    Joystick("joystick", "Joystick", required = true),
    Brake("brake", "Hold to brake"),
    SettingsBtn("settings_btn", "Settings button", required = true),
}

enum class MapLayer(val key: String, val label: String) {
    Street("street", "Street"),
    Satellite("satellite", "Satellite"),
    Custom("custom", "Custom"),
    ;

    companion object {
        fun fromKey(key: String?): MapLayer = entries.firstOrNull { it.key == key } ?: Street
    }
}

data class HudPreferences(
    val glassOpacity: Float = 0.74f,
    val maxLinearMps: Float = 0.8f,
    val maxAngularRps: Float = 1.2f,
    val fitImage: Boolean = false,
    val keepAwake: Boolean = true,
    val haptics: Boolean = true,
    val mapLayer: MapLayer = MapLayer.Street,
    val customMapStyleUrl: String = "",
    val mapLat: Double? = null,
    val mapLon: Double? = null,
    val mapZoom: Double = 17.5,
    val overlays: Map<OverlayId, OverlayItemConfig> = OverlayId.entries.associateWith { OverlayItemConfig() },
) {
    val hasSavedMapCenter: Boolean get() = mapLat != null && mapLon != null
    fun item(id: OverlayId): OverlayItemConfig = overlays[id] ?: OverlayItemConfig()
}

data class FeedStatus(
    val phase: String = "Not configured",
    val fps: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
    val kbps: Int = 0,
    val decoder: String = "Unverified",
) {
    val live: Boolean get() = phase == "Live"
}

data class VehicleLocation(
    val latitude: Double,
    val longitude: Double,
    val bearingDeg: Float,
    val accuracyM: Float,
    val timestampMs: Long,
    val fixType: String = "gnss",
    val rtkStation: String? = null,
) {
    val badgeText: String
        get() = when (fixType) {
            "rtk_fixed" -> "RTK FIXED · ${"%.2f".format(accuracyM)}m"
            "rtk_float" -> "RTK FLOAT · ${"%.2f".format(accuracyM)}m"
            else -> "GNSS · ${"%.1f".format(accuracyM)}m"
        }
}

data class HelmState(
    val config: ConnectionConfig = ConnectionConfig(),
    val prefs: HudPreferences = HudPreferences(),
    val connected: Boolean = false,
    val foreground: Boolean = true,
    val rearMain: Boolean = false,
    val watchdogOk: Boolean = false,
    val braking: Boolean = false,
    val hold: Boolean = false,
    val joyX: Float = 0f,
    val joyY: Float = 0f,
    val linearMps: Float = 0f,
    val angularRps: Float = 0f,
    val batteryV: Double? = null,
    val batteryPct: Int? = null,
    val temperatureC: Double? = null,
    val piCpuPct: Double? = null,
    val piMemUsedMb: Int? = null,
    val piMemTotalMb: Int? = null,
    val linkRttMs: Int? = null,
    val fault: String = "none",
    val motorMode: String = "dry_run",
    val motorLeftPwm: Int = 0,
    val motorRightPwm: Int = 0,
    val motorDirL: String = "S",
    val motorDirR: String = "S",
    val motorLog: List<String> = emptyList(),
    val frontFeed: FeedStatus = FeedStatus(),
    val rearFeed: FeedStatus = FeedStatus(),
    val location: VehicleLocation? = null,
    val gnssLabel: String = "No GNSS",
    val gnssSatellites: Int = 0,
    val gnssSatsInView: Int = 0,
    val gnssSource: String? = null,
    val layoutEditing: Boolean = false,
    val selectedOverlay: OverlayId = OverlayId.RearInset,
    val diagnosticsFloating: Boolean = false,
    val settingsOpen: Boolean = false,
    val mapExpanded: Boolean = false,
    val statusBanner: String? = null,
) {
    val canDrive: Boolean get() = foreground && connected && !braking && !layoutEditing
}

object EndpointValidator {
    fun validateHttps(url: String): String? = runCatching {
        val uri = URI(url.trim())
        val scheme = uri.scheme?.lowercase() ?: return "Missing URL scheme."
        val host = uri.host?.lowercase() ?: return "Missing host."
        if (uri.userInfo != null || uri.rawQuery != null || uri.fragment != null) {
            return "Remove credentials, query strings, or fragments from URL."
        }
        if (scheme != "https" || host.isBlank()) "Use a private HTTPS address." else null
    }.getOrDefault("Enter a valid HTTPS URL.")

    fun toWebSocketUrl(baseUrl: String): String {
        val trimmed = baseUrl.trim().trimEnd('/')
        val wsBase = if (trimmed.startsWith("https://")) "wss://" + trimmed.removePrefix("https://") else trimmed
        return "$wsBase/api/teleop"
    }

    fun fillFromHost(hostInput: String): ConnectionConfig {
        val host = hostInput.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore('/')
            .substringBefore(':')
        if (host.isBlank()) return ConnectionConfig()
        return ConnectionConfig(
            baseUrl = "https://$host:8891",
            frontWhepUrl = "https://$host:8889/front/whep",
            rearWhepUrl = "https://$host:8889/rear/whep",
        )
    }
}

object WireParsers {
    fun parseLocation(jsonText: String, nowMs: Long = System.currentTimeMillis()): VehicleLocation {
        val obj = JSONObject(jsonText)
        val ts = obj.getLong("timestamp_ms")
        require(abs(nowMs - ts) <= 5000L) { "Stale GNSS timestamp" }
        val lat = if (obj.has("lat") && !obj.isNull("lat")) obj.getDouble("lat") else obj.getDouble("latitude")
        val lon = if (obj.has("lon") && !obj.isNull("lon")) obj.getDouble("lon") else obj.getDouble("longitude")
        val acc = when {
            obj.has("accuracy_m") && !obj.isNull("accuracy_m") -> obj.getDouble("accuracy_m").toFloat()
            obj.has("hdop") && !obj.isNull("hdop") -> obj.getDouble("hdop").toFloat()
            else -> 1.5f
        }
        require(lat in -90.0..90.0 && lon in -180.0..180.0 && acc >= 0f)
        val fixType = when {
            obj.has("fix_type") -> obj.optString("fix_type", "gnss")
            obj.optInt("fix_quality", 0) == 4 -> "rtk_fixed"
            obj.optInt("fix_quality", 0) == 5 -> "rtk_float"
            else -> "gnss"
        }
        val bearing = when {
            obj.has("heading_deg") && !obj.isNull("heading_deg") -> obj.optDouble("heading_deg", 0.0).toFloat()
            else -> obj.optDouble("bearing_deg", 0.0).toFloat()
        }
        val station = obj.optString("rtk_station", "").takeIf { !obj.isNull("rtk_station") && it.isNotBlank() }
        return VehicleLocation(
            latitude = lat,
            longitude = lon,
            bearingDeg = bearing,
            accuracyM = acc,
            timestampMs = ts,
            fixType = fixType,
            rtkStation = station,
        )
    }
}
