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
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import com.closetalker.android.RadioLifecycleObserver
import com.closetalker.core.discovery.DiscoveredPeer
import com.closetalker.core.discovery.RadioMedium
import com.closetalker.core.transport.BlePhyMode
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
import java.io.DataOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Pure policy helper for Android Bluetooth 5 LE Coded PHY and Extended Advertising selection,
 * cleanly testable in JVM unit tests without physical Bluetooth hardware.
 */
object AndroidBlePhyPolicy {
    data class PhySelection(
        val useExtendedAdvertising: Boolean,
        val primaryPhyMode: BlePhyMode,
        val fallbackTo1M: Boolean,
    )

    fun selectAdvertisingPolicy(
        sdkInt: Int,
        codedPhySupported: Boolean,
        extendedAdvertisingSupported: Boolean,
    ): PhySelection {
        val canUseCoded = sdkInt >= Build.VERSION_CODES.O && codedPhySupported && extendedAdvertisingSupported
        return if (canUseCoded) {
            PhySelection(
                useExtendedAdvertising = true,
                primaryPhyMode = BlePhyMode.LE_CODED_S8,
                fallbackTo1M = false,
            )
        } else {
            PhySelection(
                useExtendedAdvertising = false,
                primaryPhyMode = BlePhyMode.LE_1M,
                fallbackTo1M = true,
            )
        }
    }

    fun selectConnectionPhy(
        localCodedPhySupported: Boolean,
        remoteCodedPhySupported: Boolean,
    ): BlePhyMode = if (localCodedPhySupported && remoteCodedPhySupported) {
        BlePhyMode.LE_CODED_S8
    } else {
        BlePhyMode.LE_1M
    }
}

/**
 * Native Android Bluetooth Low Energy [RadioDriver] supporting:
 * - Bluetooth 5 LE Coded PHY and Extended Advertising for maximum direct range
 * - Automatic fallback to LE 1M PHY and legacy advertising for iOS and older Android devices
 * - L2CAP Connection-Oriented Channels (API 29+) with GATT characteristic fallback
 * - Duty-cycled scan windows to conserve battery during offline peer discovery
 * - Strictly single-hop framed delivery using [FrameCodec]
 */
