package com.helm.app

import org.json.JSONObject
import java.net.URI
import kotlin.math.abs

enum class DriveMode(val label: String) {
    OfflineDemo("Offline Demo"),
    LiveVehicle("Live Vehicle"),
}

data class ConnectionConfig(
    val mode: DriveMode = DriveMode.OfflineDemo,
    val baseUrl: String = "https://192.0.2.10:8891",
    val frontWhepUrl: String = "https://192.0.2.10:8889/front/whep",
    val rearWhepUrl: String = "https://192.0.2.10:8889/rear/whep",
    val maxLinearMps: Float = 0.8f,
    val maxAngularRps: Float = 1.2f,
)

data class FeedStatus(
    val phase: String = "Offline",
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
    val connected: Boolean = false,
    val foreground: Boolean = true,
    val rearMain: Boolean = false,
    val watchdogOk: Boolean = true,
    val braking: Boolean = false,
    val hold: Boolean = false,
    val joyX: Float = 0f,
    val joyY: Float = 0f,
    val linearMps: Float = 0f,
    val angularRps: Float = 0f,
    val batteryV: Double? = null,
    val batteryPct: Int? = null,
    val temperatureC: Double? = null,
    val linkRttMs: Int? = null,
    val fault: String = "none",
    val frontFeed: FeedStatus = FeedStatus("Simulated"),
    val rearFeed: FeedStatus = FeedStatus("Simulated"),
    val location: VehicleLocation? = null,
    val simX: Float = 0f,
    val simY: Float = 0f,
    val simYaw: Float = 0f,
    val diagnosticsOpen: Boolean = false,
    val settingsOpen: Boolean = false,
    val mapExpanded: Boolean = false,
    val statusBanner: String? = null,
) {
    val canDrive: Boolean
        get() {
            if (!foreground || braking) return false
            return config.mode == DriveMode.OfflineDemo || connected
        }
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
}

object WireParsers {
    fun parseLocation(jsonText: String, nowMs: Long = System.currentTimeMillis()): VehicleLocation {
        val obj = JSONObject(jsonText)
        val ts = obj.getLong("timestamp_ms")
        require(abs(nowMs - ts) <= 3000L) { "Stale GNSS timestamp" }
        val lat = obj.getDouble("latitude")
        val lon = obj.getDouble("longitude")
        val acc = obj.getDouble("accuracy_m").toFloat()
        require(lat in -90.0..90.0 && lon in -180.0..180.0 && acc >= 0f)
        val station = obj.optString("rtk_station", "").takeIf { !obj.isNull("rtk_station") && it.isNotBlank() }
        return VehicleLocation(
            latitude = lat,
            longitude = lon,
            bearingDeg = obj.optDouble("bearing_deg", 0.0).toFloat(),
            accuracyM = acc,
            timestampMs = ts,
            fixType = obj.optString("fix_type", "gnss"),
            rtkStation = station,
        )
    }
}
