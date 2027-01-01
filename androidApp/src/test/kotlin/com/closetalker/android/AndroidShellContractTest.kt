package com.closetalker.android

import com.closetalker.android.transport.AndroidBlePhyPolicy
import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.onboarding.RadioPermissionGroup
import com.closetalker.core.runtime.CloseTalkerRuntime
import com.closetalker.core.runtime.CoreContractVerifier
import com.closetalker.core.transport.BlePhyMode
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
    fun androidBlePhyPolicyNegotiatesCodedPhyAndFallsBackTo1M() {
        val bt5Capable = AndroidBlePhyPolicy.selectAdvertisingPolicy(
            sdkInt = 35,
            codedPhySupported = true,
            extendedAdvertisingSupported = true,
        )
        assertTrue(bt5Capable.useExtendedAdvertising)
        assertEquals(BlePhyMode.LE_CODED_S8, bt5Capable.primaryPhyMode)
        assertFalse(bt5Capable.fallbackTo1M)

        val legacyHardware = AndroidBlePhyPolicy.selectAdvertisingPolicy(
            sdkInt = 35,
            codedPhySupported = false,
            extendedAdvertisingSupported = false,
        )
        assertFalse(legacyHardware.useExtendedAdvertising)
        assertEquals(BlePhyMode.LE_1M, legacyHardware.primaryPhyMode)
        assertTrue(legacyHardware.fallbackTo1M)

        assertEquals(
            BlePhyMode.LE_CODED_S8,
            AndroidBlePhyPolicy.selectConnectionPhy(localCodedPhySupported = true, remoteCodedPhySupported = true),
        )
        assertEquals(
            BlePhyMode.LE_1M,
            AndroidBlePhyPolicy.selectConnectionPhy(localCodedPhySupported = true, remoteCodedPhySupported = false),
        )
    }

    @Test
    fun androidPermissionDeclarationsExcludeInternetPermission() {
        val allRequiredPermissions = RadioMedium.entries.flatMap { medium ->
            RadioLifecycleObserver.requiredPermissionsFor(medium, sdkInt = 35) +
                RadioLifecycleObserver.requiredPermissionsFor(medium, sdkInt = 30)
        } + RadioLifecycleObserver.allRuntimePermissions(sdkInt = 35)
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
            manifestXml.contains("android.permission.CHANGE_NETWORK_STATE"),
            "Manifest must declare local network state permission for Wi-Fi Aware sockets",
        )
        assertTrue(
            manifestXml.contains("android.permission.INTERNET"),
            "Manifest must declare INTERNET for optional GitHub Releases update checks",
        )
        assertTrue(
            manifestXml.contains("android.permission.REQUEST_INSTALL_PACKAGES"),
            "Manifest must declare REQUEST_INSTALL_PACKAGES for in-app APK updates",
        )
        assertTrue(
            manifestXml.contains("android:usesCleartextTraffic=\"false\""),
            "Manifest must enforce HTTPS-only traffic (usesCleartextTraffic=false)",
        )
        assertTrue(
            manifestXml.contains("androidx.core.content.FileProvider"),
            "Manifest must declare scoped FileProvider for update APK installs",
        )
        assertTrue(
            manifestXml.contains("android:exported=\"false\""),
            "FileProvider must remain non-exported",
        )
        val filePathsFile = File("src/main/res/xml/file_paths.xml")
        assertTrue(filePathsFile.exists(), "res/xml/file_paths.xml should exist")
        assertTrue(
            filePathsFile.readText().contains("path=\"updates/\""),
            "FileProvider paths must be scoped strictly to updates/",
        )
    }

    @Test
    fun iosInfoPlistDeclaresBluetoothAndLocalNetworkPermissionsWithPurposeStrings() {
        val plistFile = File("../iosApp/iosApp/Info.plist")
        assertTrue(plistFile.exists(), "iOS Info.plist should exist")
        val plistXml = plistFile.readText()
        assertTrue(plistXml.contains("NSBluetoothAlwaysUsageDescription"))
        assertTrue(plistXml.contains("NSBluetoothPeripheralUsageDescription"))
        assertTrue(plistXml.contains("NSLocalNetworkUsageDescription"))
        assertTrue(plistXml.contains("NSBonjourServices"))
        assertTrue(plistXml.contains("_closetalker._tcp"))
    }

    @Test
    fun androidManifestAndDataExtractionRulesBlockCloudAndDeviceTransferBackups() {
        val manifestFile = File("src/main/AndroidManifest.xml")
        assertTrue(manifestFile.exists(), "AndroidManifest.xml should exist")
        val manifestXml = manifestFile.readText()
        assertTrue(
            manifestXml.contains("android:allowBackup=\"false\""),
            "Manifest must keep android:allowBackup=\"false\" for API 26-30",
        )
        assertTrue(
            manifestXml.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""),
            "Manifest must reference @xml/data_extraction_rules for Android 12+ (API 31+)",
        )

        val rulesFile = File("src/main/res/xml/data_extraction_rules.xml")
        assertTrue(rulesFile.exists(), "data_extraction_rules.xml should exist")
        val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(rulesFile)
        val requiredDomains = setOf("root", "file", "database", "sharedpref", "external")
        for (section in listOf("cloud-backup", "device-transfer")) {
            val sectionNodes = doc.getElementsByTagName(section)
            assertEquals(1, sectionNodes.length, "Expected exactly one <$section> element")
            val excludes = (sectionNodes.item(0) as org.w3c.dom.Element).getElementsByTagName("exclude")
            val excludedDomains = mutableSetOf<String>()
            for (i in 0 until excludes.length) {
                val elem = excludes.item(i) as org.w3c.dom.Element
                assertEquals(".", elem.getAttribute("path"), "Exclude rule in <$section> should cover path=\".\"")
                excludedDomains.add(elem.getAttribute("domain"))
            }
            assertEquals(
                requiredDomains,
                excludedDomains,
                "<$section> must exclude all local storage domains",
            )
        }
    }

    @Test
    fun iosPrivacyManifestAndXcodeProjectEnforcePrivacyAndScriptSandboxing() {
        val privacyFile = File("../iosApp/iosApp/PrivacyInfo.xcprivacy")
        assertTrue(privacyFile.exists(), "iOS PrivacyInfo.xcprivacy should exist")
        val privacyXml = privacyFile.readText()
        assertTrue(privacyXml.contains("<key>NSPrivacyTracking</key>"))
        assertTrue(privacyXml.contains("<false/>"))
        assertTrue(privacyXml.contains("<key>NSPrivacyTrackingDomains</key>"))
        assertTrue(privacyXml.contains("<key>NSPrivacyCollectedDataTypes</key>"))
        assertTrue(privacyXml.contains("<key>NSPrivacyAccessedAPITypes</key>"))

        val pbxprojFile = File("../iosApp/iosApp.xcodeproj/project.pbxproj")
        assertTrue(pbxprojFile.exists(), "Xcode project.pbxproj should exist")
        val pbxproj = pbxprojFile.readText()
        assertTrue(
            pbxproj.contains("PrivacyInfo.xcprivacy in Resources"),
            "PrivacyInfo.xcprivacy must be registered in PBXResourcesBuildPhase",
        )
        assertFalse(
            pbxproj.contains("ENABLE_USER_SCRIPT_SANDBOXING = NO"),
            "Xcode project must not disable ENABLE_USER_SCRIPT_SANDBOXING",
        )
        assertTrue(
            pbxproj.contains("ENABLE_USER_SCRIPT_SANDBOXING = YES"),
            "Xcode project must enable ENABLE_USER_SCRIPT_SANDBOXING",
        )
        assertFalse(
            pbxproj.contains("PBXShellScriptBuildPhase"),
            "Gradle XCFramework build must not run inside a sandboxed PBXShellScriptBuildPhase",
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

    @Test
    fun androidEdgeToEdgeAndWindowInsetsConfiguredAcrossAllScreens() {
        val manifestXml = File("src/main/AndroidManifest.xml").readText()
        assertTrue(
            manifestXml.contains("android:windowSoftInputMode=\"adjustResize\""),
            "MainActivity must declare android:windowSoftInputMode=\"adjustResize\" for reliable IME insets",
        )

        val mainActivitySource = File("src/main/kotlin/com/closetalker/android/MainActivity.kt").readText()
        assertTrue(
            mainActivitySource.contains("enableEdgeToEdge("),
            "MainActivity.onCreate must call enableEdgeToEdge()",
        )
        assertTrue(
            mainActivitySource.contains("SystemBarStyle.light("),
            "MainActivity must configure light system bar styles matching the light theme",
        )
        assertTrue(
            mainActivitySource.indexOf("enableEdgeToEdge(") < mainActivitySource.indexOf("super.onCreate("),
            "enableEdgeToEdge() should be called before super.onCreate()",
        )

        val insetsSource = File("src/main/kotlin/com/closetalker/android/ui/EdgeToEdgeInsets.kt").readText()
        assertTrue(insetsSource.contains("WindowInsets.systemBars"))
        assertTrue(insetsSource.contains("WindowInsets.displayCutout"))
        assertTrue(insetsSource.contains("WindowInsets.ime"))

        val appSource = File("src/main/kotlin/com/closetalker/android/ui/CloseTalkerApp.kt").readText()
        assertTrue(appSource.contains("contentWindowInsets = CloseTalkerWindowInsets.scaffoldContentInsets"))
        assertTrue(appSource.contains("windowInsetsPadding(CloseTalkerWindowInsets.topBarInsets)"))
        assertTrue(appSource.contains("windowInsetsPadding(CloseTalkerWindowInsets.bottomBarInsets)"))
        assertTrue(appSource.contains(".consumeWindowInsets(innerPadding)"))
        assertTrue(appSource.contains(".imePadding()"))

        val onboardingSource = File("src/main/kotlin/com/closetalker/android/ui/OnboardingScreen.kt").readText()
        assertTrue(onboardingSource.contains("contentWindowInsets = CloseTalkerWindowInsets.scaffoldContentInsets"))
        assertTrue(onboardingSource.contains("windowInsetsPadding(CloseTalkerWindowInsets.bottomBarWithImeInsets)"))
        assertTrue(onboardingSource.contains(".consumeWindowInsets(innerPadding)"))

        val identityCardSource = File("src/main/kotlin/com/closetalker/android/ui/IdentityCardSheet.kt").readText()
        assertTrue(identityCardSource.contains("contentWindowInsets = CloseTalkerWindowInsets.scaffoldContentInsets"))
        assertTrue(identityCardSource.contains("windowInsetsPadding(CloseTalkerWindowInsets.topBarInsets)"))
        assertTrue(identityCardSource.contains(".consumeWindowInsets(innerPadding)"))
        assertTrue(identityCardSource.contains(".imePadding()"))
    }
}