class AndroidBleDriver(
    private val context: Context,
) : RadioDriver {

    override val medium: RadioMedium = RadioMedium.BLUETOOTH_LE
    override val priority: Int = RadioDriver.PRIORITY_BLUETOOTH_LE
    override val isHighPower: Boolean = false

    private val bluetoothManager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter

    private val serviceUuid: UUID = UUID.fromString(CloseTalkerProtocol.BLE_SERVICE_UUID)
    private val dataCharUuid: UUID = UUID.fromString(CloseTalkerProtocol.BLE_DATA_CHARACTERISTIC_UUID)
    private val psmCharUuid: UUID = UUID.fromString(CloseTalkerProtocol.BLE_PSM_CHARACTERISTIC_UUID)

    private var currentStatus: TransportStatus = TransportStatus.READY
    private var eventListener: RadioDriverListener? = null
    private var activePhyMode: BlePhyMode = BlePhyMode.LE_1M

    private val discoveredDevices = ConcurrentHashMap<String, BluetoothDevice>()
    private val activeGattClients = ConcurrentHashMap<String, BluetoothGatt>()
    private val activeL2capSockets = ConcurrentHashMap<String, BluetoothSocket>()
    private val peerRssiMap = ConcurrentHashMap<String, Int>()
    private val peerPhyMap = ConcurrentHashMap<String, BlePhyMode>()

    private var gattServer: BluetoothGattServer? = null
    private var l2capServerSocket: BluetoothServerSocket? = null
    private var localL2capPsm: Int = 0
    private var activeAdvertisingSet: AdvertisingSet? = null
    private var activeAdvertisingSetCallback: AdvertisingSetCallback? = null
    private var activeLegacyAdvertiseCallback: AdvertiseCallback? = null
    private var activeScanCallback: ScanCallback? = null

    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    private val ioExecutor = Executors.newCachedThreadPool()
    private var dutyCycleTask: ScheduledFuture<*>? = null
    private var scanStopTask: ScheduledFuture<*>? = null

    override val status: TransportStatus
        get() = currentStatus

    override fun capability(): TransportCapability {
        val hasHardware = context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
        val hasPerms = RadioLifecycleObserver.hasPermissions(context, RadioMedium.BLUETOOTH_LE)
        val enabled = bluetoothAdapter?.isEnabled == true
        return TransportCapability(
            medium = RadioMedium.BLUETOOTH_LE,
            supportedByHardware = hasHardware,
            permissionGranted = hasPerms,
            radioEnabled = enabled,
        )
    }

    override fun driverCapability(): DriverCapability {
        val cap = capability()
        val adapter = bluetoothAdapter
        val codedSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            adapter?.isLeCodedPhySupported == true
        val extAdvSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            adapter?.isLeExtendedAdvertisingSupported == true
        val l2capSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && cap.supportedByHardware
        val policy = AndroidBlePhyPolicy.selectAdvertisingPolicy(
            sdkInt = Build.VERSION.SDK_INT,
            codedPhySupported = codedSupported,
            extendedAdvertisingSupported = extAdvSupported,
        )
        return DriverCapability(
            transport = cap,
            supportsBleCodedPhy = codedSupported,
            supportsBleExtendedAdvertising = extAdvSupported,
            supportsBleL2cap = l2capSupported,
            supportsDirectSocket = l2capSupported,
            activeBlePhyMode = if (currentStatus == TransportStatus.ACTIVE) activePhyMode else policy.primaryPhyMode,
        )
    }

    override fun setEventListener(listener: RadioDriverListener?) {
        eventListener = listener
    }

    @SuppressLint("MissingPermission")
    override fun start(): Boolean {
        val cap = capability()
        if (!cap.isReady) {
            currentStatus = TransportStatus.READY
            return false
        }
        startL2capListenerIfSupported()
        startGattServer()
        currentStatus = TransportStatus.ACTIVE
        return true
    }

    @SuppressLint("MissingPermission")
    override fun stop() {
        stopDiscovery()
        activeL2capSockets.values.forEach { runCatching { it.close() } }
        activeL2capSockets.clear()
        activeGattClients.values.forEach { runCatching { it.close() } }
        activeGattClients.clear()
        runCatching { l2capServerSocket?.close() }
        l2capServerSocket = null
        runCatching { gattServer?.close() }
        gattServer = null
        currentStatus = TransportStatus.PAUSED
    }

    @SuppressLint("MissingPermission")
    override fun startDiscovery(config: DiscoveryWindowConfig): Boolean {
        if (currentStatus != TransportStatus.ACTIVE && !start()) {
            return false
        }
        startAdvertising()
        scheduleDutyCycledScan(config)
        return true
    }

    @SuppressLint("MissingPermission")
    override fun stopDiscovery() {
        dutyCycleTask?.cancel(false)
        dutyCycleTask = null
        scanStopTask?.cancel(false)
        scanStopTask = null
        stopSingleScanWindow()
        stopAdvertising()
    }

    @SuppressLint("MissingPermission")
    override fun openDirectLink(peerId: String, endpointHint: DirectEndpointHint?): Boolean {
        if (currentStatus != TransportStatus.ACTIVE) return false
        val device = discoveredDevices[peerId] ?: return false
        val cap = driverCapability()
        val phyMask = if (cap.supportsBleCodedPhy) {
            BluetoothDevice.PHY_LE_CODED_MASK or BluetoothDevice.PHY_LE_1M_MASK
        } else {
            BluetoothDevice.PHY_LE_1M_MASK
        }

        val callback = createGattClientCallback(peerId)
        val gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE, phyMask)
        } else {
            device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        } ?: return false

        activeGattClients[peerId] = gatt
        return true
    }

    @SuppressLint("MissingPermission")
    override fun closeDirectLink(peerId: String) {
        activeL2capSockets.remove(peerId)?.let { runCatching { it.close() } }
        activeGattClients.remove(peerId)?.let { gatt ->
            runCatching { gatt.disconnect() }
            runCatching { gatt.close() }
        }
    }

    @SuppressLint("MissingPermission")
    override fun sendOrderedFrame(frame: OrderedTransportFrame): Boolean {
        if (currentStatus != TransportStatus.ACTIVE || frame.hopCount != 1 || frame.maxHops != 1) {
            return false
        }
        val peerId = frame.recipientId

        // Prefer L2CAP CoC stream when established; fall back to GATT characteristic write.
        val l2capSocket = activeL2capSockets[peerId]
        if (l2capSocket != null && l2capSocket.isConnected) {
            return runCatching {
                val wireBytes = FrameCodec.encodeLengthPrefixed(frame)
                l2capSocket.outputStream.write(wireBytes)
                l2capSocket.outputStream.flush()
                true
            }.getOrDefault(false)
        }

        val gatt = activeGattClients[peerId] ?: return false
        val service = gatt.getService(serviceUuid) ?: return false
        val dataChar = service.getCharacteristic(dataCharUuid) ?: return false
        val encoded = FrameCodec.encode(frame)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(
                dataChar,
                encoded,
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
            ) == android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            dataChar.value = encoded
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(dataChar)
        }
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

    override fun currentLinkMetrics(peerId: String): LinkMetrics? {
        val connected = activeL2capSockets[peerId]?.isConnected == true || activeGattClients.containsKey(peerId)
        return LinkMetrics(
            peerId = peerId,
            medium = RadioMedium.BLUETOOTH_LE,
            blePhyMode = peerPhyMap[peerId] ?: activePhyMode,
            rssiDbm = peerRssiMap[peerId],
            connected = connected,
        )
    }

    // --- Advertising & Duty-Cycled Scanning ---

    @SuppressLint("MissingPermission")
    private fun startAdvertising() {
        val advertiser = bluetoothAdapter?.bluetoothLeAdvertiser ?: return
        val cap = driverCapability()
        val policy = AndroidBlePhyPolicy.selectAdvertisingPolicy(
            sdkInt = Build.VERSION.SDK_INT,
            codedPhySupported = cap.supportsBleCodedPhy,
            extendedAdvertisingSupported = cap.supportsBleExtendedAdvertising,
        )
        val advertiseData = AdvertiseData.Builder()
            .addServiceUuid(ParcelUuid(serviceUuid))
            .setIncludeDeviceName(false)
            .build()

        if (policy.useExtendedAdvertising && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val params = AdvertisingSetParameters.Builder()
                .setLegacyMode(false)
                .setConnectable(true)
                .setInterval(AdvertisingSetParameters.INTERVAL_MEDIUM)
                .setTxPowerLevel(AdvertisingSetParameters.TX_POWER_HIGH)
                .setPrimaryPhy(BluetoothDevice.PHY_LE_CODED)
                .setSecondaryPhy(BluetoothDevice.PHY_LE_CODED)
                .build()

            val callback = object : AdvertisingSetCallback() {
                override fun onAdvertisingSetStarted(
                    advertisingSet: AdvertisingSet?,
                    txPower: Int,
                    status: Int,
                ) {
                    if (status == ADVERTISE_SUCCESS) {
                        activeAdvertisingSet = advertisingSet
                        activePhyMode = BlePhyMode.LE_CODED_S8
                    } else {
                        // Automatic fallback to LE 1M legacy advertising for compatibility
                        startLegacy1MAdvertising(advertiseData)
                    }
                }
            }
            activeAdvertisingSetCallback = callback
            advertiser.startAdvertisingSet(params, advertiseData, null, null, null, callback)
        } else {
            startLegacy1MAdvertising(advertiseData)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLegacy1MAdvertising(advertiseData: AdvertiseData) {
        val advertiser = bluetoothAdapter?.bluetoothLeAdvertiser ?: return
        activePhyMode = BlePhyMode.LE_1M
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .build()
        val callback = object : AdvertiseCallback() {}
        activeLegacyAdvertiseCallback = callback
        advertiser.startAdvertising(settings, advertiseData, callback)
    }

    @SuppressLint("MissingPermission")
    private fun stopAdvertising() {
        val advertiser = bluetoothAdapter?.bluetoothLeAdvertiser ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            activeAdvertisingSetCallback?.let { runCatching { advertiser.stopAdvertisingSet(it) } }
            activeAdvertisingSetCallback = null
            activeAdvertisingSet = null
        }
        activeLegacyAdvertiseCallback?.let { runCatching { advertiser.stopAdvertising(it) } }
        activeLegacyAdvertiseCallback = null
    }

    private fun scheduleDutyCycledScan(config: DiscoveryWindowConfig) {
        dutyCycleTask?.cancel(false)
        dutyCycleTask = scheduler.scheduleAtFixedRate(
            {
                startSingleScanWindow()
                scanStopTask?.cancel(false)
                scanStopTask = scheduler.schedule(
                    { stopSingleScanWindow() },
                    config.scanWindowMs,
                    TimeUnit.MILLISECONDS,
                )
            },
            0L,
            config.scanIntervalMs,
            TimeUnit.MILLISECONDS,
        )
    }

    @SuppressLint("MissingPermission")
    private fun startSingleScanWindow() {
        val scanner = bluetoothAdapter?.bluetoothLeScanner ?: return
        if (activeScanCallback != null) return
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(serviceUuid))
            .build()
        val settingsBuilder = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_BALANCED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            settingsBuilder.setLegacy(false)
            settingsBuilder.setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED)
        }
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val peerId = device.address ?: return
                discoveredDevices[peerId] = device
                peerRssiMap[peerId] = result.rssi
                val name = runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: peerId
                eventListener?.onPeerDiscovered(
                    DiscoveredPeer(
                        peerId = peerId,
                        displayName = name,
                        medium = RadioMedium.BLUETOOTH_LE,
                        signalStrengthDbm = result.rssi,
                        lastSeenEpochMs = System.currentTimeMillis(),
                        isDirectNeighbor = true,
                    ),
                )
            }
        }
        activeScanCallback = callback
        runCatching { scanner.startScan(listOf(filter), settingsBuilder.build(), callback) }
    }

    @SuppressLint("MissingPermission")
    private fun stopSingleScanWindow() {
        val scanner = bluetoothAdapter?.bluetoothLeScanner ?: return
        val callback = activeScanCallback ?: return
        activeScanCallback = null
        runCatching { scanner.stopScan(callback) }
    }

    // --- GATT & L2CAP CoC ---

    @SuppressLint("MissingPermission")
    private fun startL2capListenerIfSupported() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val adapter = bluetoothAdapter ?: return
        runCatching {
            val server = adapter.listenUsingInsecureL2capChannel()
            l2capServerSocket = server
            localL2capPsm = server.psm
            ioExecutor.execute {
                while (currentStatus == TransportStatus.ACTIVE) {
                    val socket = runCatching { server.accept() }.getOrNull() ?: break
                    val peerId = socket.remoteDevice?.address ?: continue
                    activeL2capSockets[peerId] = socket
                    eventListener?.onLinkConnected(peerId, RadioMedium.BLUETOOTH_LE, activePhyMode, peerRssiMap[peerId])
                    readL2capLoop(peerId, socket)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startGattServer() {
        val manager = bluetoothManager ?: return
        val callback = object : BluetoothGattServerCallback() {
            override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
                val peerId = device.address ?: return
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    discoveredDevices[peerId] = device
                    eventListener?.onLinkConnected(peerId, RadioMedium.BLUETOOTH_LE, activePhyMode, peerRssiMap[peerId])
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    eventListener?.onLinkDisconnected(peerId, RadioMedium.BLUETOOTH_LE, "gatt_disconnected")
                }
            }

            override fun onCharacteristicReadRequest(
                device: BluetoothDevice,
                requestId: Int,
                offset: Int,
                characteristic: BluetoothGattCharacteristic,
            ) {
                if (characteristic.uuid == psmCharUuid) {
                    val psmBytes = byteArrayOf(
                        (localL2capPsm and 0xFF).toByte(),
                        ((localL2capPsm ushr 8) and 0xFF).toByte(),
                    )
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, psmBytes)
                }
            }

            override fun onCharacteristicWriteRequest(
                device: BluetoothDevice,
                requestId: Int,
                characteristic: BluetoothGattCharacteristic,
                preparedWrite: Boolean,
                responseNeeded: Boolean,
                offset: Int,
                value: ByteArray?,
            ) {
                if (characteristic.uuid == dataCharUuid && value != null) {
                    runCatching { FrameCodec.decode(value) }.onSuccess { frame ->
                        eventListener?.onFrameReceived(device.address, RadioMedium.BLUETOOTH_LE, frame)
                    }
                }
                if (responseNeeded) {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
                }
            }
        }

        val server = manager.openGattServer(context, callback) ?: return
        val service = BluetoothGattService(serviceUuid, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val dataChar = BluetoothGattCharacteristic(
            dataCharUuid,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_WRITE,
        )
        val psmChar = BluetoothGattCharacteristic(
            psmCharUuid,
            BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ,
        )
        service.addCharacteristic(dataChar)
        service.addCharacteristic(psmChar)
        server.addService(service)
        gattServer = server
    }

    @SuppressLint("MissingPermission")
    private fun createGattClientCallback(peerId: String): BluetoothGattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && driverCapability().supportsBleCodedPhy) {
                    gatt.setPreferredPhy(
                        BluetoothDevice.PHY_LE_CODED_MASK,
                        BluetoothDevice.PHY_LE_CODED_MASK,
                        BluetoothDevice.PHY_OPTION_S8,
                    )
                }
                gatt.discoverServices()
                gatt.readRemoteRssi()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                activeGattClients.remove(peerId)
                eventListener?.onLinkDisconnected(peerId, RadioMedium.BLUETOOTH_LE, "ble_disconnected")
            }
        }

        override fun onPhyUpdate(gatt: BluetoothGatt, txPhy: Int, rxPhy: Int, status: Int) {
            val phy = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                status == BluetoothGatt.GATT_SUCCESS &&
                txPhy == BluetoothDevice.PHY_LE_CODED &&
                rxPhy == BluetoothDevice.PHY_LE_CODED
            ) {
                BlePhyMode.LE_CODED_S8
            } else {
                BlePhyMode.LE_1M
            }
            peerPhyMap[peerId] = phy
            activePhyMode = phy
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) return
            val service = gatt.getService(serviceUuid) ?: return
            val psmChar = service.getCharacteristic(psmCharUuid)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && psmChar != null) {
                gatt.readCharacteristic(psmChar)
            } else {
                eventListener?.onLinkConnected(peerId, RadioMedium.BLUETOOTH_LE, peerPhyMap[peerId] ?: BlePhyMode.LE_1M, peerRssiMap[peerId])
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            @Suppress("DEPRECATION")
            handlePsmRead(gatt, characteristic, characteristic.value, status)
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            handlePsmRead(gatt, characteristic, value, status)
        }

        override fun onReadRemoteRssi(gatt: BluetoothGatt, rssi: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                peerRssiMap[peerId] = rssi
                eventListener?.onRssiUpdated(peerId, RadioMedium.BLUETOOTH_LE, rssi)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun handlePsmRead(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray?,
        status: Int,
    ) {
        val peerId = gatt.device?.address ?: return
        if (characteristic.uuid == psmCharUuid &&
            status == BluetoothGatt.GATT_SUCCESS &&
            value != null &&
            value.size >= 2 &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        ) {
            val psm = (value[0].toInt() and 0xFF) or ((value[1].toInt() and 0xFF) shl 8)
            if (psm > 0) {
                ioExecutor.execute {
                    val connectedL2cap = runCatching {
                        val socket = gatt.device.createInsecureL2capChannel(psm)
                        socket.connect()
                        activeL2capSockets[peerId] = socket
                        eventListener?.onLinkConnected(peerId, RadioMedium.BLUETOOTH_LE, peerPhyMap[peerId] ?: BlePhyMode.LE_1M, peerRssiMap[peerId])
                        readL2capLoop(peerId, socket)
                        true
                    }.getOrDefault(false)
                    if (!connectedL2cap) {
                        // Automatic GATT fallback when L2CAP channel fails
                        eventListener?.onLinkConnected(peerId, RadioMedium.BLUETOOTH_LE, peerPhyMap[peerId] ?: BlePhyMode.LE_1M, peerRssiMap[peerId])
                    }
                }
                return
            }
        }
        eventListener?.onLinkConnected(peerId, RadioMedium.BLUETOOTH_LE, peerPhyMap[peerId] ?: BlePhyMode.LE_1M, peerRssiMap[peerId])
    }

    private fun readL2capLoop(peerId: String, socket: BluetoothSocket) {
        try {
            val input = DataInputStream(socket.inputStream)
            while (socket.isConnected && currentStatus == TransportStatus.ACTIVE) {
                val frameLen = input.readInt()
                if (frameLen <= 0 || frameLen > CloseTalkerProtocol.MAX_FRAME_PAYLOAD_BYTES + 1024) {
                    break
                }
                val buf = ByteArray(frameLen)
                input.readFully(buf)
                runCatching { FrameCodec.decode(buf) }.onSuccess { frame ->
                    eventListener?.onFrameReceived(peerId, RadioMedium.BLUETOOTH_LE, frame)
                }
            }
        } catch (_: IOException) {
            // Link closed or lost
        } finally {
            activeL2capSockets.remove(peerId)
            runCatching { socket.close() }
            eventListener?.onLinkDisconnected(peerId, RadioMedium.BLUETOOTH_LE, "l2cap_closed")
        }
    }
}
