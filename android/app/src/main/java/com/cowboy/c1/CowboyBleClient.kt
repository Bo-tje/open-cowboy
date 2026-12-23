package com.cowboy.c1

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.util.Log
import com.cowboy.c1.Modbus.toHex
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

enum class ConnectionState { Disconnected, Connecting, Ready }

data class BikeTelemetry(
    val speedKmh: Double? = null,
    val powerWatts: Double? = null,
    val batteryCurrentA: Double? = null,
    val cadenceRpm: Double? = null,
    val controllerTempC: Double? = null,
    val motorTempC: Double? = null,
    val batteryRelSoc: Double? = null,
    val batteryAbsSoc: Double? = null,
    val batteryVoltage: Double? = null,
    val batteryCycles: Double? = null,
    val lightsOn: Boolean? = null,
)

/**
 * Minimal native Android BLE client for Cowboy C1+ (Nordic UART + Lock service).
 * All Modbus requests are serialized via [ioMutex] with timeout & retry.
 */
@SuppressLint("MissingPermission")
class CowboyBleClient(private val context: Context) {

    private val _state = MutableStateFlow(ConnectionState.Disconnected)
    val state: StateFlow<ConnectionState> = _state

    private val _locked = MutableStateFlow<Boolean?>(null)
    val locked: StateFlow<Boolean?> = _locked

    private val _connectedDeviceName = MutableStateFlow<String?>(null)
    val connectedDeviceName: StateFlow<String?> = _connectedDeviceName

    private val _txRxLog = MutableStateFlow<List<String>>(emptyList())
    val txRxLog: StateFlow<List<String>> = _txRxLog

    private val ioMutex = Mutex()
    private var gatt: BluetoothGatt? = null
    private var nusRx: BluetoothGattCharacteristic? = null
    private var nusTx: BluetoothGattCharacteristic? = null
    private var lockChar: BluetoothGattCharacteristic? = null
    private var batteryChar: BluetoothGattCharacteristic? = null

    @Volatile private var bleBatteryPct: Double? = null
    @Volatile private var bmsSlave: Int? = null // null = not probed, 0 = none, 0x02 = C1-C3 BMS, 0x04 = C4+ BMS V2
    @Volatile private var blockReadSupported: Boolean? = null // null = not probed yet
    @Volatile private var initialLockReadDone: Boolean = false

    private var pendingNotify: CompletableDeferred<ByteArray>? = null
    private var pendingWrite: CompletableDeferred<Int>? = null
    private var pendingRead: CompletableDeferred<ByteArray?>? = null

    private fun appendLog(line: String) {
        Log.d("CowboyBLE", line)
        val current = _txRxLog.value
        _txRxLog.value = (current + line).takeLast(40)
    }

