import SwiftUI
import UIKit

private extension Color {
    static let bgObsidian = Color(red: 0.035, green: 0.043, blue: 0.055)
    static let cardSurface = Color(red: 0.071, green: 0.086, blue: 0.114)
    static let cardBorder = Color(red: 0.133, green: 0.165, blue: 0.212)
    static let textMuted = Color(red: 0.545, green: 0.596, blue: 0.663)
    static let accentEmerald = Color(red: 0.290, green: 0.871, blue: 0.502)
    static let accentAmber = Color(red: 0.984, green: 0.749, blue: 0.141)
    static let accentCoral = Color(red: 0.973, green: 0.443, blue: 0.443)
}

struct ContentView: View {
    @EnvironmentObject var ble: CowboyBleManager
    @State private var keepAwake = true
    @State private var selectedTab = 0

    var body: some View {
        TabView(selection: $selectedTab) {
            RideTabView(recorder: ble.recorder, selectedTab: $selectedTab, keepAwake: $keepAwake)
                .tabItem { Label("Ride", systemImage: "gauge.with.dots.needle.67percent") }
                .tag(0)

            TuneTabView()
                .tabItem { Label("Tune", systemImage: "slider.horizontal.3") }
                .tag(1)

            BikeTabView()
                .tabItem { Label("Bike", systemImage: "bicycle") }
                .tag(2)
        }
        .tint(.accentEmerald)
        .onAppear { UIApplication.shared.isIdleTimerDisabled = keepAwake }
        .onChange(of: keepAwake) { UIApplication.shared.isIdleTimerDisabled = $0 }
    }
}

// MARK: - Ride Cockpit Tab

