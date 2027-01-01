import CoreBluetooth
import Foundation
import Shared

/// Native iOS CoreBluetooth [RadioDriver] supporting:
/// - BLE L2CAP Connection-Oriented Channels (`CBL2CAPChannel`) for high-throughput direct framing
/// - Automatic GATT characteristic write/notify fallback for maximum Android <-> iOS interoperability
/// - Duty-cycled scanning (`DispatchSourceTimer`) to avoid battery drain
/// - Strictly single-hop framed delivery using `Shared.FrameCodec`
final class IosCoreBluetoothDriver: NSObject, RadioDriver {

    let medium: RadioMedium = .bluetoothLe
    let priority: Int32 = RadioDriverCompanion.shared.PRIORITY_BLUETOOTH_LE
    let isHighPower: Bool = false

    private let serviceUUID = CBUUID(string: CloseTalkerProtocol.shared.BLE_SERVICE_UUID)
    private let dataCharUUID = CBUUID(string: CloseTalkerProtocol.shared.BLE_DATA_CHARACTERISTIC_UUID)
    private let psmCharUUID = CBUUID(string: CloseTalkerProtocol.shared.BLE_PSM_CHARACTERISTIC_UUID)

    private let queue = DispatchQueue(label: "com.closetalker.ios.ble", qos: .userInitiated)
    private var centralManager: CBCentralManager?
    private var peripheralManager: CBPeripheralManager?
    private var eventListener: RadioDriverListener?
    private var currentStatus: TransportStatus = .ready

    private var discoveredPeripherals: [String: CBPeripheral] = [:]
    private var connectedPeripherals: [String: CBPeripheral] = [:]
    private var dataCharacteristics: [String: CBCharacteristic] = [:]
    private var l2capChannels: [String: CBL2CAPChannel] = [:]
    private var peerRssi: [String: Int32] = [:]
    private var localL2capPsm: CBL2CAPPSM = 0
    private var dataMutableCharacteristic: CBMutableCharacteristic?
    private var psmMutableCharacteristic: CBMutableCharacteristic?
    private var subscribedCentrals: [String: CBCentral] = [:]

    private var dutyCycleTimer: DispatchSourceTimer?
    private var scanStopWorkItem: DispatchWorkItem?
    private var activeDiscoveryConfig: DiscoveryWindowConfig?

    var status: TransportStatus {
        currentStatus
    }

    func capability() -> TransportCapability {
        let auth = CBManager.authorization
        let permissionGranted = (auth == .allowedAlways)
        let radioEnabled = (centralManager?.state == .poweredOn) || (centralManager == nil && permissionGranted)
        let supported = (centralManager?.state != .unsupported)
        return TransportCapability(
            medium: .bluetoothLe,
            supportedByHardware: supported,
            permissionGranted: permissionGranted,
            radioEnabled: radioEnabled
        )
    }

    func driverCapability() -> DriverCapability {
        DriverCapability(
            transport: capability(),
            supportsBleCodedPhy: false,
            supportsBleExtendedAdvertising: false,
            supportsBleL2cap: true,
            supportsDirectSocket: true,
            activeBlePhyMode: .le1m
        )
    }

    func setEventListener(listener: RadioDriverListener?) {
        eventListener = listener
    }

    func start() -> Bool {
        if centralManager == nil {
            centralManager = CBCentralManager(
                delegate: self,
                queue: queue,
                options: [CBCentralManagerOptionShowPowerAlertKey: false]
            )
        }
        if peripheralManager == nil {
            peripheralManager = CBPeripheralManager(
                delegate: self,
                queue: queue,
                options: [CBPeripheralManagerOptionShowPowerAlertKey: false]
            )
        }
        currentStatus = .active
        return true
    }

