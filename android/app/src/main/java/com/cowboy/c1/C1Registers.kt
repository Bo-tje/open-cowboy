package com.cowboy.c1

import java.util.UUID

data class Register(
    val slave: Int,
    val address: Int,
    val scale: Double = 1.0,
    val unit: String = "",
    val signed: Boolean = false,
    val name: String = "",
    val readOnly: Boolean = false,
)

data class RidePreset(
    val id: String,
    val name: String,
    val subtitle: String,
    val speedMode: Int,       // 1 = Torque only, 2 = Torque + Speed limit
    val speedLimitKmh: Double,
    val fieldWeakeningPct: Double,
    val powerMapPct: Double,  // 0..100% applied across Power Map Watts Setpoints 1..8
)

/**
 * BLE UUIDs, Modbus register catalog for Cowboy e-bikes (C1, C1+, C2, C3, C4 / Cruiser / Cross),
 * and built-in riding presets.
 */
object C1Registers {
    // BLE GATT UUIDs
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")

    val NUS_SERVICE: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
    val NUS_RX_WRITE: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E")
    val NUS_TX_NOTIFY: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E")

    val LOCK_SERVICE: UUID = UUID.fromString("C0B0A000-18EB-499D-B266-2F2910744274")
    val LOCK_CHAR: UUID = UUID.fromString("C0B0A001-18EB-499D-B266-2F2910744274")

    val BATTERY_SERVICE: UUID = UUID.fromString("0000180F-0000-1000-8000-00805f9b34fb")
    val BATTERY_LEVEL_CHAR: UUID = UUID.fromString("00002A19-0000-1000-8000-00805f9b34fb")

    // Modbus Slave IDs
    const val SLAVE_MOTOR = 0x01
    const val SLAVE_BMS = 0x02     // Smart BMS (C1 / C1+ / C2 / C3)
    const val SLAVE_LIGHT = 0x03
    const val SLAVE_BMS_V2 = 0x04  // Smart BMS V2 (C4 / Classic / Cruiser / Cross)
    const val SLAVE_PCB = 0x0A

    val SLAVE_NAMES = listOf(
        SLAVE_MOTOR to "0x01 Motor Controller (ASI BAC)",
        SLAVE_BMS to "0x02 Smart BMS (C1–C3)",
        SLAVE_LIGHT to "0x03 Light Controller",
        SLAVE_BMS_V2 to "0x04 Smart BMS V2 (C4+)",
        SLAVE_PCB to "0x0A Cowboy PCB",
    )

    // --- Slave 0x01: Motor Controller (ASI BAC) — Control & Tuning ---
    val MOTOR_SPEED_MODE = Register(SLAVE_MOTOR, 0x000B, 1.0, "", false, "Speed Mode (1=Torque, 2=Limit)")
    val MOTOR_HALL_INTERP = Register(SLAVE_MOTOR, 0x0080, 1.0, "", false, "Hall Interpolation Transitions")
    val MOTOR_FIELD_WEAKENING = Register(SLAVE_MOTOR, 0x0081, 40.96, "%", false, "Automatic Field Weakening")
    val MOTOR_FEATURE_BITS_2 = Register(SLAVE_MOTOR, 0x00AE, 1.0, "bits", false, "Feature Bits 2")
    val MOTOR_PEDAL_MAP_END = Register(SLAVE_MOTOR, 0x00B0, 64.0, "rpm", false, "Pedal Speed Map End")
    val MOTOR_PEDALEC_GAIN = Register(SLAVE_MOTOR, 0x00B3, 1024.0, "G", false, "Pedalec Power Gain")
    val MOTOR_TORQUE_OFFSET = Register(SLAVE_MOTOR, 0x00B6, 4096.0, "V", false, "Torque Voltage Offset")
    val MOTOR_TORQUE_GAIN = Register(SLAVE_MOTOR, 0x00B7, 1.0, "Nm/V", false, "Torque Sensor Voltage Gain")
    val MOTOR_FEATURE_BITS_1 = Register(SLAVE_MOTOR, 0x00D4, 1.0, "bits", false, "Feature Bits 1")
    val MOTOR_SPEED_LIMIT = Register(SLAVE_MOTOR, 0x00E5, 256.0, "km/h", false, "Speed Limit")
    val MOTOR_SPEED_LIMIT_2 = Register(SLAVE_MOTOR, 0x00EC, 256.0, "km/h", false, "Speed Limit 2")
    val MOTOR_DAYLIGHT_PWM = Register(SLAVE_MOTOR, 0x01DE, 2.56, "%", false, "Running Light PWM")
    val MOTOR_FLASH_STORE = Register(SLAVE_MOTOR, 0x01FF, 1.0, "", false, "Save to Flash (0x7FFF -> 0x0000)")

