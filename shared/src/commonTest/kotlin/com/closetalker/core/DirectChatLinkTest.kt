package com.closetalker.core

import com.closetalker.core.crypto.InMemoryNoiseKeyStorage
import com.closetalker.core.discovery.DiscoveredPeer
import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.identity.InMemoryPeerTrustStore
import com.closetalker.core.messaging.CoordinatorTransportAdapter
import com.closetalker.core.messaging.DirectChatEngine
import com.closetalker.core.messaging.DirectChatLinkBridge
import com.closetalker.core.messaging.ScanTrustResult
import com.closetalker.core.storage.DeliveryState
import com.closetalker.core.storage.MessageDirection
import com.closetalker.core.transport.BlePhyMode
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
import com.closetalker.core.transport.TransportCoordinator
import com.closetalker.core.transport.TransportFrame
import com.closetalker.core.transport.TransportStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Delivers radio events in order on one thread, as the Android driver does on the main thread. */
private class SimulatedAir {
    private val events = ArrayDeque<() -> Unit>()
    val radios = linkedMapOf<String, SimulatedBleDriver>()
    var nowMs: Long = 1_000_000L
    var dropFrames = false

    fun post(event: () -> Unit) {
        events.addLast(event)
    }

    fun settle() {
        var steps = 0
        while (events.isNotEmpty()) {
            check(steps++ < 10_000) { "Radio events never settled" }
            events.removeFirst().invoke()
        }
    }
}

private class SimulatedBleDriver(
    private val air: SimulatedAir,
    private val deviceId: String,
    private val name: String,
    override val medium: RadioMedium = RadioMedium.BLUETOOTH_LE,
    override val isHighPower: Boolean = false,
) : RadioDriver {
    override val priority: Int = if (isHighPower) RadioDriver.PRIORITY_WIFI_AWARE else RadioDriver.PRIORITY_BLUETOOTH_LE
    private var listener: RadioDriverListener? = null
    override var status: TransportStatus = TransportStatus.READY
        private set
    val links = mutableSetOf<String>()
    val startedCount get() = starts
    private var starts = 0
    val sentFrames = mutableListOf<OrderedTransportFrame>()

    init {
        if (!isHighPower) air.radios[deviceId] = this
    }

    override fun capability() = TransportCapability(medium, true, true, true)
    override fun driverCapability() = DriverCapability(capability(), activeBlePhyMode = BlePhyMode.LE_1M)
    override fun setEventListener(listener: RadioDriverListener?) { this.listener = listener }

    override fun start(): Boolean {
        starts += 1
        status = TransportStatus.ACTIVE
        return true
    }

    override fun stop() {
        links.toList().forEach { dropLink(it) }
        status = TransportStatus.PAUSED
    }

    override fun startDiscovery(config: DiscoveryWindowConfig): Boolean = status == TransportStatus.ACTIVE
    override fun stopDiscovery() = Unit

    fun seeEveryoneNearby() {
        if (status != TransportStatus.ACTIVE) return
        air.radios.filter { it.key != deviceId && it.value.status == TransportStatus.ACTIVE }.forEach { (id, radio) ->
            air.post {
                listener?.onPeerDiscovered(DiscoveredPeer(id, radio.name, medium, -50, air.nowMs))
            }
        }
    }

    override fun openDirectLink(peerId: String, endpointHint: DirectEndpointHint?): Boolean {
        val remote = air.radios[peerId]?.takeIf { it.status == TransportStatus.ACTIVE } ?: return false
        air.post {
            remote.links.add(deviceId)
            links.add(peerId)
            remote.listener?.onPeerDiscovered(DiscoveredPeer(deviceId, name, medium, -52, air.nowMs))
            remote.listener?.onLinkConnected(deviceId, medium, BlePhyMode.LE_1M, -52)
            listener?.onLinkConnected(peerId, medium, BlePhyMode.LE_1M, -50)
        }
        return true
    }

    fun dropLink(peerId: String) {
        if (!links.remove(peerId)) return
        val remote = air.radios[peerId]
        remote?.links?.remove(deviceId)
        air.post { listener?.onLinkDisconnected(peerId, medium, "test") }
        air.post { remote?.listener?.onLinkDisconnected(deviceId, medium, "test") }
    }

    override fun closeDirectLink(peerId: String) = dropLink(peerId)

    override fun sendOrderedFrame(frame: OrderedTransportFrame): Boolean {
        if (status != TransportStatus.ACTIVE || frame.recipientId !in links) return false
        sentFrames.add(frame)
        if (air.dropFrames) return true
        val wire = FrameCodec.encode(frame)
        air.post { air.radios[frame.recipientId]?.listener?.onFrameReceived(deviceId, medium, FrameCodec.decode(wire)) }
        return true
    }

    override fun sendFrame(frame: TransportFrame): Boolean = error("Chat must go through the coordinator")
    override fun currentLinkMetrics(peerId: String): LinkMetrics? = null
}