private struct RideTabView: View {
    @EnvironmentObject var ble: CowboyBleManager
    @ObservedObject var recorder: RideRecorder
    @Binding var selectedTab: Int
    @Binding var keepAwake: Bool

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 14) {
                    if !ble.alerts.isEmpty {
                        VStack(alignment: .leading, spacing: 4) {
                            Text("Bike Alert").font(.headline).foregroundColor(.accentCoral)
                            ForEach(ble.alerts, id: \.self) { msg in
                                Text("• \(msg)").font(.caption).foregroundColor(.white)
                            }
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(14)
                        .background(Color.accentCoral.opacity(0.16), in: RoundedRectangle(cornerRadius: 18))
                        .overlay(RoundedRectangle(cornerRadius: 18).stroke(Color.accentCoral.opacity(0.5)))
                    }

                    if ble.state != .ready {
                        CockpitCard {
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text("Not connected").font(.headline)
                                    Text("Tap to scan and connect your bike").font(.caption).foregroundColor(.textMuted)
                                }
                                Spacer()
                                Button("Connect") { selectedTab = 2 }
                                    .buttonStyle(.borderedProminent)
                            }
                        }
                    }

                    SpeedGaugeView(telemetry: ble.telemetry)

                    // Tactile Lock & Lights Cards
                    HStack(spacing: 12) {
                        let isUnlocked = ble.state == .ready && ble.locked == false
                        Button {
                            guard ble.state == .ready else { return }
                            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                            ble.setLocked(isUnlocked)
                        } label: {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(isUnlocked ? "Unlocked" : "Locked")
                                    .font(.headline)
                                    .foregroundColor(isUnlocked ? .bgObsidian : .white)
                                Text(ble.state != .ready ? "Offline" : (isUnlocked ? "Tap to lock" : "Tap to unlock"))
                                    .font(.caption2)
                                    .foregroundColor(isUnlocked ? .bgObsidian.opacity(0.7) : .textMuted)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(14)
                            .background(isUnlocked ? Color.accentEmerald : Color.cardSurface, in: RoundedRectangle(cornerRadius: 20))
                            .overlay(RoundedRectangle(cornerRadius: 20).stroke(isUnlocked ? Color.accentEmerald : Color.cardBorder))
                        }

                        let lightsOn = ble.telemetry.lightsOn == true
                        Button {
                            guard ble.state == .ready else { return }
                            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                            Task { _ = await ble.setLights(!lightsOn) }
                        } label: {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(lightsOn ? "Lights ON" : "Lights OFF")
                                    .font(.headline)
                                    .foregroundColor(lightsOn ? .bgObsidian : .white)
                                Text(ble.state == .ready ? "Tap to toggle" : "Offline")
                                    .font(.caption2)
                                    .foregroundColor(lightsOn ? .bgObsidian.opacity(0.7) : .textMuted)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(14)
                            .background(lightsOn ? Color.accentAmber : Color.cardSurface, in: RoundedRectangle(cornerRadius: 20))
                            .overlay(RoundedRectangle(cornerRadius: 20).stroke(lightsOn ? Color.accentAmber : Color.cardBorder))
                        }
                    }

                    // Battery & Range Card
                    CockpitCard {
                        let soc = min(max(ble.telemetry.batteryRelSoc ?? 0, 0), 100)
                        let estKm = BikeMath.estimateRangeKm(soc: ble.telemetry.batteryRelSoc, whPerKm: ble.recorder.rollingWhPerKm)
                        HStack(alignment: .bottom) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(ble.state == .ready ? "BATTERY" : "BATTERY · LAST CONNECTED")
                                    .font(.caption2.bold()).tracking(1).foregroundColor(.textMuted)
                                HStack(alignment: .firstTextBaseline, spacing: 8) {
                                    Text(fmt(ble.telemetry.batteryRelSoc, "%", 0))
                                        .font(.system(size: 28, weight: .black).monospacedDigit())
                                    Text(estKm.map { "~\(Int($0.rounded())) km" } ?? "— km")
                                        .font(.headline).foregroundColor(.accentEmerald)
                                }
                            }
                            Spacer()
                            Text(fmt(ble.telemetry.batteryVoltage, "V", 1)).foregroundColor(.textMuted)
                        }
                        ProgressView(value: soc, total: 100)
                            .tint(soc <= 15 ? .accentCoral : (soc <= 30 ? .accentAmber : .accentEmerald))
                        HStack {
                            Text("Health \(fmt(ble.telemetry.batteryAbsSoc, "%", 0)) · Cycles \(fmt(ble.telemetry.batteryCycles, "", 0))")
                            Spacer()
                            Text("M \(fmt(ble.telemetry.motorTempC, "°C", 0)) · C \(fmt(ble.telemetry.controllerTempC, "°C", 0))")
                        }
                        .font(.caption2).foregroundColor(.textMuted)
                    }

                    // Parked Location
                    CockpitCard {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("LAST PARKED").font(.caption2.bold()).tracking(1).foregroundColor(.textMuted)
                                if let p = ble.recorder.parkedLocation {
                                    Text(String(format: "%.4f, %.4f", p.lat, p.lon)).font(.caption)
                                } else {
                                    Text("Auto-saved when locked or disconnected").font(.caption).foregroundColor(.textMuted)
                                }
                            }
                            Spacer()
                            if let p = ble.recorder.parkedLocation,
                               let url = URL(string: "http://maps.apple.com/?ll=\(p.lat),\(p.lon)&q=Cowboy+Bike") {
                                Link("Maps", destination: url).buttonStyle(.bordered)
                            }
                        }
                    }

                    // Trip Recorder
                    CockpitCard {
                        let s = ble.recorder.stats
                        HStack {
                            Text("TRIP RECORDER").font(.caption2.bold()).tracking(1).foregroundColor(.textMuted)
                            Spacer()
                            Text(formatDuration(s.elapsedSec)).font(.subheadline.monospaced().bold())
                                .foregroundColor(s.recording ? .accentEmerald : .white)
                        }
                        HStack {
                            MetricCol(label: "DIST", value: String(format: "%.2f km", s.distanceKm))
                            Spacer()
                            MetricCol(label: "AVG", value: String(format: "%.1f km/h", s.avgSpeedKmh))
                            Spacer()
                            MetricCol(label: "EFF", value: String(format: "%.1f Wh/km", s.whPerKm))
                        }
                        HStack(spacing: 10) {
                            Button(s.recording ? "Stop Ride" : "Start Ride") {
                                if s.recording { ble.recorder.stop() } else { ble.recorder.start() }
                            }
                            .buttonStyle(.borderedProminent)
                            .frame(maxWidth: .infinity)

                            if let gpx = ble.recorder.lastGpxUrl {
                                ShareLink(item: gpx) { Text("Share GPX") }
                                    .buttonStyle(.bordered)
                                    .frame(maxWidth: .infinity)
                            }
                        }
                    }
                }
                .padding(16)
            }
            .background(Color.bgObsidian.ignoresSafeArea())
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    HStack(spacing: 8) {
                        Text("OPEN COWBOY").font(.headline.weight(.black)).tracking(1.5)
                        Text(ble.state.rawValue)
                            .font(.caption2.bold())
                            .padding(.horizontal, 8).padding(.vertical, 3)
                            .background((ble.state == .ready ? Color.accentEmerald : Color.textMuted).opacity(0.18), in: Capsule())
                            .foregroundColor(ble.state == .ready ? .accentEmerald : .textMuted)
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button(keepAwake ? "Awake" : "Sleep") { keepAwake.toggle() }
                        .font(.caption.bold())
                        .foregroundColor(keepAwake ? .accentEmerald : .textMuted)
                }
            }
        }
    }
}

