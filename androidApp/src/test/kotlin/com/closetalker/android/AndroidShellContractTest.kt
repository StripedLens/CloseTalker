package com.closetalker.android

import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.onboarding.RadioPermissionGroup
import com.closetalker.core.runtime.CloseTalkerRuntime
import com.closetalker.core.runtime.CoreContractVerifier
import com.closetalker.core.transport.TransportFrame
import com.closetalker.core.transport.TransportStatus
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AndroidShellContractTest {

    @Test
    fun sharedCoreContractTestsPassFromAndroidShellOffline() {
        val report = CoreContractVerifier.runAll()
        assertTrue(
            report.passed,
            "Shared core contract verification failed: ${report.failures}",
        )
        assertTrue(report.checksRun >= 14)
    }

    @Test
    fun androidStubTransportFollowsSharedLifecycleContract() {
        val bleAdapter = AndroidStubTransportAdapter(
            medium = RadioMedium.BLUETOOTH_LE,
            hardwareSupportedProvider = { true },
            permissionGrantedProvider = { true },
            radioEnabledProvider = { true },
        )
        val runtime = CloseTalkerRuntime(transports = listOf(bleAdapter))

        runtime.onForeground()
        assertEquals(TransportStatus.ACTIVE, bleAdapter.status)
        assertTrue(
            bleAdapter.sendFrame(
                TransportFrame.fromUtf8(
                    sessionId = "s-1",
                    senderId = "android-local",
                    recipientId = "peer-1",
                    text = "hello",
                ),
            ),
        )

        runtime.onBackground()
        assertEquals(TransportStatus.PAUSED, bleAdapter.status)
    }

    @Test
    fun androidPermissionDeclarationsExcludeInternetPermission() {
        val allRequiredPermissions = RadioMedium.entries.flatMap { medium ->
            RadioLifecycleObserver.requiredPermissionsFor(medium, sdkInt = 35) +
                RadioLifecycleObserver.requiredPermissionsFor(medium, sdkInt = 30)
        }
        assertFalse(
            allRequiredPermissions.contains("android.permission.INTERNET"),
            "Core radio permissions must never request android.permission.INTERNET",
        )

        val manifestFile = File("src/main/AndroidManifest.xml")
        assertTrue(manifestFile.exists(), "AndroidManifest.xml should exist")
        val manifestXml = manifestFile.readText()
        assertTrue(
            manifestXml.contains("android.permission.BLUETOOTH_SCAN"),
            "Manifest must declare Bluetooth permissions",
        )
        assertTrue(
            manifestXml.contains("android.permission.NEARBY_WIFI_DEVICES"),
            "Manifest must declare local Wi-Fi permissions",
        )
        assertTrue(
            manifestXml.contains("tools:node=\"remove\""),
            "Manifest must actively guard against transitive INTERNET permission merges",
        )
    }

    @Test
    fun radioPermissionGroupMapsCorrectRuntimePermissionsAcrossApiLevels() {
        val ble35 = RadioLifecycleObserver.runtimePermissionsFor(RadioPermissionGroup.BLUETOOTH_LE, sdkInt = 35)
        assertTrue(ble35.contains("android.permission.BLUETOOTH_SCAN"))
        assertTrue(ble35.contains("android.permission.BLUETOOTH_ADVERTISE"))
        assertTrue(ble35.contains("android.permission.BLUETOOTH_CONNECT"))

        val wifi35 = RadioLifecycleObserver.runtimePermissionsFor(RadioPermissionGroup.WIFI_DIRECT_AND_AWARE, sdkInt = 35)
        assertEquals(listOf("android.permission.NEARBY_WIFI_DEVICES"), wifi35)

        val ble30 = RadioLifecycleObserver.runtimePermissionsFor(RadioPermissionGroup.BLUETOOTH_LE, sdkInt = 30)
        assertEquals(listOf("android.permission.ACCESS_FINE_LOCATION"), ble30)

        val wifi32 = RadioLifecycleObserver.runtimePermissionsFor(RadioPermissionGroup.WIFI_DIRECT_AND_AWARE, sdkInt = 32)
        assertEquals(listOf("android.permission.ACCESS_FINE_LOCATION"), wifi32)

        assertFalse((ble35 + wifi35 + ble30 + wifi32).contains("android.permission.INTERNET"))
    }
}