private class SimulatedPhone(
    private val air: SimulatedAir,
    val id: String,
    name: String,
    withWifi: Boolean = false,
    attachBridge: Boolean = true,
) {
    val radio = SimulatedBleDriver(air, id, name)
    val wifi = if (withWifi) SimulatedBleDriver(air, id, name, RadioMedium.WIFI_AWARE, isHighPower = true) else null
    val keys = InMemoryNoiseKeyStorage()
    val coordinator = TransportCoordinator(
        localDeviceId = id,
        localPlatform = "android",
        initialDrivers = listOfNotNull(radio, wifi),
    ).apply { wifiUpgradesEnabled = false }
    val engine = DirectChatEngine(
        localDeviceId = id,
        localDisplayName = name,
        transports = listOf(CoordinatorTransportAdapter(coordinator)),
        noiseKeyStorage = keys,
        peerTrustStore = InMemoryPeerTrustStore(),
    )
    val bridge = if (attachBridge) DirectChatLinkBridge(engine, coordinator, { air.nowMs }) else null

    fun texts(peerId: String, direction: MessageDirection = MessageDirection.INCOMING): List<String> =
        engine.storage.listMessages(DirectChatEngine.threadIdFor(peerId))
            .filter { it.direction == direction }
            .map { it.body }
}

class DirectChatLinkTest {
    private val air = SimulatedAir()

    private fun pass(seconds: Int, vararg phones: SimulatedPhone) = repeat(seconds) {
        air.nowMs += 1_000L
        phones.forEach { it.radio.seeEveryoneNearby() }
        air.settle()
        phones.forEach { it.bridge?.tick() }
        air.settle()
    }

    private fun twoPhones(): Pair<SimulatedPhone, SimulatedPhone> {
        val alice = SimulatedPhone(air, "ct-aaa", "Alice")
        val bob = SimulatedPhone(air, "ct-bbb", "Bob")
        alice.coordinator.startDiscovery()
        bob.coordinator.startDiscovery()
        return alice to bob
    }

    @Test
    fun phonesNeverAppearWithoutTheBridgeAndDoWithIt() {
        // The shipped bug: radios discover each other but nothing tells the Nearby list.
        val unwired = SimulatedPhone(air, "ct-aaa", "Alice", attachBridge = false)
        val bob = SimulatedPhone(air, "ct-bbb", "Bob")
        unwired.coordinator.startDiscovery()
        bob.coordinator.startDiscovery()
        pass(3, unwired, bob)
        assertEquals(1, unwired.coordinator.discoveredPeers().size)
        assertTrue(unwired.engine.snapshot().nearbyPeers.isEmpty())

        assertEquals(listOf("Alice"), bob.engine.snapshot().nearbyPeers.map { it.displayName })
    }

