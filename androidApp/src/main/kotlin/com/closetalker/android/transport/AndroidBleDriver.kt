package com.closetalker.android.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import androidx.annotation.RequiresApi
import com.closetalker.android.RadioLifecycleObserver
import com.closetalker.core.CoreLimits
import com.closetalker.core.discovery.DiscoveredPeer
import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.transport.BleAddressBook
import com.closetalker.core.transport.BlePhyMode
import com.closetalker.core.transport.CloseTalkerProtocol
import com.closetalker.core.transport.DirectEndpointHint
import com.closetalker.core.transport.DiscoveryWindowConfig
import com.closetalker.core.transport.DriverCapability
import com.closetalker.core.transport.DuplicateLinkPolicy
import com.closetalker.core.transport.FrameCodec
import com.closetalker.core.transport.LinkMetrics
import com.closetalker.core.transport.OrderedTransportFrame
import com.closetalker.core.transport.PeerHello
import com.closetalker.core.transport.RadioDriver
import com.closetalker.core.transport.RadioDriverListener
import com.closetalker.core.transport.TransportCapability
import com.closetalker.core.transport.TransportFrame
import com.closetalker.core.transport.TransportStatus
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import kotlin.concurrent.thread
import kotlin.random.Random

/** Live Bluetooth facts for the Diagnostics screen. Never contains keys, names or messages. */
data class BleDiagnostics(
    val advertising: Boolean = false,
    val scanning: Boolean = false,
    val devicesSeen: Int = 0,
    val openLinks: Int = 0,
    val lastError: String? = null,
)

/**
 * Bluetooth Low Energy [RadioDriver].
 *
 * - Discovery: standard LE 1M advertising plus a filtered scan. A readable GATT characteristic
 *   carries a [PeerHello], so peers are reported by stable device ID rather than by Bluetooth
 *   address, which Android changes regularly.
 * - Messaging: an L2CAP channel (Android 10+). Both ends send a [PeerHello] first, so the side
 *   that was called also learns who is calling.
 *
 * All state lives on the main thread and every [RadioDriverListener] event is delivered there.
 * Only blocking socket calls run on other threads.
 */
