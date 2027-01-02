package com.closetalker.android

import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.closetalker.android.transport.AndroidBleDriver
import com.closetalker.android.transport.BleDiagnostics
import com.closetalker.core.crypto.AndroidKeystoreNoiseKeyStorage
import com.closetalker.core.identity.LocalIdentityStore
import com.closetalker.core.identity.PeerIdentityCodec
import com.closetalker.core.identity.SqlitePeerTrustStore
import com.closetalker.core.messaging.CoordinatorTransportAdapter
import com.closetalker.core.messaging.DirectChatEngine
import com.closetalker.core.messaging.DirectChatLinkBridge
import com.closetalker.core.messaging.DirectChatUiSnapshot
import com.closetalker.core.messaging.ScanTrustResult
import com.closetalker.core.onboarding.RadioPermissionState
import com.closetalker.core.runtime.CloseTalkerRuntime
import com.closetalker.core.session.DefaultSingleHopSessionManager
import com.closetalker.core.storage.AndroidSqliteDriver
import com.closetalker.core.storage.SqliteChatStorage
import com.closetalker.core.transport.PeerHello
import com.closetalker.core.transport.TransportCoordinator

/**
 * Owns the chat engine, the Bluetooth driver and the bridge between them. Main thread only.
 * Performs zero network calls.
 */
