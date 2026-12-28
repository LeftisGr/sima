import CoreBluetooth
import Foundation
import SimaCore

/// Bluetooth for iPhone, wire-compatible with BleTransport.kt: the central subscribes to TX, then writes frames to
/// RX with response; the peripheral starts its session when a central subscribes.
///
/// What iOS changes (docs/PLATFORM_LIMITATIONS.md):
/// - An iPhone cannot send the beacon. It advertises the service id and a short name, which is how Android tells it
///   is an iPhone and calls it on a timer. In the background iOS drops the name and moves the service id to an area
///   only other iPhones read, so Android finds a backgrounded iPhone only if the iPhone finds it first.
/// - An iPhone reads Android beacons (service data): it calls an Android phone only when there is news.
/// - Everything runs on the main queue, where RelayNode lives.
final class BleTransport: NSObject {
    static let service = CBUUID(string: "51a40001-9d3c-4b7e-8f62-5349f0a1c7e4")
    static let rx = CBUUID(string: "51a40002-9d3c-4b7e-8f62-5349f0a1c7e4")
    static let tx = CBUUID(string: "51a40003-9d3c-4b7e-8f62-5349f0a1c7e4")
    private static let maxLinks = 4

    private let node: RelayNode
    private let clock: () -> Int64
    private var central: CBCentralManager?
    private var peripheral: CBPeripheralManager?
    private var txCharacteristic: CBMutableCharacteristic?
    private let book = NeighbourBook()
    private var running = false

    private final class Outgoing {
        let peripheral: CBPeripheral
        var session: SyncSession?
        var rx: CBCharacteristic?
        var writes: [Data] = []
        var writing = false
        let started = Date()
        init(_ p: CBPeripheral) { peripheral = p }
    }

    /// Phones we called.
    private var outgoing: [UUID: Outgoing] = [:]
    /// Phones that called us.
    private var incoming: [UUID: SyncSession] = [:]
    private var pendingNotifications: [(CBCentral, Data)] = []
    private var watchdog: Timer?

    var onState: (RadioState) -> Void = { _ in }
    var onEvent: () -> Void = {}
    var onSighting: (UInt32, Int) -> Void = { _, _ in }
    var findable: () -> UInt32? = { nil }

    init(node: RelayNode, clock: @escaping () -> Int64) {
        self.node = node
        self.clock = clock
        super.init()
    }

    private var nowMs: Int64 { Int64(Date().timeIntervalSince1970 * 1000) }
    var nearby: Int { book.nearby(now: nowMs) }

    func start() {
        guard !running else { return }
        running = true
        // Restore identifiers let iOS relaunch the app for Bluetooth events after it was closed by the system.
        if central == nil {
            central = CBCentralManager(delegate: self, queue: .main, options: [CBCentralManagerOptionRestoreIdentifierKey: "sima.central"])
            peripheral = CBPeripheralManager(delegate: self, queue: .main, options: [CBPeripheralManagerOptionRestoreIdentifierKey: "sima.peripheral"])
        } else {
            scan()
            advertise()
        }
        watchdog = Timer.scheduledTimer(withTimeInterval: 10, repeats: true) { [weak self] _ in self?.check() }
    }

    func stop() {
        running = false
        watchdog?.invalidate()
        central?.stopScan()
        outgoing.values.forEach { central?.cancelPeripheralConnection($0.peripheral) }
        outgoing = [:]
        incoming = [:]
        peripheral?.stopAdvertising()
    }

    /// Something new to share: push it on every open link.
    func kick() {
        outgoing.values.forEach { $0.session?.pushNew() }
        incoming.values.forEach { $0.pushNew() }
    }

    private func scan() {
        guard running, let c = central, c.state == .poweredOn else { return }
        // Duplicates are needed to see a beacon change and to follow signal strength; iOS ignores this in the
        // background, where each phone is reported once until it disappears.
        c.scanForPeripherals(withServices: [Self.service], options: [CBCentralManagerScanOptionAllowDuplicatesKey: true])
    }

    private func advertise() {
        guard running, let m = peripheral, m.state == .poweredOn, txCharacteristic != nil, !m.isAdvertising else { return }
        m.startAdvertising([CBAdvertisementDataServiceUUIDsKey: [Self.service], CBAdvertisementDataLocalNameKey: "SIMA"])
    }

