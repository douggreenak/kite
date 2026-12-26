import KiteCore
import SwiftUI

@main struct KiteApp: App {
    @Environment(\.scenePhase) private var phase
    var body: some Scene {
        WindowGroup {
            Root().environmentObject(Model.shared).environmentObject(Drone.shared).preferredColorScheme(.dark).tint(.sky)
                .onAppear { UIApplication.shared.isIdleTimerDisabled = true; Drone.shared.start() }
        }.onChange(of: phase) { _, p in if p == .background { Model.shared.background() } }
    }
}

extension Color {
    static let sky = Color(red: 0.36, green: 0.78, blue: 1), sun = Color(red: 1, green: 0.78, blue: 0.34), stop = Color(red: 0.9, green: 0.22, blue: 0.23), night = Color(red: 0.06, green: 0.09, blue: 0.125)
}

/// Waypoints and mapping: planning, watching the mission, records and settings.
struct Tabs: View {
    let home: () -> Void
    @State private var tab = 0
    @State private var launch: Mission?
    var body: some View {
        TabView(selection: Binding(get: { tab }, set: { if $0 == 9 { home() } else { tab = $0 } })) {
            Color.night.tabItem { Label("Home", systemImage: "house.fill") }.tag(9)
            FlyView(launch: $launch).tabItem { Label("Fly", systemImage: "paperplane.fill") }.tag(0)
            PlanView { launch = $0; tab = 0 }.tabItem { Label("Plan", systemImage: "map") }.tag(1)
            FlightsView().tabItem { Label("Flights", systemImage: "list.bullet") }.tag(2)
            SettingsView().tabItem { Label("Settings", systemImage: "gearshape") }.tag(3)
        }
    }
}