    @Test
    fun selectingAPersonConnectsAndDeliversSeveralMessagesBothWays() {
        val (alice, bob) = twoPhones()
        pass(1, alice, bob)

        assertTrue(alice.bridge!!.openChat(bob.id))
        alice.engine.sendMessage("one", air.nowMs)
        pass(2, alice, bob)
        alice.engine.sendMessage("two", air.nowMs)
        alice.engine.sendMessage("three", air.nowMs)
        pass(1, alice, bob)
        bob.bridge!!.openChat(alice.id)
        bob.engine.sendMessage("four", air.nowMs)
        bob.engine.sendMessage("five", air.nowMs)
        pass(1, alice, bob)

        assertEquals(listOf("one", "two", "three"), bob.texts(alice.id))
        assertEquals(listOf("four", "five"), alice.texts(bob.id))
        val sent = alice.engine.snapshot().activeMessages.filter { it.direction == MessageDirection.OUTGOING }
        assertTrue(sent.all { it.deliveryState == DeliveryState.DELIVERED })
        assertTrue(alice.engine.snapshot().selectedPeerSecured)
    }

    @Test
    fun bothPeopleOpeningTheChatAtOnceStillConnects() {
        val (alice, bob) = twoPhones()
        pass(1, alice, bob)
        alice.bridge!!.openChat(bob.id)
        bob.bridge!!.openChat(alice.id)
        alice.engine.sendMessage("from alice", air.nowMs)
        bob.engine.sendMessage("from bob", air.nowMs)
        pass(10, alice, bob)
        assertEquals(listOf("from alice"), bob.texts(alice.id))
        assertEquals(listOf("from bob"), alice.texts(bob.id))
    }

    @Test
    fun chatResumesAfterTheLinkDrops() {
        val (alice, bob) = twoPhones()
        pass(1, alice, bob)
        alice.bridge!!.openChat(bob.id)
        alice.engine.sendMessage("before", air.nowMs)
        pass(2, alice, bob)

        alice.radio.dropLink(bob.id)
        air.settle()
        assertFalse(alice.engine.snapshot().selectedPeerSecured)
        alice.engine.sendMessage("after", air.nowMs)
        pass(8, alice, bob)
        assertEquals(listOf("before", "after"), bob.texts(alice.id))
    }

    @Test
    fun messagesWaitForSomeoneOutOfRangeInsteadOfFailing() {
        val (alice, bob) = twoPhones()
        pass(1, alice, bob)
        bob.coordinator.pauseAll()
        air.settle()
        pass(20, alice)
        assertFalse(alice.engine.snapshot().nearbyPeers.any())

        alice.bridge!!.openChat(bob.id)
        val waiting = alice.engine.sendMessage("see you soon", air.nowMs)
        pass(120, alice)
        assertEquals(DeliveryState.QUEUED, alice.engine.storage.getMessage(waiting.messageId)!!.deliveryState)

        bob.coordinator.startDiscovery()
        pass(8, alice, bob)
        assertEquals(listOf("see you soon"), bob.texts(alice.id))
        assertEquals(DeliveryState.DELIVERED, alice.engine.storage.getMessage(waiting.messageId)!!.deliveryState)
    }

    @Test
    fun returningToTheForegroundReconnects() {
        val (alice, bob) = twoPhones()
        pass(1, alice, bob)
        alice.bridge!!.openChat(bob.id)
        alice.engine.sendMessage("first", air.nowMs)
        pass(2, alice, bob)

        alice.coordinator.pauseAll()
        air.settle()
        assertFalse(alice.coordinator.isPeerConnected(bob.id))
        alice.coordinator.startDiscovery()
        alice.engine.sendMessage("second", air.nowMs)
        pass(8, alice, bob)
        assertEquals(listOf("first", "second"), bob.texts(alice.id))
    }

