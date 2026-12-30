import SwiftUI

@main
struct CALTApp: App {
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            ContentView()
                .preferredColorScheme(.dark)
                .onAppear {
                    TelemetryStore.shared.markOpen()
                    Task { await BlockStore.shared.syncFromPC() }
                }
        }
        .onChange(of: scenePhase) { phase in
            if phase == .active {
                TelemetryStore.shared.resume()
                Task { await BlockStore.shared.syncFromPC() }
            } else {
                TelemetryStore.shared.pause()
            }
        }
    }
}