@SuppressLint("MissingPermission") // Every entry point checks capability() or tolerates SecurityException.
class AndroidBleDriver(
    private val context: Context,
    private val localHello: () -> PeerHello,
) : RadioDriver {

    override val medium: RadioMedium = RadioMedium.BLUETOOTH_LE
    override val priority: Int = RadioDriver.PRIORITY_BLUETOOTH_LE
    override val isHighPower: Boolean = false

    private val serviceUuid: UUID = UUID.fromString(CloseTalkerProtocol.BLE_SERVICE_UUID)
    private val psmCharUuid: UUID = UUID.fromString(CloseTalkerProtocol.BLE_PSM_CHARACTERISTIC_UUID)
    private val identityCharUuid: UUID = UUID.fromString(CloseTalkerProtocol.BLE_IDENTITY_CHARACTERISTIC_UUID)

    private val main = Handler(Looper.getMainLooper())
    private val bluetoothManager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter

    private var listener: RadioDriverListener? = null
    override var status: TransportStatus = TransportStatus.READY
        private set

    /** Called from any thread when a connection needs the phone to stay awake for a moment. */
    @Volatile var onLinkActivity: () -> Unit = {}

    private var lowPower = false

    private val addressBook = BleAddressBook()
    private val sightings = object : LinkedHashMap<String, Sighting>() {
        override fun removeEldestEntry(eldest: Map.Entry<String, Sighting>): Boolean =
            size > CoreLimits.MAX_DISCOVERED_PEERS
    }

    private var gattServer: BluetoothGattServer? = null
    private var l2capServer: BluetoothServerSocket? = null
    private var serviceReady = false

    // Read by GATT server callbacks on a Bluetooth thread.
    @Volatile private var helloBytes: ByteArray = ByteArray(0)
    @Volatile private var psmBytes: ByteArray = ByteArray(0)

    private var discovering = false
    private var advertiseCallback: AdvertiseCallback? = null
    private var advertisingConfirmed = false
    private var scanCallback: ScanCallback? = null
    private var fastScanFinished = false
    private val recentScanStarts = ArrayDeque<Long>()

    private val jobQueue = ArrayDeque<GattJob>()
    private var currentJob: GattJob? = null

    private val links = linkedMapOf<String, Link>()
    private val unidentifiedLinks = mutableSetOf<Link>()
    private var lastError: String? = null

    private val rescan = Runnable {
        fastScanFinished = true
        stopScan()
        startScan()
    }
    private val retryScan = Runnable { startScan() }
    private val retryAdvertising = Runnable { startAdvertising() }
    private val runNextJob = Runnable { startNextJob() }

    private class Sighting(val device: BluetoothDevice, var rssi: Int, var lastReportedAtMs: Long)

    private class GattJob(val device: BluetoothDevice, val dialPeerId: String?, val attempt: Int = 0) {
        val address: String = device.address
        var gatt: BluetoothGatt? = null
        var timeout: Runnable? = null
        var refreshedCache = false

        @Volatile var socket: BluetoothSocket? = null
    }

    // --- Capability & lifecycle ---

    override fun capability(): TransportCapability = TransportCapability(
        medium = medium,
        supportedByHardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE),
        permissionGranted = RadioLifecycleObserver.hasPermissions(context, medium),
        radioEnabled = adapter?.isEnabled == true,
    )

    override fun driverCapability(): DriverCapability {
        val capability = capability()
        return DriverCapability(
            transport = capability,
            supportsBleL2cap = capability.supportedByHardware,
            activeBlePhyMode = BlePhyMode.LE_1M,
        )
    }

    fun diagnostics(): BleDiagnostics = BleDiagnostics(
        advertising = advertisingConfirmed,
        scanning = scanCallback != null,
        devicesSeen = sightings.size,
        openLinks = links.size,
        lastError = lastError,
    )

    /** Call after the user changes their name, so other phones read the new one. */
    fun refreshHello() {
        helloBytes = localHello().encode()
    }

    /** Searches less often while nobody is looking at the app. */
    fun setLowPower(enabled: Boolean) {
        if (lowPower == enabled) return
        lowPower = enabled
        fastScanFinished = enabled
        restartScan()
    }

    fun restartScan() {
        if (!discovering) return
        stopScan()
        startScan()
    }

    override fun setEventListener(listener: RadioDriverListener?) {
        this.listener = listener
    }

    override fun start(): Boolean {
        if (status == TransportStatus.ACTIVE) return true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !capability().isReady) return false
        refreshHello()
        val opened = attempt("open") { openServers() } ?: false
        if (!opened) {
            closeServers()
            return false
        }
        status = TransportStatus.ACTIVE
        return true
    }

    override fun stop() {
        stopDiscovery()
        main.removeCallbacks(runNextJob)
        jobQueue.clear()
        currentJob?.let { releaseJob(it) }
        currentJob = null
        (links.values + unidentifiedLinks).toList().forEach { it.close() }
        links.clear()
        unidentifiedLinks.clear()
        closeServers()
        status = TransportStatus.PAUSED
    }

    override fun startDiscovery(config: DiscoveryWindowConfig): Boolean {
        if (status != TransportStatus.ACTIVE) return false
        if (!discovering) {
            discovering = true
            fastScanFinished = lowPower
        }
        startAdvertising()
        startScan()
        return true
    }

    override fun stopDiscovery() {
        discovering = false
        listOf(rescan, retryScan, retryAdvertising).forEach(main::removeCallbacks)
        stopScan()
        stopAdvertising()
    }

    // --- Servers ---

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun openServers(): Boolean {
        val server = adapter?.listenUsingInsecureL2capChannel() ?: return false
        l2capServer = server
        psmBytes = byteArrayOf(server.psm.toByte(), (server.psm ushr 8).toByte())
        thread(name = "ct-l2cap-accept", isDaemon = true) {
            while (true) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                onLinkActivity()
                main.post {
                    if (l2capServer === server) adoptSocket(socket, expectedPeerId = null) else socket.closeQuietly()
                }
            }
        }

        serviceReady = false
        val gatt = bluetoothManager?.openGattServer(context, serverCallback) ?: return false
        gattServer = gatt
        val service = BluetoothGattService(serviceUuid, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        for (uuid in listOf(identityCharUuid, psmCharUuid)) {
            service.addCharacteristic(
                BluetoothGattCharacteristic(
                    uuid,
                    BluetoothGattCharacteristic.PROPERTY_READ,
                    BluetoothGattCharacteristic.PERMISSION_READ,
                ),
            )
        }
        return gatt.addService(service)
    }

    private fun closeServers() {
        runCatching { l2capServer?.close() }
        l2capServer = null
        runCatching { gattServer?.close() }
        gattServer = null
        serviceReady = false
    }

    private val serverCallback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(addStatus: Int, service: BluetoothGattService) {
            main.post {
                if (addStatus == BluetoothGatt.GATT_SUCCESS) {
                    // Advertising earlier would invite phones to read a service that isn't there yet.
                    serviceReady = true
                    startAdvertising()
                } else {
                    lastError = "Bluetooth service failed ($addStatus)"
                }
            }
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic,
        ) {
            val value = when (characteristic.uuid) {
                identityCharUuid -> helloBytes
                psmCharUuid -> psmBytes
                else -> null
            }
            val (result, slice) = when {
                value == null -> BluetoothGatt.GATT_READ_NOT_PERMITTED to null
                offset > value.size -> BluetoothGatt.GATT_INVALID_OFFSET to null
                else -> BluetoothGatt.GATT_SUCCESS to value.copyOfRange(offset, value.size)
            }
            runCatching { gattServer?.sendResponse(device, requestId, result, offset, slice) }
        }
    }

    // --- Advertising ---

    private fun startAdvertising() {
        if (!discovering || !serviceReady || advertiseCallback != null) return
        val advertiser = adapter?.bluetoothLeAdvertiser
        if (advertiser == null) {
            lastError = "This phone can't advertise over Bluetooth"
            return
        }
        val callback = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
                if (advertiseCallback === this) advertisingConfirmed = true
            }

            override fun onStartFailure(errorCode: Int) {
                if (advertiseCallback !== this) return
                if (errorCode == ADVERTISE_FAILED_ALREADY_STARTED) {
                    advertisingConfirmed = true
                    return
                }
                advertiseCallback = null
                advertisingConfirmed = false
                lastError = "Advertising failed ($errorCode)"
                main.postDelayed(retryAdvertising, RETRY_MS)
            }
        }
        advertiseCallback = callback
        attempt("advertise") {
            advertiser.startAdvertising(
                AdvertiseSettings.Builder()
                    .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
                    .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                    .setConnectable(true)
                    .build(),
                AdvertiseData.Builder()
                    .addServiceUuid(ParcelUuid(serviceUuid))
                    .setIncludeDeviceName(false)
                    .build(),
                callback,
            )
        } ?: run { advertiseCallback = null }
    }

    private fun stopAdvertising() {
        val callback = advertiseCallback ?: return
        advertiseCallback = null
        advertisingConfirmed = false
        runCatching { adapter?.bluetoothLeAdvertiser?.stopAdvertising(callback) }
    }

    // --- Scanning ---

    private fun startScan() {
        if (!discovering || scanCallback != null) return
        val scanner = adapter?.bluetoothLeScanner ?: return
        val now = SystemClock.elapsedRealtime()
        while (recentScanStarts.isNotEmpty() && now - recentScanStarts.first() > SCAN_LIMIT_WINDOW_MS) {
            recentScanStarts.removeFirst()
        }
        main.removeCallbacks(retryScan)
        if (recentScanStarts.size >= MAX_SCAN_STARTS_PER_WINDOW) {
            // Android silently returns no results to apps that start more than 5 scans in 30 seconds.
            main.postDelayed(retryScan, recentScanStarts.first() + SCAN_LIMIT_WINDOW_MS - now + 100L)
            return
        }

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (scanCallback === this) onSighting(result.device, result.rssi)
            }

            override fun onScanFailed(errorCode: Int) {
                if (scanCallback !== this || errorCode == SCAN_FAILED_ALREADY_STARTED) return
                scanCallback = null
                lastError = "Scan failed ($errorCode)"
                main.postDelayed(retryScan, RETRY_MS)
            }
        }
        scanCallback = callback
        recentScanStarts.addLast(now)
        attempt("scan") {
            scanner.startScan(
                listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(serviceUuid)).build()),
                ScanSettings.Builder()
                    .setScanMode(
                        when {
                            lowPower -> ScanSettings.SCAN_MODE_LOW_POWER
                            fastScanFinished -> ScanSettings.SCAN_MODE_BALANCED
                            else -> ScanSettings.SCAN_MODE_LOW_LATENCY
                        },
                    )
                    .build(),
                callback,
            )
        } ?: run { scanCallback = null }
        // Look hard at first, then save battery. Later restarts stop Android demoting a long scan.
        main.removeCallbacks(rescan)
        main.postDelayed(rescan, if (fastScanFinished) SCAN_REFRESH_MS else FAST_SCAN_MS)
    }

    private fun stopScan() {
        val callback = scanCallback ?: return
        scanCallback = null
        runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
    }

    private fun onSighting(device: BluetoothDevice, rssi: Int) {
        val address = device.address ?: return
        val now = SystemClock.elapsedRealtime()
        val sighting = sightings.getOrPut(address) { Sighting(device, rssi, lastReportedAtMs = 0L) }
        sighting.rssi = rssi
        val hello = addressBook.identityFor(address)
        if (hello != null) {
            if (now - sighting.lastReportedAtMs >= REPORT_INTERVAL_MS) {
                sighting.lastReportedAtMs = now
                reportPeer(hello, rssi)
            }
        } else if (addressBook.shouldProbe(address, now) && !isJobPending(address) && jobQueue.size < MAX_QUEUED_JOBS) {
            jobQueue.addLast(GattJob(device, dialPeerId = null))
            startNextJob()
        }
    }

    private fun reportPeer(hello: PeerHello, rssi: Int?) {
        if (hello.deviceId == localHello().deviceId) return
        listener?.onPeerDiscovered(
            DiscoveredPeer(
                peerId = hello.deviceId,
                displayName = hello.displayName,
                medium = medium,
                signalStrengthDbm = rssi?.takeIf { it in CoreLimits.MIN_RSSI_DBM..CoreLimits.MAX_RSSI_DBM },
                lastSeenEpochMs = System.currentTimeMillis(),
                isDirectNeighbor = true,
            ),
        )
    }

    // --- GATT client jobs, one at a time ---

    private fun isJobPending(address: String): Boolean =
        currentJob?.address == address || jobQueue.any { it.address == address }

    override fun openDirectLink(peerId: String, endpointHint: DirectEndpointHint?): Boolean {
        if (status != TransportStatus.ACTIVE) return false
        if (peerId in links) {
            main.post { if (peerId in links) announceLink(peerId) }
            return true
        }
        if (currentJob?.dialPeerId == peerId || jobQueue.any { it.dialPeerId == peerId }) return true
        val address = addressBook.addressFor(peerId) ?: return false
        val device = sightings[address]?.device ?: return false
        // Someone is waiting for this one, so it goes ahead of background lookups.
        jobQueue.addFirst(GattJob(device, dialPeerId = peerId))
        startNextJob()
        return true
    }

    private fun startNextJob() {
        if (status != TransportStatus.ACTIVE || currentJob != null) return
        val job = jobQueue.removeFirstOrNull() ?: return
        currentJob = job
        onLinkActivity()
        val timeout = Runnable { failJob(job, "timed out") }
        job.timeout = timeout
        main.postDelayed(timeout, JOB_TIMEOUT_MS)
        job.gatt = attempt("connect") {
            job.device.connectGatt(
                context,
                false,
                clientCallback(job),
                BluetoothDevice.TRANSPORT_LE,
                BluetoothDevice.PHY_LE_1M_MASK,
                main,
            )
        }
        if (job.gatt == null) failJob(job, "could not connect")
    }

    private fun releaseJob(job: GattJob) {
        job.timeout?.let(main::removeCallbacks)
        job.gatt?.let { gatt ->
            runCatching { gatt.disconnect() }
            runCatching { gatt.close() }
        }
        job.gatt = null
    }

    private fun finishJob(job: GattJob) {
        if (currentJob !== job) return
        releaseJob(job)
        currentJob = null
        main.postDelayed(runNextJob, JOB_GAP_MS)
    }

    private fun failJob(job: GattJob, reason: String) {
        if (currentJob !== job) return
        job.socket?.closeQuietly()
        finishJob(job)
        lastError = "Connection $reason"
        val peerId = job.dialPeerId
        when {
            peerId == null -> addressBook.onProbeFailed(
                job.address,
                // Jitter keeps two phones that collided from colliding again.
                SystemClock.elapsedRealtime() + Random.nextLong(PROBE_JITTER_MS),
            )

            peerId in links -> Unit
            job.attempt == 0 -> jobQueue.addFirst(GattJob(job.device, peerId, attempt = 1))
            else -> {
                // The phone has probably changed its address since; look it up again.
                addressBook.forget(job.address)
                listener?.onLinkDisconnected(peerId, medium, reason)
            }
        }
    }

    private fun clientCallback(job: GattJob) = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, result: Int, newState: Int) {
            if (currentJob !== job) return
            if (newState == BluetoothProfile.STATE_CONNECTED && result == BluetoothGatt.GATT_SUCCESS) {
                if (!gatt.discoverServices()) failJob(job, "could not look up services")
            } else if (job.socket == null) {
                failJob(job, "dropped ($result)")
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, result: Int) {
            if (currentJob !== job) return
            val characteristic = gatt.getService(serviceUuid)?.getCharacteristic(identityCharUuid)
            when {
                characteristic != null -> read(gatt, characteristic)
                !job.refreshedCache -> {
                    // Android may remember the service list of an older app version.
                    job.refreshedCache = true
                    runCatching { gatt.javaClass.getMethod("refresh").invoke(gatt) }
                    main.postDelayed({
                        if (currentJob === job && !gatt.discoverServices()) failJob(job, "could not look up services")
                    }, CACHE_REFRESH_DELAY_MS)
                }

                else -> failJob(job, "found an older CloseTalker version")
            }
        }

        private fun read(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (!gatt.readCharacteristic(characteristic)) failJob(job, "could not be read")
        }

        @Deprecated("Called by Android 12 and older")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, result: Int) {
            onRead(gatt, characteristic, characteristic.value ?: ByteArray(0), result)
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            result: Int,
        ) = onRead(gatt, characteristic, value, result)

        private fun onRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            result: Int,
        ) {
            if (currentJob !== job) return
            if (result != BluetoothGatt.GATT_SUCCESS) return failJob(job, "read failed ($result)")
            when (characteristic.uuid) {
                identityCharUuid -> {
                    val hello = PeerHello.decode(value) ?: return failJob(job, "sent an invalid identity")
                    addressBook.onIdentified(job.address, hello)
                    reportPeer(hello, sightings[job.address]?.rssi)
                    if (job.dialPeerId == null) return finishJob(job)
                    if (hello.deviceId != job.dialPeerId) return failJob(job, "reached someone else")
                    val psm = gatt.getService(serviceUuid)?.getCharacteristic(psmCharUuid)
                        ?: return failJob(job, "has no message channel")
                    read(gatt, psm)
                }

                psmCharUuid -> {
                    if (value.size < 2 || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                        return failJob(job, "has no message channel")
                    }
                    dialChannel(job, (value[0].toInt() and 0xFF) or ((value[1].toInt() and 0xFF) shl 8))
                }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun dialChannel(job: GattJob, psm: Int) {
        val socket = attempt("channel") { job.device.createInsecureL2capChannel(psm) }
            ?: return failJob(job, "could not open a channel")
        job.socket = socket
        thread(name = "ct-l2cap-dial", isDaemon = true) {
            val connected = runCatching { socket.connect() }.isSuccess
            main.post {
                when {
                    currentJob !== job -> socket.closeQuietly()
                    connected -> {
                        // The open channel keeps the radio link up once the lookup connection closes.
                        adoptSocket(socket, expectedPeerId = job.dialPeerId)
                        finishJob(job)
                    }

                    else -> failJob(job, "channel refused")
                }
            }
        }
    }

    // --- Message links ---

    private fun adoptSocket(socket: BluetoothSocket, expectedPeerId: String?) {
        if (status != TransportStatus.ACTIVE ||
            unidentifiedLinks.size >= MAX_UNIDENTIFIED_LINKS ||
            links.size >= MAX_LINKS
        ) {
            return socket.closeQuietly()
        }
        val link = Link(socket, expectedPeerId)
        unidentifiedLinks.add(link)
        link.open()
        main.postDelayed({ if (unidentifiedLinks.remove(link)) link.closeAndReport("no reply") }, HELLO_TIMEOUT_MS)
    }

    private fun onHello(link: Link, hello: PeerHello?) {
        if (!unidentifiedLinks.remove(link)) return
        val localId = localHello().deviceId
        if (hello == null || hello.deviceId == localId ||
            (link.expectedPeerId != null && link.expectedPeerId != hello.deviceId)
        ) {
            return link.closeAndReport("unexpected identity")
        }
        val peerId = hello.deviceId
        val now = SystemClock.elapsedRealtime()
        links[peerId]?.let { existing ->
            val replace = DuplicateLinkPolicy.shouldReplace(
                localDeviceId = localId,
                remoteDeviceId = peerId,
                newLinkDialedLocally = link.expectedPeerId != null,
                existingLinkAgeMs = now - existing.identifiedAtMs,
            )
            if (!replace) return link.close()
            links.remove(peerId)
            existing.close()
            listener?.onLinkDisconnected(peerId, medium, "replaced")
        }
        link.peerId = peerId
        link.identifiedAtMs = now
        links[peerId] = link
        jobQueue.removeAll { it.dialPeerId == peerId }
        reportPeer(hello, lastRssi(peerId))
        announceLink(peerId)
    }

    private fun announceLink(peerId: String) {
        listener?.onLinkConnected(peerId, medium, BlePhyMode.LE_1M, lastRssi(peerId))
    }

    private fun lastRssi(peerId: String): Int? = addressBook.addressFor(peerId)?.let { sightings[it]?.rssi }

    override fun closeDirectLink(peerId: String) {
        jobQueue.removeAll { it.dialPeerId == peerId }
        currentJob?.takeIf { it.dialPeerId == peerId }?.let { job ->
            job.socket?.closeQuietly()
            finishJob(job)
        }
        links.remove(peerId)?.close()
    }

    override fun sendOrderedFrame(frame: OrderedTransportFrame): Boolean {
        if (frame.hopCount != 1 || frame.maxHops != 1) return false
        return links[frame.recipientId]?.send(FrameCodec.encode(frame)) == true
    }

    /** Frames need numbering that only the transport coordinator keeps, so this path is closed. */
    override fun sendFrame(frame: TransportFrame): Boolean = false

    override fun currentLinkMetrics(peerId: String): LinkMetrics = LinkMetrics(
        peerId = peerId,
        medium = medium,
        blePhyMode = BlePhyMode.LE_1M,
        rssiDbm = lastRssi(peerId),
        connected = peerId in links,
    )

    /** One open channel. Reads and writes block, so each has its own thread. */
    private inner class Link(private val socket: BluetoothSocket, val expectedPeerId: String?) {
        var peerId: String? = null
        var identifiedAtMs = 0L

        private val outbound = LinkedBlockingQueue<ByteArray>(MAX_QUEUED_WRITES)

        // Stops a fast sender from filling the main thread's queue.
        private val inboundPermits = Semaphore(MAX_UNHANDLED_FRAMES)

        @Volatile private var closed = false

        fun open() {
            send(localHello().encode())
            thread(name = "ct-l2cap-write", isDaemon = true) {
                runCatching {
                    val output = socket.outputStream
                    while (!closed) {
                        val body = outbound.take()
                        if (closed) break
                        output.write(ByteBuffer.allocate(4 + body.size).putInt(body.size).put(body).array())
                        output.flush()
                    }
                }
                if (!closed) main.post { closeAndReport("write failed") }
            }
            thread(name = "ct-l2cap-read", isDaemon = true) {
                runCatching {
                    val input = DataInputStream(BufferedInputStream(socket.inputStream))
                    val hello = PeerHello.decode(readBlock(input, PeerHello.MAX_ENCODED_BYTES))
                    main.post { onHello(this, hello) }
                    while (!closed) {
                        val bytes = readBlock(input, MAX_WIRE_FRAME_BYTES)
                        val frame = runCatching { FrameCodec.decode(bytes) }.getOrNull() ?: continue
                        onLinkActivity()
                        inboundPermits.acquire()
                        main.post {
                            inboundPermits.release()
                            val sender = peerId
                            if (sender != null && links[sender] === this) listener?.onFrameReceived(sender, medium, frame)
                        }
                    }
                }
                if (!closed) main.post { closeAndReport("closed") }
            }
        }

        private fun readBlock(input: DataInputStream, maxBytes: Int): ByteArray {
            val length = input.readInt()
            require(length in 1..maxBytes) { "Invalid block length" }
            return ByteArray(length).also(input::readFully)
        }

        fun send(body: ByteArray): Boolean = !closed && outbound.offer(body)

        fun close() {
            closed = true
            inboundPermits.release()
            outbound.clear()
            outbound.offer(ByteArray(0))
            socket.closeQuietly()
        }

        fun closeAndReport(reason: String) {
            if (closed) return
            close()
            unidentifiedLinks.remove(this)
            val known = peerId
            if (known != null) {
                if (links[known] !== this) return
                links.remove(known)
                listener?.onLinkDisconnected(known, medium, reason)
            } else if (expectedPeerId != null && expectedPeerId !in links) {
                listener?.onLinkDisconnected(expectedPeerId, medium, reason)
            }
        }
    }

    private fun BluetoothSocket.closeQuietly() {
        runCatching { close() }
    }

    /** Bluetooth calls can throw when the user turns it off or removes permission at any moment. */
    private inline fun <T> attempt(what: String, block: () -> T): T? =
        runCatching(block).onFailure { lastError = "Bluetooth $what failed (${it.javaClass.simpleName})" }.getOrNull()

    private companion object {
        const val SCAN_LIMIT_WINDOW_MS = 30_000L
        const val MAX_SCAN_STARTS_PER_WINDOW = 4
        const val FAST_SCAN_MS = 60_000L
        const val SCAN_REFRESH_MS = 8 * 60_000L
        const val RETRY_MS = 5_000L
        const val REPORT_INTERVAL_MS = 1_000L
        const val JOB_TIMEOUT_MS = 12_000L
        const val JOB_GAP_MS = 200L
        const val CACHE_REFRESH_DELAY_MS = 500L
        const val PROBE_JITTER_MS = 1_500L
        const val HELLO_TIMEOUT_MS = 8_000L
        const val MAX_QUEUED_JOBS = 32
        const val MAX_QUEUED_WRITES = 128
        const val MAX_UNHANDLED_FRAMES = 64
        const val MAX_UNIDENTIFIED_LINKS = 4
        const val MAX_LINKS = 16
        const val MAX_WIRE_FRAME_BYTES = CloseTalkerProtocol.MAX_FRAME_PAYLOAD_BYTES + 1_024
    }
}
