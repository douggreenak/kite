import KiteCore
import SwiftUI

/// The demo app has no DJI code, so it runs in the simulator and on any iPhone.
@MainActor final class Drone: ObservableObject {
    static let shared = Drone()
    static let isReal = false
    @Published var status = "Demo build: simulated drone only."
    var link: DroneLink? { nil }
    func start() {}
    var frame: CVPixelBuffer? { nil }
}

struct RealVideo: View { var body: some View { Color.black } }