    func stop() {
        stopDiscovery()
        queue.async { [weak self] in
            guard let self else { return }
            self.l2capChannels.values.forEach { channel in
                channel.inputStream.close()
                channel.outputStream.close()
            }
            self.l2capChannels.removeAll()
            self.connectedPeripherals.values.forEach { peripheral in
                self.centralManager?.cancelPeripheralConnection(peripheral)
            }
            self.connectedPeripherals.removeAll()
            self.dataCharacteristics.removeAll()
            if self.localL2capPsm != 0 {
                self.peripheralManager?.unpublishL2CAPChannel(self.localL2capPsm)
                self.localL2capPsm = 0
            }
            self.peripheralManager?.stopAdvertising()
        }
        currentStatus = .paused
    }

    func startDiscovery(config: DiscoveryWindowConfig) -> Bool {
        if currentStatus != .active && !start() {
            return false
        }
        activeDiscoveryConfig = config
        scheduleDutyCycledScan(config: config)
        queue.async { [weak self] in
            self?.startAdvertisingIfPoweredOn()
        }
        return true
    }

    func stopDiscovery() {
        dutyCycleTimer?.cancel()
        dutyCycleTimer = nil
        scanStopWorkItem?.cancel()
        scanStopWorkItem = nil
        queue.async { [weak self] in
            self?.centralManager?.stopScan()
            self?.peripheralManager?.stopAdvertising()
        }
    }

    func openDirectLink(peerId: String, endpointHint: DirectEndpointHint?) -> Bool {
        guard currentStatus == .active else { return false }
        guard let peripheral = discoveredPeripherals[peerId] else { return false }
        queue.async { [weak self] in
            guard let self else { return }
            peripheral.delegate = self
            self.centralManager?.connect(peripheral, options: nil)
        }
        return true
    }

    func closeDirectLink(peerId: String) {
        queue.async { [weak self] in
            guard let self else { return }
            if let channel = self.l2capChannels.removeValue(forKey: peerId) {
                channel.inputStream.close()
                channel.outputStream.close()
            }
            if let peripheral = self.connectedPeripherals.removeValue(forKey: peerId) {
                self.centralManager?.cancelPeripheralConnection(peripheral)
            }
            self.dataCharacteristics.removeValue(forKey: peerId)
        }
    }

    func sendOrderedFrame(frame: OrderedTransportFrame) -> Bool {
        guard currentStatus == .active, frame.hopCount == 1, frame.maxHops == 1 else {
            return false
        }
        let peerId = frame.recipientId

        // 1. Prefer BLE L2CAP channel stream when established
        if let channel = l2capChannels[peerId], let outStream = channel.outputStream {
            let framed = FrameCodec.shared.encodeLengthPrefixed(frame: frame).toData()
            let written = framed.withUnsafeBytes { rawBuf -> Int in
                guard let ptr = rawBuf.bindMemory(to: UInt8.self).baseAddress else { return -1 }
                return outStream.write(ptr, maxLength: framed.count)
            }
            if written == framed.count {
                return true
            }
        }

        // 2. Automatic GATT characteristic fallback (central write or peripheral notify)
        let encoded = FrameCodec.shared.encode(frame: frame).toData()
        if let peripheral = connectedPeripherals[peerId],
           let dataChar = dataCharacteristics[peerId] {
            peripheral.writeValue(encoded, for: dataChar, type: .withResponse)
            return true
        }
        if let central = subscribedCentrals[peerId],
           let dataChar = dataMutableCharacteristic,
           let pm = peripheralManager {
            return pm.updateValue(encoded, for: dataChar, onSubscribedCentrals: [central])
        }
        return false
    }

    func sendFrame(frame: TransportFrame) -> Bool {
        let ordered = OrderedTransportFrame(
            frameType: .data,
            sessionId: frame.sessionId,
            senderId: frame.senderId,
            recipientId: frame.recipientId,
            sequenceNumber: 0,
            payload: frame.payload,
            hopCount: 1,
            maxHops: frame.maxHops
        )
        return sendOrderedFrame(frame: ordered)
    }

    func currentLinkMetrics(peerId: String) -> LinkMetrics? {
        let connected = l2capChannels[peerId] != nil || connectedPeripherals[peerId] != nil
        let rssiValue: KotlinInt? = peerRssi[peerId].map { KotlinInt(int: $0) }
        return LinkMetrics(
            peerId: peerId,
            medium: .bluetoothLe,
            blePhyMode: .le1m,
            rssiDbm: rssiValue,
            connected: connected
        )
    }

