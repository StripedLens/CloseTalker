package com.closetalker.android

import android.content.Context
import android.os.Build
import com.closetalker.core.crypto.AndroidKeystoreNoiseKeyStorage
import com.closetalker.core.discovery.DiscoveredPeer
import com.closetalker.core.identity.SqlitePeerTrustStore
import com.closetalker.core.messaging.DirectChatEngine
import com.closetalker.core.messaging.DirectChatUiSnapshot
import com.closetalker.core.runtime.CloseTalkerRuntime
import com.closetalker.core.runtime.RuntimeReadiness
import com.closetalker.core.storage.AndroidSqliteDriver
import com.closetalker.core.storage.ChatStorage
import com.closetalker.core.storage.SqliteChatStorage

/**
 * Android UI controller owning the local SQLite-backed [DirectChatEngine]
 * and [CloseTalkerRuntime]. Performs zero network calls.
 */
class DirectChatController(
    val runtime: CloseTalkerRuntime,
    val engine: DirectChatEngine,
) {
    fun readiness(): RuntimeReadiness = runtime.readiness()

    fun snapshot(): DirectChatUiSnapshot = engine.snapshot()

    fun selectPeer(peerId: String): Boolean = engine.selectPeer(peerId)

    fun sendMessage(body: String, nowEpochMs: Long = System.currentTimeMillis()) {
        if (body.isBlank() || engine.selectedPeerId() == null) return
        engine.sendMessage(body = body, nowEpochMs = nowEpochMs)
    }

    fun retryMessage(messageId: String, nowEpochMs: Long = System.currentTimeMillis()) {
        engine.retryMessage(messageId = messageId, nowEpochMs = nowEpochMs)
    }

    fun tickOutbox(nowEpochMs: Long = System.currentTimeMillis()) {
        engine.pruneStalePeers(nowEpochMs)
        engine.processOutbox(nowEpochMs)
    }

    fun onPeerDiscovered(peer: DiscoveredPeer) {
        engine.onPeerDiscovered(peer)
    }

    fun onPeerLost(peerId: String) {
        engine.onPeerLost(peerId)
    }

    fun onForeground() {
        runtime.onForeground()
        engine.setForeground(true)
    }

    fun onBackground() {
        runtime.onBackground()
        engine.setForeground(false)
    }

    fun close() {
        engine.closeAllSessions()
        engine.storage.close()
    }

    companion object {
        fun createDefault(
            context: Context,
            runtime: CloseTalkerRuntime = RadioLifecycleObserver.createDefaultRuntime(context),
        ): DirectChatController {
            val storedIdentity = runtime.identityStore.getIdentity()
            val deviceName = storedIdentity?.displayName
                ?: Build.MODEL?.takeIf { it.isNotBlank() }
                ?: "Android Handset"
            val deviceId = storedIdentity?.deviceId
                ?: "android-${Build.BOARD ?: "local"}-${Build.DEVICE ?: "device"}"
                    .lowercase()
                    .replace(Regex("[^a-z0-9-]"), "-")

            val sqliteDriver = AndroidSqliteDriver(context)
            val storage: ChatStorage = SqliteChatStorage(sqliteDriver)
            val trustStore = SqlitePeerTrustStore(sqliteDriver)
            val noiseKeyStorage = AndroidKeystoreNoiseKeyStorage(context)
            val engine = DirectChatEngine(
                localDeviceId = deviceId,
                localDisplayName = deviceName,
                storage = storage,
                transports = runtime.registeredAdapters(),
                noiseKeyStorage = noiseKeyStorage,
                peerTrustStore = trustStore,
            )
            return DirectChatController(runtime = runtime, engine = engine)
        }
    }
}
