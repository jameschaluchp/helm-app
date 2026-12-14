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
    fun validatorRequiresHttpsOnly() {
        assertNull(EndpointValidator.validateHttps("https://192.0.2.10:8891"))
        assertNotNull(EndpointValidator.validateHttps("http://192.0.2.10:8891"))
        assertNotNull(EndpointValidator.validateHttps("https://user:pass@192.0.2.10:8891"))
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
}