    func localEndpointHint() -> String {
        localL2capPsm > 0 ? "l2cap:\(localL2capPsm)" : ""
    }

    // MARK: - Duty-Cycled Scanning & Advertising

    private func scheduleDutyCycledScan(config: DiscoveryWindowConfig) {
        dutyCycleTimer?.cancel()
        let timer = DispatchSource.makeTimerSource(queue: queue)
        let intervalMs = Int(config.scanIntervalMs)
        let windowMs = Int(config.scanWindowMs)
        timer.schedule(deadline: .now(), repeating: .milliseconds(intervalMs))
        timer.setEventHandler { [weak self] in
            guard let self, self.centralManager?.state == .poweredOn else { return }
            self.centralManager?.scanForPeripherals(
                withServices: [self.serviceUUID],
                options: [CBCentralManagerScanOptionAllowDuplicatesKey: false]
            )
            self.scanStopWorkItem?.cancel()
            let stopWork = DispatchWorkItem { [weak self] in
                self?.centralManager?.stopScan()
            }
            self.scanStopWorkItem = stopWork
            self.queue.asyncAfter(deadline: .now() + .milliseconds(windowMs), execute: stopWork)
        }
        dutyCycleTimer = timer
        timer.resume()
    }

    private func startAdvertisingIfPoweredOn() {
        guard let pm = peripheralManager, pm.state == .poweredOn else { return }
        if dataMutableCharacteristic == nil {
            let dataChar = CBMutableCharacteristic(
                type: dataCharUUID,
                properties: [.write, .notify],
                value: nil,
                permissions: [.writeable, .readable]
            )
            let psmChar = CBMutableCharacteristic(
                type: psmCharUUID,
                properties: [.read],
                value: nil,
                permissions: [.readable]
            )
            let service = CBMutableService(type: serviceUUID, primary: true)
            service.characteristics = [dataChar, psmChar]
            pm.add(service)
            dataMutableCharacteristic = dataChar
            psmMutableCharacteristic = psmChar
            pm.publishL2CAPChannel(withEncryption: false)
        }
        pm.startAdvertising([
            CBAdvertisementDataServiceUUIDsKey: [serviceUUID],
            CBAdvertisementDataLocalNameKey: "CloseTalker"
        ])
    }

    private func attachL2capChannel(peerId: String, channel: CBL2CAPChannel) {
        l2capChannels[peerId] = channel
        channel.inputStream.delegate = self
        channel.inputStream.schedule(in: .main, forMode: .default)
        channel.inputStream.open()
        channel.outputStream.open()
        let rssiValue: KotlinInt? = peerRssi[peerId].map { KotlinInt(int: $0) }
        eventListener?.onLinkConnected(
            peerId: peerId,
            medium: .bluetoothLe,
            blePhyMode: .le1m,
            rssiDbm: rssiValue
        )
    }
}

// MARK: - CBCentralManagerDelegate

extension IosCoreBluetoothDriver: CBCentralManagerDelegate {
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        if central.state == .poweredOn, let config = activeDiscoveryConfig {
            scheduleDutyCycledScan(config: config)
        }
    }

    func centralManager(
        _ central: CBCentralManager,
        didDiscover peripheral: CBPeripheral,
        advertisementData: [String: Any],
        rssi RSSI: NSNumber
    ) {
        let peerId = peripheral.identifier.uuidString
        discoveredPeripherals[peerId] = peripheral
        peerRssi[peerId] = RSSI.int32Value
        let name = peripheral.name ?? (advertisementData[CBAdvertisementDataLocalNameKey] as? String) ?? peerId
        let peer = DiscoveredPeer(
            peerId: peerId,
            displayName: name,
            medium: .bluetoothLe,
            signalStrengthDbm: KotlinInt(int: RSSI.int32Value),
            lastSeenEpochMs: Int64(Date().timeIntervalSince1970 * 1000),
            isDirectNeighbor: true
        )
        eventListener?.onPeerDiscovered(peer: peer)
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        let peerId = peripheral.identifier.uuidString
        connectedPeripherals[peerId] = peripheral
        peripheral.delegate = self
        peripheral.discoverServices([serviceUUID])
        peripheral.readRSSI()
    }

    func centralManager(
        _ central: CBCentralManager,
        didDisconnectPeripheral peripheral: CBPeripheral,
        error: Error?
    ) {
        let peerId = peripheral.identifier.uuidString
        connectedPeripherals.removeValue(forKey: peerId)
        dataCharacteristics.removeValue(forKey: peerId)
        l2capChannels.removeValue(forKey: peerId)
        eventListener?.onLinkDisconnected(
            peerId: peerId,
            medium: .bluetoothLe,
            reason: error?.localizedDescription ?? "ble_disconnected"
        )
    }
}

