import CoreBluetooth
import Foundation

enum ConnectionState: String {
    case disconnected = "Offline"
    case connecting = "Connecting"
    case ready = "Live"
}

struct DiscoveredBike: Identifiable {
    let id: UUID
    let name: String
    let peripheral: CBPeripheral
}

/// CoreBluetooth BLE client for Cowboy e-bikes (C1–C4 / Cruiser / Cross).
@MainActor
final class CowboyBleManager: NSObject, ObservableObject {
    @Published private(set) var state: ConnectionState = .disconnected
    @Published private(set) var locked: Bool?
    @Published private(set) var telemetry = BikeTelemetry()
    @Published private(set) var alerts: [String] = []
    @Published private(set) var discoveredBikes: [DiscoveredBike] = []
    @Published private(set) var txRxLog: [String] = []
    @Published var autoConnect: Bool {
        didSet { UserDefaults.standard.set(autoConnect, forKey: "auto_connect") }
    }

    let recorder = RideRecorder()

    private var central: CBCentralManager!
    private var peripheral: CBPeripheral?
    private var nusRx: CBCharacteristic?
    private var nusTx: CBCharacteristic?
    private var lockChar: CBCharacteristic?
    private var batteryChar: CBCharacteristic?

    private var bleBatteryPct: Double?
    private var bmsSlave: UInt8?          // nil = unprobed, 0 = none, 0x02 = C1-C3, 0x04 = C4+
    private var blockReadSupported: Bool?
    private var initialLockReadDone = false

    private var pendingNotify: CheckedContinuation<Data?, Never>?
    private var ioBusy = false
    private var pollTask: Task<Void, Never>?

    override init() {
        self.autoConnect = UserDefaults.standard.bool(forKey: "auto_connect")
        super.init()
        loadLastBattery()
        central = CBCentralManager(delegate: self, queue: .main)
    }

    func startScan() {
        guard central.state == .poweredOn else { return }
        discoveredBikes.removeAll()
        // Include already-connected Cowboy peripherals too
        let connected = central.retrieveConnectedPeripherals(withServices: [CowboyRegisters.nusService, CowboyRegisters.lockService])
        for p in connected { registerDiscovered(p) }
        central.scanForPeripherals(withServices: [CowboyRegisters.nusService, CowboyRegisters.lockService], options: nil)
    }

    func stopScan() {
        central.stopScan()
    }

    func connect(_ bike: DiscoveredBike) {
        stopScan()
        disconnect()
        UserDefaults.standard.set(bike.id.uuidString, forKey: "saved_bike_uuid")
        state = .connecting
        peripheral = bike.peripheral
        bike.peripheral.delegate = self
        appendLog("CONNECT \(bike.name)")
        central.connect(bike.peripheral, options: nil)
    }

    func disconnect() {
        pollTask?.cancel()
        pollTask = nil
        if let p = peripheral { central.cancelPeripheralConnection(p) }
        cleanupConnection(saveParked: state == .ready)
    }

    private func cleanupConnection(saveParked: Bool) {
        if saveParked { recorder.captureParkedLocation() }
        pendingNotify?.resume(returning: nil)
        pendingNotify = nil
        ioBusy = false
        peripheral = nil
        nusRx = nil
        nusTx = nil
        lockChar = nil
        batteryChar = nil
        bleBatteryPct = nil
        bmsSlave = nil
        blockReadSupported = nil
        initialLockReadDone = false
        locked = nil
        state = .disconnected
        // Reset live motion telemetry while keeping last-connected battery stats
        telemetry = BikeTelemetry(
            batteryRelSoc: telemetry.batteryRelSoc,
            batteryAbsSoc: telemetry.batteryAbsSoc,
            batteryVoltage: telemetry.batteryVoltage,
            batteryCycles: telemetry.batteryCycles
        )
        alerts = []
    }

    private func appendLog(_ line: String) {
        txRxLog.append(line)
        if txRxLog.count > 40 { txRxLog.removeFirst(txRxLog.count - 40) }
    }

    private func registerDiscovered(_ p: CBPeripheral) {
        if !discoveredBikes.contains(where: { $0.id == p.identifier }) {
            discoveredBikes.append(DiscoveredBike(id: p.identifier, name: p.name ?? "Cowboy Bike", peripheral: p))
        }
    }

    private func loadLastBattery() {
        let d = UserDefaults.standard
        telemetry = BikeTelemetry(
            batteryRelSoc: d.object(forKey: "bat_rel") as? Double,
            batteryAbsSoc: d.object(forKey: "bat_abs") as? Double,
            batteryVoltage: d.object(forKey: "bat_volt") as? Double,
            batteryCycles: d.object(forKey: "bat_cycles") as? Double
        )
    }