    @Test
    fun stalledHandshakeIsRestarted() {
        val (alice, bob) = twoPhones()
        pass(1, alice, bob)
        air.dropFrames = true
        alice.bridge!!.openChat(bob.id)
        alice.engine.sendMessage("hello", air.nowMs)
        pass(3, alice, bob)
        assertFalse(alice.engine.snapshot().selectedPeerSecured)
        air.dropFrames = false
        pass(20, alice, bob)
        assertEquals(listOf("hello"), bob.texts(alice.id))
    }

    @Test
    fun wifiStaysOffWhenUpgradesAreDisabled() {
        val alice = SimulatedPhone(air, "ct-aaa", "Alice", withWifi = true)
        val bob = SimulatedPhone(air, "ct-bbb", "Bob", withWifi = true)
        alice.coordinator.startDiscovery()
        bob.coordinator.startDiscovery()
        pass(1, alice, bob)
        alice.bridge!!.openChat(bob.id)
        alice.engine.sendMessage("hi", air.nowMs)
        pass(5, alice, bob)

        assertEquals(listOf("hi"), bob.texts(alice.id))
        assertEquals(0, alice.wifi!!.startedCount)
        assertEquals(0, bob.wifi!!.startedCount)
        assertFalse((alice.radio.sentFrames + bob.radio.sentFrames).any { it.frameType == FrameType.UPGRADE_REQUEST })
    }

    @Test
    fun scannedPersonIsVerifiedAndChatOpensBeforeTheyAreNearby() {
        val alice = SimulatedPhone(air, "ct-aaa", "Alice")
        alice.coordinator.startDiscovery()
        val bob = SimulatedPhone(air, "ct-bbb", "Bob")

        val result = alice.engine.trustScannedPeer(bob.id, bob.keys.getOrCreateStaticPublicKey(), "Bob", air.nowMs)
        assertEquals(ScanTrustResult.VERIFIED, result)
        assertTrue(alice.bridge!!.openChat(bob.id))
        assertTrue(alice.engine.snapshot().selectedPeerVerified)
        assertTrue(alice.engine.snapshot().threads.any { it.thread.peerId == bob.id })
        alice.engine.sendMessage("found you", air.nowMs)

        bob.coordinator.startDiscovery()
        pass(5, alice, bob)
        assertEquals(listOf("found you"), bob.texts(alice.id))
        assertFalse(bob.engine.snapshot().verifiedPeerIds.contains(alice.id), "One scan verifies one direction")
    }

    @Test
    fun impostorUsingAVerifiedPersonsIdCannotReadMessages() {
        val alice = SimulatedPhone(air, "ct-aaa", "Alice")
        val realBobKey = InMemoryNoiseKeyStorage().getOrCreateStaticPublicKey()
        alice.engine.trustScannedPeer("ct-bbb", realBobKey, "Bob", air.nowMs)

        val impostor = SimulatedPhone(air, "ct-bbb", "Bob")
        alice.coordinator.startDiscovery()
        impostor.coordinator.startDiscovery()
        alice.bridge!!.openChat("ct-bbb")
        alice.engine.sendMessage("secret", air.nowMs)
        pass(30, alice, impostor)
        assertTrue(impostor.texts(alice.id).isEmpty())
        assertFalse(alice.engine.snapshot().selectedPeerSecured)

        // Nor can the impostor start the conversation themselves.
        impostor.bridge!!.openChat(alice.id)
        impostor.engine.sendMessage("it's me, Bob", air.nowMs)
        pass(30, alice, impostor)
        assertTrue(alice.texts("ct-bbb").isEmpty())
        assertTrue(alice.engine.snapshot().selectedPeerKeyChanged)
    }