    // --- Slave 0x01: Motor Controller (ASI BAC) — Live Telemetry (RO) ---
    val MOTOR_CONTROLLER_TEMP = Register(SLAVE_MOTOR, 0x0103, 1.0, "°C", true, "Controller Temperature", true) // reg 259
    val MOTOR_VEHICLE_SPEED = Register(SLAVE_MOTOR, 0x0104, 256.0, "km/h", false, "Vehicle Speed", true)        // reg 260
    val MOTOR_TEMP = Register(SLAVE_MOTOR, 0x0105, 1.0, "°C", true, "Motor Temperature", true)                  // reg 261
    val MOTOR_CURRENT = Register(SLAVE_MOTOR, 0x0106, 32.0, "A", true, "Motor Current", true)                   // reg 262
    val MOTOR_RPM = Register(SLAVE_MOTOR, 0x0107, 1.0, "rpm", true, "Motor RPM", true)                          // reg 263
    val MOTOR_BATTERY_VOLTAGE = Register(SLAVE_MOTOR, 0x0109, 32.0, "V", false, "Battery Voltage", true)        // reg 265
    val MOTOR_BATTERY_CURRENT = Register(SLAVE_MOTOR, 0x010A, 32.0, "A", true, "Battery Current", true)         // reg 266
    val MOTOR_BATTERY_SOC = Register(SLAVE_MOTOR, 0x010B, 1.0, "%", false, "Battery SoC (Motor)", true)         // reg 267
    val MOTOR_POWER_WATTS = Register(SLAVE_MOTOR, 0x010C, 1.0, "W", true, "Battery Power", true)                // reg 268
    val MOTOR_TORQUE_VOLTAGE = Register(SLAVE_MOTOR, 0x010E, 4096.0, "V", false, "Throttle / Torque Voltage", true)
    val MOTOR_LIGHT_SUPPLY_V = Register(SLAVE_MOTOR, 0x0121, 1024.0, "V", false, "6V Light Supply Voltage", true)
    val MOTOR_THROTTLE_SETPOINT = Register(SLAVE_MOTOR, 0x0145, 4096.0, "pu", false, "Throttle Setpoint", true)
    val MOTOR_CADENCE = Register(SLAVE_MOTOR, 0x014B, 64.0, "rpm", false, "Average Pedal Speed (Cadence)", true)
    val MOTOR_PEDAL_SPEED_GAIN = Register(SLAVE_MOTOR, 0x0152, 4096.0, "pu", false, "Pedal Speed Gain", true)

    // --- Slave 0x02: Smart BMS (C1–C3) ---
    val BMS_ABS_SOC = Register(SLAVE_BMS, 0x0001, 1.0, "%", false, "Absolute SoC (Health)", true)
    val BMS_REL_SOC = Register(SLAVE_BMS, 0x0002, 1.0, "%", false, "Relative SoC", true)
    val BMS_VOLTAGE = Register(SLAVE_BMS, 0x0005, 10.0, "V", false, "Battery Voltage", true)
    val BMS_FULL_CAPACITY = Register(SLAVE_BMS, 0x0006, 1.0, "mAh", false, "Full Charge Capacity", true)
    val BMS_REMAINING_CAPACITY = Register(SLAVE_BMS, 0x0007, 1.0, "mAh", false, "Remaining Capacity", true)
    val BMS_CHARGE_CYCLES = Register(SLAVE_BMS, 0x0008, 1.0, "cycles", false, "Charge Cycles", true)