    private func saveLastBattery(_ t: BikeTelemetry) {
        let d = UserDefaults.standard
        if let v = t.batteryRelSoc { d.set(v, forKey: "bat_rel") }
        if let v = t.batteryAbsSoc { d.set(v, forKey: "bat_abs") }
        if let v = t.batteryVoltage { d.set(v, forKey: "bat_volt") }
        if let v = t.batteryCycles { d.set(v, forKey: "bat_cycles") }
    }

    // MARK: - Serialized Modbus I/O

    private func transceive(_ request: Data, timeoutMs: UInt64 = 500, logFrames: Bool = false) async -> Data? {
        guard let p = peripheral, let rx = nusRx else { return nil }
        while ioBusy { try? await Task.sleep(nanoseconds: 20_000_000) }
        ioBusy = true
        defer { ioBusy = false }

        if logFrames { appendLog("TX: \(Modbus.hex(request))") }
        let result: Data? = await withCheckedContinuation { cont in
            self.pendingNotify = cont
            p.writeValue(request, for: rx, type: .withResponse)
            Task {
                try? await Task.sleep(nanoseconds: timeoutMs * 1_000_000)
                if let pending = self.pendingNotify {
                    self.pendingNotify = nil
                    pending.resume(returning: nil)
                }
            }
        }
        if let data = result, Modbus.verifyCrc(data) {
            if logFrames { appendLog("RX: \(Modbus.hex(data))") }
            return data
        }
        if logFrames { appendLog("RX: <timeout>") }
        return nil
    }

    func readRaw(slave: UInt8, address: UInt16, logFrames: Bool = false) async -> UInt16? {
        let req = Modbus.buildReadRequest(slave: slave, address: address, count: 1)
        guard let resp = await transceive(req, timeoutMs: logFrames ? 1000 : 450, logFrames: logFrames) else { return nil }
        return Modbus.parseReadResponse(resp, expectedSlave: slave)?.first
    }

    func readBlock(slave: UInt8, start: UInt16, count: UInt16) async -> [UInt16]? {
        let req = Modbus.buildReadRequest(slave: slave, address: start, count: count)
        guard let resp = await transceive(req, timeoutMs: 450) else { return nil }
        return Modbus.parseReadResponse(resp, expectedSlave: slave)
    }

    func writeRaw(slave: UInt8, address: UInt16, rawValue: UInt16, logFrames: Bool = false) async -> Bool {
        let req = Modbus.buildWriteRequest(slave: slave, address: address, rawValue: rawValue)
        guard let resp = await transceive(req, timeoutMs: 1000, logFrames: logFrames) else { return false }
        return Modbus.isValidWriteAck(resp, expectedSlave: slave, expectedAddress: address)
    }

    func writeRegister(_ reg: CowboyRegister, physicalValue: Double, logFrames: Bool = false) async -> Bool {
        await writeRaw(slave: reg.slave, address: reg.address, rawValue: Modbus.encode(physicalValue, scale: reg.scale), logFrames: logFrames)
    }

    func setLocked(_ lock: Bool) {
        guard let p = peripheral, let lc = lockChar else { return }
        p.writeValue(Data([lock ? 0x00 : 0x01]), for: lc, type: .withResponse)
        initialLockReadDone = true
        locked = lock
        if lock { recorder.captureParkedLocation() }
        appendLog(lock ? "LOCK" : "UNLOCK")
    }

    func setLights(_ on: Bool) async -> Bool {
        let ok = await writeRaw(slave: CowboyRegisters.slavePcb, address: CowboyRegisters.pcbLights.address, rawValue: on ? 1 : 0, logFrames: true)
        if ok { telemetry.lightsOn = on }
        return ok
    }

    func storeMotorFlash() async -> Bool {
        let s1 = await writeRaw(slave: CowboyRegisters.slaveMotor, address: CowboyRegisters.motorFlashStore.address, rawValue: 0x7FFF, logFrames: true)
        try? await Task.sleep(nanoseconds: 100_000_000)
        let s2 = await writeRaw(slave: CowboyRegisters.slaveMotor, address: CowboyRegisters.motorFlashStore.address, rawValue: 0x0000, logFrames: true)
        return s1 && s2
    }

