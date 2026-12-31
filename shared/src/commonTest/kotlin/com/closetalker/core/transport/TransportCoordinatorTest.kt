package com.closetalker.core.transport

import com.closetalker.core.discovery.DiscoveredPeer
import com.closetalker.core.discovery.RadioMedium
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * In-memory deterministic [RadioDriver] test double simulating direct peer-to-peer radio links
 * with zero network access.
 */
private class FakeRadioDriver(
    override val medium: RadioMedium,
    override val priority: Int,
    override val isHighPower: Boolean,
    private val hardwareSupported: Boolean = true,
    private val permissionGranted: Boolean = true,
    private val radioEnabled: Boolean = true,
    private val supportsCodedPhy: Boolean = false,
    private val supportsExtendedAdvertising: Boolean = false,
    private val supportsL2cap: Boolean = false,
    private val supportsDirectSocket: Boolean = isHighPower,
    var failStart: Boolean = false,
    var failOpenDirectLink: Boolean = false,
    var failSendFrame: Boolean = false,
    private val endpointHintValue: String = "",
) : RadioDriver {
    var listener: RadioDriverListener? = null
    var remoteDriver: FakeRadioDriver? = null
    var remoteDeviceId: String = ""
    var discoveryStarted: Boolean = false
    var lastDiscoveryConfig: DiscoveryWindowConfig? = null
    val sentFrames = mutableListOf<OrderedTransportFrame>()
    private var currentStatus: TransportStatus = TransportStatus.READY
    private val connectedPeers = mutableSetOf<String>()

    override val status: TransportStatus
        get() = currentStatus

    override fun capability(): TransportCapability = TransportCapability(
        medium = medium,
        supportedByHardware = hardwareSupported,
        permissionGranted = permissionGranted,
        radioEnabled = radioEnabled,
    )

    override fun driverCapability(): DriverCapability = DriverCapability(
        transport = capability(),
        supportsBleCodedPhy = supportsCodedPhy,
        supportsBleExtendedAdvertising = supportsExtendedAdvertising,
        supportsBleL2cap = supportsL2cap,
        supportsDirectSocket = supportsDirectSocket,
        activeBlePhyMode = if (supportsCodedPhy) BlePhyMode.LE_CODED_S8 else BlePhyMode.LE_1M,
    )

    override fun setEventListener(listener: RadioDriverListener?) {
        this.listener = listener
    }

    override fun start(): Boolean {
        if (failStart || !capability().isReady) {
            currentStatus = TransportStatus.ERROR
            return false
        }
        currentStatus = TransportStatus.ACTIVE
        return true
    }

    override fun stop() {
        discoveryStarted = false
        currentStatus = TransportStatus.PAUSED
    }

    override fun startDiscovery(config: DiscoveryWindowConfig): Boolean {
        if (currentStatus != TransportStatus.ACTIVE) return false
        discoveryStarted = true
        lastDiscoveryConfig = config
        return true
    }

    override fun stopDiscovery() {
        discoveryStarted = false
    }

    override fun openDirectLink(peerId: String, endpointHint: DirectEndpointHint?): Boolean {
        if (failOpenDirectLink || currentStatus != TransportStatus.ACTIVE) return false
        connectedPeers.add(peerId)
        val negotiatedPhy = if (medium == RadioMedium.BLUETOOTH_LE) {
            if (supportsCodedPhy && remoteDriver?.supportsCodedPhy == true) {
                BlePhyMode.LE_CODED_S8
            } else {
                BlePhyMode.LE_1M
            }
        } else {
            null
        }
        listener?.onLinkConnected(peerId, medium, negotiatedPhy, rssiDbm = -55)
        val remote = remoteDriver
        if (remote != null && remote.status == TransportStatus.ACTIVE) {
            remote.connectedPeers.add(remoteDeviceId)
            remote.listener?.onLinkConnected(remoteDeviceId, medium, negotiatedPhy, rssiDbm = -57)
        }
        return true
    }

    override fun closeDirectLink(peerId: String) {
        connectedPeers.remove(peerId)
    }

    override fun sendOrderedFrame(frame: OrderedTransportFrame): Boolean {
        if (failSendFrame || currentStatus != TransportStatus.ACTIVE) return false
        sentFrames.add(frame)
        val wireBytes = FrameCodec.encode(frame)
        val decoded = FrameCodec.decode(wireBytes)
        remoteDriver?.listener?.onFrameReceived(frame.senderId, medium, decoded)
        return true
    }

    override fun sendFrame(frame: TransportFrame): Boolean {
        val ordered = OrderedTransportFrame(
            frameType = FrameType.DATA,
            sessionId = frame.sessionId,
            senderId = frame.senderId,
            recipientId = frame.recipientId,
            sequenceNumber = 0L,
            payload = frame.payload,
            hopCount = 1,
            maxHops = frame.maxHops,
        )
        return sendOrderedFrame(ordered)
    }

    override fun currentLinkMetrics(peerId: String): LinkMetrics? = LinkMetrics(
        peerId = peerId,
        medium = medium,
        blePhyMode = if (medium == RadioMedium.BLUETOOTH_LE) driverCapability().activeBlePhyMode else null,
        rssiDbm = -55,
        connected = connectedPeers.contains(peerId),
    )

    override fun localEndpointHint(): String = endpointHintValue

    fun simulateDrop(peerId: String, reason: String = "signal_lost") {
        connectedPeers.remove(peerId)
        listener?.onLinkDisconnected(peerId, medium, reason)
    }
}