    // --- Slave 0x04: Smart BMS V2 (C4 / Classic / Cruiser / Cross) ---
    val BMS2_VOLTAGE = Register(SLAVE_BMS_V2, 0x0010, 1000.0, "V", false, "Battery Voltage", true)
    val BMS2_REL_SOC = Register(SLAVE_BMS_V2, 0x0012, 1.0, "%", false, "Relative SoC", true)
    val BMS2_ABS_SOC = Register(SLAVE_BMS_V2, 0x0013, 1.0, "%", false, "Absolute SoC (Health)", true)
    val BMS2_REMAINING_CAPACITY = Register(SLAVE_BMS_V2, 0x0014, 1.0, "mAh", false, "Remaining Capacity", true)
    val BMS2_FULL_CAPACITY = Register(SLAVE_BMS_V2, 0x0015, 1.0, "mAh", false, "Full Charge Capacity", true)
    val BMS2_CHARGE_CYCLES = Register(SLAVE_BMS_V2, 0x0016, 1.0, "cycles", false, "Charge Cycles", true)
    val BMS2_CELL_1 = Register(SLAVE_BMS_V2, 0x001A, 1000.0, "V", false, "Series Cell 1 Voltage", true)
    val BMS2_CELL_10 = Register(SLAVE_BMS_V2, 0x0023, 1000.0, "V", false, "Series Cell 10 Voltage", true)

    // --- Slave 0x03: Light Controller ---
    val LIGHT_STATUS = Register(SLAVE_LIGHT, 0x0000, 1.0, "", false, "Light Status (1=on/0=off)")
    val LIGHT_BRAKE_STATUS = Register(SLAVE_LIGHT, 0x0001, 1.0, "", false, "Brake Light Status")
    val LIGHT_GSENSOR_STATUS = Register(SLAVE_LIGHT, 0x0002, 1.0, "", false, "G-Sensor Status")
    val LIGHT_DEFAULT_STATUS = Register(SLAVE_LIGHT, 0x0003, 1.0, "", false, "Default Light at Power-Up")
    val LIGHT_GSENSOR_SENS = Register(SLAVE_LIGHT, 0x0004, 1.0, "%", false, "G-Sensor Sensitivity")

    // --- Slave 0x0A: Cowboy PCB ---
    val PCB_AUTO_OFF_MINUTES = Register(SLAVE_PCB, 0x0000, 1.0, "min", false, "Auto Off Time (0=off)")
    val PCB_LIGHTS = Register(SLAVE_PCB, 0x0001, 1.0, "", false, "Lights (1=on/0=off)")
    val PCB_TUBE_LED_BRIGHTNESS = Register(SLAVE_PCB, 0x0003, 1.0, "%", false, "Top-Tube LED Brightness")
    val PCB_MAX_SPEED = Register(SLAVE_PCB, 0x0004, 1.0, "km/h", false, "PCB Max Speed")
    val PCB_BRAKE_ON_LED = Register(SLAVE_PCB, 0x0006, 1.0, "", false, "Brake on LED Display")
    val PCB_BRAKE_SENS = Register(SLAVE_PCB, 0x0007, 1.0, "1/16g", false, "Brake Sensitivity")
    val PCB_BRAKE_SUSTAIN = Register(SLAVE_PCB, 0x000B, 1.0, "ms", false, "Brake Light Sustain")
    val PCB_ASSISTANCE = Register(SLAVE_PCB, 0x000C, 1.0, "", false, "Assistance (1=on/0=off)")
    val PCB_THEFT_ALERT = Register(SLAVE_PCB, 0x0013, 1.0, "", false, "Theft Alert")
    val PCB_AUTO_UNLOCK = Register(SLAVE_PCB, 0x0014, 1.0, "", false, "Auto Unlock")
    val PCB_PHONE_CHARGER = Register(SLAVE_PCB, 0x001C, 1.0, "", false, "Cockpit Phone Charger (C4+)")
    val PCB_GPS_FIX = Register(SLAVE_PCB, 0x0024, 1.0, "", false, "GPS Fix (1=fixed)", true)
    val PCB_BACKUP_BATTERY_V = Register(SLAVE_PCB, 0x0029, 100.0, "V", false, "Backup Battery Voltage", true)
    val PCB_BATTERY_SOC = Register(SLAVE_PCB, 0x002A, 1.0, "%", false, "Battery SoC", true)
    val PCB_LIGHT_STATUS = Register(SLAVE_PCB, 0x0032, 1.0, "", false, "Light Status", true)
    val PCB_RESET = Register(SLAVE_PCB, 0x00F2, 1.0, "", false, "Reset PCB (write 1)")

