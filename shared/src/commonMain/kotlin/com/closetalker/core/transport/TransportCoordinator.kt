package com.closetalker.core.transport

import com.closetalker.core.CoreLimits
import com.closetalker.core.discovery.DiscoveredPeer
import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.session.DefaultSingleHopSessionManager
import com.closetalker.core.session.SessionStateMachine
import com.closetalker.core.session.SingleHopSession

/**
 * Outcome of negotiating the strongest mutually supported single-hop radio between two peers.
 */
data class TransportNegotiationResult(
    val selectedMedium: RadioMedium,
    val selectedBlePhy: BlePhyMode,
    val shouldUpgradeFromBle: Boolean,
)

/**
 * Pluggable single-hop transport coordinator shared across Android and iOS.
 *
 * Responsibilities:
 * - Runs BLE discovery first with duty-cycled scan windows while keeping high-power Wi-Fi
 *   drivers paused until a mutually capable peer requests an upgrade.
 * - Exchanges [CapabilityDescriptor] frames over BLE and selects the strongest common radio
 *   (e.g., Wi-Fi Aware > Wi-Fi Direct > BLE Coded PHY > BLE 1M PHY).
 * - Automatically upgrades supported peers to Wi-Fi Aware or Wi-Fi Direct and transparently
 *   falls back to BLE on upgrade failure, timeout, or link drop.
 * - Strictly enforces single-hop communication (`hopCount == 1`, `maxHops == 1`, zero packet
 *   forwarding or relaying).
 * - Exposes read-only [LinkHealthSnapshot] signals to upper layers.
 */