private struct SpeedGaugeView: View {
    let telemetry: BikeTelemetry

    var body: some View {
        let speed = min(max(telemetry.speedKmh ?? 0, 0), 40)
        let watts = max(telemetry.powerWatts ?? 0, 0)
        let color: Color = watts >= 280 ? .accentCoral : (watts >= 160 ? .accentAmber : .accentEmerald)

        CockpitCard {
            ZStack {
                Circle()
                    .trim(from: 0, to: 240.0 / 360.0)
                    .stroke(Color(red: 0.12, green: 0.145, blue: 0.188), style: StrokeStyle(lineWidth: 14, lineCap: .round))
                    .rotationEffect(.degrees(150))
                    .frame(width: 200, height: 200)

                Circle()
                    .trim(from: 0, to: (240.0 / 360.0) * min(speed / 35.0, 1.0))
                    .stroke(color, style: StrokeStyle(lineWidth: 14, lineCap: .round))
                    .rotationEffect(.degrees(150))
                    .frame(width: 200, height: 200)
                    .animation(.easeInOut(duration: 0.35), value: speed)

                VStack(spacing: 2) {
                    Text(String(format: "%.1f", speed))
                        .font(.system(size: 58, weight: .black).monospacedDigit())
                    Text("km/h").font(.subheadline).foregroundColor(.textMuted)
                }
                .padding(.top, 10)
            }
            .frame(maxWidth: .infinity)
            .frame(height: 210)

            Divider().overlay(Color.cardBorder)
            HStack {
                MetricCol(label: "POWER", value: fmt(telemetry.powerWatts, "W", 0))
                Spacer()
                MetricCol(label: "CADENCE", value: fmt(telemetry.cadenceRpm, "rpm", 0))
                Spacer()
                MetricCol(label: "CURRENT", value: fmt(telemetry.batteryCurrentA, "A", 1))
            }
            .padding(.top, 4)
        }
    }
}

// MARK: - Tune Tab

