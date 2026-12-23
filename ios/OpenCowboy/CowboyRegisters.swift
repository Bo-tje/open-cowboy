import CoreBluetooth
import Foundation

struct CowboyRegister: Identifiable, Hashable {
    var id: String { "\(slave):\(address)" }
    let slave: UInt8
    let address: UInt16
    let scale: Double
    let unit: String
    let signed: Bool
    let name: String
    let readOnly: Bool

    init(
        _ slave: UInt8,
        _ address: UInt16,
        scale: Double = 1.0,
        unit: String = "",
        signed: Bool = false,
        name: String = "",
        readOnly: Bool = false
    ) {
        self.slave = slave
        self.address = address
        self.scale = scale
        self.unit = unit
        self.signed = signed
        self.name = name
        self.readOnly = readOnly
    }
}

struct RidePreset: Identifiable {
    let id: String
    let name: String
    let subtitle: String
    let speedMode: UInt16
    let speedLimitKmh: Double
    let fieldWeakeningPct: Double
    let powerMapPct: Double
}

enum CowboyRegisters {
    // BLE GATT UUIDs
    static let nusService = CBUUID(string: "6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
    static let nusRxWrite = CBUUID(string: "6E400002-B5A3-F393-E0A9-E50E24DCCA9E")
    static let nusTxNotify = CBUUID(string: "6E400003-B5A3-F393-E0A9-E50E24DCCA9E")

    static let lockService = CBUUID(string: "C0B0A000-18EB-499D-B266-2F2910744274")
    static let lockChar = CBUUID(string: "C0B0A001-18EB-499D-B266-2F2910744274")

    static let batteryService = CBUUID(string: "180F")
    static let batteryLevelChar = CBUUID(string: "2A19")

    // Modbus Slave IDs
    static let slaveMotor: UInt8 = 0x01
    static let slaveBms: UInt8 = 0x02     // C1 / C1+ / C2 / C3
    static let slaveLight: UInt8 = 0x03
    static let slaveBmsV2: UInt8 = 0x04   // C4 / Classic / Cruiser / Cross
    static let slavePcb: UInt8 = 0x0A

    static let slaveNames: [(UInt8, String)] = [
        (slaveMotor, "0x01 Motor"),
        (slaveBms, "0x02 BMS"),
        (slaveLight, "0x03 Light"),
        (slaveBmsV2, "0x04 BMS V2"),
        (slavePcb, "0x0A PCB"),
    ]

    // Motor Controller (0x01, ASI BAC)
    static let motorSpeedMode = CowboyRegister(slaveMotor, 0x000B, name: "Speed Mode (1=Torque, 2=Limit)")
    static let motorFieldWeakening = CowboyRegister(slaveMotor, 0x0081, scale: 40.96, unit: "%", name: "Automatic Field Weakening")
    static let motorSpeedLimit = CowboyRegister(slaveMotor, 0x00E5, scale: 256.0, unit: "km/h", name: "Speed Limit")
    static let motorFlashStore = CowboyRegister(slaveMotor, 0x01FF, name: "Save to Flash")

    static let motorControllerTemp = CowboyRegister(slaveMotor, 0x0103, unit: "°C", signed: true, name: "Controller Temp", readOnly: true)
    static let motorVehicleSpeed = CowboyRegister(slaveMotor, 0x0104, scale: 256.0, unit: "km/h", name: "Vehicle Speed", readOnly: true)
    static let motorTemp = CowboyRegister(slaveMotor, 0x0105, unit: "°C", signed: true, name: "Motor Temp", readOnly: true)
    static let motorBatteryVoltage = CowboyRegister(slaveMotor, 0x0109, scale: 32.0, unit: "V", name: "Battery Voltage", readOnly: true)
    static let motorBatteryCurrent = CowboyRegister(slaveMotor, 0x010A, scale: 32.0, unit: "A", signed: true, name: "Battery Current", readOnly: true)
    static let motorBatterySoc = CowboyRegister(slaveMotor, 0x010B, unit: "%", name: "Battery SoC (Motor)", readOnly: true)
    static let motorPowerWatts = CowboyRegister(slaveMotor, 0x010C, unit: "W", signed: true, name: "Battery Power", readOnly: true)
    static let motorCadence = CowboyRegister(slaveMotor, 0x014B, scale: 64.0, unit: "rpm", name: "Average Pedal Speed", readOnly: true)

    // Smart BMS (0x02, C1–C3)
    static let bmsAbsSoc = CowboyRegister(slaveBms, 0x0001, unit: "%", name: "Absolute SoC (Health)", readOnly: true)
    static let bmsRelSoc = CowboyRegister(slaveBms, 0x0002, unit: "%", name: "Relative SoC", readOnly: true)
    static let bmsVoltage = CowboyRegister(slaveBms, 0x0005, scale: 10.0, unit: "V", name: "Battery Voltage", readOnly: true)
    static let bmsCycles = CowboyRegister(slaveBms, 0x0008, unit: "cycles", name: "Charge Cycles", readOnly: true)

    // Smart BMS V2 (0x04, C4+)
    static let bms2Voltage = CowboyRegister(slaveBmsV2, 0x0010, scale: 1000.0, unit: "V", name: "Battery Voltage", readOnly: true)
    static let bms2RelSoc = CowboyRegister(slaveBmsV2, 0x0012, unit: "%", name: "Relative SoC", readOnly: true)
    static let bms2AbsSoc = CowboyRegister(slaveBmsV2, 0x0013, unit: "%", name: "Absolute SoC (Health)", readOnly: true)
    static let bms2Cycles = CowboyRegister(slaveBmsV2, 0x0016, unit: "cycles", name: "Charge Cycles", readOnly: true)

    // Cowboy PCB (0x0A)
    static let pcbAutoOff = CowboyRegister(slavePcb, 0x0000, unit: "min", name: "Auto Off Time")
    static let pcbLights = CowboyRegister(slavePcb, 0x0001, name: "Lights (1=on/0=off)")
    static let pcbTubeLed = CowboyRegister(slavePcb, 0x0003, unit: "%", name: "Top-Tube LED Brightness")
    static let pcbMaxSpeed = CowboyRegister(slavePcb, 0x0004, unit: "km/h", name: "PCB Max Speed")
    static let pcbBrakeOnLed = CowboyRegister(slavePcb, 0x0006, name: "Brake on LED Display")
    static let pcbBrakeSens = CowboyRegister(slavePcb, 0x0007, unit: "1/16g", name: "Brake Sensitivity")
    static let pcbAutoUnlock = CowboyRegister(slavePcb, 0x0014, name: "Auto Unlock")
    static let pcbPhoneCharger = CowboyRegister(slavePcb, 0x001C, name: "Cockpit Phone Charger (C4+)")
    static let pcbBatterySoc = CowboyRegister(slavePcb, 0x002A, unit: "%", name: "Battery SoC", readOnly: true)
    static let pcbLightStatus = CowboyRegister(slavePcb, 0x0032, name: "Light Status", readOnly: true)
    static let pcbReset = CowboyRegister(slavePcb, 0x00F2, name: "Reset PCB (write 1)")

    static let allRegisters: [CowboyRegister] = [
        motorSpeedMode, motorSpeedLimit, motorFieldWeakening,
        motorVehicleSpeed, motorPowerWatts, motorBatteryVoltage, motorBatteryCurrent,
        motorBatterySoc, motorCadence, motorTemp, motorControllerTemp,
        bmsRelSoc, bmsAbsSoc, bmsVoltage, bmsCycles,
        bms2RelSoc, bms2AbsSoc, bms2Voltage, bms2Cycles,
        pcbLights, pcbLightStatus, pcbAutoOff, pcbTubeLed, pcbMaxSpeed,
        pcbBrakeOnLed, pcbBrakeSens, pcbAutoUnlock, pcbPhoneCharger, pcbBatterySoc,
    ]

    static let presets: [RidePreset] = [
        RidePreset(id: "street", name: "Street (EU Legal)", subtitle: "25 km/h · 0% FW · 100% power", speedMode: 2, speedLimitKmh: 25, fieldWeakeningPct: 0, powerMapPct: 100),
        RidePreset(id: "eco", name: "Eco Range", subtitle: "22 km/h · 0% FW · 70% power", speedMode: 2, speedLimitKmh: 22, fieldWeakeningPct: 0, powerMapPct: 70),
        RidePreset(id: "sport", name: "Sport 30", subtitle: "30 km/h · 10% FW · 100% power", speedMode: 2, speedLimitKmh: 30, fieldWeakeningPct: 10, powerMapPct: 100),
        RidePreset(id: "untamed", name: "Untamed (Off-Road)", subtitle: "Torque mode · 15% FW · 100% power", speedMode: 1, speedLimitKmh: 45, fieldWeakeningPct: 15, powerMapPct: 100),
    ]
}
