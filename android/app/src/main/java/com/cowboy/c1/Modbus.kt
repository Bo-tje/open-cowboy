package com.cowboy.c1

import kotlin.math.roundToInt

/**
 * Modbus RTU framing + CRC-16/MODBUS (init 0xFFFF, reflected poly 0xA001, little-endian CRC)
 * over the Nordic UART BLE service.
 */
object Modbus {
    const val FC_READ_HOLDING: Byte = 0x03
    const val FC_WRITE_MULTIPLE: Byte = 0x10

    fun crc16(data: ByteArray, length: Int = data.size): Int {
        var crc = 0xFFFF
        for (i in 0 until length) {
            crc = crc xor (data[i].toInt() and 0xFF)
            repeat(8) {
                val lsb = crc and 1
                crc = crc ushr 1
                if (lsb != 0) crc = crc xor 0xA001
            }
        }
        return crc and 0xFFFF
    }

    fun appendCrc(payload: ByteArray): ByteArray {
        val crc = crc16(payload)
        return payload.copyOf(payload.size + 2).apply {
            this[payload.size] = (crc and 0xFF).toByte()
            this[payload.size + 1] = ((crc ushr 8) and 0xFF).toByte()
        }
    }

    fun verifyCrc(frame: ByteArray): Boolean {
        if (frame.size < 4) return false
        val expected = crc16(frame, frame.size - 2)
        val actual = (frame[frame.size - 2].toInt() and 0xFF) or
            ((frame[frame.size - 1].toInt() and 0xFF) shl 8)
        return expected == actual
    }

    /** FC 0x03: Read Holding Registers (8-byte frame with CRC). */
    fun buildReadRequest(slave: Int, address: Int, count: Int = 1): ByteArray = appendCrc(
        byteArrayOf(
            slave.toByte(),
            FC_READ_HOLDING,
            ((address ushr 8) and 0xFF).toByte(),
            (address and 0xFF).toByte(),
            ((count ushr 8) and 0xFF).toByte(),
            (count and 0xFF).toByte(),
        )
    )

    /** FC 0x10: Write Single Register via Write Multiple Registers (11-byte frame with CRC). */
    fun buildWriteRequest(slave: Int, address: Int, rawValue: Int): ByteArray = appendCrc(
        byteArrayOf(
            slave.toByte(),
            FC_WRITE_MULTIPLE,
            ((address ushr 8) and 0xFF).toByte(),
            (address and 0xFF).toByte(),
            0x00,
            0x01,
            0x02,
            ((rawValue ushr 8) and 0xFF).toByte(),
            (rawValue and 0xFF).toByte(),
        )
    )

    /**
     * Parses a FC 0x03 response: [slave, 0x03, byteCount, hi0, lo0, ..., crcLo, crcHi].
     * Returns unsigned 16-bit register values, or null if frame/CRC/header is invalid.
     */
    fun parseReadResponse(frame: ByteArray, expectedSlave: Int): IntArray? {
        if (frame.size < 7 || !verifyCrc(frame)) return null
        if ((frame[0].toInt() and 0xFF) != expectedSlave) return null
        if (frame[1] != FC_READ_HOLDING) return null
        val byteCount = frame[2].toInt() and 0xFF
        if (byteCount == 0 || byteCount % 2 != 0 || frame.size != 5 + byteCount) return null
        val count = byteCount / 2
        return IntArray(count) { i ->
            val hi = frame[3 + i * 2].toInt() and 0xFF
            val lo = frame[4 + i * 2].toInt() and 0xFF
            (hi shl 8) or lo
        }
    }

    /** Parses a FC 0x10 write acknowledgement (8 bytes: [slave, 0x10, addrHi, addrLo, cntHi, cntLo, crcLo, crcHi]). */
    fun isValidWriteAck(frame: ByteArray, expectedSlave: Int, expectedAddress: Int): Boolean {
        if (frame.size < 8 || !verifyCrc(frame)) return false
        if ((frame[0].toInt() and 0xFF) != expectedSlave) return false
        if (frame[1] != FC_WRITE_MULTIPLE) return false
        val addr = ((frame[2].toInt() and 0xFF) shl 8) or (frame[3].toInt() and 0xFF)
        return addr == expectedAddress
    }

    fun decode(rawUint16: Int, scale: Double, signed: Boolean = false): Double {
        val value = if (signed && rawUint16 >= 0x8000) rawUint16 - 0x10000 else rawUint16
        return value.toDouble() / scale
    }

    fun encode(physical: Double, scale: Double): Int =
        (physical * scale).roundToInt() and 0xFFFF

    fun ByteArray.toHex(): String = joinToString(" ") { "%02X".format(it) }
}