private struct TuneTabView: View {
    @EnvironmentObject var ble: CowboyBleManager
    @State private var saveToFlash = false
    @State private var customSpeed = 25.0
    @State private var customFw = 0.0
    @State private var status = ""

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 12) {
                    CockpitCard {
                        Toggle("Persist to Motor Flash", isOn: $saveToFlash)
                        Text("Off = temporary until battery is removed").font(.caption).foregroundColor(.textMuted)
                    }

                    ForEach(CowboyRegisters.presets) { preset in
                        CockpitCard {
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(preset.name).font(.headline)
                                    Text(preset.subtitle).font(.caption).foregroundColor(.textMuted)
                                }
                                Spacer()
                                Button("Apply") {
                                    Task {
                                        let ok = await ble.applyPreset(preset, saveToFlash: saveToFlash)
                                        status = ok ? "Applied \(preset.name)" : "Write failed"
                                    }
                                }
                                .buttonStyle(.borderedProminent)
                                .disabled(ble.state != .ready)
                            }
                        }
                    }

                    CockpitCard {
                        Text("CUSTOM MOTOR TUNING").font(.caption2.bold()).tracking(1).foregroundColor(.textMuted)
                        HStack { Text("Speed Limit"); Spacer(); Text("\(Int(customSpeed)) km/h").foregroundColor(.accentEmerald).bold() }
                        Slider(value: $customSpeed, in: 15...45, step: 1)
                        HStack { Text("Field Weakening"); Spacer(); Text("\(Int(customFw))%").foregroundColor(.accentEmerald).bold() }
                        Slider(value: $customFw, in: 0...20, step: 1)
                        HStack {
                            Button("Apply Custom") {
                                Task {
                                    let ok1 = await ble.writeRegister(CowboyRegisters.motorSpeedLimit, physicalValue: customSpeed, logFrames: true)
                                    let ok2 = await ble.writeRegister(CowboyRegisters.motorFieldWeakening, physicalValue: customFw, logFrames: true)
                                    status = (ok1 && ok2) ? "Custom tuning applied" : "Write failed"
                                }
                            }
                            .buttonStyle(.borderedProminent)
                            .disabled(ble.state != .ready)

                            Button("Save Flash") {
                                Task { status = (await ble.storeMotorFlash()) ? "Saved to flash" : "Flash save failed" }
                            }
                            .buttonStyle(.bordered)
                            .disabled(ble.state != .ready)
                        }
                    }

                    if !status.isEmpty {
                        Text(status).font(.caption).foregroundColor(.accentEmerald)
                    }
                }
                .padding(16)
            }
            .background(Color.bgObsidian.ignoresSafeArea())
            .navigationTitle("Tune")
        }
    }
}

// MARK: - Bike Tab

