import Foundation

/// Modbus RTU framing + CRC-16/MODBUS (init 0xFFFF, reflected poly 0xA001, little-endian CRC)
/// over the Nordic UART BLE service.
enum Modbus {
    static let fcReadHolding: UInt8 = 0x03
    static let fcWriteMultiple: UInt8 = 0x10

    static func crc16(_ data: Data, count: Int? = nil) -> UInt16 {
        let len = count ?? data.count
        var crc: UInt16 = 0xFFFF
        for i in 0..<len {
            crc ^= UInt16(data[i])
            for _ in 0..<8 {
                let lsb = crc & 1
                crc >>= 1
                if lsb != 0 { crc ^= 0xA001 }
            }
        }
        return crc
    }

    static func appendCrc(_ payload: Data) -> Data {
        let crc = crc16(payload)
        var out = payload
        out.append(UInt8(crc & 0xFF))
        out.append(UInt8((crc >> 8) & 0xFF))
        return out
    }

    static func verifyCrc(_ frame: Data) -> Bool {
        guard frame.count >= 4 else { return false }
        let expected = crc16(frame, count: frame.count - 2)
        let actual = UInt16(frame[frame.count - 2]) | (UInt16(frame[frame.count - 1]) << 8)
        return expected == actual
    }

    /// FC 0x03: Read Holding Registers (8-byte frame with CRC).
    static func buildReadRequest(slave: UInt8, address: UInt16, count: UInt16 = 1) -> Data {
        appendCrc(Data([
            slave,
            fcReadHolding,
            UInt8((address >> 8) & 0xFF),
            UInt8(address & 0xFF),
            UInt8((count >> 8) & 0xFF),
            UInt8(count & 0xFF),
        ]))
    }

    /// FC 0x10: Write Single Register via Write Multiple Registers (11-byte frame with CRC).
    static func buildWriteRequest(slave: UInt8, address: UInt16, rawValue: UInt16) -> Data {
        appendCrc(Data([
            slave,
            fcWriteMultiple,
            UInt8((address >> 8) & 0xFF),
            UInt8(address & 0xFF),
            0x00,
            0x01,
            0x02,
            UInt8((rawValue >> 8) & 0xFF),
            UInt8(rawValue & 0xFF),
        ]))
    }

    /// Parses a FC 0x03 response: [slave, 0x03, byteCount, hi0, lo0, ..., crcLo, crcHi].
    static func parseReadResponse(_ frame: Data, expectedSlave: UInt8) -> [UInt16]? {
        guard frame.count >= 7, verifyCrc(frame) else { return nil }
        guard frame[0] == expectedSlave, frame[1] == fcReadHolding else { return nil }
        let byteCount = Int(frame[2])
        guard byteCount > 0, byteCount % 2 == 0, frame.count == 5 + byteCount else { return nil }
        return (0..<(byteCount / 2)).map { i in
            (UInt16(frame[3 + i * 2]) << 8) | UInt16(frame[4 + i * 2])
        }
    }

    static func isValidWriteAck(_ frame: Data, expectedSlave: UInt8, expectedAddress: UInt16) -> Bool {
        guard frame.count >= 8, verifyCrc(frame) else { return false }
        guard frame[0] == expectedSlave, frame[1] == fcWriteMultiple else { return false }
        let addr = (UInt16(frame[2]) << 8) | UInt16(frame[3])
        return addr == expectedAddress
    }

    static func decode(_ raw: UInt16, scale: Double, signed: Bool = false) -> Double {
        let val = signed ? Double(Int16(bitPattern: raw)) : Double(raw)
        return val / scale
    }

    static func encode(_ physical: Double, scale: Double) -> UInt16 {
        let rounded = Int((physical * scale).rounded())
        return UInt16(truncatingIfNeeded: rounded)
    }

    static func hex(_ data: Data) -> String {
        data.map { String(format: "%02X", $0) }.joined(separator: " ")
    }
}