    fun connect(device: BluetoothDevice) {
        disconnect()
        _state.value = ConnectionState.Connecting
        _connectedDeviceName.value = device.name ?: device.address
        appendLog("CONNECT ${device.name ?: device.address}")
        gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    fun disconnect() {
        pendingNotify?.cancel()
        pendingWrite?.cancel()
        pendingRead?.cancel()
        gatt?.close()
        gatt = null
        nusRx = null
        nusTx = null
        lockChar = null
        batteryChar = null
        bleBatteryPct = null
        bmsSlave = null
        blockReadSupported = null
        initialLockReadDone = false
        _locked.value = null
        _connectedDeviceName.value = null
        _state.value = ConnectionState.Disconnected
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                g.discoverServices()
            } else {
                appendLog("DISCONNECTED (status=$status)")
                disconnect()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                disconnect()
                return
            }
            val nus = g.getService(C1Registers.NUS_SERVICE)
            nusRx = nus?.getCharacteristic(C1Registers.NUS_RX_WRITE)
            nusTx = nus?.getCharacteristic(C1Registers.NUS_TX_NOTIFY)
            lockChar = g.getService(C1Registers.LOCK_SERVICE)
                ?.getCharacteristic(C1Registers.LOCK_CHAR)
            batteryChar = g.getService(C1Registers.BATTERY_SERVICE)
                ?.getCharacteristic(C1Registers.BATTERY_LEVEL_CHAR)

            if (nusRx == null || nusTx == null) {
                appendLog("ERR: NUS service not found")
                disconnect()
                return
            }
            enableNotification(g, nusTx!!)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, desc: BluetoothGattDescriptor, status: Int) {
            when (desc.characteristic.uuid) {
                C1Registers.NUS_TX_NOTIFY -> {
                    val lc = lockChar
                    if (lc != null) enableNotification(g, lc) else _state.value = ConnectionState.Ready
                }
                C1Registers.LOCK_CHAR -> {
                    _state.value = ConnectionState.Ready
                    appendLog("READY")
                }
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            pendingWrite?.complete(status)
        }

        @Deprecated("Deprecated in API 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                val bytes = if (status == BluetoothGatt.GATT_SUCCESS) c.value?.copyOf() else null
                pendingRead?.complete(bytes)
                if (bytes != null) handleCharacteristicValue(c.uuid, bytes)
            }
        }

        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            val bytes = if (status == BluetoothGatt.GATT_SUCCESS) value.copyOf() else null
            pendingRead?.complete(bytes)
            if (bytes != null) handleCharacteristicValue(c.uuid, bytes)
        }

        @Deprecated("Deprecated in API 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                handleCharacteristicValue(c.uuid, c.value ?: return)
            }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            handleCharacteristicValue(c.uuid, value)
        }
    }

    private fun handleCharacteristicValue(uuid: java.util.UUID, value: ByteArray) {
        when (uuid) {
            C1Registers.NUS_TX_NOTIFY -> pendingNotify?.complete(value.copyOf())
            C1Registers.LOCK_CHAR -> {
                if (value.isNotEmpty()) {
                    // C1+ C0B0A001 states: 0x01 = fully unlocked; 0x00/0x02(auto-unlock standby)/0x03(locked) = locked
                    val lockedNow = (value[0].toInt() and 0xFF) != 1
                    _locked.value = lockedNow
                    appendLog("LOCK_STATE=${value.toHex()} (locked=$lockedNow)")
                }
            }
            C1Registers.BATTERY_LEVEL_CHAR -> if (value.isNotEmpty()) bleBatteryPct = (value[0].toInt() and 0xFF).toDouble()
        }
    }

    private suspend fun readCharSerialized(char: BluetoothGattCharacteristic): ByteArray? =
        ioMutex.withLock {
            val g = gatt ?: return null
            val deferred = CompletableDeferred<ByteArray?>()
            pendingRead = deferred
            if (!g.readCharacteristic(char)) {
                pendingRead = null
                return null
            }
            val res = withTimeoutOrNull(1000L) { deferred.await() }
            pendingRead = null
            res
        }

    private fun enableNotification(g: BluetoothGatt, char: BluetoothGattCharacteristic) {
        g.setCharacteristicNotification(char, true)
        val cccd = char.getDescriptor(C1Registers.CCCD) ?: run {
            _state.value = ConnectionState.Ready
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
        } else {
            @Suppress("DEPRECATION")
            cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            @Suppress("DEPRECATION")
            g.writeDescriptor(cccd)
        }
    }

    private suspend fun writeChar(char: BluetoothGattCharacteristic, data: ByteArray): Boolean {
        val g = gatt ?: return false
        val deferred = CompletableDeferred<Int>()
        pendingWrite = deferred
        val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeCharacteristic(char, data, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
                android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            char.value = data
            char.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            @Suppress("DEPRECATION")
            g.writeCharacteristic(char)
        }
        if (!started) {
            pendingWrite = null
            return false
        }
        val status = withTimeoutOrNull(1000L) { deferred.await() }
        pendingWrite = null
        return status == BluetoothGatt.GATT_SUCCESS
    }

    private suspend fun transceiveModbus(
        request: ByteArray,
        retries: Int = 3,
        timeoutMs: Long = 1000L,
        logFrames: Boolean = false,
    ): ByteArray? =
        ioMutex.withLock {
            val rx = nusRx ?: return null
            if (logFrames) appendLog("TX: ${request.toHex()}")
            repeat(retries) {
                val reply = CompletableDeferred<ByteArray>()
                pendingNotify = reply
                if (writeChar(rx, request)) {
                    val bytes = withTimeoutOrNull(timeoutMs) { reply.await() }
                    pendingNotify = null
                    if (bytes != null && Modbus.verifyCrc(bytes)) {
                        if (logFrames) appendLog("RX: ${bytes.toHex()}")
                        return bytes
                    }
                } else {
                    pendingNotify = null
                }
                if (retries > 1) delay(60L)
            }
            if (logFrames) appendLog("RX: <timeout>")
            null
        }

    suspend fun readBlock(
        slave: Int,
        startAddress: Int,
        count: Int,
        retries: Int = 1,
        timeoutMs: Long = 500L,
        logFrames: Boolean = false,
    ): IntArray? {
        val req = Modbus.buildReadRequest(slave, startAddress, count)
        val resp = transceiveModbus(req, retries = retries, timeoutMs = timeoutMs, logFrames = logFrames)
            ?: return null
        return Modbus.parseReadResponse(resp, slave)
    }

    suspend fun readRaw(
        slave: Int,
        address: Int,
        logFrames: Boolean = false,
        retries: Int = 3,
        timeoutMs: Long = 1000L,
    ): Int? {
        val req = Modbus.buildReadRequest(slave, address, 1)
        val resp = transceiveModbus(req, retries = retries, timeoutMs = timeoutMs, logFrames = logFrames)
            ?: return null
        return Modbus.parseReadResponse(resp, slave)?.firstOrNull()
    }

    suspend fun writeRaw(slave: Int, address: Int, rawValue: Int, logFrames: Boolean = false): Boolean {
        val req = Modbus.buildWriteRequest(slave, address, rawValue)
        val resp = transceiveModbus(req, logFrames = logFrames) ?: return false
        return Modbus.isValidWriteAck(resp, slave, address)
    }

    suspend fun readRaw(reg: Register, logFrames: Boolean = false): Int? =
        readRaw(reg.slave, reg.address, logFrames)

    suspend fun writeRaw(reg: Register, rawValue: Int, logFrames: Boolean = false): Boolean =
        writeRaw(reg.slave, reg.address, rawValue, logFrames)

    suspend fun writeRegister(reg: Register, physicalValue: Double, logFrames: Boolean = false): Boolean =
        writeRaw(reg.slave, reg.address, Modbus.encode(physicalValue, reg.scale), logFrames)

    suspend fun setLocked(locked: Boolean): Boolean {
        val lc = lockChar ?: return false
        val ok = ioMutex.withLock {
            writeChar(lc, byteArrayOf(if (locked) 0x00 else 0x01))
        }
        if (ok) {
            initialLockReadDone = true
            _locked.value = locked
        }
        appendLog(if (locked) "LOCK -> $ok" else "UNLOCK -> $ok")
        return ok
    }

    suspend fun setLights(on: Boolean): Boolean =
        writeRaw(C1Registers.PCB_LIGHTS, if (on) 1 else 0, logFrames = true)

    /** Persists ASI BAC motor controller settings to flash (0x7FFF then 0x0000 to reg 511). */
    suspend fun storeMotorFlash(): Boolean {
        val step1 = writeRaw(C1Registers.MOTOR_FLASH_STORE, 0x7FFF, logFrames = true)
        delay(100L)
        val step2 = writeRaw(C1Registers.MOTOR_FLASH_STORE, 0x0000, logFrames = true)
        return step1 && step2
    }

    /** Applies a [RidePreset] (Speed Mode, Speed Limit, Field Weakening, and 8-point Power Map). */
    suspend fun applyPreset(preset: RidePreset, saveToFlash: Boolean): Boolean {
        var ok = writeRaw(C1Registers.MOTOR_SPEED_MODE, preset.speedMode, logFrames = true)
        ok = ok && writeRegister(C1Registers.MOTOR_SPEED_LIMIT, preset.speedLimitKmh, logFrames = true)
        ok = ok && writeRegister(C1Registers.MOTOR_FIELD_WEAKENING, preset.fieldWeakeningPct, logFrames = true)
        val rawPower = Modbus.encode(preset.powerMapPct, 40.96)
        for (addr in 0x009D..0x00A4) {
            ok = ok && writeRaw(C1Registers.SLAVE_MOTOR, addr, rawPower)
        }
        if (ok && saveToFlash) {
            ok = storeMotorFlash()
        }
        appendLog("PRESET ${preset.name} -> $ok")
        return ok
    }

    /** Sends the PCB Reset command (Slave 0x0A, Reg 0x00F2 = 1). The bike will reboot & disconnect. */
    suspend fun resetPcb(): Boolean {
        val req = Modbus.buildWriteRequest(C1Registers.SLAVE_PCB, C1Registers.PCB_RESET.address, 1)
        return transceiveModbus(req, retries = 1, logFrames = true) != null
    }

    suspend fun readTelemetry(includeSlowBms: Boolean = true, prev: BikeTelemetry = BikeTelemetry()): BikeTelemetry {
        var ctrlTemp = prev.controllerTempC
        var speedKmh = prev.speedKmh
        var motorTemp = prev.motorTempC
        var motorBatV: Double? = null
        var batCurrentA = prev.batteryCurrentA
        var motorBatSoc: Double? = null
        var powerWatts = prev.powerWatts

        if (blockReadSupported != false) {
            // Block A (regs 259..263, 15-byte reply — fits default 20-byte BLE MTU):
            // [0]=ControllerTemp, [1]=VehicleSpeed(/256), [2]=MotorTemp, [3]=MotorCurrent(/32), [4]=MotorRPM
            val blockA = readBlock(C1Registers.SLAVE_MOTOR, 0x0103, 5, retries = 1, timeoutMs = 450L)
            if (blockA != null && blockA.size >= 5) {
                blockReadSupported = true
                ctrlTemp = Modbus.decode(blockA[0], 1.0, signed = true)
                speedKmh = Modbus.decode(blockA[1], 256.0)
                motorTemp = Modbus.decode(blockA[2], 1.0, signed = true)

                // Block B (regs 265..268, 13-byte reply):
                // [0]=BatteryVoltage(/32), [1]=BatteryCurrent(/32), [2]=BatterySoC(%), [3]=BatteryPower(W)
                val blockB = readBlock(C1Registers.SLAVE_MOTOR, 0x0109, 4, retries = 1, timeoutMs = 450L)
                if (blockB != null && blockB.size >= 4) {
                    motorBatV = Modbus.decode(blockB[0], 32.0)
                    batCurrentA = Modbus.decode(blockB[1], 32.0, signed = true)
                    motorBatSoc = Modbus.decode(blockB[2], 1.0)
                    powerWatts = Modbus.decode(blockB[3], 1.0, signed = true)
                }
            } else if (blockReadSupported == null) {
                blockReadSupported = false
                appendLog("INFO: Multi-reg block read unsupported; using single-reg reads")
            }
        }

        if (blockReadSupported == false) {
            speedKmh = readRaw(C1Registers.SLAVE_MOTOR, C1Registers.MOTOR_VEHICLE_SPEED.address, retries = 1, timeoutMs = 400L)
                ?.let { Modbus.decode(it, 256.0) } ?: speedKmh
            powerWatts = readRaw(C1Registers.SLAVE_MOTOR, C1Registers.MOTOR_POWER_WATTS.address, retries = 1, timeoutMs = 400L)
                ?.let { Modbus.decode(it, 1.0, signed = true) } ?: powerWatts
            batCurrentA = readRaw(C1Registers.SLAVE_MOTOR, C1Registers.MOTOR_BATTERY_CURRENT.address, retries = 1, timeoutMs = 400L)
                ?.let { Modbus.decode(it, 32.0, signed = true) } ?: batCurrentA
            if (includeSlowBms) {
                motorBatV = readRaw(C1Registers.SLAVE_MOTOR, C1Registers.MOTOR_BATTERY_VOLTAGE.address, retries = 1, timeoutMs = 400L)
                    ?.let { Modbus.decode(it, 32.0) }
                motorBatSoc = readRaw(C1Registers.SLAVE_MOTOR, C1Registers.MOTOR_BATTERY_SOC.address, retries = 1, timeoutMs = 400L)
                    ?.let { Modbus.decode(it, 1.0) }
                motorTemp = readRaw(C1Registers.SLAVE_MOTOR, C1Registers.MOTOR_TEMP.address, retries = 1, timeoutMs = 400L)
                    ?.let { Modbus.decode(it, 1.0, signed = true) } ?: motorTemp
                ctrlTemp = readRaw(C1Registers.SLAVE_MOTOR, C1Registers.MOTOR_CONTROLLER_TEMP.address, retries = 1, timeoutMs = 400L)
                    ?.let { Modbus.decode(it, 1.0, signed = true) } ?: ctrlTemp
            }
        }

        val cadenceRaw = readRaw(C1Registers.SLAVE_MOTOR, C1Registers.MOTOR_CADENCE.address, retries = 1, timeoutMs = 400L)
        val cadenceRpm = cadenceRaw?.let { Modbus.decode(it, 64.0) } ?: prev.cadenceRpm

        var relSoc = prev.batteryRelSoc
        var absSoc = prev.batteryAbsSoc
        var batV = motorBatV ?: prev.batteryVoltage
        var cycles = prev.batteryCycles
        var lightsOn = prev.lightsOn

        if (includeSlowBms) {
            // Read lockChar once on initial connect; after that rely on writes & notifications
            if (!initialLockReadDone) {
                initialLockReadDone = true
                lockChar?.let { readCharSerialized(it) }
            }
            batteryChar?.let { readCharSerialized(it) }

            // Cowboy PCB (0x0A) — always fast and reliable on C1+
            val pcbSoc = readRaw(C1Registers.SLAVE_PCB, C1Registers.PCB_BATTERY_SOC.address, retries = 1, timeoutMs = 450L)
                ?.let { Modbus.decode(it, 1.0) }
            val pcbLight = readRaw(C1Registers.SLAVE_PCB, C1Registers.PCB_LIGHT_STATUS.address, retries = 1, timeoutMs = 450L)
                ?.let { it != 0 }
            if (pcbLight != null) lightsOn = pcbLight

            // Probe Smart BMS (0x02 for C1–C3, then 0x04 for C4+) once per connection
            if (bmsSlave == null) {
                val bms2Rel = readRaw(C1Registers.SLAVE_BMS, C1Registers.BMS_REL_SOC.address, retries = 1, timeoutMs = 450L)
                if (bms2Rel != null) {
                    bmsSlave = C1Registers.SLAVE_BMS
                    relSoc = bms2Rel.toDouble()
                } else {
                    val bms4Rel = readRaw(C1Registers.SLAVE_BMS_V2, C1Registers.BMS2_REL_SOC.address, retries = 1, timeoutMs = 450L)
                    if (bms4Rel != null) {
                        bmsSlave = C1Registers.SLAVE_BMS_V2
                        relSoc = bms4Rel.toDouble()
                    } else {
                        bmsSlave = 0
                        appendLog("INFO: No Smart BMS (0x02/0x04); using PCB + Motor + BLE Battery")
                    }
                }
            }

            when (bmsSlave) {
                C1Registers.SLAVE_BMS -> {
                    relSoc = readRaw(C1Registers.SLAVE_BMS, C1Registers.BMS_REL_SOC.address, retries = 1, timeoutMs = 450L)?.toDouble() ?: relSoc
                    absSoc = readRaw(C1Registers.SLAVE_BMS, C1Registers.BMS_ABS_SOC.address, retries = 1, timeoutMs = 450L)?.toDouble() ?: absSoc
                    batV = readRaw(C1Registers.SLAVE_BMS, C1Registers.BMS_VOLTAGE.address, retries = 1, timeoutMs = 450L)?.let { Modbus.decode(it, 10.0) } ?: batV
                    cycles = readRaw(C1Registers.SLAVE_BMS, C1Registers.BMS_CHARGE_CYCLES.address, retries = 1, timeoutMs = 450L)?.toDouble() ?: cycles
                }
                C1Registers.SLAVE_BMS_V2 -> {
                    relSoc = readRaw(C1Registers.SLAVE_BMS_V2, C1Registers.BMS2_REL_SOC.address, retries = 1, timeoutMs = 450L)?.toDouble() ?: relSoc
                    absSoc = readRaw(C1Registers.SLAVE_BMS_V2, C1Registers.BMS2_ABS_SOC.address, retries = 1, timeoutMs = 450L)?.toDouble() ?: absSoc
                    batV = readRaw(C1Registers.SLAVE_BMS_V2, C1Registers.BMS2_VOLTAGE.address, retries = 1, timeoutMs = 450L)?.let { Modbus.decode(it, 1000.0) } ?: batV
                    cycles = readRaw(C1Registers.SLAVE_BMS_V2, C1Registers.BMS2_CHARGE_CYCLES.address, retries = 1, timeoutMs = 450L)?.toDouble() ?: cycles
                }
                else -> {
                    // Fallback chain for Relative SoC: PCB 0x0A/42 -> Motor 0x01/267 -> BLE 0x2A19
                    relSoc = pcbSoc ?: motorBatSoc ?: bleBatteryPct ?: relSoc
                }
            }
        } else if (relSoc == null) {
            relSoc = motorBatSoc ?: bleBatteryPct
        }

        val motorAsleep = _locked.value == true
        return BikeTelemetry(
            speedKmh = if (motorAsleep) 0.0 else speedKmh,
            powerWatts = if (motorAsleep) 0.0 else powerWatts,
            batteryCurrentA = if (motorAsleep) 0.0 else batCurrentA,
            cadenceRpm = if (motorAsleep) 0.0 else cadenceRpm,
            controllerTempC = ctrlTemp,
            motorTempC = motorTemp,
            batteryRelSoc = relSoc,
            batteryAbsSoc = absSoc,
            batteryVoltage = batV,
            batteryCycles = cycles,
            lightsOn = lightsOn,
        )
    }
}