private struct BikeTabView: View {
    @EnvironmentObject var ble: CowboyBleManager
    @State private var showInspector = false
    @State private var confirmReset = false
    @State private var ledBrightness = 80.0
    @State private var autoOffMin = 15.0
    @State private var brakeSens = 10.0
    @State private var brakeOnLed = true
    @State private var status = ""

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 12) {
                    CockpitCard {
                        Toggle("Auto-Connect Saved Bike", isOn: $ble.autoConnect)
                        if ble.state != .disconnected {
                            Button("Disconnect", role: .destructive) { ble.disconnect() }
                                .buttonStyle(.bordered)
                                .frame(maxWidth: .infinity)
                        }
                    }

                    CockpitCard {
                        HStack {
                            Text("NEARBY BIKES").font(.caption2.bold()).tracking(1).foregroundColor(.textMuted)
                            Spacer()
                            Button("Scan") { ble.startScan() }.buttonStyle(.bordered)
                        }
                        if ble.discoveredBikes.isEmpty {
                            Text("Tap Scan while near your Cowboy bike.").font(.caption).foregroundColor(.textMuted)
                        } else {
                            ForEach(ble.discoveredBikes) { bike in
                                Button(bike.name) { ble.connect(bike) }
                                    .buttonStyle(.bordered)
                                    .frame(maxWidth: .infinity)
                            }
                        }
                    }

                    CockpitCard {
                        Text("TOP-TUBE LED & BRAKE LIGHT").font(.caption2.bold()).tracking(1).foregroundColor(.textMuted)
                        Text("LED Brightness: \(Int(ledBrightness))%").font(.caption)
                        Slider(value: $ledBrightness, in: 0...100, step: 1)
                        Text("Auto-Off: \(Int(autoOffMin) == 0 ? "Off" : "\(Int(autoOffMin)) min")").font(.caption)
                        Slider(value: $autoOffMin, in: 0...60, step: 1)
                        Text("Brake Sensitivity: \(Int(brakeSens)) / 16g").font(.caption)
                        Slider(value: $brakeSens, in: 1...32, step: 1)
                        Toggle("Mirror Brake on Top-Tube LEDs", isOn: $brakeOnLed).font(.caption)
                        HStack {
                            Button("Read") {
                                Task {
                                    if let v = await ble.readRaw(slave: CowboyRegisters.slavePcb, address: CowboyRegisters.pcbTubeLed.address) { ledBrightness = min(Double(v), 100) }
                                    if let v = await ble.readRaw(slave: CowboyRegisters.slavePcb, address: CowboyRegisters.pcbAutoOff.address) { autoOffMin = min(Double(v), 60) }
                                    if let v = await ble.readRaw(slave: CowboyRegisters.slavePcb, address: CowboyRegisters.pcbBrakeSens.address) { brakeSens = min(max(Double(v), 1), 32) }
                                    if let v = await ble.readRaw(slave: CowboyRegisters.slavePcb, address: CowboyRegisters.pcbBrakeOnLed.address) { brakeOnLed = (v != 0) }
                                    status = "Loaded PCB settings"
                                }
                            }
                            .buttonStyle(.bordered).disabled(ble.state != .ready)

                            Button("Apply PCB") {
                                Task {
                                    let a = await ble.writeRaw(slave: CowboyRegisters.slavePcb, address: CowboyRegisters.pcbTubeLed.address, rawValue: UInt16(ledBrightness), logFrames: true)
                                    let b = await ble.writeRaw(slave: CowboyRegisters.slavePcb, address: CowboyRegisters.pcbAutoOff.address, rawValue: UInt16(autoOffMin), logFrames: true)
                                    let c = await ble.writeRaw(slave: CowboyRegisters.slavePcb, address: CowboyRegisters.pcbBrakeSens.address, rawValue: UInt16(brakeSens), logFrames: true)
                                    let d = await ble.writeRaw(slave: CowboyRegisters.slavePcb, address: CowboyRegisters.pcbBrakeOnLed.address, rawValue: brakeOnLed ? 1 : 0, logFrames: true)
                                    status = (a && b && c && d) ? "PCB settings applied" : "Some writes failed"
                                }
                            }
                            .buttonStyle(.borderedProminent).disabled(ble.state != .ready)
                        }
                    }

                    CockpitCard {
                        Text("DEVELOPER TOOLS").font(.caption2.bold()).tracking(1).foregroundColor(.textMuted)
                        Button("Open Modbus Register Inspector") { showInspector = true }
                            .buttonStyle(.bordered).frame(maxWidth: .infinity)
                        Button("Reset Cowboy PCB", role: .destructive) { confirmReset = true }
                            .buttonStyle(.bordered).frame(maxWidth: .infinity)
                            .disabled(ble.state != .ready)
                    }

                    if !status.isEmpty {
                        Text(status).font(.caption).foregroundColor(.accentEmerald)
                    }
                }
                .padding(16)
            }
            .background(Color.bgObsidian.ignoresSafeArea())
            .navigationTitle("Bike")
            .sheet(isPresented: $showInspector) { InspectorSheet() }
            .alert("Reset Cowboy PCB?", isPresented: $confirmReset) {
                Button("Reset", role: .destructive) { Task { _ = await ble.resetPcb() } }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("This reboots the bike's main PCB and disconnects Bluetooth.")
            }
        }
    }
}

