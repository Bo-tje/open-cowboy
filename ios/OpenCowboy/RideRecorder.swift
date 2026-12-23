import CoreLocation
import Foundation

struct BikeTelemetry {
    var speedKmh: Double?
    var powerWatts: Double?
    var batteryCurrentA: Double?
    var cadenceRpm: Double?
    var controllerTempC: Double?
    var motorTempC: Double?
    var batteryRelSoc: Double?
    var batteryAbsSoc: Double?
    var batteryVoltage: Double?
    var batteryCycles: Double?
    var lightsOn: Bool?
}

struct ParkedLocation: Codable {
    let lat: Double
    let lon: Double
    let savedAt: Date
}

struct TrackPoint {
    let lat: Double
    let lon: Double
    let ele: Double?
    let time: Date
    let watts: Double?
    let cadenceRpm: Double?
}

struct RideStats {
    var recording = false
    var elapsedSec: Int = 0
    var distanceKm: Double = 0
    var avgSpeedKmh: Double = 0
    var energyWh: Double = 0
    var whPerKm: Double = 0
    var pointsCount: Int = 0
}

enum BikeMath {
    static let packWh = 360.0
    static let defaultWhPerKm = 9.0

    static func estimateRangeKm(soc: Double?, whPerKm: Double = defaultWhPerKm) -> Double? {
        guard let soc else { return nil }
        let clampedSoc = min(max(soc, 0), 100)
        let eff = min(max(whPerKm, 4.0), 25.0)
        return (packWh * (clampedSoc / 100.0)) / eff
    }

    static func evaluateAlerts(_ t: BikeTelemetry) -> [String] {
        var out: [String] = []
        if let m = t.motorTempC, m >= 75 { out.append("High motor temp: \(Int(m.rounded()))°C") }
        if let c = t.controllerTempC, c >= 75 { out.append("High controller temp: \(Int(c.rounded()))°C") }
        if let v = t.batteryVoltage, v >= 10 && v <= 32.5 {
            out.append(String(format: "Low battery voltage: %.1f V", v))
        }
        return out
    }

    static func haversineMeters(_ lat1: Double, _ lon1: Double, _ lat2: Double, _ lon2: Double) -> Double {
        let r = 6_371_000.0
        let dLat = (lat2 - lat1) * .pi / 180
        let dLon = (lon2 - lon1) * .pi / 180
        let a = sin(dLat / 2) * sin(dLat / 2) +
            cos(lat1 * .pi / 180) * cos(lat2 * .pi / 180) *
            sin(dLon / 2) * sin(dLon / 2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }

    static func buildGpxXml(_ track: [TrackPoint]) -> String {
        let iso = ISO8601DateFormatter()
        iso.formatOptions = [.withInternetDateTime]
        var s = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
        s += "<gpx version=\"1.1\" creator=\"OpenCowboy\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n"
        s += "  <trk><name>Open Cowboy Ride</name><trkseg>\n"
        for p in track {
            s += String(format: "    <trkpt lat=\"%.6f\" lon=\"%.6f\">", p.lat, p.lon)
            if let ele = p.ele { s += String(format: "<ele>%.1f</ele>", ele) }
            s += "<time>\(iso.string(from: p.time))</time>"
            if p.watts != nil || p.cadenceRpm != nil {
                s += "<extensions>"
                if let w = p.watts { s += "<power>\(Int(w))</power>" }
                if let c = p.cadenceRpm { s += "<cadence>\(Int(c))</cadence>" }
                s += "</extensions>"
            }
            s += "</trkpt>\n"
        }
        s += "  </trkseg></trk>\n</gpx>\n"
        return s
    }
}

@MainActor
final class RideRecorder: NSObject, ObservableObject, CLLocationManagerDelegate {
    @Published private(set) var stats = RideStats()
    @Published private(set) var parkedLocation: ParkedLocation?
    @Published private(set) var rollingWhPerKm: Double = BikeMath.defaultWhPerKm
    @Published private(set) var lastGpxUrl: URL?

