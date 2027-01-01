package com.closetalker.android

import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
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
    val runtime: CloseTalkerRuntime,
    private val engine: DirectChatEngine,
    private val bleDriver: AndroidBleDriver,
    coordinator: TransportCoordinator,
    private val onRadioSettingsChanged: () -> Unit,
    private val onChanged: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var redrawScheduled = false
    private val notifyChanged = Runnable {
        redrawScheduled = false
        onChanged()
    }
    private val bridge = DirectChatLinkBridge(
        engine = engine,
        coordinator = coordinator,
        clockEpochMs = System::currentTimeMillis,
        onChanged = ::scheduleChanged,
    )
    private var foreground = false

    val localDeviceId: String get() = engine.localDeviceId

    /** The public key that secures this phone's chats. It changes only when the identity is reset. */
    val chatPublicKey: ByteArray by lazy { engine.localStaticP256PublicKey() }

    private val settingsReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onRadioSettingsChanged()
    }

    fun snapshot(): DirectChatUiSnapshot = engine.snapshot()

    fun diagnostics(): BleDiagnostics = bleDriver.diagnostics()

    fun openChat(peerId: String): Boolean = bridge.openChat(peerId)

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

    fun onForeground() {
        if (foreground) return
        foreground = true
        engine.setForeground(true)
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED).apply {
            addAction(LocationManager.MODE_CHANGED_ACTION)
        }
        ContextCompat.registerReceiver(context, settingsReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    fun onBackground() {
        if (!foreground) return
        foreground = false
        context.unregisterReceiver(settingsReceiver)
        runtime.onBackground()
        engine.setForeground(false)
    }

    /** Starts the radio when the phone is ready for it and stops it cleanly when it is not. */
    fun applyRadioState(ready: Boolean) {
        if (foreground && ready) runtime.onForeground() else runtime.onBackground()
    }

    /** Deletes the chat key, trusted people and open sessions. Chat history stays. */
    fun prepareForIdentityReset() {
        runtime.onBackground()
        engine.prepareForIdentityReset()
    }

    fun close() {
        onBackground()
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

        fun create(
            context: Context,
            identityStore: LocalIdentityStore,
            localDeviceId: String,
            onRadioSettingsChanged: () -> Unit,
            onChanged: () -> Unit,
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
                runtime = CloseTalkerRuntime(
                    identityStore = identityStore,
                    sessionManager = sessionManager,
                    transports = listOf(bleDriver),
                    transportCoordinator = coordinator,
                ),
                engine = engine,
                bleDriver = bleDriver,
                coordinator = coordinator,
                onRadioSettingsChanged = onRadioSettingsChanged,
                onChanged = onChanged,
            )
        }
    }
}
