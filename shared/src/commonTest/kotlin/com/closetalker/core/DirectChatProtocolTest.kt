package com.closetalker.core

import com.closetalker.core.discovery.AdaptiveScanPolicy
import com.closetalker.core.discovery.AdaptiveScanScheduler
import com.closetalker.core.discovery.DiscoveredPeer
import com.closetalker.core.discovery.NearbyPeerTracker
import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.discovery.SignalQuality
import com.closetalker.core.messaging.DeliveryAckPacket
import com.closetalker.core.messaging.DirectChatEngine
import com.closetalker.core.messaging.DirectPacketCodec
import com.closetalker.core.messaging.InMemoryDirectLinkBus
import com.closetalker.core.messaging.IncomingFrameOutcome
import com.closetalker.core.messaging.LinkBusTransportAdapter
import com.closetalker.core.messaging.MessagePacket
import com.closetalker.core.messaging.OutboxRetryPolicy
import com.closetalker.core.storage.DeliveryState
import com.closetalker.core.storage.MessageDirection
import com.closetalker.core.transport.TransportFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DirectChatProtocolTest {

    @Test
    fun packetCodecRoundTripsMessageAndAckWithSpecialCharacters() {
        val message = MessagePacket(
            messageId = "msg-42",
            senderId = "dev-alpha",
            recipientId = "dev-beta",
            timestampEpochMs = 1_735_689_600_000L,
            body = "Line 1|pipe:colon\nLine 2 — trailhead 🌲",
            maxHops = 1,
        )
        val encoded = DirectPacketCodec.encode(sessionId = "direct-dev-beta", packet = message)
        assertEquals(1, encoded.maxHops)
        val decoded = DirectPacketCodec.decode(encoded)
        assertEquals(message, decoded)

        val ack = DeliveryAckPacket(
            ackedMessageId = "msg-42",
            senderId = "dev-beta",
            recipientId = "dev-alpha",
            timestampEpochMs = 1_735_689_600_250L,
            maxHops = 1,
        )
        val encodedAck = DirectPacketCodec.encode(sessionId = "direct-dev-alpha", packet = ack)
        assertEquals(ack, DirectPacketCodec.decode(encodedAck))
    }

    @Test
    fun packetCodecRejectsMultiHopAndMalformedFrames() {
        assertFailsWith<IllegalArgumentException> {
            MessagePacket(
                messageId = "msg-bad",
                senderId = "dev-a",
                recipientId = "dev-b",
                timestampEpochMs = 100L,
                body = "relay attempt",
                maxHops = 2,
            )
        }

        val badHopFrame = TransportFrame(
            sessionId = "s-1",
            senderId = "dev-a",
            recipientId = "dev-b",
            payload = "CT1|MSG|2|5:msg-15:dev-a5:dev-b3:1002:hi".encodeToByteArray(),
            maxHops = 1,
        )
        assertFailsWith<IllegalArgumentException> {
            DirectPacketCodec.decode(badHopFrame)
        }
    }

    @Test
    fun nearbyPeerTrackerSmoothsSignalRanksPeersAndAdaptsScanIntervals() {
        val policy = AdaptiveScanPolicy(
            activeForegroundIntervalMs = 2_000L,
            idleForegroundIntervalMs = 5_000L,
            backgroundIntervalMs = 30_000L,
            peerStaleTimeoutMs = 10_000L,
            rssiSmoothingAlpha = 0.5,
        )
        val tracker = NearbyPeerTracker(policy)
        val scheduler = AdaptiveScanScheduler(policy)

        // Initially foreground with 0 peers -> fast scan to discover within 5 seconds
        assertEquals(2_000L, scheduler.nextScanIntervalMs(isForeground = true, discoveredPeerCount = 0, hasActiveChat = false))
        // Background -> power-saving interval
        assertEquals(30_000L, scheduler.nextScanIntervalMs(isForeground = false, discoveredPeerCount = 3, hasActiveChat = true))

        tracker.onPeerDiscovered(DiscoveredPeer("samir", "Samir Patel", RadioMedium.WIFI_AWARE, -76, 1_000L))
        tracker.onPeerDiscovered(DiscoveredPeer("devon", "Devon Park", RadioMedium.BLUETOOTH_LE, -62, 1_000L))
        tracker.onPeerDiscovered(DiscoveredPeer("maya", "Maya Lin", RadioMedium.WIFI_DIRECT, -48, 1_000L))

        // EWMA smoothing on Maya (-48 then -56 with alpha=0.5 -> -52.0, still 4 bars)
        tracker.onPeerDiscovered(DiscoveredPeer("maya", "Maya Lin", RadioMedium.WIFI_DIRECT, -56, 2_000L))
        val maya = tracker.getPeer("maya")!!
        assertEquals(-52.0, maya.smoothedSignalDbm)
        assertEquals(4, maya.signalBars)
        assertEquals(SignalQuality.STRONG, maya.signalQuality)

        val ranked = tracker.rankedPeers()
        assertEquals(listOf("maya", "devon", "samir"), ranked.map { it.peerId })
        assertEquals(3, ranked[1].signalBars)
        assertEquals(2, ranked[2].signalBars)
        assertEquals(SignalQuality.WEAK, ranked[2].signalQuality)

        // Foreground with peers discovered and no active chat -> relaxed idle interval
        assertEquals(5_000L, scheduler.nextScanIntervalMs(isForeground = true, discoveredPeerCount = 3, hasActiveChat = false))

        // Prune stale peers after timeout
        val stale = tracker.pruneStalePeers(nowEpochMs = 15_000L)
        assertEquals(3, stale.size)
        assertTrue(tracker.rankedPeers().isEmpty())
    }

    @Test
    fun sendingRequiresExplicitRecipientSelection() {
        val engine = DirectChatEngine(localDeviceId = "dev-a", localDisplayName = "Alice")
        engine.onPeerDiscovered(DiscoveredPeer("dev-b", "Bob", RadioMedium.BLUETOOTH_LE, -55, 1_000L))

        // Must fail until a recipient is explicitly selected
        assertFailsWith<IllegalArgumentException> {
            engine.sendMessage("Hello without selecting peer", 1_100L)
        }

        assertTrue(engine.selectPeer("dev-b"))
        val sent = engine.sendMessage("Hello Bob", 1_200L)
        assertEquals("dev-b", sent.recipientId)
    }

    @Test
    fun twoDevicesExchangeFramedSingleHopMessagesAndTransitionToDeliveredOnAck() {
        val bus = InMemoryDirectLinkBus()
        val alice = DirectChatEngine(
            localDeviceId = "alice",
            localDisplayName = "Alice",
            transports = listOf(LinkBusTransportAdapter(RadioMedium.WIFI_DIRECT, bus)),
        )
        val bob = DirectChatEngine(
            localDeviceId = "bob",
            localDisplayName = "Bob",
            transports = listOf(LinkBusTransportAdapter(RadioMedium.WIFI_DIRECT, bus)),
        )
        bus.registerEndpoint("alice") { frame -> alice.onIncomingFrame(frame, 10_000L, RadioMedium.WIFI_DIRECT) }
        bus.registerEndpoint("bob") { frame -> bob.onIncomingFrame(frame, 10_000L, RadioMedium.WIFI_DIRECT) }

        alice.onPeerDiscovered(DiscoveredPeer("bob", "Bob", RadioMedium.WIFI_DIRECT, -50, 9_500L))
        bob.onPeerDiscovered(DiscoveredPeer("alice", "Alice", RadioMedium.WIFI_DIRECT, -50, 9_500L))

        assertTrue(alice.selectPeer("bob"))
        val sent = alice.sendMessage("Loud and clear on Wi-Fi Direct.", 10_000L)

        assertEquals(DeliveryState.DELIVERED, sent.deliveryState)
        assertEquals(0, alice.storage.listPendingOutboxMessages().size)

        val bobMessages = bob.storage.listMessages(DirectChatEngine.threadIdFor("alice"))
        assertEquals(1, bobMessages.size)
        assertEquals("Loud and clear on Wi-Fi Direct.", bobMessages.single().body)
        assertEquals(MessageDirection.INCOMING, bobMessages.single().direction)
        assertEquals(DeliveryState.DELIVERED, bobMessages.single().deliveryState)
    }

    @Test
    fun interruptedMessageQueuesRetriesCapsAtFailedAndSupportsManualRetry() {
        val bus = InMemoryDirectLinkBus()
        val policy = OutboxRetryPolicy(maxRetries = 3, baseRetryDelayMs = 1_000L, maxRetryDelayMs = 4_000L)
        val alice = DirectChatEngine(
            localDeviceId = "alice",
            localDisplayName = "Alice",
            transports = listOf(LinkBusTransportAdapter(RadioMedium.BLUETOOTH_LE, bus)),
            retryPolicy = policy,
        )
        val bob = DirectChatEngine(
            localDeviceId = "bob",
            localDisplayName = "Bob",
            transports = listOf(LinkBusTransportAdapter(RadioMedium.BLUETOOTH_LE, bus)),
            retryPolicy = policy,
        )
        bus.registerEndpoint("alice") { frame -> alice.onIncomingFrame(frame, 20_000L, RadioMedium.BLUETOOTH_LE) }
        bus.registerEndpoint("bob") { frame -> bob.onIncomingFrame(frame, 20_000L, RadioMedium.BLUETOOTH_LE) }

        alice.onPeerDiscovered(DiscoveredPeer("bob", "Bob", RadioMedium.BLUETOOTH_LE, -65, 1_000L))
        bob.onPeerDiscovered(DiscoveredPeer("alice", "Alice", RadioMedium.BLUETOOTH_LE, -65, 1_000L))
        assertTrue(alice.selectPeer("bob"))

        // Block radio link temporarily (simulating edge-of-range signal drop)
        bus.setLinkBlocked("alice", "bob", blocked = true)
        val queued = alice.sendMessage("Bringing extra batteries.", 1_000L)
        assertEquals(DeliveryState.QUEUED, queued.deliveryState)
        assertEquals(1, queued.attemptCount)

        // Retry 2 while still blocked
        alice.processOutbox(nowEpochMs = 2_500L)
        val afterRetry2 = alice.storage.getMessage(queued.messageId)!!
        assertEquals(DeliveryState.QUEUED, afterRetry2.deliveryState)
        assertEquals(2, afterRetry2.attemptCount)

        // Retry 3 (reaches maxRetries = 3)
        alice.processOutbox(nowEpochMs = 5_000L)
        val afterRetry3 = alice.storage.getMessage(queued.messageId)!!
        assertEquals(3, afterRetry3.attemptCount)

        // Next outbox tick caps retries and transitions to FAILED instead of looping forever
        alice.processOutbox(nowEpochMs = 10_000L)
        val failed = alice.storage.getMessage(queued.messageId)!!
        assertEquals(DeliveryState.FAILED, failed.deliveryState)
        assertTrue(alice.storage.listPendingOutboxMessages().isEmpty())

        // Peer returns to strong signal; user taps manual Retry
        bus.setLinkBlocked("alice", "bob", blocked = false)
        val retried = alice.retryMessage(queued.messageId, nowEpochMs = 20_000L)!!
        assertEquals(DeliveryState.DELIVERED, retried.deliveryState)
        assertEquals(1, bob.storage.listMessages(DirectChatEngine.threadIdFor("alice")).size)
    }

    @Test
    fun duplicateDeliveryDoesNotDuplicateHistoryAndStillReturnsAck() {
        val bus = InMemoryDirectLinkBus()
        val alice = DirectChatEngine(
            localDeviceId = "alice",
            localDisplayName = "Alice",
            transports = listOf(LinkBusTransportAdapter(RadioMedium.WIFI_DIRECT, bus)),
        )
        val bob = DirectChatEngine(
            localDeviceId = "bob",
            localDisplayName = "Bob",
            transports = listOf(LinkBusTransportAdapter(RadioMedium.WIFI_DIRECT, bus)),
        )
        bus.registerEndpoint("alice") { frame -> alice.onIncomingFrame(frame, 5_000L) }
        bus.registerEndpoint("bob") { frame -> bob.onIncomingFrame(frame, 5_000L) }

        alice.onPeerDiscovered(DiscoveredPeer("bob", "Bob", RadioMedium.WIFI_DIRECT, -55, 1_000L))
        bob.onPeerDiscovered(DiscoveredPeer("alice", "Alice", RadioMedium.WIFI_DIRECT, -55, 1_000L))
        alice.selectPeer("bob")

        // Allow Alice -> Bob, but drop Bob -> Alice ACK on first attempt
        bus.setLinkBlocked("bob", "alice", blocked = true)
        val sent = alice.sendMessage("Check ACK retry deduplication", 1_000L)
        assertEquals(DeliveryState.SENT, sent.deliveryState)
        assertEquals(1, bob.storage.listMessages(DirectChatEngine.threadIdFor("alice")).size)

        // Restore ACK path and process outbox retry
        bus.setLinkBlocked("bob", "alice", blocked = false)
        alice.processOutbox(nowEpochMs = 4_000L)

        // Alice transitions to DELIVERED, and Bob still has only 1 stored message (no duplicate)
        assertEquals(DeliveryState.DELIVERED, alice.storage.getMessage(sent.messageId)!!.deliveryState)
        assertEquals(1, bob.storage.listMessages(DirectChatEngine.threadIdFor("alice")).size)
    }

    @Test
    fun thirdDeviceNeverForwardsOrRelaysPacketsAddressedToAnotherPeer() {
        val bus = InMemoryDirectLinkBus()
        val alice = DirectChatEngine(
            localDeviceId = "alice",
            localDisplayName = "Alice",
            transports = listOf(LinkBusTransportAdapter(RadioMedium.BLUETOOTH_LE, bus)),
        )
        val middleRelay = DirectChatEngine(
            localDeviceId = "charlie-middle",
            localDisplayName = "Charlie",
            transports = listOf(LinkBusTransportAdapter(RadioMedium.BLUETOOTH_LE, bus)),
        )
        val bob = DirectChatEngine(
            localDeviceId = "bob",
            localDisplayName = "Bob",
            transports = listOf(LinkBusTransportAdapter(RadioMedium.BLUETOOTH_LE, bus)),
        )
        bus.registerEndpoint("alice") { frame -> alice.onIncomingFrame(frame, 1_000L) }
        bus.registerEndpoint("charlie-middle") { frame -> middleRelay.onIncomingFrame(frame, 1_000L) }
        bus.registerEndpoint("bob") { frame -> bob.onIncomingFrame(frame, 1_000L) }

        // Alice wants to reach Bob, but Bob is out of Alice's direct range; Charlie is in range of both.
        bus.setLinkBlocked("alice", "bob", blocked = true)
        alice.onPeerDiscovered(DiscoveredPeer("bob", "Bob", RadioMedium.BLUETOOTH_LE, -60, 1_000L))
        middleRelay.onPeerDiscovered(DiscoveredPeer("bob", "Bob", RadioMedium.BLUETOOTH_LE, -50, 1_000L))
        alice.selectPeer("bob")
        alice.sendMessage("Do not relay this", 1_000L)

        val packetFromAlice = bus.allTransmittedFrames().single()
        val transmittedBefore = bus.allTransmittedFrames().size

        // Charlie overhears Alice's packet addressed to Bob
        val outcome = middleRelay.onIncomingFrame(packetFromAlice, 1_050L)

        assertEquals(IncomingFrameOutcome.DROPPED_NOT_FOR_LOCAL_DEVICE, outcome)
        assertEquals(1, middleRelay.droppedNonLocalPackets)
        assertEquals(transmittedBefore, bus.allTransmittedFrames().size, "Third device must NEVER forward packets")
        assertTrue(bob.storage.listMessages(DirectChatEngine.threadIdFor("alice")).isEmpty())
        assertFalse(middleRelay.storage.listThreads().any { it.peerId == "bob" })
    }

    @Test
    fun offlineBannerShownWhenSelectedPeerLeavesDirectRange() {
        val engine = DirectChatEngine(localDeviceId = "alice", localDisplayName = "Alice")
        engine.onPeerDiscovered(DiscoveredPeer("maya", "Maya Lin", RadioMedium.WIFI_DIRECT, -52, 1_000L))
        assertTrue(engine.selectPeer("maya"))
        assertFalse(engine.snapshot().showOfflinePeerBanner)

        engine.onPeerLost("maya")
        val snap = engine.snapshot()
        assertTrue(snap.showOfflinePeerBanner)
        assertFalse(snap.selectedPeerReachable)
        assertEquals("Maya Lin", snap.selectedPeerDisplayName)
    }
}