private fun pairDrivers(
    idA: String,
    driverA: FakeRadioDriver,
    idB: String,
    driverB: FakeRadioDriver,
) {
    driverA.remoteDriver = driverB
    driverA.remoteDeviceId = idA
    driverB.remoteDriver = driverA
    driverB.remoteDeviceId = idB
}

class TransportCoordinatorTest {

    @Test
    fun frameCodecRoundTripAndRejectsMultiHopWireBytes() {
        val frame = OrderedTransportFrame(
            frameType = FrameType.DATA,
            sessionId = "sess-1",
            senderId = "android-a",
            recipientId = "ios-b",
            sequenceNumber = 7L,
            payload = "direct-message".encodeToByteArray(),
            hopCount = 1,
            maxHops = 1,
        )
        val encoded = FrameCodec.encode(frame)
        val decoded = FrameCodec.decode(encoded)
        assertEquals(frame, decoded)
        assertEquals("direct-message", decoded.payloadAsUtf8())

        // Tamper hopCount byte (index 4) to 2 -> must reject multi-hop frame on decode
        val multiHopBytes = encoded.copyOf().apply { this[4] = 2 }
        assertFailsWith<IllegalArgumentException> {
            FrameCodec.decode(multiHopBytes)
        }

        // Tamper maxHops byte (index 5) to 3 -> must reject multi-hop frame on decode
        val maxHopsBytes = encoded.copyOf().apply { this[5] = 3 }
        assertFailsWith<IllegalArgumentException> {
            FrameCodec.decode(maxHopsBytes)
        }
    }

    @Test
    fun orderedFrameTrackerReordersAndDeduplicates() {
        val tracker = OrderedFrameTracker()
        val f0 = OrderedTransportFrame(FrameType.DATA, "s", "a", "b", 0L, "zero".encodeToByteArray())
        val f1 = OrderedTransportFrame(FrameType.DATA, "s", "a", "b", 1L, "one".encodeToByteArray())
        val f2 = OrderedTransportFrame(FrameType.DATA, "s", "a", "b", 2L, "two".encodeToByteArray())

        // Out-of-order arrival: f1 then f2, then f0 releases all three in order
        assertTrue(tracker.acceptInbound(f1).isEmpty())
        assertTrue(tracker.acceptInbound(f2).isEmpty())
        assertEquals(2, tracker.pendingOutOfOrderCount())

        val released = tracker.acceptInbound(f0)
        assertEquals(listOf(0L, 1L, 2L), released.map { it.sequenceNumber })
        assertEquals(0, tracker.pendingOutOfOrderCount())

        // Duplicate f1 is ignored
        assertTrue(tracker.acceptInbound(f1).isEmpty())
    }

    @Test
    fun bleDiscoveryRunsFirstWhileHighPowerWifiDriversRemainPaused() {
        val ble = FakeRadioDriver(
            medium = RadioMedium.BLUETOOTH_LE,
            priority = RadioDriver.PRIORITY_BLUETOOTH_LE,
            isHighPower = false,
            supportsCodedPhy = true,
            supportsExtendedAdvertising = true,
        )
        val aware = FakeRadioDriver(
            medium = RadioMedium.WIFI_AWARE,
            priority = RadioDriver.PRIORITY_WIFI_AWARE,
            isHighPower = true,
        )
        val direct = FakeRadioDriver(
            medium = RadioMedium.WIFI_DIRECT,
            priority = RadioDriver.PRIORITY_WIFI_DIRECT,
            isHighPower = true,
        )

        val config = DiscoveryWindowConfig(scanWindowMs = 1_500L, scanIntervalMs = 6_000L)
        val coordinator = TransportCoordinator(
            localDeviceId = "android-1",
            localPlatform = "android",
            discoveryConfig = config,
            initialDrivers = listOf(ble, aware, direct),
        )

        assertTrue(coordinator.startDiscovery())
        assertEquals(TransportStatus.ACTIVE, ble.status)
        assertTrue(ble.discoveryStarted)
        assertEquals(config, ble.lastDiscoveryConfig)

        // High-power Wi-Fi drivers must remain paused during idle discovery
        assertFalse(aware.discoveryStarted)
        assertFalse(direct.discoveryStarted)
        assertTrue(aware.status != TransportStatus.ACTIVE)
        assertTrue(direct.status != TransportStatus.ACTIVE)
    }