    /// Links that hang (a phone walked away mid-exchange) are closed so that they do not block new ones.
    private func check() {
        for (id, link) in outgoing where Date().timeIntervalSince(link.started) > 45 {
            book.failed(id.uuidString)
            central?.cancelPeripheralConnection(link.peripheral)
            outgoing[id] = nil
        }
        book.forget(olderThan: 600_000, now: nowMs)
        onEvent()
    }

    private func report() {
        guard let c = central else { return }
        switch c.state {
        case .poweredOn: onState(.on)
        case .poweredOff: onState(.off)
        case .unauthorized: onState(.unauthorized)
        case .unsupported: onState(.unsupported)
        default: onState(.starting)
        }
    }
}

extension BleTransport: CBCentralManagerDelegate, CBPeripheralDelegate {
    func centralManagerDidUpdateState(_ c: CBCentralManager) {
        report()
        if c.state == .poweredOn { scan() } else { outgoing = [:] }
    }

    func centralManager(_ c: CBCentralManager, willRestoreState dict: [String: Any]) {
        // Links from before the relaunch cannot be resumed mid-session: start them again.
        (dict[CBCentralManagerRestoredStatePeripheralsKey] as? [CBPeripheral])?.forEach { c.cancelPeripheralConnection($0) }
    }

    func centralManager(_ c: CBCentralManager, didDiscover p: CBPeripheral, advertisementData: [String: Any], rssi: NSNumber) {
        guard running else { return }
        let serviceData = advertisementData[CBAdvertisementDataServiceDataKey] as? [CBUUID: Data]
        let beacon = Beacon.decode(serviceData?[Self.service].map { [UInt8]($0) })
        let key = p.identifier.uuidString
        if let sos = beacon?.sos, rssi.intValue < 0 { onSighting(sos, rssi.intValue) }
        book.heard(key, beacon: beacon, now: nowMs)
        onEvent()
        guard outgoing[p.identifier] == nil, outgoing.count < Self.maxLinks,
              book.shouldCall(key, myDigest: node.digest(clock()), now: nowMs) else { return }
        book.calling(key, now: nowMs)
        outgoing[p.identifier] = Outgoing(p)
        p.delegate = self
        c.connect(p)
    }

    func centralManager(_ c: CBCentralManager, didConnect p: CBPeripheral) { p.discoverServices([Self.service]) }

    func centralManager(_ c: CBCentralManager, didFailToConnect p: CBPeripheral, error: Error?) {
        book.failed(p.identifier.uuidString)
        outgoing[p.identifier] = nil
    }

    func centralManager(_ c: CBCentralManager, didDisconnectPeripheral p: CBPeripheral, error: Error?) {
        if let link = outgoing[p.identifier], let s = link.session, s.finished {
            book.synced(p.identifier.uuidString, myDigest: node.digest(clock()), now: nowMs)
        }
        outgoing[p.identifier] = nil
        onEvent()
    }

    func peripheral(_ p: CBPeripheral, didDiscoverServices error: Error?) {
        guard let s = p.services?.first(where: { $0.uuid == Self.service }) else { return drop(p) }
        p.discoverCharacteristics([Self.rx, Self.tx], for: s)
    }

    func peripheral(_ p: CBPeripheral, didDiscoverCharacteristicsFor s: CBService, error: Error?) {
        guard let link = outgoing[p.identifier],
              let rx = s.characteristics?.first(where: { $0.uuid == Self.rx }),
              let tx = s.characteristics?.first(where: { $0.uuid == Self.tx }) else { return drop(p) }
        link.rx = rx
        link.session = SyncSession(node: node, link: "ble:" + p.identifier.uuidString, clock: clock) { [weak self, weak link] bytes in
            guard let self, let link else { return }
            let room = max(20, p.maximumWriteValueLength(for: .withResponse))
            stride(from: 0, to: bytes.count, by: room).forEach { link.writes.append(Data(bytes[$0..<min($0 + room, bytes.count)])) }
            self.write(link)
        }
        p.setNotifyValue(true, for: tx)
    }

    /// One write with response at a time, in order: the frames of a session must arrive as they were sent.
    private func write(_ link: Outgoing) {
        guard !link.writing, let rx = link.rx, !link.writes.isEmpty else { return }
        link.writing = true
        link.peripheral.writeValue(link.writes.removeFirst(), for: rx, type: .withResponse)
    }

    func peripheral(_ p: CBPeripheral, didWriteValueFor c: CBCharacteristic, error: Error?) {
        guard let link = outgoing[p.identifier] else { return }
        link.writing = false
        if error != nil { return drop(p) }
        write(link)
        closeIfDone(link)
    }

