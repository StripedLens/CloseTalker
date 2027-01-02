package com.closetalker.android

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.closetalker.android.ui.AppActions
import com.closetalker.android.ui.AppUiState
import com.closetalker.android.ui.CloseTalkerApp
import com.closetalker.android.ui.InvitePrompt
import com.closetalker.android.update.AndroidApkInstallLauncher
import com.closetalker.android.update.AppUpdateController
import com.closetalker.android.update.GitHubReleaseInfo
import com.closetalker.android.update.HttpUrlConnectionReleaseClient
import com.closetalker.android.update.SharedPreferencesUpdateStore
import com.closetalker.android.update.UpdateCheckThrottle
import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.identity.AndroidKeystoreDeviceKeyStorage
import com.closetalker.core.identity.AndroidLocalIdentityStore
import com.closetalker.core.identity.PeerIdentityCodec
import com.closetalker.core.messaging.ScanTrustResult
import com.closetalker.core.onboarding.AppDestination
import com.closetalker.core.onboarding.OnboardingCoordinator
import com.closetalker.core.onboarding.RadioPermissionGroup
import com.closetalker.core.onboarding.RadioPermissionState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity(), AppActions {

    private lateinit var onboarding: OnboardingCoordinator
    private lateinit var controller: DirectChatController
    private lateinit var updateController: AppUpdateController
    private var uiState by mutableStateOf<AppUiState?>(null)
    private var invitePrompt: InvitePrompt? = null
    private var permissionAsked = false
    private var resettingIdentity = false
    private lateinit var backgroundMode: BackgroundMode

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refreshRadio() }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { refreshRadio() }

    private val systemScreenLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refreshRadio() }

    override fun onCreate(savedInstanceState: Bundle?) {
        val barStyle = SystemBarStyle.light(scrim = AndroidColor.TRANSPARENT, darkScrim = AndroidColor.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        super.onCreate(savedInstanceState)

        val keyStorage = AndroidKeystoreDeviceKeyStorage(applicationContext)
        val identityStore = AndroidLocalIdentityStore(applicationContext)
        onboarding = OnboardingCoordinator(keyStorage = keyStorage, identityStore = identityStore)
        backgroundMode = BackgroundMode(applicationContext)
        AppNotifications.createChannels(this)
        controller = AppHost.controller(this)
        onboarding.chatPublicKeyProvider = { controller.chatPublicKey }
        updateController = createUpdateController()

        // A relaunch from Recents delivers the old link again; only act on a fresh one.
        val fromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !fromHistory) readIntent(intent)
        refresh()
        controller.onChanged = ::refresh

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    controller.tick()
                    refresh()
                    delay(TICK_MS)
                }
            }
        }

        setContent {
            val updateState by updateController.state.collectAsStateWithLifecycle()
            val state = uiState ?: return@setContent
            LaunchedEffect(state.onboarding.destination) {
                if (state.onboarding.destination != AppDestination.ONBOARDING) updateController.runAutoCheckIfDue()
            }
            CloseTalkerApp(state = state.copy(update = updateState), actions = this)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readIntent(intent)
        refresh()
    }

    override fun onStart() {
        super.onStart()
        controller.setVisible(true)
        refreshRadio()
    }

    override fun onResume() {
        super.onResume()
        refreshRadio()
        updateController.refreshInstallPermissionState()
    }

    override fun onStop() {
        controller.setVisible(false)
        super.onStop()
    }

    override fun onDestroy() {
        controller.onChanged = null
        if (resettingIdentity) AppHost.discardController()
        super.onDestroy()
    }

    // --- State ---

    private fun refresh() {
        uiState = AppUiState(
            onboarding = onboarding.currentState(),
            chat = controller.snapshot(),
            radio = readRadio(),
            bluetooth = controller.diagnostics(),
            update = updateController.state.value,
            invitePrompt = invitePrompt,
            background = backgroundMode.state(),
        )
    }

    /** Re-reads permissions and settings, then starts or stops Bluetooth to match. */
    private fun refreshRadio() {
        controller.refreshRadio()
        startBackgroundConnectionIfWanted()
        refresh()
    }

    private fun startBackgroundConnectionIfWanted() {
        if (resettingIdentity || !backgroundMode.enabled) return
        if (onboarding.currentState().destination == AppDestination.ONBOARDING) return
        if (!RadioLifecycleObserver.hasPermissions(this, RadioMedium.BLUETOOTH_LE)) return
        BackgroundConnectionService.start(this)
    }

    private fun readRadio(): RadioEnvironment {
        val permissions = RadioLifecycleObserver.runtimePermissionsFor(RadioPermissionGroup.BLUETOOTH_LE)
        val permission = when {
            !permissionAsked -> RadioPermissionState.NOT_REQUESTED
            permissions.any { ActivityCompat.shouldShowRequestPermissionRationale(this, it) } ->
                RadioPermissionState.DENIED_RETRYABLE

            else -> RadioPermissionState.DENIED_PERMANENTLY
        }
        return RadioEnvironment.read(this, permission)
    }

    private fun readIntent(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_VIEW -> intent.dataString?.let(::showInvite)
            // Unknown people are ignored, so another app can't use this to add anyone.
            AppNotifications.ACTION_OPEN_CHAT ->
                intent.getStringExtra(AppNotifications.EXTRA_PEER_ID)?.let(controller::openChat)
        }
    }

    private fun showInvite(raw: String) {
        invitePrompt = when (val invite = PeerInvite.parse(raw, controller.localDeviceId)) {
            is PeerInvite.Ready -> InvitePrompt.Confirm(invite)
            is PeerInvite.Problem -> InvitePrompt.Failed(invite)
        }
    }

    // --- Actions ---

    override fun changeNameDraft(name: String) {
        onboarding.updateDisplayNameDraft(name)
        refresh()
    }

    override fun finishOnboarding() {
        onboarding.completeOnboarding()
        controller.onDisplayNameChanged()
        refreshRadio()
    }

    override fun saveDisplayName(name: String) {
        onboarding.updateDisplayName(name)
        controller.onDisplayNameChanged()
        refresh()
    }

    override fun fixRadio(fix: RadioFix) {
        when (fix) {
            RadioFix.ALLOW_PERMISSION -> {
                permissionAsked = true
                permissionLauncher.launch(
                    RadioLifecycleObserver.runtimePermissionsFor(RadioPermissionGroup.BLUETOOTH_LE).toTypedArray(),
                )
            }

            RadioFix.TURN_ON_BLUETOOTH -> openSystemScreen(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            RadioFix.TURN_ON_LOCATION -> openSystemScreen(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            RadioFix.OPEN_APP_SETTINGS -> openSystemScreen(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
            )
        }
    }

    private fun openSystemScreen(intent: Intent) {
        runCatching { systemScreenLauncher.launch(intent) }
    }

    override fun openCode(raw: String) {
        showInvite(raw)
        refresh()
    }

    override fun findByCode(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.startsWith("closetalker:", ignoreCase = true)) {
            openCode(trimmed)
            return null
        }
        val code = trimmed.uppercase()
        if (!PeerIdentityCodec.isValidPeerCodeFormat(code)) return "Codes look like CT-7492-K8."
        if (code == onboarding.currentState().peerCode) return "That's your own code."
        val matches = controller.findNearbyByCode(code)
        return when (matches.size) {
            0 -> "Nobody nearby has this code. Check that CloseTalker is open on their phone."
            1 -> {
                openChat(matches.single())
                null
            }

            else -> "More than one phone nearby has this code. Scan their code instead."
        }
    }

    override fun acceptInvite() {
        val prompt = invitePrompt
        invitePrompt = null
        val invite = when (prompt) {
            is InvitePrompt.Confirm -> prompt.invite
            is InvitePrompt.KeyConflict -> prompt.invite
            else -> return refresh()
        }
        when (controller.trust(invite, replaceVerifiedKey = prompt is InvitePrompt.KeyConflict)) {
            ScanTrustResult.VERIFIED -> controller.openChat(invite.peerId)
            ScanTrustResult.VERIFIED_KEY_CONFLICT -> invitePrompt = InvitePrompt.KeyConflict(invite)
            ScanTrustResult.OWN_CODE -> invitePrompt = InvitePrompt.Failed(PeerInvite.Problem.OWN_CODE)
            ScanTrustResult.INVALID_KEY -> invitePrompt = InvitePrompt.Failed(PeerInvite.Problem.DAMAGED)
        }
        refresh()
    }

    override fun dismissInvite() {
        invitePrompt = null
        refresh()
    }

    override fun openChat(peerId: String) {
        controller.openChat(peerId)
        refresh()
    }

    override fun closeChat() {
        controller.closeChat()
        refresh()
    }

    override fun sendMessage(body: String) {
        controller.sendMessage(body)
        refresh()
    }

    override fun retryMessage(messageId: String) {
        controller.retryMessage(messageId)
        refresh()
    }

    override fun resetIdentity() {
        resettingIdentity = true
        BackgroundConnectionService.stop(this)
        controller.setBackgroundEnabled(false)
        AppNotifications.clearAll(this)
        controller.prepareForIdentityReset()
        onboarding.resetLocalIdentity()
        // The device ID comes from the keys, so everything built on it starts again.
        recreate()
    }

    override fun setBackgroundMode(enabled: Boolean) {
        backgroundMode.enabled = enabled
        if (enabled) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !backgroundMode.state().notificationsOn) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            startBackgroundConnectionIfWanted()
        } else {
            BackgroundConnectionService.stop(this)
        }
        refresh()
    }

    override fun dismissBackgroundOffer() {
        backgroundMode.dismissOffer()
        refresh()
    }

    override fun openNotificationSettings() = openSystemScreen(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
    )

    @SuppressLint("BatteryLife") // Only opened when the user taps the button; Android asks them to confirm.
    override fun allowBackgroundBattery() = openSystemScreen(
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", packageName, null)),
    )

    override fun checkForUpdates() {
        lifecycleScope.launch { updateController.checkForUpdatesManually() }
    }

    override fun downloadUpdate(release: GitHubReleaseInfo) {
        lifecycleScope.launch { updateController.downloadAndVerify(release) }
    }

    override fun installUpdate() {
        updateController.triggerInstallOrPermission()
    }

    override fun dismissUpdatePrompt() = updateController.dismissAutoPrompt(skipVersion = true)

    private fun createUpdateController(): AppUpdateController {
        val installedVersion = AndroidApkInstallLauncher.resolveInstalledVersionName(applicationContext)
        return AppUpdateController(
            currentVersionName = installedVersion,
            httpClient = HttpUrlConnectionReleaseClient(userAgent = "CloseTalker-Android/$installedVersion"),
            throttle = UpdateCheckThrottle(store = SharedPreferencesUpdateStore(applicationContext)),
            updatesDir = File(applicationContext.cacheDir, "updates"),
            installLauncher = AndroidApkInstallLauncher(applicationContext),
        )
    }

    private companion object {
        const val TICK_MS = 1_000L
    }
}