// MARK: - CBPeripheralDelegate

extension IosCoreBluetoothDriver: CBPeripheralDelegate {
    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard error == nil, let services = peripheral.services else { return }
        for service in services where service.uuid == serviceUUID {
            peripheral.discoverCharacteristics([dataCharUUID, psmCharUUID], for: service)
        }
    }

    func peripheral(
        _ peripheral: CBPeripheral,
        didDiscoverCharacteristicsFor service: CBService,
        error: Error?
    ) {
        guard error == nil, let chars = service.characteristics else { return }
        let peerId = peripheral.identifier.uuidString
        var foundPsmChar: CBCharacteristic?
        for char in chars {
            if char.uuid == dataCharUUID {
                dataCharacteristics[peerId] = char
                peripheral.setNotifyValue(true, for: char)
            } else if char.uuid == psmCharUUID {
                foundPsmChar = char
            }
        }
        if let psmChar = foundPsmChar {
            peripheral.readValue(for: psmChar)
        } else {
            let rssiValue: KotlinInt? = peerRssi[peerId].map { KotlinInt(int: $0) }
            eventListener?.onLinkConnected(peerId: peerId, medium: .bluetoothLe, blePhyMode: .le1m, rssiDbm: rssiValue)
        }
    }

    func peripheral(
        _ peripheral: CBPeripheral,
        didUpdateValueFor characteristic: CBCharacteristic,
        error: Error?
    ) {
        guard error == nil, let value = characteristic.value else { return }
        let peerId = peripheral.identifier.uuidString
        if characteristic.uuid == psmCharUUID && value.count >= 2 {
            let psm = CBL2CAPPSM(UInt16(value[0]) | (UInt16(value[1]) << 8))
            if psm > 0 {
                peripheral.openL2CAPChannel(psm)
                return
            }
            let rssiValue: KotlinInt? = peerRssi[peerId].map { KotlinInt(int: $0) }
            eventListener?.onLinkConnected(peerId: peerId, medium: .bluetoothLe, blePhyMode: .le1m, rssiDbm: rssiValue)
        } else if characteristic.uuid == dataCharUUID {
            if let frame = try? FrameCodec.shared.decode(bytes: value.toKotlinByteArray()) {
                eventListener?.onFrameReceived(peerId: peerId, medium: .bluetoothLe, frame: frame)
            }
        }
    }

    func peripheral(
        _ peripheral: CBPeripheral,
        didOpen channel: CBL2CAPChannel?,
        error: Error?
    ) {
        let peerId = peripheral.identifier.uuidString
        if let channel, error == nil {
            attachL2capChannel(peerId: peerId, channel: channel)
        } else {
            // Automatic GATT fallback if L2CAP channel open fails
            let rssiValue: KotlinInt? = peerRssi[peerId].map { KotlinInt(int: $0) }
            eventListener?.onLinkConnected(peerId: peerId, medium: .bluetoothLe, blePhyMode: .le1m, rssiDbm: rssiValue)
        }
    }

    func peripheral(_ peripheral: CBPeripheral, didReadRSSI RSSI: NSNumber, error: Error?) {
        guard error == nil else { return }
        let peerId = peripheral.identifier.uuidString
        peerRssi[peerId] = RSSI.int32Value
        eventListener?.onRssiUpdated(peerId: peerId, medium: .bluetoothLe, rssiDbm: RSSI.int32Value)
    }
}