    val ALL_REGISTERS: List<Register> = listOf(
        // Motor Controller (0x01)
        MOTOR_SPEED_MODE, MOTOR_SPEED_LIMIT, MOTOR_SPEED_LIMIT_2, MOTOR_FIELD_WEAKENING,
        MOTOR_HALL_INTERP, MOTOR_PEDAL_MAP_END, MOTOR_PEDALEC_GAIN, MOTOR_TORQUE_OFFSET,
        MOTOR_TORQUE_GAIN, MOTOR_FEATURE_BITS_1, MOTOR_FEATURE_BITS_2, MOTOR_DAYLIGHT_PWM,
        MOTOR_VEHICLE_SPEED, MOTOR_POWER_WATTS, MOTOR_BATTERY_VOLTAGE, MOTOR_BATTERY_CURRENT,
        MOTOR_BATTERY_SOC, MOTOR_CURRENT, MOTOR_CADENCE,
        MOTOR_TORQUE_VOLTAGE, MOTOR_RPM, MOTOR_TEMP, MOTOR_CONTROLLER_TEMP,
        MOTOR_THROTTLE_SETPOINT, MOTOR_PEDAL_SPEED_GAIN, MOTOR_LIGHT_SUPPLY_V,
        // Smart BMS (0x02, C1–C3)
        BMS_REL_SOC, BMS_ABS_SOC, BMS_VOLTAGE, BMS_FULL_CAPACITY, BMS_REMAINING_CAPACITY, BMS_CHARGE_CYCLES,
        // Smart BMS V2 (0x04, C4+)
        BMS2_REL_SOC, BMS2_ABS_SOC, BMS2_VOLTAGE, BMS2_FULL_CAPACITY, BMS2_REMAINING_CAPACITY, BMS2_CHARGE_CYCLES,
        BMS2_CELL_1, BMS2_CELL_10,
        // Light Controller (0x03)
        LIGHT_STATUS, LIGHT_BRAKE_STATUS, LIGHT_GSENSOR_STATUS, LIGHT_DEFAULT_STATUS, LIGHT_GSENSOR_SENS,
        // Cowboy PCB (0x0A)
        PCB_LIGHTS, PCB_LIGHT_STATUS, PCB_AUTO_OFF_MINUTES, PCB_TUBE_LED_BRIGHTNESS,
        PCB_MAX_SPEED, PCB_ASSISTANCE, PCB_AUTO_UNLOCK, PCB_PHONE_CHARGER, PCB_BRAKE_ON_LED, PCB_BRAKE_SENS,
        PCB_BRAKE_SUSTAIN, PCB_THEFT_ALERT, PCB_GPS_FIX, PCB_BACKUP_BATTERY_V, PCB_BATTERY_SOC,
    )

    val PRESETS: List<RidePreset> = listOf(
        RidePreset("street", "Street (EU Legal)", "25 km/h · 0% FW · 100% power", 2, 25.0, 0.0, 100.0),
        RidePreset("eco", "Eco Range", "22 km/h · 0% FW · 70% power", 2, 22.0, 0.0, 70.0),
        RidePreset("sport", "Sport 30", "30 km/h · 10% FW · 100% power", 2, 30.0, 10.0, 100.0),
        RidePreset("untamed", "Untamed (Off-Road)", "Torque mode · 15% FW · 100% power", 1, 45.0, 15.0, 100.0),
    )
}
