package com.closetalker.android

import android.content.Context
import android.os.Build
import com.closetalker.core.discovery.DiscoveredPeer
import com.closetalker.core.identity.LocalIdentity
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
        engine.storage.close()
    }

    companion object {
        fun createDefault(context: Context): DirectChatController {
            val runtime = RadioLifecycleObserver.createDefaultRuntime(context)
            val deviceName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android Handset"
            val deviceId = "android-${Build.BOARD ?: "local"}-${Build.DEVICE ?: "device"}"
                .lowercase()
                .replace(Regex("[^a-z0-9-]"), "-")

            if (!runtime.identityStore.hasIdentity()) {
                runtime.identityStore.saveIdentity(
                    LocalIdentity(
                        deviceId = deviceId,
                        displayName = deviceName,
                        publicKeyFingerprint = "LOCAL-OFFLINE-$deviceId",
                        createdAtEpochMs = System.currentTimeMillis(),
                    ),
                )
            }

            val storage: ChatStorage = SqliteChatStorage(AndroidSqliteDriver(context))
            val engine = DirectChatEngine(
                localDeviceId = deviceId,
                localDisplayName = deviceName,
                storage = storage,
                transports = runtime.registeredAdapters(),
            )
            return DirectChatController(runtime = runtime, engine = engine)
        }
    }
}
