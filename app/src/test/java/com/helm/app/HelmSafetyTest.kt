package com.helm.app

import org.junit.Assert.*
import org.junit.Test

class HelmSafetyTest {

    @Test
    fun cannotDriveWhenDisconnectedAndBrakeOverridesHold() {
        val vm = HelmViewModel()
        assertFalse(vm.state.value.canDrive)

        vm.setConnectedForTest(true)
        assertTrue(vm.state.value.canDrive)

        vm.updateJoystick(0.3f, -0.7f, held = true)
        assertTrue(vm.state.value.hold)

        vm.setBrake(true)
        assertFalse(vm.state.value.canDrive)
        assertFalse(vm.state.value.hold)
        assertEquals(0f, vm.state.value.joyY, 0.0001f)
    }

    @Test
    fun backgroundingClearsJoystickHold() {
        val vm = HelmViewModel()
        vm.setConnectedForTest(true)
        vm.updateJoystick(0.2f, -0.5f, held = true)
        vm.setForeground(false)
        assertFalse(vm.state.value.canDrive)
        assertFalse(vm.state.value.hold)
    }

    @Test
    fun validatorRequiresHttpsOnlyAndFillsFromHost() {
        assertNull(EndpointValidator.validateHttps("https://192.0.2.10:8891"))
        assertNotNull(EndpointValidator.validateHttps("http://192.0.2.10:8891"))
        assertNotNull(EndpointValidator.validateHttps("https://user:pass@192.0.2.10:8891"))

        val filled = EndpointValidator.fillFromHost("192.0.2.10")
        assertEquals("https://192.0.2.10:8891", filled.baseUrl)
        assertEquals("https://192.0.2.10:8889/front/whep", filled.frontWhepUrl)
        assertEquals("https://192.0.2.10:8889/rear/whep", filled.rearWhepUrl)
    }

    @Test
    fun layoutEditingLocksDrivingAndRequiredOverlaysStayVisible() {
        val vm = HelmViewModel()
        vm.setConnectedForTest(true)
        assertTrue(vm.state.value.canDrive)

        vm.setLayoutEditing(true)
        assertFalse(vm.state.value.canDrive)

        vm.toggleOverlayVisible(OverlayId.Joystick)
        assertTrue(vm.state.value.prefs.item(OverlayId.Joystick).visible)

        vm.toggleOverlayVisible(OverlayId.Map)
        assertFalse(vm.state.value.prefs.item(OverlayId.Map).visible)
    }

    @Test
    fun locationParserRejectsStaleTimestamp() {
        val now = 1_797_150_000_000L
        val fresh = """{"timestamp_ms":$now,"latitude":0.0001,"longitude":0.0002,"bearing_deg":90.0,"accuracy_m":0.02,"fix_type":"rtk_fixed","rtk_station":"EXAMPLE_BASE"}"""
        val parsed = WireParsers.parseLocation(fresh, nowMs = now + 500)
        assertEquals("rtk_fixed", parsed.fixType)
        assertEquals("EXAMPLE_BASE", parsed.rtkStation)

        val stale = """{"timestamp_ms":${now - 10_000},"latitude":0.0001,"longitude":0.0002,"accuracy_m":1.0}"""
        assertThrows(IllegalArgumentException::class.java) {
            WireParsers.parseLocation(stale, nowMs = now)
        }
    }

    @Test
    fun locationParserHandlesHelmPiSchema() {
        val now = 1_797_150_000_000L
        val piPayload = """{"status":"fix","lat":0.0001,"lon":0.0002,"heading_deg":135.5,"fix_quality":4,"hdop":0.6,"timestamp_ms":$now}"""
        val parsed = WireParsers.parseLocation(piPayload, nowMs = now + 200)
        assertEquals(0.0001, parsed.latitude, 1e-6)
        assertEquals(0.0002, parsed.longitude, 1e-6)
        assertEquals("rtk_fixed", parsed.fixType)
        assertEquals(135.5f, parsed.bearingDeg, 0.01f)
    }
}