    @Test
    fun androidToIosNegotiatesBle1MPhyWithoutWifiUpgradeAndExchangesMessages() {
        val androidBle = FakeRadioDriver(
            medium = RadioMedium.BLUETOOTH_LE,
            priority = RadioDriver.PRIORITY_BLUETOOTH_LE,
            isHighPower = false,
            supportsCodedPhy = true,
            supportsExtendedAdvertising = true,
            supportsL2cap = true,
        )
        val androidAware = FakeRadioDriver(
            medium = RadioMedium.WIFI_AWARE,
            priority = RadioDriver.PRIORITY_WIFI_AWARE,
            isHighPower = true,
        )
        val iosBle = FakeRadioDriver(
            medium = RadioMedium.BLUETOOTH_LE,
            priority = RadioDriver.PRIORITY_BLUETOOTH_LE,
            isHighPower = false,
            supportsCodedPhy = false,
            supportsL2cap = true,
        )
        pairDrivers("android-a", androidBle, "ios-b", iosBle)

        val androidCoord = TransportCoordinator(
            localDeviceId = "android-a",
            localPlatform = "android",
            initialDrivers = listOf(androidBle, androidAware),
        )
        val iosCoord = TransportCoordinator(
            localDeviceId = "ios-b",
            localPlatform = "ios",
            initialDrivers = listOf(iosBle),
        )

        val iosReceived = mutableListOf<String>()
        iosCoord.addApplicationFrameListener(
            object : ApplicationFrameListener {
                override fun onApplicationFrameReceived(
                    peerId: String,
                    sessionId: String,
                    medium: RadioMedium,
                    sequenceNumber: Long,
                    payload: ByteArray,
                ) {
                    iosReceived.add("${medium.name}:$sequenceNumber:${payload.decodeToString()}")
                }
            },
        )

        assertTrue(androidCoord.startDiscovery())
        assertTrue(iosCoord.startDiscovery())

        val discoveredIos = DiscoveredPeer("ios-b", "iPhone", RadioMedium.BLUETOOTH_LE, -62, 100L)
        androidCoord.onPeerDiscovered(discoveredIos)
        androidCoord.connectToPeer(discoveredIos)

        val health = assertNotNull(androidCoord.linkHealth("ios-b"))
        assertEquals(RadioMedium.BLUETOOTH_LE, health.activeMedium)
        assertEquals(BlePhyMode.LE_1M, health.blePhyMode)
        assertEquals(DirectConnectionState.CONNECTED_BLE, health.connectionState)
        assertFalse(health.upgradeAttempted)
        assertTrue(androidAware.status != TransportStatus.ACTIVE)

        assertTrue(androidCoord.sendApplicationPayload("ios-b", "Hello iOS offline!".encodeToByteArray()))
        assertEquals(listOf("BLUETOOTH_LE:0:Hello iOS offline!"), iosReceived)
    }

