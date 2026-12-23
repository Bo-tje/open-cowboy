package com.cowboy.c1

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModbusTest {

    @Test
    fun resetPcbFrameMatchesExpectedModbusCrc() {
        // Known-good PCB Reset frame: Slave 0x0A, FC 0x10, Reg 0x00F2, Val 1, CRC 0x01 0xB2
        val expected = byteArrayOf(
            0x0A, 0x10, 0x00, 0xF2.toByte(), 0x00, 0x01, 0x02, 0x00, 0x01, 0x01, 0xB2.toByte()
        )
        val actual = Modbus.buildWriteRequest(C1Registers.SLAVE_PCB, 0x00F2, 1)
        assertArrayEquals(expected, actual)
        assertTrue(Modbus.verifyCrc(actual))
    }

    @Test
    fun readResponseParsingAndScaling() {
        // Simulate BMS voltage response: Slave 0x02, FC 0x03, 2 bytes, raw 395 -> 39.5 V
        val frame = Modbus.appendCrc(byteArrayOf(0x02, 0x03, 0x02, 0x01, 0x8B.toByte()))
        val regs = Modbus.parseReadResponse(frame, expectedSlave = 0x02)
        assertNotNull(regs)
        assertEquals(1, regs!!.size)
        assertEquals(395, regs[0])
        assertEquals(39.5, Modbus.decode(regs[0], C1Registers.BMS_VOLTAGE.scale), 1e-6)

        // Corrupt a byte -> must fail CRC
        frame[4] = (frame[4].toInt() xor 0x01).toByte()
        assertFalse(Modbus.verifyCrc(frame))
        assertNull(Modbus.parseReadResponse(frame, expectedSlave = 0x02))
    }

    @Test
    fun fieldWeakeningAndSignedDecode() {
        // 15% * 40.96 = 614.4 -> 614 (0x0266)
        assertEquals(614, Modbus.encode(15.0, C1Registers.MOTOR_FIELD_WEAKENING.scale))
        // Signed negative current: -32 raw / 32.0 = -1.0 A
        assertEquals(-1.0, Modbus.decode(0xFFE0, C1Registers.MOTOR_BATTERY_CURRENT.scale, signed = true), 1e-6)
    }
}
