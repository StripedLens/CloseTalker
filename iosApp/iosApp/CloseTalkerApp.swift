import SwiftUI

@main
struct CloseTalkerApp: App {
    @Environment(\.scenePhase) private var scenePhase
    @StateObject private var lifecycleManager = RadioLifecycleManager()

    var body: some Scene {
        WindowGroup {
            ContentView(lifecycleManager: lifecycleManager)
        }
        .onChange(of: scenePhase) { newPhase in
            lifecycleManager.handleScenePhase(newPhase)
        }
    }
}