    @Test
    fun androidToAndroidNegotiatesCodedPhyUpgradesToWifiAwareAndFallsBackToBleOnDrop() {
        val bleA = FakeRadioDriver(
            medium = RadioMedium.BLUETOOTH_LE,
            priority = RadioDriver.PRIORITY_BLUETOOTH_LE,
            isHighPower = false,
            supportsCodedPhy = true,
            supportsExtendedAdvertising = true,
            supportsL2cap = true,
        )
        val bleB = FakeRadioDriver(
            medium = RadioMedium.BLUETOOTH_LE,
            priority = RadioDriver.PRIORITY_BLUETOOTH_LE,
            isHighPower = false,
            supportsCodedPhy = true,
            supportsExtendedAdvertising = true,
            supportsL2cap = true,
        )
        val awareA = FakeRadioDriver(
            medium = RadioMedium.WIFI_AWARE,
            priority = RadioDriver.PRIORITY_WIFI_AWARE,
            isHighPower = true,
            endpointHintValue = "aware-token-a",
        )
        val awareB = FakeRadioDriver(
            medium = RadioMedium.WIFI_AWARE,
            priority = RadioDriver.PRIORITY_WIFI_AWARE,
            isHighPower = true,
            endpointHintValue = "aware-token-b",
        )
        pairDrivers("android-a", bleA, "android-b", bleB)
        pairDrivers("android-a", awareA, "android-b", awareB)

        val coordA = TransportCoordinator("android-a", "android", initialDrivers = listOf(bleA, awareA))
        val coordB = TransportCoordinator("android-b", "android", initialDrivers = listOf(bleB, awareB))

        val receivedOnB = mutableListOf<Pair<RadioMedium, String>>()
        coordB.addApplicationFrameListener(
            object : ApplicationFrameListener {
                override fun onApplicationFrameReceived(
                    peerId: String,
                    sessionId: String,
                    medium: RadioMedium,
                    sequenceNumber: Long,
                    payload: ByteArray,
                ) {
                    receivedOnB.add(medium to payload.decodeToString())
                }
            },
        )

        val healthTransitions = mutableListOf<DirectConnectionState>()
        coordA.addLinkHealthListener(
            object : LinkHealthListener {
                override fun onLinkHealthChanged(snapshot: LinkHealthSnapshot) {
                    healthTransitions.add(snapshot.connectionState)
                }
            },
        )

        assertTrue(coordA.startDiscovery())
        assertTrue(coordB.startDiscovery())

        val peerB = DiscoveredPeer("android-b", "Pixel B", RadioMedium.BLUETOOTH_LE, -48, 200L)
        coordA.connectToPeer(peerB)

        // Should have negotiated LE Coded PHY and upgraded transparently to Wi-Fi Aware
        val upgradedHealth = assertNotNull(coordA.linkHealth("android-b"))
        assertEquals(RadioMedium.WIFI_AWARE, upgradedHealth.activeMedium)
        assertEquals(BlePhyMode.LE_CODED_S8, upgradedHealth.blePhyMode)
        assertEquals(DirectConnectionState.CONNECTED_WIFI_AWARE, upgradedHealth.connectionState)
        assertTrue(upgradedHealth.upgradeAttempted)

        assertTrue(coordA.sendApplicationPayload("android-b", "over-wifi-aware".encodeToByteArray()))
        assertEquals(listOf(RadioMedium.WIFI_AWARE to "over-wifi-aware"), receivedOnB)

        // Simulate Wi-Fi Aware link drop -> automatic fallback to BLE + pause idle Wi-Fi Aware driver
        awareA.simulateDrop("android-b", "out_of_wifi_range")
        val fallbackHealth = assertNotNull(coordA.linkHealth("android-b"))
        assertEquals(RadioMedium.BLUETOOTH_LE, fallbackHealth.activeMedium)
        assertEquals(DirectConnectionState.FALLBACK_BLE, fallbackHealth.connectionState)
        assertEquals(1, fallbackHealth.fallbackCount)
        assertEquals(TransportStatus.PAUSED, awareA.status)

        // Subsequent message continues seamlessly over BLE
        assertTrue(coordA.sendApplicationPayload("android-b", "resumed-over-ble".encodeToByteArray()))
        assertEquals(
            listOf(
                RadioMedium.WIFI_AWARE to "over-wifi-aware",
                RadioMedium.BLUETOOTH_LE to "resumed-over-ble",
            ),
            receivedOnB,
        )
        assertTrue(healthTransitions.contains(DirectConnectionState.CONNECTED_WIFI_AWARE))
        assertTrue(healthTransitions.contains(DirectConnectionState.FALLBACK_BLE))
    }

    @Test
    fun upgradeFailureAndTimeoutAutomaticallyFallbackToBle() {
        val bleA = FakeRadioDriver(RadioMedium.BLUETOOTH_LE, RadioDriver.PRIORITY_BLUETOOTH_LE, isHighPower = false)
        val bleB = FakeRadioDriver(RadioMedium.BLUETOOTH_LE, RadioDriver.PRIORITY_BLUETOOTH_LE, isHighPower = false)
        val directA = FakeRadioDriver(
            RadioMedium.WIFI_DIRECT,
            RadioDriver.PRIORITY_WIFI_DIRECT,
            isHighPower = true,
            failOpenDirectLink = true,
        )
        val directB = FakeRadioDriver(
            RadioMedium.WIFI_DIRECT,
            RadioDriver.PRIORITY_WIFI_DIRECT,
            isHighPower = true,
        )
        pairDrivers("android-a", bleA, "android-b", bleB)
        pairDrivers("android-a", directA, "android-b", directB)

        val coordA = TransportCoordinator("android-a", "android", initialDrivers = listOf(bleA, directA))
        val coordB = TransportCoordinator("android-b", "android", initialDrivers = listOf(bleB, directB))

        coordA.startDiscovery()
        coordB.startDiscovery()
        coordA.connectToPeer(DiscoveredPeer("android-b", "Peer B", RadioMedium.BLUETOOTH_LE, -60, 300L))

        val healthA = assertNotNull(coordA.linkHealth("android-b"))
        assertEquals(RadioMedium.BLUETOOTH_LE, healthA.activeMedium)
        assertEquals(DirectConnectionState.FALLBACK_BLE, healthA.connectionState)
        assertTrue(healthA.fallbackCount >= 1)
        assertEquals(TransportStatus.PAUSED, directA.status)
    }

