package com.closetalker.android

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.ActivityCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.closetalker.android.ui.CloseTalkerApp
import com.closetalker.android.update.AndroidApkInstallLauncher
import com.closetalker.android.update.AppUpdateController
import com.closetalker.android.update.HttpUrlConnectionReleaseClient
import com.closetalker.android.update.SharedPreferencesUpdateStore
import com.closetalker.android.update.UpdateCheckThrottle
import com.closetalker.core.identity.AndroidKeystoreDeviceKeyStorage
import com.closetalker.core.identity.AndroidLocalIdentityStore
import com.closetalker.core.messaging.DirectChatUiSnapshot
import com.closetalker.core.onboarding.AppDestination
import com.closetalker.core.onboarding.OnboardingCoordinator
import com.closetalker.core.onboarding.OnboardingUiState
import com.closetalker.core.onboarding.RadioPermissionGroup
import com.closetalker.core.onboarding.RadioPermissionState
import com.closetalker.core.runtime.CloseTalkerRuntime
import com.closetalker.core.runtime.RuntimeReadiness
import com.closetalker.core.transport.LinkHealthListener
import com.closetalker.core.transport.LinkHealthSnapshot
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {

    private lateinit var runtime: CloseTalkerRuntime
    private lateinit var coordinator: OnboardingCoordinator
    private lateinit var controller: DirectChatController
    private lateinit var updateController: AppUpdateController
    private lateinit var readinessState: MutableState<RuntimeReadiness>
    private lateinit var onboardingState: MutableState<OnboardingUiState>
    private lateinit var chatSnapshotState: MutableState<DirectChatUiSnapshot>

    private var pendingPermissionGroup: RadioPermissionGroup? = null
    private val requestedGroups = mutableSetOf<RadioPermissionGroup>()

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val group = pendingPermissionGroup ?: return@registerForActivityResult
            pendingPermissionGroup = null
            val allGranted = results.values.all { it } &&
                RadioLifecycleObserver.hasGroupPermissions(this, group)
            val newState = when {
                allGranted -> RadioPermissionState.GRANTED
                shouldShowRationaleFor(group) -> RadioPermissionState.DENIED_RETRYABLE
                else -> RadioPermissionState.DENIED_PERMANENTLY
            }
            onboardingState.value = coordinator.updateRadioPermission(group, newState)
            if (allGranted) {
                runtime.onForeground()
            }
            refreshUiState()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                scrim = AndroidColor.TRANSPARENT,
                darkScrim = AndroidColor.TRANSPARENT,
            ),
            navigationBarStyle = SystemBarStyle.light(
                scrim = AndroidColor.TRANSPARENT,
                darkScrim = AndroidColor.TRANSPARENT,
            ),
        )
        super.onCreate(savedInstanceState)

        val keyStorage = AndroidKeystoreDeviceKeyStorage(applicationContext)
        val identityStore = AndroidLocalIdentityStore(applicationContext)

        runtime = RadioLifecycleObserver.createDefaultRuntime(
            context = applicationContext,
            identityStore = identityStore,
        )
        coordinator = OnboardingCoordinator(
            keyStorage = keyStorage,
            identityStore = identityStore,
            initialBluetoothState = evaluatePermissionState(RadioPermissionGroup.BLUETOOTH_LE),
            initialWifiState = evaluatePermissionState(RadioPermissionGroup.WIFI_DIRECT_AND_AWARE),
        )
        controller = DirectChatController.createDefault(
            context = applicationContext,
            runtime = runtime,
        )
        val installedVersion = AndroidApkInstallLauncher.resolveInstalledVersionName(applicationContext)
        updateController = AppUpdateController(
            currentVersionName = installedVersion,
            httpClient = HttpUrlConnectionReleaseClient(
                userAgent = "CloseTalker-Android/$installedVersion",
            ),
            throttle = UpdateCheckThrottle(
                store = SharedPreferencesUpdateStore(applicationContext),
            ),
            updatesDir = File(applicationContext.cacheDir, "updates"),
            installLauncher = AndroidApkInstallLauncher(applicationContext),
        )

        readinessState = mutableStateOf(runtime.readiness())
        onboardingState = mutableStateOf(coordinator.currentState())
        chatSnapshotState = mutableStateOf(controller.snapshot())

        runtime.transportCoordinator?.addLinkHealthListener(
            object : LinkHealthListener {
                override fun onLinkHealthChanged(snapshot: LinkHealthSnapshot) {
                    runOnUiThread {
                        readinessState.value = runtime.readiness()
                    }
                }
            },
        )

        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    controller.onForeground()
                    refreshPermissionsAndReadiness()
                }

                override fun onStop(owner: LifecycleOwner) {
                    controller.onBackground()
                    refreshPermissionsAndReadiness()
                }
            },
        )

        setContent {
            val readiness = readinessState.value
            val onboarding = onboardingState.value
            val chatSnapshot = chatSnapshotState.value
            val updateState = updateController.state.collectAsStateWithLifecycle().value

            // Adaptive background/foreground outbox & staleness loop respecting battery policy.
            LaunchedEffect(chatSnapshot.adaptiveScanIntervalMs) {
                while (true) {
                    delay(chatSnapshot.adaptiveScanIntervalMs)
                    controller.tickOutbox()
                    refreshUiState()
                }
            }

            // Optional, throttled (24h) silent background update check after onboarding completes.
            LaunchedEffect(onboarding.destination) {
                if (onboarding.destination != AppDestination.ONBOARDING) {
                    updateController.runAutoCheckIfDue()
                }
            }

            CloseTalkerApp(
                readiness = readiness,
                onboardingState = onboarding,
                chatSnapshot = chatSnapshot,
                updateState = updateState,
                onDisplayNameDraftChange = { draft ->
                    onboardingState.value = coordinator.updateDisplayNameDraft(draft)
                },
                onCompleteOnboarding = {
                    onboardingState.value = coordinator.completeOnboarding()
                    refreshUiState()
                },
                onUpdateDisplayName = { newName ->
                    onboardingState.value = coordinator.updateDisplayName(newName)
                    refreshUiState()
                },
                onRequestPermission = { group ->
                    requestRadioPermission(group)
                },
                onOpenSystemSettings = {
                    openAppSettings()
                },
                onVerifyPeerInput = { input ->
                    onboardingState.value = coordinator.verifyPeerInput(input)
                },
                onResetIdentity = {
                    onboardingState.value = coordinator.resetLocalIdentity()
                    refreshUiState()
                },
                onSelectPeer = { peerId ->
                    controller.selectPeer(peerId)
                    refreshUiState()
                },
                onSendMessage = { body ->
                    controller.sendMessage(body)
                    refreshUiState()
                },
                onRetryMessage = { messageId ->
                    controller.retryMessage(messageId)
                    refreshUiState()
                },
                onCheckForUpdates = {
                    lifecycleScope.launch {
                        updateController.checkForUpdatesManually()
                    }
                },
                onDownloadUpdate = { release ->
                    lifecycleScope.launch {
                        updateController.downloadAndVerify(release)
                    }
                },
                onInstallUpdate = {
                    updateController.triggerInstallOrPermission()
                },
                onDismissUpdatePrompt = {
                    updateController.dismissAutoPrompt(skipVersion = true)
                },
            )
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionsAndReadiness()
        if (::updateController.isInitialized) {
            updateController.refreshInstallPermissionState()
        }
    }

    private fun requestRadioPermission(group: RadioPermissionGroup) {
        if (!RadioLifecycleObserver.isGroupSupported(this, group)) {
            onboardingState.value = coordinator.updateRadioPermission(group, RadioPermissionState.UNSUPPORTED)
            return
        }
        val perms = RadioLifecycleObserver.runtimePermissionsFor(group)
        if (perms.isEmpty() || RadioLifecycleObserver.hasGroupPermissions(this, group)) {
            onboardingState.value = coordinator.updateRadioPermission(group, RadioPermissionState.GRANTED)
            runtime.onForeground()
            refreshUiState()
            return
        }
        requestedGroups.add(group)
        pendingPermissionGroup = group
        permissionLauncher.launch(perms.toTypedArray())
    }

    private fun refreshPermissionsAndReadiness() {
        if (!::coordinator.isInitialized) return
        RadioPermissionGroup.entries.forEach { group ->
            val evaluated = evaluatePermissionState(group)
            onboardingState.value = coordinator.updateRadioPermission(group, evaluated)
        }
        refreshUiState()
    }

    private fun evaluatePermissionState(group: RadioPermissionGroup): RadioPermissionState {
        if (!RadioLifecycleObserver.isGroupSupported(this, group)) {
            return RadioPermissionState.UNSUPPORTED
        }
        if (RadioLifecycleObserver.hasGroupPermissions(this, group)) {
            return RadioPermissionState.GRANTED
        }
        if (group !in requestedGroups) {
            return RadioPermissionState.NOT_REQUESTED
        }
        return if (shouldShowRationaleFor(group)) {
            RadioPermissionState.DENIED_RETRYABLE
        } else {
            RadioPermissionState.DENIED_PERMANENTLY
        }
    }

    private fun shouldShowRationaleFor(group: RadioPermissionGroup): Boolean {
        return RadioLifecycleObserver.runtimePermissionsFor(group).any { perm ->
            ActivityCompat.shouldShowRequestPermissionRationale(this, perm)
        }
    }

    private fun openAppSettings() {
        runCatching {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null),
            )
            startActivity(intent)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::controller.isInitialized) {
            controller.close()
        }
    }

    private fun refreshUiState() {
        if (::controller.isInitialized) {
            readinessState.value = controller.readiness()
            chatSnapshotState.value = controller.snapshot()
        }
    }
}
