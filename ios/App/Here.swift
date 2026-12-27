import AVFoundation
import CoreLocation
import KiteCore
import SwiftUI

/// Where the pilot stands and which way they face. Runs only while a flying screen is open. Nothing leaves the phone.
@MainActor final class Here: NSObject, ObservableObject, @preconcurrency CLLocationManagerDelegate {
    static let shared = Here()
    @Published private(set) var place: GeoPoint?
    /// True compass direction of the phone, or nil when it has no compass.
    @Published private(set) var facing: Double?
    private var accuracy = 999.0, at = Date.distantPast
    private let m = CLLocationManager()
    /// Good enough to bring the drone back to.
    var good: GeoPoint? { accuracy <= 20 && -at.timeIntervalSinceNow < 15 ? place : nil }

    func start(ask: Bool) {
        m.delegate = self; m.desiredAccuracy = kCLLocationAccuracyBest; m.headingFilter = 2
        if m.authorizationStatus == .notDetermined, ask { m.requestWhenInUseAuthorization() } // the demo never asks
        if CLLocationManager.headingAvailable() { m.startUpdatingHeading() }
        if [.authorizedWhenInUse, .authorizedAlways].contains(m.authorizationStatus) { m.startUpdatingLocation() }
    }
    func stop() { m.stopUpdatingHeading(); m.stopUpdatingLocation(); facing = nil }
    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) { if [.authorizedWhenInUse, .authorizedAlways].contains(manager.authorizationStatus) { manager.startUpdatingLocation() } }
    func locationManager(_ manager: CLLocationManager, didUpdateLocations l: [CLLocation]) { guard let x = l.last, x.horizontalAccuracy >= 0 else { return }; place = GeoPoint(lat: x.coordinate.latitude, lon: x.coordinate.longitude); accuracy = x.horizontalAccuracy; at = x.timestamp }
    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {}
    func locationManager(_ manager: CLLocationManager, didUpdateHeading h: CLHeading) {
        // The screen and the phone name their sides the opposite way round.
        let side: UIInterfaceOrientation = UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.interfaceOrientation }.first ?? .portrait
        let want: CLDeviceOrientation = side == .landscapeRight ? .landscapeLeft : side == .landscapeLeft ? .landscapeRight : side == .portraitUpsideDown ? .portraitUpsideDown : .portrait
        if manager.headingOrientation != want { manager.headingOrientation = want; return }
        if h.headingAccuracy >= 0 { facing = h.trueHeading >= 0 ? h.trueHeading : h.magneticHeading }
    }
}

/// Reads important things out loud, over whatever else is playing.
final class Speaker: NSObject, Voice {
    static let shared = Speaker()
    private let v = AVSpeechSynthesizer()
    func say(text: String) {
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .voicePrompt, options: [.mixWithOthers, .duckOthers])
        if text.hasPrefix("Stopped") { v.stopSpeaking(at: .immediate) }
        let u = AVSpeechUtterance(string: text); u.voice = AVSpeechSynthesisVoice(language: "en-US"); v.speak(u)
    }
}

/// Turns on what only a flying screen needs: the pilot's place, the compass and the voice.
struct Flying: ViewModifier {
    @EnvironmentObject var model: Model
    @AppStorage("voice") private var voice = true
    func body(content: Content) -> some View {
        content.onAppear { Here.shared.start(ask: Drone.isReal && !model.simulated); model.session.voice = voice ? Speaker.shared : nil }
            .onDisappear { Here.shared.stop(); model.session.voice = nil }.onChange(of: voice) { model.session.voice = voice ? Speaker.shared : nil }
    }
}