    func applyPreset(_ preset: RidePreset, saveToFlash: Bool) async -> Bool {
        var ok = await writeRaw(slave: CowboyRegisters.slaveMotor, address: CowboyRegisters.motorSpeedMode.address, rawValue: preset.speedMode, logFrames: true)
        if ok { ok = await writeRegister(CowboyRegisters.motorSpeedLimit, physicalValue: preset.speedLimitKmh, logFrames: true) }
        if ok { ok = await writeRegister(CowboyRegisters.motorFieldWeakening, physicalValue: preset.fieldWeakeningPct, logFrames: true) }
        let rawPower = Modbus.encode(preset.powerMapPct, scale: 40.96)
        for addr: UInt16 in 0x009D...0x00A4 {
            if !ok { break }
            ok = await writeRaw(slave: CowboyRegisters.slaveMotor, address: addr, rawValue: rawPower)
        }
        if ok && saveToFlash { ok = await storeMotorFlash() }
        appendLog("PRESET \(preset.name) -> \(ok)")
        return ok
    }

    func resetPcb() async -> Bool {
        let req = Modbus.buildWriteRequest(slave: CowboyRegisters.slavePcb, address: CowboyRegisters.pcbReset.address, rawValue: 1)
        return await transceive(req, timeoutMs: 800, logFrames: true) != nil
    }

    // MARK: - 1 Hz Telemetry Loop

    private func startPolling() {
        pollTask?.cancel()
        pollTask = Task {
            var tick = 0
            while !Task.isCancelled && state == .ready {
                await pollOnce(includeSlow: tick % 5 == 0)
                tick += 1
                try? await Task.sleep(nanoseconds: 1_000_000_000)
            }
        }
    }

    private func pollOnce(includeSlow: Bool) async {
        var next = telemetry

        if blockReadSupported != false {
            if let a = await readBlock(slave: CowboyRegisters.slaveMotor, start: 0x0103, count: 5), a.count >= 5 {
                blockReadSupported = true
                next.controllerTempC = Modbus.decode(a[0], scale: 1, signed: true)
                next.speedKmh = Modbus.decode(a[1], scale: 256)
                next.motorTempC = Modbus.decode(a[2], scale: 1, signed: true)
                if let b = await readBlock(slave: CowboyRegisters.slaveMotor, start: 0x0109, count: 4), b.count >= 4 {
                    next.batteryVoltage = Modbus.decode(b[0], scale: 32)
                    next.batteryCurrentA = Modbus.decode(b[1], scale: 32, signed: true)
                    if bmsSlave == 0 { next.batteryRelSoc = Modbus.decode(b[2], scale: 1) }
                    next.powerWatts = Modbus.decode(b[3], scale: 1, signed: true)
                }
            } else if blockReadSupported == nil {
                blockReadSupported = false
            }
        }

        if blockReadSupported == false {
            if let v = await readRaw(slave: CowboyRegisters.slaveMotor, address: CowboyRegisters.motorVehicleSpeed.address) {
                next.speedKmh = Modbus.decode(v, scale: 256)
            }
            if let v = await readRaw(slave: CowboyRegisters.slaveMotor, address: CowboyRegisters.motorPowerWatts.address) {
                next.powerWatts = Modbus.decode(v, scale: 1, signed: true)
            }
            if let v = await readRaw(slave: CowboyRegisters.slaveMotor, address: CowboyRegisters.motorBatteryCurrent.address) {
                next.batteryCurrentA = Modbus.decode(v, scale: 32, signed: true)
            }
        }

        if let cad = await readRaw(slave: CowboyRegisters.slaveMotor, address: CowboyRegisters.motorCadence.address) {
            next.cadenceRpm = Modbus.decode(cad, scale: 64)
        }

        if includeSlow {
            if !initialLockReadDone, let p = peripheral, let lc = lockChar {
                initialLockReadDone = true
                p.readValue(for: lc)
            }
            if let p = peripheral, let bc = batteryChar { p.readValue(for: bc) }

            let pcbSoc = await readRaw(slave: CowboyRegisters.slavePcb, address: CowboyRegisters.pcbBatterySoc.address).map(Double.init)
            if let l = await readRaw(slave: CowboyRegisters.slavePcb, address: CowboyRegisters.pcbLightStatus.address) {
                next.lightsOn = (l != 0)
            }

            if bmsSlave == nil {
                if let r2 = await readRaw(slave: CowboyRegisters.slaveBms, address: CowboyRegisters.bmsRelSoc.address) {
                    bmsSlave = CowboyRegisters.slaveBms
                    next.batteryRelSoc = Double(r2)
                } else if let r4 = await readRaw(slave: CowboyRegisters.slaveBmsV2, address: CowboyRegisters.bms2RelSoc.address) {
                    bmsSlave = CowboyRegisters.slaveBmsV2
                    next.batteryRelSoc = Double(r4)
                } else {
                    bmsSlave = 0
                }
            }

            switch bmsSlave {
            case CowboyRegisters.slaveBms:
                if let v = await readRaw(slave: CowboyRegisters.slaveBms, address: CowboyRegisters.bmsRelSoc.address) { next.batteryRelSoc = Double(v) }
                if let v = await readRaw(slave: CowboyRegisters.slaveBms, address: CowboyRegisters.bmsAbsSoc.address) { next.batteryAbsSoc = Double(v) }
                if let v = await readRaw(slave: CowboyRegisters.slaveBms, address: CowboyRegisters.bmsVoltage.address) { next.batteryVoltage = Modbus.decode(v, scale: 10) }
                if let v = await readRaw(slave: CowboyRegisters.slaveBms, address: CowboyRegisters.bmsCycles.address) { next.batteryCycles = Double(v) }
            case CowboyRegisters.slaveBmsV2:
                if let v = await readRaw(slave: CowboyRegisters.slaveBmsV2, address: CowboyRegisters.bms2RelSoc.address) { next.batteryRelSoc = Double(v) }
                if let v = await readRaw(slave: CowboyRegisters.slaveBmsV2, address: CowboyRegisters.bms2AbsSoc.address) { next.batteryAbsSoc = Double(v) }
                if let v = await readRaw(slave: CowboyRegisters.slaveBmsV2, address: CowboyRegisters.bms2Voltage.address) { next.batteryVoltage = Modbus.decode(v, scale: 1000) }
                if let v = await readRaw(slave: CowboyRegisters.slaveBmsV2, address: CowboyRegisters.bms2Cycles.address) { next.batteryCycles = Double(v) }
            default:
                next.batteryRelSoc = pcbSoc ?? next.batteryRelSoc ?? bleBatteryPct
            }
        }

        if locked == true {
            next.speedKmh = 0
            next.powerWatts = 0
            next.batteryCurrentA = 0
            next.cadenceRpm = 0
        }

        telemetry = next
        alerts = BikeMath.evaluateAlerts(next)
        saveLastBattery(next)
        recorder.onTelemetry(next)
    }
}

