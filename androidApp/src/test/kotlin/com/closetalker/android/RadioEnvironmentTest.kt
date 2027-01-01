package com.closetalker.android

import com.closetalker.core.onboarding.RadioPermissionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RadioEnvironmentTest {

    private val ready = RadioEnvironment(
        sdkInt = 35,
        hasBluetoothLe = true,
        permission = RadioPermissionState.GRANTED,
        bluetoothOn = true,
        locationOn = true,
        canAdvertise = true,
    )

    @Test
    fun readyPhoneHasNoProblem() {
        assertNull(ready.problem)
        assertFalse(ready.isHiddenFromOthers)
    }

    @Test
    fun eachMissingRequirementIsReportedWithItsFix() {
        val cases = listOf(
            ready.copy(hasBluetoothLe = false) to (RadioProblem.NO_BLUETOOTH to null),
            ready.copy(sdkInt = 28) to (RadioProblem.ANDROID_TOO_OLD to null),
            ready.copy(permission = RadioPermissionState.NOT_REQUESTED) to
                (RadioProblem.PERMISSION_NEEDED to RadioFix.ALLOW_PERMISSION),
            ready.copy(permission = RadioPermissionState.DENIED_RETRYABLE) to
                (RadioProblem.PERMISSION_NEEDED to RadioFix.ALLOW_PERMISSION),
            ready.copy(permission = RadioPermissionState.DENIED_PERMANENTLY) to
                (RadioProblem.PERMISSION_BLOCKED to RadioFix.OPEN_APP_SETTINGS),
            ready.copy(bluetoothOn = false) to (RadioProblem.BLUETOOTH_OFF to RadioFix.TURN_ON_BLUETOOTH),
            ready.copy(sdkInt = 30, permission = RadioPermissionState.NOT_REQUESTED) to
                (RadioProblem.LOCATION_PERMISSION_NEEDED to RadioFix.ALLOW_PERMISSION),
            ready.copy(sdkInt = 30, locationOn = false) to (RadioProblem.LOCATION_OFF to RadioFix.TURN_ON_LOCATION),
        )
        cases.forEach { (environment, expected) ->
            assertEquals(expected.first, environment.problem, "$environment")
            assertEquals(expected.second, environment.problem?.fix, "$environment")
        }
    }

    @Test
    fun locationIsOnlyNeededOnAndroid11AndOlder() {
        assertNull(ready.copy(sdkInt = 31, locationOn = false).problem)
        assertEquals(RadioProblem.LOCATION_OFF, ready.copy(sdkInt = 29, locationOn = false).problem)
    }

    @Test
    fun permissionIsFixedBeforeBluetoothIsTurnedOn() {
        val both = ready.copy(permission = RadioPermissionState.NOT_REQUESTED, bluetoothOn = false)
        assertEquals(RadioProblem.PERMISSION_NEEDED, both.problem)
    }

    @Test
    fun phoneThatCannotAdvertiseStillWorks() {
        val hidden = ready.copy(canAdvertise = false)
        assertNull(hidden.problem)
        assertTrue(hidden.isHiddenFromOthers)
    }
}