class TransportCoordinator(
    private val localDeviceId: String,
    private val localPlatform: String,
    private val sessionManager: SessionStateMachine = DefaultSingleHopSessionManager(),
    private val discoveryConfig: DiscoveryWindowConfig = DiscoveryWindowConfig(),
    initialDrivers: List<RadioDriver> = emptyList(),
) : RadioDriverListener {

    init {
        require(localDeviceId.isNotBlank()) { "localDeviceId must not be blank" }
        require(localPlatform.isNotBlank()) { "localPlatform must not be blank" }
    }

    private data class PeerLinkContext(
        val peerId: String,
        var session: SingleHopSession,
        var activeMedium: RadioMedium = RadioMedium.BLUETOOTH_LE,
        var bleConnected: Boolean = false,
        var blePhyMode: BlePhyMode = BlePhyMode.LE_1M,
        var rssiDbm: Int? = null,
        var connectionState: DirectConnectionState = DirectConnectionState.CONNECTING_BLE,
        var remoteCapabilities: CapabilityDescriptor? = null,
        var pendingUpgradeMedium: RadioMedium? = null,
        var upgradeAttempted: Boolean = false,
        var fallbackCount: Int = 0,
        var lastReason: String? = null,
        var frameTracker: OrderedFrameTracker = OrderedFrameTracker(),
    )

    private val drivers = linkedMapOf<RadioMedium, RadioDriver>()
    private val discoveredPeers = linkedMapOf<String, DiscoveredPeer>()
    private val peerContexts = linkedMapOf<String, PeerLinkContext>()
    private val linkHealthListeners = mutableListOf<LinkHealthListener>()
    private val applicationListeners = mutableListOf<ApplicationFrameListener>()
    private val peerEventListeners = mutableListOf<PeerEventListener>()
    private var discoveryRunning: Boolean = false

    /**
     * When false, links stay on Bluetooth LE: this device neither advertises Wi-Fi capabilities
     * nor accepts upgrade requests. Platforms turn this off until their Wi-Fi path has an
     * upgrade timeout wired to [onUpgradeTimeout].
     */
    var wifiUpgradesEnabled: Boolean = true

    var rejectedFrameCount: Int = 0
        private set

    init {
        initialDrivers.forEach { registerDriver(it) }
    }

    /**
     * Registers a pluggable native [RadioDriver]. Future drivers (e.g., iOS Wi-Fi Aware)
     * automatically participate in capability negotiation and upgrade selection.
     */
    fun registerDriver(driver: RadioDriver) {
        drivers[driver.medium] = driver
        driver.setEventListener(this)
    }

    fun registeredDrivers(): List<RadioDriver> = drivers.values.toList()

    fun driverFor(medium: RadioMedium): RadioDriver? = drivers[medium]

    fun addLinkHealthListener(listener: LinkHealthListener) {
        if (!linkHealthListeners.contains(listener)) {
            linkHealthListeners.add(listener)
        }
    }

    fun removeLinkHealthListener(listener: LinkHealthListener) {
        linkHealthListeners.remove(listener)
    }

    fun addApplicationFrameListener(listener: ApplicationFrameListener) {
        if (!applicationListeners.contains(listener)) {
            applicationListeners.add(listener)
        }
    }

    fun removeApplicationFrameListener(listener: ApplicationFrameListener) {
        applicationListeners.remove(listener)
    }

    fun addPeerEventListener(listener: PeerEventListener) {
        if (!peerEventListeners.contains(listener)) {
            peerEventListeners.add(listener)
        }
    }

    fun removePeerEventListener(listener: PeerEventListener) {
        peerEventListeners.remove(listener)
    }

    fun isPeerConnected(peerId: String): Boolean =
        peerContexts[peerId]?.connectionState?.isConnected == true

    fun isPeerConnecting(peerId: String): Boolean =
        peerContexts[peerId]?.connectionState == DirectConnectionState.CONNECTING_BLE

    fun discoveredPeers(): List<DiscoveredPeer> = discoveredPeers.values.toList()

    /**
     * Starts BLE discovery first using duty-cycled [DiscoveryWindowConfig].
     * High-power Wi-Fi drivers remain paused to avoid battery drain.
     */
    fun startDiscovery(): Boolean {
        val bleDriver = drivers[RadioMedium.BLUETOOTH_LE] ?: return false
        if (!bleDriver.driverCapability().isReady) {
            return false
        }
        // Explicitly keep high-power Wi-Fi drivers paused until an active peer upgrade is requested.
        drivers.values.filter { it.isHighPower }.forEach { wifiDriver ->
            if (wifiDriver.status == TransportStatus.ACTIVE) {
                wifiDriver.stopDiscovery()
                wifiDriver.stop()
            }
        }
        val started = bleDriver.start() && bleDriver.startDiscovery(discoveryConfig)
        discoveryRunning = started
        return started
    }

    fun stopDiscovery() {
        discoveryRunning = false
        drivers.values.forEach { driver ->
            driver.stopDiscovery()
            if (driver.status == TransportStatus.ACTIVE && peerContexts.values.none { it.activeMedium == driver.medium }) {
                driver.stop()
            }
        }
    }

    fun pauseAll() {
        discoveryRunning = false
        peerContexts.values.forEach { ctx ->
            drivers[ctx.activeMedium]?.closeDirectLink(ctx.peerId)
            if (ctx.activeMedium != RadioMedium.BLUETOOTH_LE) {
                drivers[RadioMedium.BLUETOOTH_LE]?.closeDirectLink(ctx.peerId)
            }
        }
        drivers.values.forEach { driver ->
            driver.stopDiscovery()
            if (driver.status == TransportStatus.ACTIVE) {
                driver.stop()
            }
        }
        // Stopped drivers cannot report their own disconnects, so clear link state here. Otherwise
        // peers would still look connected when the app returns to the foreground.
        peerContexts.values.toList().forEach { ctx ->
            if (ctx.connectionState != DirectConnectionState.DISCONNECTED) {
                ctx.bleConnected = false
                ctx.pendingUpgradeMedium = null
                ctx.activeMedium = RadioMedium.BLUETOOTH_LE
                ctx.connectionState = DirectConnectionState.DISCONNECTED
                ctx.lastReason = "Radios paused"
                emitHealth(ctx)
            }
        }
    }

    /**
     * Opens a single-hop direct session to a discovered peer, always bootstrapping over BLE first.
     */
    fun connectToPeer(peer: DiscoveredPeer): SingleHopSession {
        require(peer.isDirectNeighbor) {
            "Cannot connect to non-direct peer; single-hop boundary enforced."
        }
        val bleDriver = requireNotNull(drivers[RadioMedium.BLUETOOTH_LE]) {
            "BLUETOOTH_LE driver must be registered before connecting to peers."
        }
        peerContexts.remove(peer.peerId)?.let { previous -> releaseSession(previous) }
        evictDisconnectedContexts()
        val session = sessionManager.openSession(localDeviceId, peer)
        val context = PeerLinkContext(
            peerId = peer.peerId,
            session = session,
            activeMedium = RadioMedium.BLUETOOTH_LE,
            blePhyMode = bleDriver.driverCapability().activeBlePhyMode.let {
                if (it == BlePhyMode.UNKNOWN) BlePhyMode.LE_1M else it
            },
            rssiDbm = peer.signalStrengthDbm,
            connectionState = DirectConnectionState.CONNECTING_BLE,
            lastReason = "Initiating direct BLE link",
        )
        peerContexts[peer.peerId] = context
        emitHealth(context)

        val opened = bleDriver.openDirectLink(peer.peerId, endpointHint = null)
        if (!opened) {
            context.connectionState = DirectConnectionState.DISCONNECTED
            context.lastReason = "BLE direct link open failed"
            sessionManager.closeSession(session.sessionId)
            emitHealth(context)
        }
        return session
    }

    /**
     * Sends an ordered single-hop application payload over the peer's currently active radio
     * (upgraded Wi-Fi link if connected, otherwise BLE). Automatically falls back to BLE if
     * the upgraded Wi-Fi send fails.
     */
    fun sendApplicationPayload(peerId: String, payload: ByteArray): Boolean {
        val context = peerContexts[peerId] ?: return false
        if (!context.connectionState.isConnected) return false

        val frame = OrderedTransportFrame(
            frameType = FrameType.DATA,
            sessionId = context.session.sessionId,
            senderId = localDeviceId,
            recipientId = peerId,
            sequenceNumber = context.frameTracker.nextSequenceNumber(),
            payload = payload,
            hopCount = 1,
            maxHops = 1,
        )

        val primaryDriver = drivers[context.activeMedium]
        if (primaryDriver != null && primaryDriver.sendOrderedFrame(frame)) {
            return true
        }

        // Transparent automatic fallback to BLE if Wi-Fi send fails.
        if (context.activeMedium != RadioMedium.BLUETOOTH_LE && context.bleConnected) {
            fallbackToBle(context, "Active ${context.activeMedium.name} send failed; falling back to BLE")
            val bleDriver = drivers[RadioMedium.BLUETOOTH_LE] ?: return false
            return bleDriver.sendOrderedFrame(frame)
        }
        return false
    }

    /**
     * Sends a [frame] produced by the messaging layer without rewriting its session ID.
     *
     * Noise-encrypted frames authenticate the session ID as associated data, so it must reach the
     * peer unchanged; [sendApplicationPayload] would replace it with the link's own session ID and
     * make every message fail decryption.
     */
    fun sendApplicationFrame(frame: TransportFrame): Boolean {
        val context = peerContexts[frame.recipientId] ?: return false
        if (!context.connectionState.isConnected || frame.senderId != localDeviceId) return false
        val driver = drivers[context.activeMedium] ?: return false
        return driver.sendOrderedFrame(
            OrderedTransportFrame(
                frameType = FrameType.DATA,
                sessionId = frame.sessionId,
                senderId = frame.senderId,
                recipientId = frame.recipientId,
                sequenceNumber = context.frameTracker.nextSequenceNumber(),
                payload = frame.payload,
                hopCount = 1,
                maxHops = 1,
            ),
        )
    }

    /**
     * Called by a timer/scheduler when a pending Wi-Fi upgrade negotiation times out.
     * Transparently restores BLE as the active transport and pauses unused Wi-Fi drivers.
     */
    fun onUpgradeTimeout(peerId: String) {
        val context = peerContexts[peerId] ?: return
        val pending = context.pendingUpgradeMedium ?: return
        drivers[pending]?.closeDirectLink(peerId)
        fallbackToBle(context, "${pending.name} upgrade timed out; remaining on BLE")
    }

    fun disconnectPeer(peerId: String) {
        val context = peerContexts.remove(peerId) ?: return
        drivers[context.activeMedium]?.closeDirectLink(peerId)
        drivers[RadioMedium.BLUETOOTH_LE]?.closeDirectLink(peerId)
        context.pendingUpgradeMedium?.let { drivers[it]?.closeDirectLink(peerId) }
        sessionManager.closeSession(context.session.sessionId)
        context.connectionState = DirectConnectionState.DISCONNECTED
        context.lastReason = "Session closed locally"
        emitHealth(context)
        pauseIdleHighPowerDrivers()
    }

    fun localCapabilityDescriptor(): CapabilityDescriptor {
        val readyDrivers = drivers.values.filter {
            (wifiUpgradesEnabled || !it.isHighPower) && it.driverCapability().isReady
        }
        val bleCap = drivers[RadioMedium.BLUETOOTH_LE]?.driverCapability()
        val awareDriver = drivers[RadioMedium.WIFI_AWARE]?.takeIf { it in readyDrivers }
        val directDriver = drivers[RadioMedium.WIFI_DIRECT]?.takeIf { it in readyDrivers }
        val hint = awareDriver?.localEndpointHint()?.takeIf { it.isNotBlank() }
            ?: directDriver?.localEndpointHint().orEmpty()

        return CapabilityDescriptor(
            deviceId = localDeviceId,
            platform = localPlatform,
            supportedMedia = readyDrivers.map { it.medium }.toSet().ifEmpty { setOf(RadioMedium.BLUETOOTH_LE) },
            supportsBleCodedPhy = bleCap?.supportsBleCodedPhy == true,
            supportsBleExtendedAdvertising = bleCap?.supportsBleExtendedAdvertising == true,
            supportsBleL2cap = bleCap?.supportsBleL2cap == true,
            supportsWifiAware = awareDriver != null,
            supportsWifiDirect = directDriver != null,
            endpointHint = hint,
            preferredPort = CloseTalkerProtocol.DEFAULT_DIRECT_SOCKET_PORT,
        )
    }

    /**
     * Negotiates the strongest mutually supported single-hop radio and BLE PHY mode.
     * Dynamically respects any registered [RadioDriver] priorities so future drivers
     * (such as iOS Wi-Fi Aware) participate automatically.
     */
    fun negotiateBestTransport(
        local: CapabilityDescriptor,
        remote: CapabilityDescriptor,
    ): TransportNegotiationResult {
        val selectedBlePhy = if (local.supportsBleCodedPhy && remote.supportsBleCodedPhy) {
            BlePhyMode.LE_CODED_S8
        } else {
            BlePhyMode.LE_1M
        }

        val commonMedia = local.supportedMedia.intersect(remote.supportedMedia)
        val bestDriver = commonMedia
            .mapNotNull { medium -> drivers[medium]?.takeIf { it.driverCapability().isReady } }
            .maxByOrNull { it.priority }

        val selectedMedium = bestDriver?.medium ?: RadioMedium.BLUETOOTH_LE
        return TransportNegotiationResult(
            selectedMedium = selectedMedium,
            selectedBlePhy = selectedBlePhy,
            shouldUpgradeFromBle = selectedMedium != RadioMedium.BLUETOOTH_LE,
        )
    }

    fun linkHealth(peerId: String): LinkHealthSnapshot? = peerContexts[peerId]?.toSnapshot()

    fun allLinkHealth(): List<LinkHealthSnapshot> = peerContexts.values.map { it.toSnapshot() }

    // --- RadioDriverListener implementation ---

    override fun onPeerDiscovered(peer: DiscoveredPeer) {
        if (!peer.isDirectNeighbor) {
            rejectedFrameCount += 1
            return
        }
        discoveredPeers.remove(peer.peerId)
        while (discoveredPeers.size >= CoreLimits.MAX_DISCOVERED_PEERS) {
            discoveredPeers.remove(discoveredPeers.keys.first())
        }
        discoveredPeers[peer.peerId] = peer
        peerEventListeners.toList().forEach { it.onPeerDiscovered(peer) }
    }

    override fun onPeerLost(peerId: String) {
        discoveredPeers.remove(peerId)
        peerEventListeners.toList().forEach { it.onPeerLost(peerId) }
    }

    override fun onLinkConnected(
        peerId: String,
        medium: RadioMedium,
        blePhyMode: BlePhyMode?,
        rssiDbm: Int?,
    ) {
        val context = peerContexts[peerId] ?: run {
            val peer = discoveredPeers[peerId] ?: DiscoveredPeer(
                peerId = peerId,
                displayName = peerId,
                medium = medium,
                signalStrengthDbm = rssiDbm,
                lastSeenEpochMs = 0L,
                isDirectNeighbor = true,
            )
            evictDisconnectedContexts()
            val session = sessionManager.openSession(localDeviceId, peer)
            PeerLinkContext(
                peerId = peerId,
                session = session,
                activeMedium = medium,
                rssiDbm = rssiDbm,
            ).also { peerContexts[peerId] = it }
        }

        if (rssiDbm != null) {
            context.rssiDbm = rssiDbm
        }

        if (medium == RadioMedium.BLUETOOTH_LE) {
            if (!context.bleConnected) {
                // Both ends restart numbering on a new link; old counters would drop every frame.
                context.frameTracker = OrderedFrameTracker()
            }
            if (sessionManager.getSession(context.session.sessionId) == null) {
                context.session = sessionManager.openSession(
                    localDeviceId,
                    discoveredPeers[peerId] ?: DiscoveredPeer(peerId, peerId, medium, rssiDbm, 0L),
                )
            }
            context.bleConnected = true
            if (blePhyMode != null && blePhyMode != BlePhyMode.UNKNOWN) {
                context.blePhyMode = blePhyMode
            }
            if (context.session.status == com.closetalker.core.session.SessionStatus.CONNECTING) {
                context.session = sessionManager.markConnected(context.session.sessionId)
            }
            context.activeMedium = RadioMedium.BLUETOOTH_LE
            context.connectionState = DirectConnectionState.CONNECTED_BLE
            context.lastReason = "Direct BLE link connected (${context.blePhyMode.name})"
            emitHealth(context)
            sendCapabilityOffer(context)
        } else if (context.pendingUpgradeMedium == medium || medium != RadioMedium.BLUETOOTH_LE) {
            context.activeMedium = medium
            context.pendingUpgradeMedium = null
            context.connectionState = when (medium) {
                RadioMedium.WIFI_AWARE -> DirectConnectionState.CONNECTED_WIFI_AWARE
                RadioMedium.WIFI_DIRECT -> DirectConnectionState.CONNECTED_WIFI_DIRECT
                else -> DirectConnectionState.CONNECTED_BLE
            }
            context.lastReason = "Upgraded active direct link to ${medium.name}"
            emitHealth(context)
            sendControlFrame(
                context = context,
                medium = medium,
                type = FrameType.UPGRADE_COMMIT,
                payload = medium.name.encodeToByteArray(),
            )
        }
    }

    override fun onLinkDisconnected(peerId: String, medium: RadioMedium, reason: String) {
        val context = peerContexts[peerId] ?: return
        if (medium == RadioMedium.BLUETOOTH_LE) {
            context.bleConnected = false
            if (context.activeMedium == RadioMedium.BLUETOOTH_LE) {
                context.connectionState = DirectConnectionState.DISCONNECTED
                context.lastReason = "BLE link disconnected: $reason"
                emitHealth(context)
            }
        } else {
            // Wi-Fi Aware / Wi-Fi Direct dropped: automatically fall back to BLE if available.
            if (context.bleConnected) {
                fallbackToBle(context, "${medium.name} disconnected ($reason); resumed on BLE")
            } else {
                context.connectionState = DirectConnectionState.DISCONNECTED
                context.lastReason = "${medium.name} disconnected ($reason) and BLE unavailable"
                emitHealth(context)
                pauseIdleHighPowerDrivers()
            }
        }
    }

    override fun onFrameReceived(peerId: String, medium: RadioMedium, frame: OrderedTransportFrame) {
        // Strict single-hop boundary check: reject any multi-hop, relayed, or misaddressed frame.
        if (frame.hopCount != 1 ||
            frame.maxHops != 1 ||
            frame.recipientId != localDeviceId ||
            frame.senderId == localDeviceId ||
            frame.senderId != peerId
        ) {
            rejectedFrameCount += 1
            return
        }

        val context = peerContexts[peerId] ?: return
        when (frame.frameType) {
            FrameType.CAPABILITY_OFFER -> handleCapabilityFrame(context, frame, replyWithAnswer = true)
            FrameType.CAPABILITY_ANSWER -> handleCapabilityFrame(context, frame, replyWithAnswer = false)
            FrameType.UPGRADE_REQUEST -> handleUpgradeRequest(context, frame)
            FrameType.UPGRADE_READY -> handleUpgradeReady(context, frame)
            FrameType.UPGRADE_COMMIT -> handleUpgradeCommit(context, medium)
            FrameType.UPGRADE_FALLBACK -> fallbackToBle(context, "Peer requested fallback to BLE")
            FrameType.HEARTBEAT -> Unit
            FrameType.DATA -> {
                val orderedFrames = context.frameTracker.acceptInbound(frame)
                orderedFrames.forEach { readyFrame ->
                    applicationListeners.forEach { listener ->
                        listener.onApplicationFrameReceived(
                            peerId = peerId,
                            sessionId = readyFrame.sessionId,
                            medium = medium,
                            sequenceNumber = readyFrame.sequenceNumber,
                            payload = readyFrame.payload,
                        )
                    }
                }
            }
        }
    }

    override fun onRssiUpdated(peerId: String, medium: RadioMedium, rssiDbm: Int) {
        val context = peerContexts[peerId] ?: return
        if (context.activeMedium == medium || medium == RadioMedium.BLUETOOTH_LE) {
            context.rssiDbm = rssiDbm
            emitHealth(context)
        }
    }

    // --- Internal negotiation & fallback helpers ---

    private fun sendCapabilityOffer(context: PeerLinkContext) {
        val descriptor = localCapabilityDescriptor()
        sendControlFrame(
            context = context,
            medium = RadioMedium.BLUETOOTH_LE,
            type = FrameType.CAPABILITY_OFFER,
            payload = descriptor.encode(),
        )
    }

    private fun handleCapabilityFrame(
        context: PeerLinkContext,
        frame: OrderedTransportFrame,
        replyWithAnswer: Boolean,
    ) {
        val remote = runCatching { CapabilityDescriptor.decode(frame.payload) }.getOrNull() ?: run {
            rejectedFrameCount += 1
            return
        }
        context.remoteCapabilities = remote

        val local = localCapabilityDescriptor()
        if (replyWithAnswer) {
            sendControlFrame(
                context = context,
                medium = RadioMedium.BLUETOOTH_LE,
                type = FrameType.CAPABILITY_ANSWER,
                payload = local.encode(),
            )
        }

        val negotiation = negotiateBestTransport(local, remote)
        context.blePhyMode = negotiation.selectedBlePhy

        if (!wifiUpgradesEnabled || !negotiation.shouldUpgradeFromBle) {
            context.lastReason = "Staying on BLE (${negotiation.selectedBlePhy.name}); no common Wi-Fi upgrade"
            emitHealth(context)
            return
        }

        // Deterministic initiator selection prevents dual-upgrade races.
        if (localDeviceId < remote.deviceId && context.pendingUpgradeMedium == null) {
            initiateWifiUpgrade(context, negotiation.selectedMedium, remote)
        }
    }

    private fun initiateWifiUpgrade(
        context: PeerLinkContext,
        targetMedium: RadioMedium,
        remote: CapabilityDescriptor,
    ) {
        val targetDriver = drivers[targetMedium]
        if (targetDriver == null || !targetDriver.driverCapability().isReady) {
            fallbackToBle(context, "${targetMedium.name} driver not ready; staying on BLE")
            return
        }

        context.pendingUpgradeMedium = targetMedium
        context.upgradeAttempted = true
        context.connectionState = DirectConnectionState.NEGOTIATING_UPGRADE
        context.lastReason = "Negotiating upgrade to ${targetMedium.name}"
        emitHealth(context)

        if (!targetDriver.start()) {
            fallbackToBle(context, "Failed to start ${targetMedium.name} driver; staying on BLE")
            return
        }

        val requestPayload = "${targetMedium.name}|${targetDriver.localEndpointHint()}|${remote.preferredPort}"
        val sent = sendControlFrame(
            context = context,
            medium = RadioMedium.BLUETOOTH_LE,
            type = FrameType.UPGRADE_REQUEST,
            payload = requestPayload.encodeToByteArray(),
        )
        if (!sent) {
            fallbackToBle(context, "Failed to send ${targetMedium.name} upgrade request")
        }
    }

    private fun handleUpgradeRequest(context: PeerLinkContext, frame: OrderedTransportFrame) {
        val parts = frame.payloadAsUtf8().split("|")
        val targetMedium = RadioMedium.entries.firstOrNull { it.name == parts.firstOrNull() }
        val targetDriver = targetMedium?.let { drivers[it] }
        if (!wifiUpgradesEnabled ||
            targetMedium == null ||
            targetDriver == null ||
            !targetDriver.driverCapability().isReady
        ) {
            sendControlFrame(context, RadioMedium.BLUETOOTH_LE, FrameType.UPGRADE_FALLBACK, "unavailable".encodeToByteArray())
            return
        }

        context.pendingUpgradeMedium = targetMedium
        context.upgradeAttempted = true
        context.connectionState = DirectConnectionState.UPGRADING_WIFI
        context.lastReason = "Accepting peer upgrade to ${targetMedium.name}"
        emitHealth(context)

        if (!targetDriver.start()) {
            sendControlFrame(context, RadioMedium.BLUETOOTH_LE, FrameType.UPGRADE_FALLBACK, "start_failed".encodeToByteArray())
            fallbackToBle(context, "Failed to start ${targetMedium.name} responder; staying on BLE")
            return
        }

        val hintHost = parts.getOrNull(1).orEmpty()
        val port = parts.getOrNull(2)?.toIntOrNull() ?: CloseTalkerProtocol.DEFAULT_DIRECT_SOCKET_PORT
        val hint = DirectEndpointHint(
            medium = targetMedium,
            hostOrToken = hintHost,
            port = port,
            isGroupOwnerOrPublisher = false,
        )

        val readyPayload = "${targetMedium.name}|${targetDriver.localEndpointHint()}|$port"
        sendControlFrame(
            context = context,
            medium = RadioMedium.BLUETOOTH_LE,
            type = FrameType.UPGRADE_READY,
            payload = readyPayload.encodeToByteArray(),
        )

        if (!targetDriver.openDirectLink(context.peerId, hint)) {
            sendControlFrame(context, RadioMedium.BLUETOOTH_LE, FrameType.UPGRADE_FALLBACK, "open_failed".encodeToByteArray())
            fallbackToBle(context, "Failed to open ${targetMedium.name} direct socket; staying on BLE")
        }
    }

    private fun handleUpgradeReady(context: PeerLinkContext, frame: OrderedTransportFrame) {
        val parts = frame.payloadAsUtf8().split("|")
        val targetMedium = RadioMedium.entries.firstOrNull { it.name == parts.firstOrNull() }
            ?: context.pendingUpgradeMedium
        val targetDriver = targetMedium?.let { drivers[it] }
        if (targetMedium == null || targetDriver == null) {
            fallbackToBle(context, "Missing target driver for upgrade")
            return
        }

        context.connectionState = DirectConnectionState.UPGRADING_WIFI
        context.lastReason = "Opening direct ${targetMedium.name} socket"
        emitHealth(context)

        val hint = DirectEndpointHint(
            medium = targetMedium,
            hostOrToken = parts.getOrNull(1).orEmpty(),
            port = parts.getOrNull(2)?.toIntOrNull() ?: CloseTalkerProtocol.DEFAULT_DIRECT_SOCKET_PORT,
            isGroupOwnerOrPublisher = true,
        )
        if (!targetDriver.openDirectLink(context.peerId, hint)) {
            sendControlFrame(context, RadioMedium.BLUETOOTH_LE, FrameType.UPGRADE_FALLBACK, "open_failed".encodeToByteArray())
            fallbackToBle(context, "Failed to open ${targetMedium.name} direct link; falling back to BLE")
        }
    }

    private fun handleUpgradeCommit(context: PeerLinkContext, medium: RadioMedium) {
        if (medium == RadioMedium.BLUETOOTH_LE) return
        context.activeMedium = medium
        context.pendingUpgradeMedium = null
        context.connectionState = when (medium) {
            RadioMedium.WIFI_AWARE -> DirectConnectionState.CONNECTED_WIFI_AWARE
            RadioMedium.WIFI_DIRECT -> DirectConnectionState.CONNECTED_WIFI_DIRECT
            else -> DirectConnectionState.CONNECTED_BLE
        }
        context.lastReason = "Peer committed ${medium.name} direct link"
        emitHealth(context)
    }

    private fun fallbackToBle(context: PeerLinkContext, reason: String) {
        val previousMedium = context.pendingUpgradeMedium ?: context.activeMedium
        if (previousMedium != RadioMedium.BLUETOOTH_LE) {
            drivers[previousMedium]?.closeDirectLink(context.peerId)
        }
        context.pendingUpgradeMedium = null
        context.activeMedium = RadioMedium.BLUETOOTH_LE
        context.fallbackCount += 1
        context.connectionState = if (context.bleConnected) {
            DirectConnectionState.FALLBACK_BLE
        } else {
            DirectConnectionState.DISCONNECTED
        }
        context.lastReason = reason
        emitHealth(context)
        pauseIdleHighPowerDrivers()
    }

    private fun releaseSession(context: PeerLinkContext) {
        if (sessionManager.getSession(context.session.sessionId) != null) {
            sessionManager.closeSession(context.session.sessionId)
        }
    }

    /** Keeps remembered links bounded so a crowd of passers-by cannot exhaust the session table. */
    private fun evictDisconnectedContexts() {
        if (peerContexts.size < MAX_PEER_CONTEXTS) return
        peerContexts.values
            .filter { it.connectionState == DirectConnectionState.DISCONNECTED }
            .take(peerContexts.size - MAX_PEER_CONTEXTS + 1)
            .forEach { stale ->
                peerContexts.remove(stale.peerId)
                releaseSession(stale)
            }
    }

    private fun pauseIdleHighPowerDrivers() {
        drivers.values.filter { it.isHighPower }.forEach { driver ->
            val inUse = peerContexts.values.any {
                it.activeMedium == driver.medium || it.pendingUpgradeMedium == driver.medium
            }
            if (!inUse && driver.status == TransportStatus.ACTIVE) {
                driver.stopDiscovery()
                driver.stop()
            }
        }
    }

    private fun sendControlFrame(
        context: PeerLinkContext,
        medium: RadioMedium,
        type: FrameType,
        payload: ByteArray,
    ): Boolean {
        val driver = drivers[medium] ?: return false
        val frame = OrderedTransportFrame(
            frameType = type,
            sessionId = context.session.sessionId,
            senderId = localDeviceId,
            recipientId = context.peerId,
            sequenceNumber = 0L,
            payload = payload,
            hopCount = 1,
            maxHops = 1,
        )
        return driver.sendOrderedFrame(frame)
    }

    private fun PeerLinkContext.toSnapshot(): LinkHealthSnapshot = LinkHealthSnapshot(
        peerId = peerId,
        sessionId = session.sessionId,
        activeMedium = activeMedium,
        blePhyMode = blePhyMode,
        rssiDbm = rssiDbm,
        connectionState = connectionState,
        upgradeAttempted = upgradeAttempted,
        fallbackCount = fallbackCount,
        lastTransitionReason = lastReason,
    )

    private fun emitHealth(context: PeerLinkContext) {
        val snapshot = context.toSnapshot()
        linkHealthListeners.toList().forEach { it.onLinkHealthChanged(snapshot) }
    }

    private companion object {
        const val MAX_PEER_CONTEXTS: Int = CoreLimits.MAX_ACTIVE_SESSIONS / 2
    }
}