    @Test
    fun coordinatorRejectsForwardedOrMisaddressedFramesStrictlyEnforcingSingleHop() {
        val bleA = FakeRadioDriver(RadioMedium.BLUETOOTH_LE, RadioDriver.PRIORITY_BLUETOOTH_LE, isHighPower = false)
        val bleB = FakeRadioDriver(RadioMedium.BLUETOOTH_LE, RadioDriver.PRIORITY_BLUETOOTH_LE, isHighPower = false)
        pairDrivers("device-a", bleA, "device-b", bleB)

        val coordA = TransportCoordinator("device-a", "android", initialDrivers = listOf(bleA))
        val coordB = TransportCoordinator("device-b", "android", initialDrivers = listOf(bleB))

        var deliveredCount = 0
        coordB.addApplicationFrameListener(
            object : ApplicationFrameListener {
                override fun onApplicationFrameReceived(
                    peerId: String,
                    sessionId: String,
                    medium: RadioMedium,
                    sequenceNumber: Long,
                    payload: ByteArray,
                ) {
                    deliveredCount += 1
                }
            },
        )

        coordA.startDiscovery()
        coordB.startDiscovery()
        val session = coordA.connectToPeer(DiscoveredPeer("device-b", "B", RadioMedium.BLUETOOTH_LE, -50, 1L))

        // Attempt to deliver a frame addressed to a third party ("device-c") — must be rejected and never forwarded
        val relayedFrame = OrderedTransportFrame(
            frameType = FrameType.DATA,
            sessionId = session.sessionId,
            senderId = "device-a",
            recipientId = "device-c",
            sequenceNumber = 0L,
            payload = "please-forward".encodeToByteArray(),
            hopCount = 1,
            maxHops = 1,
        )
        coordB.onFrameReceived("device-a", RadioMedium.BLUETOOTH_LE, relayedFrame)
        assertEquals(0, deliveredCount)
        assertEquals(1, coordB.rejectedFrameCount)
    }

    @Test
    fun futurePluggableDriverParticipatesAutomaticallyWithoutMessagingChanges() {
        val iosBle = FakeRadioDriver(RadioMedium.BLUETOOTH_LE, RadioDriver.PRIORITY_BLUETOOTH_LE, isHighPower = false)
        val androidBle = FakeRadioDriver(RadioMedium.BLUETOOTH_LE, RadioDriver.PRIORITY_BLUETOOTH_LE, isHighPower = false)
        val iosFutureAware = FakeRadioDriver(RadioMedium.WIFI_AWARE, RadioDriver.PRIORITY_WIFI_AWARE, isHighPower = true)
        val androidAware = FakeRadioDriver(RadioMedium.WIFI_AWARE, RadioDriver.PRIORITY_WIFI_AWARE, isHighPower = true)
        pairDrivers("a-ios", iosBle, "b-android", androidBle)
        pairDrivers("a-ios", iosFutureAware, "b-android", androidAware)

        val iosCoord = TransportCoordinator("a-ios", "ios", initialDrivers = listOf(iosBle))
        // Dynamically register a new native radio driver (e.g., future iOS Wi-Fi Aware)
        iosCoord.registerDriver(iosFutureAware)

        val androidCoord = TransportCoordinator("b-android", "android", initialDrivers = listOf(androidBle, androidAware))
        iosCoord.startDiscovery()
        androidCoord.startDiscovery()

        iosCoord.connectToPeer(DiscoveredPeer("b-android", "Android", RadioMedium.BLUETOOTH_LE, -52, 400L))
        val health = assertNotNull(iosCoord.linkHealth("b-android"))
        assertEquals(RadioMedium.WIFI_AWARE, health.activeMedium)
        assertEquals(DirectConnectionState.CONNECTED_WIFI_AWARE, health.connectionState)
    }
}