    private let locationManager = CLLocationManager()
    private var points: [TrackPoint] = []
    private var startDate = Date()
    private var lastPowerTime = Date()
    private var distanceMeters = 0.0
    private var energyWh = 0.0
    private var latestTelemetry = BikeTelemetry()

    override init() {
        super.init()
        locationManager.delegate = self
        locationManager.desiredAccuracy = kCLLocationAccuracyBest
        locationManager.distanceFilter = 2
        if let data = UserDefaults.standard.data(forKey: "parked_loc"),
           let loc = try? JSONDecoder().decode(ParkedLocation.self, from: data) {
            parkedLocation = loc
        }
        let savedEff = UserDefaults.standard.double(forKey: "rolling_wh_km")
        if savedEff >= 4 && savedEff <= 25 { rollingWhPerKm = savedEff }
    }

    func requestLocationPermission() {
        locationManager.requestWhenInUseAuthorization()
    }

    func captureParkedLocation() {
        guard let loc = locationManager.location else { return }
        let parked = ParkedLocation(lat: loc.coordinate.latitude, lon: loc.coordinate.longitude, savedAt: Date())
        parkedLocation = parked
        if let data = try? JSONEncoder().encode(parked) {
            UserDefaults.standard.set(data, forKey: "parked_loc")
        }
    }

    func start() {
        requestLocationPermission()
        points.removeAll()
        startDate = Date()
        lastPowerTime = startDate
        distanceMeters = 0
        energyWh = 0
        lastGpxUrl = nil
        stats = RideStats(recording: true)
        locationManager.startUpdatingLocation()
    }

    func stop() {
        locationManager.stopUpdatingLocation()
        publishStats(recording: false)
        if stats.whPerKm >= 3 && stats.whPerKm <= 30 {
            rollingWhPerKm = rollingWhPerKm * 0.7 + stats.whPerKm * 0.3
            UserDefaults.standard.set(rollingWhPerKm, forKey: "rolling_wh_km")
        }
        if !points.isEmpty {
            let url = FileManager.default.temporaryDirectory.appendingPathComponent("open-cowboy-ride.gpx")
            try? BikeMath.buildGpxXml(points).write(to: url, atomically: true, encoding: .utf8)
            lastGpxUrl = url
        }
    }

    func onTelemetry(_ t: BikeTelemetry) {
        latestTelemetry = t
        guard stats.recording else { return }
        let now = Date()
        if let w = t.powerWatts, w > 0 {
            let dtHours = min(max(now.timeIntervalSince(lastPowerTime), 0), 10) / 3600.0
            energyWh += w * dtHours
        }
        lastPowerTime = now
        publishStats(recording: true)
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let loc = locations.last else { return }
        Task { @MainActor in
            guard self.stats.recording else { return }
            if let prev = self.points.last {
                let seg = BikeMath.haversineMeters(prev.lat, prev.lon, loc.coordinate.latitude, loc.coordinate.longitude)
                if seg >= 0.5 && seg <= 250 { self.distanceMeters += seg }
            }
            self.points.append(TrackPoint(
                lat: loc.coordinate.latitude,
                lon: loc.coordinate.longitude,
                ele: loc.verticalAccuracy >= 0 ? loc.altitude : nil,
                time: loc.timestamp,
                watts: self.latestTelemetry.powerWatts,
                cadenceRpm: self.latestTelemetry.cadenceRpm
            ))
            self.publishStats(recording: true)
        }
    }

    private func publishStats(recording: Bool) {
        let elapsed = max(0, Int(Date().timeIntervalSince(startDate)))
        let distKm = distanceMeters / 1000.0
        let avg = elapsed > 0 ? distKm / (Double(elapsed) / 3600.0) : 0
        let eff = distKm >= 0.05 ? energyWh / distKm : 0
        stats = RideStats(
            recording: recording,
            elapsedSec: elapsed,
            distanceKm: distKm,
            avgSpeedKmh: avg,
            energyWh: energyWh,
            whPerKm: eff,
            pointsCount: points.count
        )
    }
}
