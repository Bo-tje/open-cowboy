import XCTest
@testable import OpenCowboy

final class ModbusTests: XCTestCase {

    func testResetPcbFrameCrcMatchesExpected() {
        let expected = Data([0x0A, 0x10, 0x00, 0xF2, 0x00, 0x01, 0x02, 0x00, 0x01, 0x01, 0xB2])
        let actual = Modbus.buildWriteRequest(slave: CowboyRegisters.slavePcb, address: 0x00F2, rawValue: 1)
        XCTAssertEqual(actual, expected)
        XCTAssertTrue(Modbus.verifyCrc(actual))
    }

    func testReadResponseParsingAndScaling() {
        let frame = Modbus.appendCrc(Data([0x02, 0x03, 0x02, 0x01, 0x8B]))
        let regs = Modbus.parseReadResponse(frame, expectedSlave: 0x02)
        XCTAssertEqual(regs, [395])
        XCTAssertEqual(Modbus.decode(395, scale: 10.0), 39.5, accuracy: 1e-6)

        var bad = frame
        bad[4] ^= 0x01
        XCTAssertFalse(Modbus.verifyCrc(bad))
        XCTAssertNil(Modbus.parseReadResponse(bad, expectedSlave: 0x02))
    }

    func testSignedDecodeAndRangeEstimate() {
        XCTAssertEqual(Modbus.encode(15.0, scale: 40.96), 614)
        XCTAssertEqual(Modbus.decode(0xFFE0, scale: 32.0, signed: true), -1.0, accuracy: 1e-6)
        XCTAssertEqual(BikeMath.estimateRangeKm(soc: 50.0, whPerKm: 9.0) ?? 0, 20.0, accuracy: 1e-6)
        XCTAssertEqual(BikeMath.evaluateAlerts(BikeTelemetry(controllerTempC: 78, motorTempC: 80, batteryVoltage: 31.8)).count, 3)
    }
}