/// The round dial: where the drone and home are around the pilot, which way the drone points, and how it leans.
struct DialView: View {
    @EnvironmentObject var model: Model
    @ObservedObject var ticker: Ticker
    @ObservedObject private var here = Here.shared
    var body: some View {
        let t = model.session.telemetry, d = Dial.companion.of(t: t, pilot: here.place, facing: here.facing.map { KotlinDouble(double: $0) })
        Canvas { g, s in
            let r = min(s.width, s.height) / 2, c = CGPoint(x: s.width / 2, y: s.height / 2)
            let at = { (e: Double, n: Double) in CGPoint(x: c.x + e * (r - 9), y: c.y - n * (r - 9)) }
            let dot = { (p: CGPoint, z: Double) in Path(ellipseIn: CGRect(x: p.x - z, y: p.y - z, width: 2 * z, height: 2 * z)) }
            // The dark half is the ground, as the drone sees it.
            var q = g; q.translateBy(x: c.x, y: c.y); q.rotate(by: .degrees(-t.roll)); q.fill(Path(CGRect(x: -2 * r, y: t.pitch / 45 * r, width: 4 * r, height: 3 * r)), with: .color(.black.opacity(0.65)))
            g.stroke(dot(c, r / 2), with: .color(.white.opacity(0.25))); g.stroke(dot(c, r - 1.5), with: .color(.white.opacity(0.6)), lineWidth: 2)
            let a = d.north * .pi / 180; g.draw(Text("N").font(.caption2.weight(.black)).foregroundStyle(Color(red: 1, green: 0.54, blue: 0.5)), at: at(sin(a), cos(a)))
            let home = { (g: GraphicsContext, p: CGPoint) in g.fill(dot(p, 7), with: .color(.green)); g.draw(Text("H").font(.system(size: 9, weight: .black)).foregroundStyle(.white), at: p) }
            if d.aroundPilot { g.fill(dot(c, 4), with: .color(.sky)); if let h = d.home { home(g, at(h.e, h.n)) } } else { home(g, c) }
            if let p = d.drone { var q = g; let w = at(p.e, p.n); q.translateBy(x: w.x, y: w.y); q.rotate(by: .degrees(d.nose))
                let k = Path { $0.move(to: .init(x: 0, y: -8)); $0.addLine(to: .init(x: 6, y: 6.5)); $0.addLine(to: .init(x: 0, y: 3)); $0.addLine(to: .init(x: -6, y: 6.5)); $0.closeSubpath() }; q.fill(k, with: .color(.sun)); q.stroke(k, with: .color(.black.opacity(0.5))) }
        }.background(Color(red: 0.09, green: 0.19, blue: 0.25).opacity(0.8)).clipShape(Circle()).accessibilityElement().accessibilityLabel(words(d))
    }
    private func words(_ d: Dial) -> String {
        guard let p = d.drone, p.length > 0.03 else { return "Direction dial. The drone is here." }
        let a = atan2(p.e, p.n) * 180 / .pi
        return "Direction dial. The drone is " + (abs(a) < 30 ? "ahead" : abs(a) > 150 ? "behind" : a > 0 ? "to the right" : "to the left") + (here.facing == nil ? ", with north ahead." : " of you.")
    }
}

/// Everything about the drone's health in one place.
struct HealthPanel: View {
    @EnvironmentObject var model: Model
    @ObservedObject var ticker: Ticker
    let close: () -> Void
    var body: some View {
        NavigationStack { List { ForEach(Array(model.session.checks().enumerated()), id: \.offset) { _, c in LabeledContent(c.name) { Text((c.bad ? "! " : "") + c.value).bold().foregroundStyle(c.bad ? Color.stop : .primary) } } }
            .navigationTitle("Drone status").navigationBarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done", action: close) } } }
    }
}

/// A short course for a new pilot.
struct GuideView: View {
    let back: () -> Void
    @State private var open = 0
    var body: some View {
        NavigationStack { List {
            ForEach(Array(Guide.shared.lessons.enumerated()), id: \.offset) { i, l in DisclosureGroup(isExpanded: Binding(get: { open == i }, set: { open = $0 ? i : -1 })) { ForEach(l.steps, id: \.self) { Text($0) } } label: { Text("\(i + 1). \(l.title)").bold() } }
            Text("Try all of it with the simulated drone first. Choose it in App settings.").foregroundStyle(.secondary)
        }.navigationTitle("How to fly").toolbar { ToolbarItem(placement: .cancellationAction) { Button("Back", action: back) } } }
    }
}