private struct InspectorSheet: View {
    @EnvironmentObject var ble: CowboyBleManager
    @Environment(\.dismiss) private var dismiss
    @State private var slave: UInt8 = CowboyRegisters.slaveMotor
    @State private var addrText = "229"
    @State private var scaleText = "256.0"
    @State private var writeText = ""
    @State private var result = "—"

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    Picker("Slave", selection: $slave) {
                        ForEach(CowboyRegisters.slaveNames, id: \.0) { id, label in
                            Text(label).tag(id)
                        }
                    }
                    .pickerStyle(.segmented)

                    HStack {
                        TextField("Addr (dec or 0x..)", text: $addrText).textFieldStyle(.roundedBorder)
                        TextField("Scale", text: $scaleText).textFieldStyle(.roundedBorder)
                    }

                    Button("Read Holding Register (0x03)") {
                        guard let addr = parseAddr(addrText) else { result = "Invalid address"; return }
                        let scale = Double(scaleText) ?? 1.0
                        Task {
                            if let raw = await ble.readRaw(slave: slave, address: addr, logFrames: true) {
                                let scaled = Modbus.decode(raw, scale: scale)
                                result = String(format: "Raw: %u (0x%04X) | Scaled: %.2f", raw, raw, scaled)
                            } else {
                                result = "Read failed / timeout"
                            }
                        }
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(ble.state != .ready)

                    Text(result).font(.caption.monospaced())

                    HStack {
                        TextField("Write value (scaled)", text: $writeText).textFieldStyle(.roundedBorder)
                        Button("Write") {
                            guard let addr = parseAddr(addrText), let phys = Double(writeText.replacingOccurrences(of: ",", with: ".")) else { return }
                            let raw = Modbus.encode(phys, scale: Double(scaleText) ?? 1.0)
                            Task {
                                let ok = await ble.writeRaw(slave: slave, address: addr, rawValue: raw, logFrames: true)
                                result = ok ? "Wrote \(raw)" : "Write failed"
                            }
                        }
                        .buttonStyle(.bordered)
                        .disabled(ble.state != .ready || writeText.isEmpty)
                    }

                    Divider()
                    Text("TX / RX LOG").font(.caption2.bold()).foregroundColor(.textMuted)
                    ForEach(ble.txRxLog.reversed(), id: \.self) { line in
                        Text(line).font(.system(size: 11, design: .monospaced))
                    }
                }
                .padding(16)
            }
            .background(Color.bgObsidian.ignoresSafeArea())
            .navigationTitle("Modbus Inspector")
            .toolbar { ToolbarItem(placement: .topBarTrailing) { Button("Done") { dismiss() } } }
        }
    }

    private func parseAddr(_ s: String) -> UInt16? {
        let t = s.trimmingCharacters(in: .whitespaces)
        if t.lowercased().hasPrefix("0x") { return UInt16(t.dropFirst(2), radix: 16) }
        return UInt16(t, radix: 10)
    }
}

// MARK: - Helpers

private struct CockpitCard<Content: View>: View {
    @ViewBuilder let content: Content
    var body: some View {
        VStack(alignment: .leading, spacing: 10) { content }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(16)
            .background(Color.cardSurface, in: RoundedRectangle(cornerRadius: 22))
            .overlay(RoundedRectangle(cornerRadius: 22).stroke(Color.cardBorder))
    }
}

private struct MetricCol: View {
    let label: String
    let value: String
    var body: some View {
        VStack(spacing: 2) {
            Text(value).font(.headline.bold().monospacedDigit())
            Text(label).font(.caption2).tracking(0.8).foregroundColor(.textMuted)
        }
    }
}

private func fmt(_ v: Double?, _ unit: String, _ decimals: Int = 1) -> String {
    guard let v else { return "—" }
    return String(format: "%.\(decimals)f%@", v, unit.isEmpty ? "" : " \(unit)")
}

private func formatDuration(_ sec: Int) -> String {
    let h = sec / 3600, m = (sec % 3600) / 60, s = sec % 60
    return h > 0 ? String(format: "%d:%02d:%02d", h, m, s) : String(format: "%02d:%02d", m, s)
}
