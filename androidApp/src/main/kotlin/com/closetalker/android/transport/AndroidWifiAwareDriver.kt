package com.closetalker.android.transport

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.aware.AttachCallback
import android.net.wifi.aware.DiscoverySessionCallback
import android.net.wifi.aware.PeerHandle
import android.net.wifi.aware.PublishConfig
import android.net.wifi.aware.PublishDiscoverySession
import android.net.wifi.aware.SubscribeConfig
import android.net.wifi.aware.SubscribeDiscoverySession
import android.net.wifi.aware.WifiAwareManager
import android.net.wifi.aware.WifiAwareNetworkInfo
import android.net.wifi.aware.WifiAwareNetworkSpecifier
import android.net.wifi.aware.WifiAwareSession
import android.os.Build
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
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Native Android Wi-Fi Aware (NAN) [RadioDriver] establishing direct point-to-point sockets
 * without a router or internet connection.
 *
 * Marked `isHighPower = true` so [com.closetalker.core.transport.TransportCoordinator] keeps
 * Wi-Fi Aware paused during idle BLE discovery and activates it only when upgrading a peer.
 */
class AndroidWifiAwareDriver(
    private val context: Context,
) : RadioDriver {

    override val medium: RadioMedium = RadioMedium.WIFI_AWARE
    override val priority: Int = RadioDriver.PRIORITY_WIFI_AWARE
    override val isHighPower: Boolean = true

    private val wifiAwareManager: WifiAwareManager? =
        context.getSystemService(Context.WIFI_AWARE_SERVICE) as? WifiAwareManager
    private val connectivityManager: ConnectivityManager? =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private var currentStatus: TransportStatus = TransportStatus.READY
    private var eventListener: RadioDriverListener? = null
    private var awareSession: WifiAwareSession? = null
    private var publishSession: PublishDiscoverySession? = null
    private var subscribeSession: SubscribeDiscoverySession? = null
    private var serverSocket: ServerSocket? = null
    private var localPort: Int = CloseTalkerProtocol.DEFAULT_DIRECT_SOCKET_PORT

    private val activeSockets = ConcurrentHashMap<String, Socket>()
    private val networkCallbacks = ConcurrentHashMap<String, ConnectivityManager.NetworkCallback>()
    private val ioExecutor = Executors.newCachedThreadPool()

    override val status: TransportStatus
        get() = currentStatus

    override fun capability(): TransportCapability {
        val hasHardware = context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE)
        val hasPerms = RadioLifecycleObserver.hasPermissions(context, RadioMedium.WIFI_AWARE)
        val available = wifiAwareManager?.isAvailable == true
        return TransportCapability(
            medium = RadioMedium.WIFI_AWARE,
            supportedByHardware = hasHardware,
            permissionGranted = hasPerms,
            radioEnabled = available,
        )
    }

    override fun driverCapability(): DriverCapability = DriverCapability(
        transport = capability(),
        supportsDirectSocket = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
    )

    override fun setEventListener(listener: RadioDriverListener?) {
        eventListener = listener
    }

    override fun start(): Boolean {
        if (!capability().isReady || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            currentStatus = TransportStatus.READY
            return false
        }
        currentStatus = TransportStatus.ACTIVE
        return true
    }

    override fun stop() {
        stopDiscovery()
        activeSockets.keys.toList().forEach { closeDirectLink(it) }
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { awareSession?.close() }
        awareSession = null
        currentStatus = TransportStatus.PAUSED
    }

    override fun startDiscovery(config: DiscoveryWindowConfig): Boolean {
        // High-power Wi-Fi Aware discovery is intentionally not run continuously during idle BLE scans.
        return currentStatus == TransportStatus.ACTIVE
    }

    override fun stopDiscovery() {
        runCatching { publishSession?.close() }
        publishSession = null
        runCatching { subscribeSession?.close() }
        subscribeSession = null
    }

    @SuppressLint("MissingPermission")
    override fun openDirectLink(peerId: String, endpointHint: DirectEndpointHint?): Boolean {
        if (currentStatus != TransportStatus.ACTIVE || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return false
        }
        val manager = wifiAwareManager ?: return false
        val isPublisher = endpointHint?.isGroupOwnerOrPublisher == true

        manager.attach(
            object : AttachCallback() {
                override fun onAttached(session: WifiAwareSession) {
                    awareSession = session
                    if (isPublisher) {
                        startPublisherLink(session, peerId)
                    } else {
                        startSubscriberLink(session, peerId)
                    }
                }

                override fun onAttachFailed() {
                    eventListener?.onLinkDisconnected(peerId, RadioMedium.WIFI_AWARE, "aware_attach_failed")
                }
            },
            null,
        )
        return true
    }

    override fun closeDirectLink(peerId: String) {
        activeSockets.remove(peerId)?.let { runCatching { it.close() } }
        networkCallbacks.remove(peerId)?.let { cb ->
            runCatching { connectivityManager?.unregisterNetworkCallback(cb) }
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
            medium = RadioMedium.WIFI_AWARE,
            blePhyMode = null,
            rssiDbm = null,
            connected = connected,
        )
    }

    override fun localEndpointHint(): String = "${CloseTalkerProtocol.WIFI_AWARE_SERVICE_NAME}:$localPort"

    @SuppressLint("MissingPermission")
    private fun startPublisherLink(session: WifiAwareSession, peerId: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val srv = runCatching { ServerSocket(0) }.getOrNull() ?: run {
            eventListener?.onLinkDisconnected(peerId, RadioMedium.WIFI_AWARE, "server_socket_failed")
            return
        }
        serverSocket = srv
        localPort = srv.localPort

        val config = PublishConfig.Builder()
            .setServiceName(CloseTalkerProtocol.WIFI_AWARE_SERVICE_NAME)
            .build()

        session.publish(
            config,
            object : DiscoverySessionCallback() {
                override fun onPublishStarted(pubSession: PublishDiscoverySession) {
                    publishSession = pubSession
                }

                override fun onMessageReceived(peerHandle: PeerHandle, message: ByteArray) {
                    val pub = publishSession ?: return
                    val specifier = WifiAwareNetworkSpecifier.Builder(pub, peerHandle)
                        .setPort(localPort)
                        .build()
                    requestLocalAwareNetwork(peerId, specifier, isServer = true)
                    pub.sendMessage(peerHandle, 1, "ready".encodeToByteArray())
                }
            },
            null,
        )
    }

    @SuppressLint("MissingPermission")
    private fun startSubscriberLink(session: WifiAwareSession, peerId: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val config = SubscribeConfig.Builder()
            .setServiceName(CloseTalkerProtocol.WIFI_AWARE_SERVICE_NAME)
            .build()

        session.subscribe(
            config,
            object : DiscoverySessionCallback() {
                override fun onSubscribeStarted(subSession: SubscribeDiscoverySession) {
                    subscribeSession = subSession
                }

                override fun onServiceDiscovered(
                    peerHandle: PeerHandle,
                    serviceSpecificInfo: ByteArray?,
                    matchFilter: List<ByteArray>?,
                ) {
                    subscribeSession?.sendMessage(peerHandle, 1, "connect".encodeToByteArray())
                }

                override fun onMessageReceived(peerHandle: PeerHandle, message: ByteArray) {
                    val sub = subscribeSession ?: return
                    val specifier = WifiAwareNetworkSpecifier.Builder(sub, peerHandle)
                        .build()
                    requestLocalAwareNetwork(peerId, specifier, isServer = false)
                }
            },
            null,
        )
    }

    private fun requestLocalAwareNetwork(
        peerId: String,
        specifier: WifiAwareNetworkSpecifier,
        isServer: Boolean,
    ) {
        val cm = connectivityManager ?: return
        // Strictly local peer-to-peer Wi-Fi Aware network (never requests NET_CAPABILITY_INTERNET).
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI_AWARE)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
                val info = capabilities.transportInfo as? WifiAwareNetworkInfo ?: return
                if (activeSockets.containsKey(peerId)) return

                ioExecutor.execute {
                    val socket = runCatching {
                        if (isServer) {
                            serverSocket?.accept()
                        } else {
                            network.socketFactory.createSocket(info.peerIpv6Addr, info.port)
                        }
                    }.getOrNull()

                    if (socket != null) {
                        activeSockets[peerId] = socket
                        eventListener?.onLinkConnected(peerId, RadioMedium.WIFI_AWARE, null, null)
                        readSocketLoop(peerId, socket)
                    } else {
                        eventListener?.onLinkDisconnected(peerId, RadioMedium.WIFI_AWARE, "aware_socket_failed")
                    }
                }
            }

            override fun onLost(network: Network) {
                closeDirectLink(peerId)
                eventListener?.onLinkDisconnected(peerId, RadioMedium.WIFI_AWARE, "aware_network_lost")
            }

            override fun onUnavailable() {
                eventListener?.onLinkDisconnected(peerId, RadioMedium.WIFI_AWARE, "aware_network_unavailable")
            }
        }
        networkCallbacks[peerId] = callback
        cm.requestNetwork(request, callback)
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
                    eventListener?.onFrameReceived(peerId, RadioMedium.WIFI_AWARE, frame)
                }
            }
        } catch (_: IOException) {
            // Peer disconnected
        } finally {
            closeDirectLink(peerId)
            eventListener?.onLinkDisconnected(peerId, RadioMedium.WIFI_AWARE, "aware_socket_closed")
        }
    }
}