extension CowboyBleManager: CBCentralManagerDelegate, CBPeripheralDelegate {
    nonisolated func centralManagerDidUpdateState(_ central: CBCentralManager) {
        Task { @MainActor in
            if central.state == .poweredOn && self.autoConnect,
               let idStr = UserDefaults.standard.string(forKey: "saved_bike_uuid"),
               let uuid = UUID(uuidString: idStr),
               let p = central.retrievePeripherals(withIdentifiers: [uuid]).first {
                self.connect(DiscoveredBike(id: p.identifier, name: p.name ?? "Cowboy", peripheral: p))
            }
        }
    }

    nonisolated func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral, advertisementData: [String: Any], rssi RSSI: NSNumber) {
        Task { @MainActor in self.registerDiscovered(peripheral) }
    }

    nonisolated func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        peripheral.discoverServices([CowboyRegisters.nusService, CowboyRegisters.lockService, CowboyRegisters.batteryService])
    }

    nonisolated func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        Task { @MainActor in
            self.appendLog("DISCONNECTED")
            self.cleanupConnection(saveParked: true)
        }
    }

    nonisolated func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard let services = peripheral.services else { return }
        for s in services { peripheral.discoverCharacteristics(nil, for: s) }
    }

    nonisolated func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        guard let chars = service.characteristics else { return }
        Task { @MainActor in
            for c in chars {
                switch c.uuid {
                case CowboyRegisters.nusRxWrite: self.nusRx = c
                case CowboyRegisters.nusTxNotify:
                    self.nusTx = c
                    peripheral.setNotifyValue(true, for: c)
                case CowboyRegisters.lockChar:
                    self.lockChar = c
                    peripheral.setNotifyValue(true, for: c)
                case CowboyRegisters.batteryLevelChar:
                    self.batteryChar = c
                default: break
                }
            }
            if self.nusRx != nil && self.nusTx != nil && self.state != .ready {
                self.state = .ready
                self.appendLog("READY")
                self.startPolling()
            }
        }
    }

    nonisolated func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        guard error == nil, let value = characteristic.value else { return }
        Task { @MainActor in
            switch characteristic.uuid {
            case CowboyRegisters.nusTxNotify:
                if let cont = self.pendingNotify {
                    self.pendingNotify = nil
                    cont.resume(returning: value)
                }
            case CowboyRegisters.lockChar:
                if let first = value.first {
                    // Only 0x01 is fully unlocked; 0x00 / 0x02 (standby) / 0x03 (locked) are locked
                    let isLocked = (first != 1)
                    self.locked = isLocked
                    self.appendLog("LOCK_STATE=\(Modbus.hex(value)) (locked=\(isLocked))")
                }
            case CowboyRegisters.batteryLevelChar:
                if let first = value.first { self.bleBatteryPct = Double(first) }
            default: break
            }
        }
    }
}