class DirectChatController private constructor(
    private val context: Context,
    private val identityStore: LocalIdentityStore,
    val runtime: CloseTalkerRuntime,
    private val engine: DirectChatEngine,
    private val bleDriver: AndroidBleDriver,
    coordinator: TransportCoordinator,
) {
    /** The screen's hook for redrawing. Null while no screen exists. */
    var onChanged: (() -> Unit)? = null

    /** The background service's hook for keeping its notification accurate. */
    var onRadioProblemChanged: ((RadioProblem?) -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private var redrawScheduled = false
    private val notifyChanged = Runnable {
        redrawScheduled = false
        onChanged?.invoke()
    }
    private val bridge = DirectChatLinkBridge(
        engine = engine,
        coordinator = coordinator,
        clockEpochMs = System::currentTimeMillis,
        onChanged = ::scheduleChanged,
    )
    private var visible = false
    private var backgroundEnabled = false
    private var listening = false
    private var lastProblem: RadioProblem? = null

    private val wakeLock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "closetalker:delivery")
        .apply { setReferenceCounted(false) }

    /** The screen runs its own upkeep while it is visible. */
    private val backgroundUpkeep = object : Runnable {
        override fun run() {
            if (visible || !backgroundEnabled) return
            tick()
            main.postDelayed(this, BACKGROUND_TICK_MS)
        }
    }

    init {
        engine.onMessageReceived = { thread -> if (!visible) AppNotifications.showMessage(context, thread) }
    }

    val localDeviceId: String get() = engine.localDeviceId

    /** The public key that secures this phone's chats. It changes only when the identity is reset. */
    val chatPublicKey: ByteArray by lazy { engine.localStaticP256PublicKey() }

    private val settingsReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refreshRadio()
    }

    fun snapshot(): DirectChatUiSnapshot = engine.snapshot()

    fun diagnostics(): BleDiagnostics = bleDriver.diagnostics()

    fun openChat(peerId: String): Boolean {
        AppNotifications.clearMessage(context, peerId)
        return bridge.openChat(peerId)
    }

    fun closeChat() = engine.clearSelectedPeer()

    fun sendMessage(body: String) {
        if (body.isBlank() || engine.selectedPeerId() == null) return
        engine.sendMessage(body = body.trim(), nowEpochMs = System.currentTimeMillis())
    }

    fun retryMessage(messageId: String) {
        engine.retryMessage(messageId = messageId, nowEpochMs = System.currentTimeMillis())
    }

    fun trust(invite: PeerInvite.Ready, replaceVerifiedKey: Boolean): ScanTrustResult = engine.trustScannedPeer(
        peerId = invite.peerId,
        chatPublicKey = invite.chatPublicKey,
        displayName = invite.displayName,
        nowEpochMs = System.currentTimeMillis(),
        replaceVerifiedKey = replaceVerifiedKey,
    )

    /** People in range whose device matches a typed code. Finding someone never verifies them. */
    fun findNearbyByCode(code: String): List<String> = engine.snapshot().nearbyPeers
        .filter { it.isReachable && PeerIdentityCodec.peerCodeForDeviceId(it.peerId).equals(code, ignoreCase = true) }
        .map { it.peerId }

    fun tick() = bridge.tick()

    fun onDisplayNameChanged() = bleDriver.refreshHello()

    /** True while the app is on screen. */
    fun setVisible(value: Boolean) {
        if (visible == value) return
        visible = value
        engine.setForeground(value)
        if (value) engine.selectedPeerId()?.let { AppNotifications.clearMessage(context, it) }
        applyMode()
    }

    /** True while [BackgroundConnectionService] keeps the app running off screen. */
    fun setBackgroundEnabled(value: Boolean) {
        if (backgroundEnabled == value) return
        backgroundEnabled = value
        applyMode()
    }

    private fun applyMode() {
        val active = visible || backgroundEnabled
        if (active != listening) {
            listening = active
            if (active) {
                val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED).apply {
                    addAction(LocationManager.MODE_CHANGED_ACTION)
                }
                ContextCompat.registerReceiver(context, settingsReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
            } else {
                context.unregisterReceiver(settingsReceiver)
            }
        }
        bleDriver.setLowPower(!visible)
        val offScreen = backgroundEnabled && !visible
        bleDriver.onLinkActivity = if (offScreen) ::stayAwakeBriefly else ({})
        main.removeCallbacks(backgroundUpkeep)
        if (offScreen) main.postDelayed(backgroundUpkeep, BACKGROUND_TICK_MS)
        refreshRadio()
    }

    /** Long enough to connect, decrypt and confirm a message before the phone sleeps again. */
    private fun stayAwakeBriefly() {
        runCatching { wakeLock.acquire(DELIVERY_WAKE_MS) }
    }

    fun radioProblem(): RadioProblem? = RadioEnvironment.read(context, RadioPermissionState.NOT_REQUESTED).problem

    /** Re-reads permissions and settings, then starts or stops Bluetooth to match. */
    fun refreshRadio() {
        val problem = radioProblem()
        val setUp = identityStore.getIdentity()?.onboardingCompleted == true
        if (listening && setUp && problem == null) runtime.onForeground() else runtime.onBackground()
        if (problem != lastProblem) {
            lastProblem = problem
            onRadioProblemChanged?.invoke(problem)
        }
        onChanged?.invoke()
    }

    /** Called now and then while the phone sleeps. */
    fun refreshInBackground() {
        if (visible) return
        stayAwakeBriefly()
        refreshRadio()
        bleDriver.restartScan()
        tick()
    }

    /** Deletes the chat key, trusted people and open sessions. Chat history stays. */
    fun prepareForIdentityReset() {
        runtime.onBackground()
        engine.prepareForIdentityReset()
    }

    fun close() {
        onChanged = null
        onRadioProblemChanged = null
        setBackgroundEnabled(false)
        setVisible(false)
        bridge.detach()
        engine.closeAllSessions()
        main.removeCallbacks(notifyChanged)
        engine.storage.close()
    }

    /** Radio events arrive in bursts, so redraw at most a few times a second. */
    private fun scheduleChanged() {
        if (redrawScheduled) return
        redrawScheduled = true
        main.postDelayed(notifyChanged, REDRAW_DELAY_MS)
    }

    companion object {
        private const val REDRAW_DELAY_MS = 150L
        private const val BACKGROUND_TICK_MS = 5_000L
        private const val DELIVERY_WAKE_MS = 10_000L

        fun create(
            context: Context,
            identityStore: LocalIdentityStore,
            localDeviceId: String,
        ): DirectChatController {
            val currentName = { PeerHello.cleanDisplayName(identityStore.getIdentity()?.displayName.orEmpty()) }
            val bleDriver = AndroidBleDriver(context) { PeerHello(localDeviceId, currentName()) }
            val sessionManager = DefaultSingleHopSessionManager()
            val coordinator = TransportCoordinator(
                localDeviceId = localDeviceId,
                localPlatform = "android",
                sessionManager = sessionManager,
                initialDrivers = listOf(bleDriver),
            )
            // Moving a chat to Wi-Fi has no timeout yet and could stall it, so chats stay on Bluetooth.
            coordinator.wifiUpgradesEnabled = false

            val sqliteDriver = AndroidSqliteDriver(context)
            val engine = DirectChatEngine(
                localDeviceId = localDeviceId,
                localDisplayName = currentName(),
                storage = SqliteChatStorage(sqliteDriver),
                transports = listOf(CoordinatorTransportAdapter(coordinator)),
                noiseKeyStorage = AndroidKeystoreNoiseKeyStorage(context),
                peerTrustStore = SqlitePeerTrustStore(sqliteDriver),
            )
            return DirectChatController(
                context = context,
                identityStore = identityStore,
                runtime = CloseTalkerRuntime(
                    identityStore = identityStore,
                    sessionManager = sessionManager,
                    transports = listOf(bleDriver),
                    transportCoordinator = coordinator,
                ),
                engine = engine,
                bleDriver = bleDriver,
                coordinator = coordinator,
            )
        }
    }
}