    func peripheral(_ p: CBPeripheral, didUpdateNotificationStateFor c: CBCharacteristic, error: Error?) {
        if error == nil { outgoing[p.identifier]?.session?.start() } else { drop(p) }
    }

    func peripheral(_ p: CBPeripheral, didUpdateValueFor c: CBCharacteristic, error: Error?) {
        guard let value = c.value, let link = outgoing[p.identifier], let session = link.session else { return }
        session.onBytes([UInt8](value))
        if session.failed { return drop(p) }
        closeIfDone(link)
        onEvent()
    }

    private func closeIfDone(_ link: Outgoing) {
        guard let s = link.session, s.finished, link.writes.isEmpty, !link.writing else { return }
        book.synced(link.peripheral.identifier.uuidString, myDigest: node.digest(clock()), now: nowMs)
        central?.cancelPeripheralConnection(link.peripheral)
    }

    private func drop(_ p: CBPeripheral) {
        book.failed(p.identifier.uuidString)
        central?.cancelPeripheralConnection(p)
        outgoing[p.identifier] = nil
    }
}

extension BleTransport: CBPeripheralManagerDelegate {
    func peripheralManagerDidUpdateState(_ m: CBPeripheralManager) {
        guard m.state == .poweredOn else { txCharacteristic = nil; return }
        guard txCharacteristic == nil else { return advertise() }
        let rx = CBMutableCharacteristic(type: Self.rx, properties: [.write], value: nil, permissions: [.writeable])
        let tx = CBMutableCharacteristic(type: Self.tx, properties: [.notify], value: nil, permissions: [.readable])
        let service = CBMutableService(type: Self.service, primary: true)
        service.characteristics = [rx, tx]
        txCharacteristic = tx
        m.removeAllServices()
        m.add(service)
    }

    func peripheralManager(_ m: CBPeripheralManager, didAdd service: CBService, error: Error?) {
        if error == nil { advertise() } else { txCharacteristic = nil }
    }

    func peripheralManager(_ m: CBPeripheralManager, willRestoreState dict: [String: Any]) {
        if let services = dict[CBPeripheralManagerRestoredStateServicesKey] as? [CBMutableService],
           let tx = services.first(where: { $0.uuid == Self.service })?.characteristics?
               .first(where: { $0.uuid == Self.tx }) as? CBMutableCharacteristic {
            txCharacteristic = tx
        }
    }

    func peripheralManager(_ m: CBPeripheralManager, central: CBCentral, didSubscribeTo c: CBCharacteristic) {
        guard running else { return }
        let session = SyncSession(node: node, link: "ble:" + central.identifier.uuidString, clock: clock) { [weak self] bytes in
            let room = max(20, central.maximumUpdateValueLength)
            stride(from: 0, to: bytes.count, by: room).forEach { self?.notify(central, Data(bytes[$0..<min($0 + room, bytes.count)])) }
        }
        incoming[central.identifier] = session
        book.heard(central.identifier.uuidString, beacon: nil, now: nowMs)
        session.start()
        onEvent()
    }

    func peripheralManager(_ m: CBPeripheralManager, central: CBCentral, didUnsubscribeFrom c: CBCharacteristic) {
        incoming[central.identifier] = nil
        pendingNotifications.removeAll { $0.0.identifier == central.identifier }
    }

    func peripheralManager(_ m: CBPeripheralManager, didReceiveWrite requests: [CBATTRequest]) {
        for r in requests {
            if let value = r.value, let session = incoming[r.central.identifier] { session.onBytes([UInt8](value)) }
        }
        if let first = requests.first { m.respond(to: first, withResult: .success) }
        onEvent()
    }

    /// The radio queue is full when updateValue says no; the rest goes out when iOS says there is room.
    private func notify(_ central: CBCentral, _ data: Data) {
        guard let tx = txCharacteristic, let m = peripheral else { return }
        if !pendingNotifications.isEmpty || !m.updateValue(data, for: tx, onSubscribedCentrals: [central]) {
            pendingNotifications.append((central, data))
        }
    }

    func peripheralManagerIsReady(toUpdateSubscribers m: CBPeripheralManager) {
        guard let tx = txCharacteristic else { return }
        while let (central, data) = pendingNotifications.first, m.updateValue(data, for: tx, onSubscribedCentrals: [central]) {
            pendingNotifications.removeFirst()
        }
    }
}