    @Test
    fun scanningTheRealCodeReplacesAnImpostorWhoConnectedFirst() {
        val (alice, impostor) = twoPhones()
        pass(1, alice, impostor)
        alice.bridge!!.openChat(impostor.id)
        pass(2, alice, impostor)
        assertTrue(alice.engine.snapshot().selectedPeerSecured)
        assertFalse(alice.engine.snapshot().selectedPeerVerified)

        val realKey = InMemoryNoiseKeyStorage().getOrCreateStaticPublicKey()
        assertEquals(ScanTrustResult.VERIFIED, alice.engine.trustScannedPeer(impostor.id, realKey, "Bob", air.nowMs))
        assertNull(alice.engine.activeNoiseSessionFor(impostor.id), "The impostor's session must be closed")
        assertTrue(realKey.contentEquals(assertNotNull(alice.engine.peerTrustStore.getPinnedPublicKey(impostor.id))))
    }

    @Test
    fun verifiedKeyIsOnlyReplacedWhenConfirmed() {
        val alice = SimulatedPhone(air, "ct-aaa", "Alice")
        val first = InMemoryNoiseKeyStorage().getOrCreateStaticPublicKey()
        val second = InMemoryNoiseKeyStorage().getOrCreateStaticPublicKey()
        alice.engine.trustScannedPeer("ct-bbb", first, "Bob", 1L)

        assertEquals(ScanTrustResult.VERIFIED_KEY_CONFLICT, alice.engine.trustScannedPeer("ct-bbb", second, "Bob", 2L))
        assertTrue(first.contentEquals(alice.engine.peerTrustStore.getPinnedPublicKey("ct-bbb")))
        assertEquals(
            ScanTrustResult.VERIFIED,
            alice.engine.trustScannedPeer("ct-bbb", second, "Bob", 3L, replaceVerifiedKey = true),
        )
        assertTrue(second.contentEquals(alice.engine.peerTrustStore.getPinnedPublicKey("ct-bbb")))
    }

    @Test
    fun ownCodeAndInvalidKeysAreRejected() {
        val alice = SimulatedPhone(air, "ct-aaa", "Alice")
        val key = alice.keys.getOrCreateStaticPublicKey()
        assertEquals(ScanTrustResult.OWN_CODE, alice.engine.trustScannedPeer(alice.id, key, "Me", 1L))
        val offCurve = ByteArray(65).also { it[0] = 4 }
        assertEquals(ScanTrustResult.INVALID_KEY, alice.engine.trustScannedPeer("ct-bbb", offCurve, "Bob", 1L))
    }

    @Test
    fun namesSentOverTheAirNeverReplaceAVerifiedName() {
        val alice = SimulatedPhone(air, "ct-aaa", "Alice")
        alice.engine.trustScannedPeer("ct-bbb", InMemoryNoiseKeyStorage().getOrCreateStaticPublicKey(), "Bob", 1L)
        alice.engine.onPeerDiscovered(DiscoveredPeer("ct-bbb", "Your bank", RadioMedium.BLUETOOTH_LE, -40, air.nowMs))
        assertEquals("Bob", alice.engine.snapshot().nearbyPeers.single().displayName)
    }

    @Test
    fun identityResetForgetsTrustButKeepsHistory() {
        val (alice, bob) = twoPhones()
        pass(1, alice, bob)
        alice.engine.trustScannedPeer(bob.id, bob.keys.getOrCreateStaticPublicKey(), "Bob", air.nowMs)
        alice.bridge!!.openChat(bob.id)
        alice.engine.sendMessage("delivered", air.nowMs)
        pass(2, alice, bob)
        alice.radio.dropLink(bob.id)
        air.settle()
        val waiting = alice.engine.sendMessage("waiting", air.nowMs)
        val oldKey = alice.keys.getOrCreateStaticPublicKey()

        alice.engine.prepareForIdentityReset()

        assertTrue(alice.engine.snapshot().verifiedPeerIds.isEmpty())
        assertFalse(oldKey.contentEquals(alice.keys.getOrCreateStaticPublicKey()))
        assertEquals(DeliveryState.FAILED, alice.engine.storage.getMessage(waiting.messageId)!!.deliveryState)
        assertEquals(listOf("delivered", "waiting"), alice.texts(bob.id, MessageDirection.OUTGOING))
    }
}
