package com.closetalker.android.transport

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import com.closetalker.android.RadioLifecycleObserver
import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.transport.CloseTalkerProtocol
import com.closetalker.core.transport.DirectEndpointHint
import com.closetalker.core.transport.DiscoveryWindowConfig
import com.closetalker.core.transport.DriverCapability
import com.closetalker.core.transport.FrameCodec
import com.closetalker.core.transport.FrameType
import com.closetalker.core.transport.LinkMetrics
import com.closetalker.core.transport.OrderedTransportFrame
import com.closetalker.core.transport.RadioDriver
import com.closetalker.core.transport.RadioDriverListener
import com.closetalker.core.transport.TransportCapability
import com.closetalker.core.transport.TransportFrame
import com.closetalker.core.transport.TransportStatus
import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Native Android Wi-Fi Direct (Wi-Fi P2P) [RadioDriver] establishing direct point-to-point
 * sockets without a router or internet connection.
 *
 * Marked `isHighPower = true` so [com.closetalker.core.transport.TransportCoordinator] keeps
 * Wi-Fi Direct paused during idle BLE discovery and activates it only on peer upgrade.
 */
class AndroidWifiDirectDriver(
    private val context: Context,
) : RadioDriver {

    override val medium: RadioMedium = RadioMedium.WIFI_DIRECT
    override val priority: Int = RadioDriver.PRIORITY_WIFI_DIRECT
    override val isHighPower: Boolean = true

    private val wifiP2pManager: WifiP2pManager? =
        context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel: WifiP2pManager.Channel? = null
    private var p2pEnabled: Boolean = true
    private var receiverRegistered: Boolean = false

    private var currentStatus: TransportStatus = TransportStatus.READY
    private var eventListener: RadioDriverListener? = null
    private var pendingPeerId: String? = null
    private var pendingPort: Int = CloseTalkerProtocol.DEFAULT_DIRECT_SOCKET_PORT
    private var serverSocket: ServerSocket? = null

    private val activeSockets = ConcurrentHashMap<String, Socket>()
    private val ioExecutor = Executors.newCachedThreadPool()

    private val p2pReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    p2pEnabled = state == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                }

                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    val mgr = wifiP2pManager ?: return
                    val ch = channel ?: return
                    mgr.requestConnectionInfo(ch) { info ->
                        handleConnectionInfo(info)
                    }
                }
            }
        }
    }

    override val status: TransportStatus
        get() = currentStatus

    override fun capability(): TransportCapability {
        val hasHardware = context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)
        val hasPerms = RadioLifecycleObserver.hasPermissions(context, RadioMedium.WIFI_DIRECT)
        return TransportCapability(
            medium = RadioMedium.WIFI_DIRECT,
            supportedByHardware = hasHardware,
            permissionGranted = hasPerms,
            radioEnabled = p2pEnabled,
        )
    }

    override fun driverCapability(): DriverCapability = DriverCapability(
        transport = capability(),
        supportsDirectSocket = capability().supportedByHardware,
    )

    override fun setEventListener(listener: RadioDriverListener?) {
        eventListener = listener
    }

    override fun start(): Boolean {
        if (!capability().isReady) {
            currentStatus = TransportStatus.READY
            return false
        }
        val mgr = wifiP2pManager ?: return false
        if (channel == null) {
            channel = mgr.initialize(context, Looper.getMainLooper(), null)
        }
        registerReceiverIfNeeded()
        currentStatus = TransportStatus.ACTIVE
        return true
    }

    override fun stop() {
        stopDiscovery()
        activeSockets.keys.toList().forEach { closeDirectLink(it) }
        runCatching { serverSocket?.close() }
        serverSocket = null
        val ch = channel
        if (ch != null) {
            runCatching { wifiP2pManager?.removeGroup(ch, null) }
        }
        unregisterReceiverIfNeeded()
        currentStatus = TransportStatus.PAUSED
    }

    override fun startDiscovery(config: DiscoveryWindowConfig): Boolean {
        // High-power Wi-Fi Direct discovery stays paused during idle BLE scanning.
        return currentStatus == TransportStatus.ACTIVE
    }

    override fun stopDiscovery() {
        val ch = channel ?: return
        runCatching { wifiP2pManager?.stopPeerDiscovery(ch, null) }
    }

    @SuppressLint("MissingPermission")
    override fun openDirectLink(peerId: String, endpointHint: DirectEndpointHint?): Boolean {
        if (currentStatus != TransportStatus.ACTIVE) return false
        val mgr = wifiP2pManager ?: return false
        val ch = channel ?: return false
        pendingPeerId = peerId
        pendingPort = endpointHint?.port ?: CloseTalkerProtocol.DEFAULT_DIRECT_SOCKET_PORT

        val deviceAddress = endpointHint?.hostOrToken?.takeIf { it.isNotBlank() }
        if (deviceAddress != null) {
            val config = WifiP2pConfig().apply {
                this.deviceAddress = deviceAddress
                groupOwnerIntent = if (endpointHint.isGroupOwnerOrPublisher) 15 else 0
            }
            mgr.connect(
                ch,
                config,
                object : WifiP2pManager.ActionListener {
                    override fun onSuccess() = Unit
                    override fun onFailure(reason: Int) {
                        eventListener?.onLinkDisconnected(peerId, RadioMedium.WIFI_DIRECT, "p2p_connect_failed_$reason")
                    }
                },
            )
            return true
        }

        // If no device MAC hint was supplied, initiate on-demand P2P peer discovery for upgrade.
        mgr.discoverPeers(
            ch,
            object : WifiP2pManager.ActionListener {
                override fun onSuccess() = Unit
                override fun onFailure(reason: Int) {
                    eventListener?.onLinkDisconnected(peerId, RadioMedium.WIFI_DIRECT, "p2p_discover_failed_$reason")
                }
            },
        )
        return true
    }

    override fun closeDirectLink(peerId: String) {
        activeSockets.remove(peerId)?.let { runCatching { it.close() } }
        if (pendingPeerId == peerId) {
            pendingPeerId = null
        }
    }

    override fun sendOrderedFrame(frame: OrderedTransportFrame): Boolean {
        if (currentStatus != TransportStatus.ACTIVE || frame.hopCount != 1 || frame.maxHops != 1) {
            return false
        }
        val socket = activeSockets[frame.recipientId] ?: return false
        if (socket.isClosed || !socket.isConnected) return false
        return runCatching {
            val bytes = FrameCodec.encodeLengthPrefixed(frame)
            socket.getOutputStream().write(bytes)
            socket.getOutputStream().flush()
            true
        }.getOrDefault(false)
    }

    override fun sendFrame(frame: TransportFrame): Boolean = sendOrderedFrame(
        OrderedTransportFrame(
            frameType = FrameType.DATA,
            sessionId = frame.sessionId,
            senderId = frame.senderId,
            recipientId = frame.recipientId,
            sequenceNumber = 0L,
            payload = frame.payload,
            hopCount = 1,
            maxHops = frame.maxHops,
        ),
    )

    override fun currentLinkMetrics(peerId: String): LinkMetrics? {
        val connected = activeSockets[peerId]?.isConnected == true
        return LinkMetrics(
            peerId = peerId,
            medium = RadioMedium.WIFI_DIRECT,
            blePhyMode = null,
            rssiDbm = null,
            connected = connected,
        )
    }

    private fun handleConnectionInfo(info: WifiP2pInfo?) {
        val peerId = pendingPeerId ?: return
        if (info == null || !info.groupFormed) return
        if (activeSockets.containsKey(peerId)) return

        ioExecutor.execute {
            val socket = runCatching {
                if (info.isGroupOwner) {
                    val srv = ServerSocket(pendingPort)
                    serverSocket = srv
                    srv.accept()
                } else {
                    val client = Socket()
                    client.connect(InetSocketAddress(info.groupOwnerAddress, pendingPort), 5_000)
                    client
                }
            }.getOrNull()

            if (socket != null) {
                activeSockets[peerId] = socket
                eventListener?.onLinkConnected(peerId, RadioMedium.WIFI_DIRECT, null, null)
                readSocketLoop(peerId, socket)
            } else {
                eventListener?.onLinkDisconnected(peerId, RadioMedium.WIFI_DIRECT, "p2p_socket_failed")
            }
        }
    }

    private fun readSocketLoop(peerId: String, socket: Socket) {
        try {
            val input = DataInputStream(socket.getInputStream())
            while (!socket.isClosed && currentStatus == TransportStatus.ACTIVE) {
                val frameLen = input.readInt()
                if (frameLen <= 0 || frameLen > CloseTalkerProtocol.MAX_FRAME_PAYLOAD_BYTES + 1024) {
                    break
                }
                val buf = ByteArray(frameLen)
                input.readFully(buf)
                runCatching { FrameCodec.decode(buf) }.onSuccess { frame ->
                    eventListener?.onFrameReceived(peerId, RadioMedium.WIFI_DIRECT, frame)
                }
            }
        } catch (_: IOException) {
            // Peer disconnected
        } finally {
            closeDirectLink(peerId)
            eventListener?.onLinkDisconnected(peerId, RadioMedium.WIFI_DIRECT, "p2p_socket_closed")
        }
    }

    private fun registerReceiverIfNeeded() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(p2pReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(p2pReceiver, filter)
        }
        receiverRegistered = true
    }

    private fun unregisterReceiverIfNeeded() {
        if (!receiverRegistered) return
        runCatching { context.unregisterReceiver(p2pReceiver) }
        receiverRegistered = false
    }
}