// MARK: - CBPeripheralManagerDelegate

extension IosCoreBluetoothDriver: CBPeripheralManagerDelegate {
    func peripheralManagerDidUpdateState(_ peripheral: CBPeripheralManager) {
        if peripheral.state == .poweredOn && currentStatus == .active {
            startAdvertisingIfPoweredOn()
        }
    }

    func peripheralManager(
        _ peripheral: CBPeripheralManager,
        didPublishL2CAPChannel PSM: CBL2CAPPSM,
        error: Error?
    ) {
        if error == nil {
            localL2capPsm = PSM
        }
    }

    func peripheralManager(
        _ peripheral: CBPeripheralManager,
        didOpen channel: CBL2CAPChannel?,
        error: Error?
    ) {
        guard let channel, error == nil else { return }
        let peerId = channel.peer.identifier.uuidString
        attachL2capChannel(peerId: peerId, channel: channel)
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, didReceiveRead request: CBATTRequest) {
        if request.characteristic.uuid == psmCharUUID {
            let low = UInt8(localL2capPsm & 0xFF)
            let high = UInt8((localL2capPsm >> 8) & 0xFF)
            request.value = Data([low, high])
            peripheral.respond(to: request, withResult: .success)
        } else {
            peripheral.respond(to: request, withResult: .attributeNotFound)
        }
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, didReceiveWrite requests: [CBATTRequest]) {
        for req in requests {
            if req.characteristic.uuid == dataCharUUID, let data = req.value {
                let peerId = req.central.identifier.uuidString
                subscribedCentrals[peerId] = req.central
                if let frame = try? FrameCodec.shared.decode(bytes: data.toKotlinByteArray()) {
                    eventListener?.onFrameReceived(peerId: peerId, medium: .bluetoothLe, frame: frame)
                }
            }
            peripheral.respond(to: req, withResult: .success)
        }
    }
}

// MARK: - StreamDelegate (L2CAP inbound length-prefixed framing)

extension IosCoreBluetoothDriver: StreamDelegate {
    func stream(_ aStream: Stream, handle eventCode: Stream.Event) {
        guard eventCode == .hasBytesAvailable, let input = aStream as? InputStream else { return }
        guard let peerId = l2capChannels.first(where: { $0.value.inputStream === input })?.key else { return }

        var lenBuf = [UInt8](repeating: 0, count: 4)
        let lenRead = input.read(&lenBuf, maxLength: 4)
        guard lenRead == 4 else { return }
        let frameLen = Int(UInt32(lenBuf[0]) << 24 | UInt32(lenBuf[1]) << 16 | UInt32(lenBuf[2]) << 8 | UInt32(lenBuf[3]))
        guard frameLen > 0, frameLen <= Int(CloseTalkerProtocol.shared.MAX_FRAME_PAYLOAD_BYTES) + 1024 else { return }

        var body = [UInt8](repeating: 0, count: frameLen)
        var totalRead = 0
        while totalRead < frameLen {
            let n = input.read(&body[totalRead], maxLength: frameLen - totalRead)
            if n <= 0 { return }
            totalRead += n
        }
        let data = Data(body)
        if let frame = try? FrameCodec.shared.decode(bytes: data.toKotlinByteArray()) {
            eventListener?.onFrameReceived(peerId: peerId, medium: .bluetoothLe, frame: frame)
        }
    }
}

// MARK: - Data <-> KotlinByteArray Helpers

private extension Data {
    func toKotlinByteArray() -> KotlinByteArray {
        let array = KotlinByteArray(size: Int32(count))
        for (index, byte) in enumerated() {
            array.set(index: Int32(index), value: Int8(bitPattern: byte))
        }
        return array
    }
}

private extension KotlinByteArray {
    func toData() -> Data {
        var data = Data(count: Int(size))
        for index in 0..<Int(size) {
            data[index] = UInt8(bitPattern: get(index: Int32(index)))
        }
        return data
    }
}
