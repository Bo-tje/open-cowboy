import SwiftUI

@main
struct OpenCowboyApp: App {
    @StateObject private var ble = CowboyBleManager()

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(ble)
                .preferredColorScheme(.dark)
        }
    }
}
