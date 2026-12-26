import KiteCore
import SwiftUI

/// Holds the questions and the launch sheet. It must not redraw with live data, or their buttons miss taps.
struct FlyView: View {
    @EnvironmentObject var model: Model
    @Binding var launch: Mission?
    @State private var ask: Ask?
    enum Ask: Identifiable { case takeOff, land, home; var id: Self { self } }

    var body: some View {
        let s = model.session!
        FlyLive(ticker: model.fast, launch: launch, ask: $ask)
        .sheet(item: $launch) { LaunchSheet(ticker: model.slow, mission: $0) { launch = nil } }
        .alert(item: $ask) { FlyView.question($0, model) }
    }

    static func question(_ a: Ask, _ model: Model) -> Alert {
        let s = model.session!
        switch a {
            case .takeOff: return Alert(title: Text("Take off?"), message: Text((model.airNotes([s.telemetry.position].compactMap { $0 }, s.limits.maxHeight).map(\.text) + s.problemsBeforeTakeoff() + ["The drone will rise about 4 feet and hover. Keep people and objects well clear."]).joined(separator: "\n\n")), primaryButton: .default(Text("Take off now")) { s.takeOff() }, secondaryButton: .cancel())
            case .land: return Alert(title: Text("Land here?"), message: Text("The drone will come straight down."), primaryButton: .default(Text("Land now")) { s.land() }, secondaryButton: .cancel())
            case .home: return Alert(title: Text("Return home?"), message: Text("The drone will climb to \(model.height(s.limits.returnHeight)) if it is lower, fly straight back and land. It cannot avoid obstacles."), primaryButton: .default(Text("Return now")) { s.goHome() }, secondaryButton: .cancel())
            }
    }
}

/// The route, the track flown so far and the drone.
struct FlyMap: View {
    @EnvironmentObject var model: Model
    @ObservedObject var ticker: Ticker
    let launch: Mission?
    var body: some View {
        let s = model.session!
        let route = (s.missionActive || s.missionPaused ? s.engine?.mission : nil) ?? launch
        // A long flight has thousands of points. The map only needs a few hundred.
        let all = s.track, every = max(3, all.count / 300)
        MapCard(ticker: ticker, content: MapContentData(route: route?.waypoints ?? [], area: route?.mapping?.area ?? [], numbered: route?.kind == .waypoints, track: stride(from: 0, to: all.count, by: every).map { GeoPoint(lat: all[$0].lat, lon: all[$0].lon) }))
            .task(id: s.telemetry.position == nil) { if let p = s.telemetry.position { await model.fetchAirspace([p]) } }
    }
}

struct FlyLive: View {
    @EnvironmentObject var model: Model
    @EnvironmentObject var drone: Drone
    @ObservedObject var ticker: Ticker
    let launch: Mission?
    @Binding var ask: FlyView.Ask?
    @State private var mapBig = false

    var body: some View {
        let s = model.session!, t = s.telemetry
        ZStack {
            Color.black.ignoresSafeArea()
            Group { if mapBig { FlyMap(ticker: model.slow, launch: launch) } else { CameraPicture(t: t) } }.ignoresSafeArea(edges: [.top, .horizontal])
            VStack(spacing: 8) {
                status(s, t)
                if let w = Self.warning(s, t) { note(w, .stop) }
                if let m = s.message, Clock.now() - s.messageAt < 8000 { note(m, .night.opacity(0.85)) }
                Spacer()
                HStack { Spacer(); VStack(spacing: 12) { cameraControls(s, t) } }
                Spacer()
                HStack(alignment: .bottom) {
                    Group { if mapBig { CameraPicture(t: t) } else { FlyMap(ticker: model.slow, launch: launch).allowsHitTesting(false) } }
                        .frame(width: 130, height: 110).clipShape(RoundedRectangle(cornerRadius: 12)).overlay(RoundedRectangle(cornerRadius: 12).stroke(.white.opacity(0.5)))
                        .contentShape(Rectangle()).onTapGesture { mapBig.toggle() }.accessibilityElement().accessibilityLabel("Swap map and camera").accessibilityAddTraits(.isButton)
                    Spacer()
                    flightControls(s, t)
                }
            }.padding(10)
        }
    }

    static func warning(_ s: KiteSession, _ t: Telemetry) -> String? {
        if !t.connected { return nil }
        if s.stale { return "Signal lost. These numbers are old." }
        if let w = t.warnings.first { return w }
        if t.windWarning { return "Strong wind." }
        if (1...20).contains(t.battery) { return "Battery low. Land now." }
        if t.flying, s.limits.maxHeight - t.height < 3 { return "At your height limit." }
        return t.flying && (t.distanceHome?.doubleValue ?? 0) > s.limits.maxDistance - 15 ? "At your distance limit." : nil
    }
    private func note(_ s: String, _ back: Color) -> some View { Text(s).fontWeight(.medium).foregroundStyle(.white).padding(.horizontal, 12).padding(.vertical, 8).background(back, in: RoundedRectangle(cornerRadius: 8)) }

    private func status(_ s: KiteSession, _ t: Telemetry) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            if !t.connected { Text(model.simulated ? "Starting simulator…" : drone.status) } else {
                HStack(spacing: 14) {
                    if model.simulated { Text("SIMULATOR").foregroundStyle(Color.sun).bold() }
                    Text(s.launching ? "Mission starting" : t.mode).foregroundStyle(Color.sky).bold()
                    if t.recording { Text("● \(model.time(Double(t.recordSeconds)))").foregroundStyle(Color.stop).bold() }
                }
                ViewThatFits {
                    HStack(spacing: 14) { stats(t) }
                    LazyVGrid(columns: Array(repeating: GridItem(.flexible(), alignment: .leading), count: 3), spacing: 4) { stats(t) }
                }
            }
        }.frame(maxWidth: .infinity, alignment: .leading).padding(10).background(Color.night.opacity(0.8), in: RoundedRectangle(cornerRadius: 10))
    }
    @ViewBuilder private func stats(_ t: Telemetry) -> some View {
        stat("Height", model.height(t.height)); stat("Away", t.distanceHome.map { model.far($0.doubleValue) } ?? "–"); stat("Speed", model.speed(t.groundSpeed))
        stat("Battery", "\(t.battery)%", t.battery <= 25); stat("GPS", "\(t.satellites)", !t.gpsGood); stat("Signal", "\(t.signal)%", t.signal < 40)
    }
    private func stat(_ n: String, _ v: String, _ bad: Bool = false) -> some View {
        HStack(spacing: 4) { Text(n).foregroundStyle(.secondary); Text(v).bold().monospacedDigit().foregroundStyle(bad ? Color.stop : .white) }.font(.subheadline).lineLimit(1).fixedSize().accessibilityElement(children: .combine)
    }

    @ViewBuilder private func cameraControls(_ s: KiteSession, _ t: Telemetry) -> some View {
        if t.connected {
            let busy = s.missionActive
            let say = { (w: String) in Reply { if let e = $0 { s.say(text: "\(w) failed: \(e)") } } }
            VStack(spacing: 12) {
                if !t.recording { Button(t.videoMode ? "Video" : "Photo") { s.link.setVideoMode(video: !t.videoMode, done: say("Camera mode")) }.buttonStyle(.borderedProminent).tint(.night) }
                Button {
                    if t.recording { s.link.stopVideo(done: say("Stop recording")) } else if t.videoMode { s.link.startVideo(done: say("Recording")) }
                    else { s.link.takePhoto(done: Reply { s.say(text: $0.map { "Photo failed: \($0)" } ?? "Photo taken.") }) }
                } label: {
                    ZStack { Circle().fill(.white).frame(width: 64); if t.recording { RoundedRectangle(cornerRadius: 5).fill(Color.stop).frame(width: 26, height: 26) } else { Circle().fill(t.videoMode ? Color.stop : Color(white: 0.84)).frame(width: 50) } }
                }.accessibilityLabel(t.recording ? "Stop recording" : t.videoMode ? "Record video" : "Take photo")
                VStack(spacing: 14) { ForEach([("Level", 0.0), ("45°", -45), ("Down", -90)], id: \.0) { n, p in Button(n) { s.link.setGimbal(pitch: p, seconds: 1) }.foregroundStyle(Color.sky) } }.padding(12).background(Color.night.opacity(0.8), in: RoundedRectangle(cornerRadius: 10))
            }.disabled(busy).opacity(busy ? 0.4 : 1)
            if model.simulated { InstantButton(title: "Fn", color: .night, size: 17) { model.pressFn() }.frame(width: 48, height: 38) }
        }
    }

    @ViewBuilder private func flightControls(_ s: KiteSession, _ t: Telemetry) -> some View {
        if t.connected {
            VStack(alignment: .trailing, spacing: 8) {
                if let e = s.engine, s.missionActive || s.missionPaused {
                    VStack(alignment: .leading, spacing: 8) {
                        Text(e.mission.name).bold().lineLimit(1)
                        ProgressView(value: e.fraction)
                        Text("\(Int((e.fraction * 100).rounded()))% done" + (e.photos > 0 ? ", \(e.photos - s.photoFailures) photos" : "") + (s.photoFailures > 0 ? ", \(s.photoFailures) missed" : ""))
                        if s.missionPaused { if let r = e.reason { Text(r).foregroundStyle(Color.sun) }; Button { s.resumeMission() } label: { Text("Carry on").frame(maxWidth: .infinity) }.buttonStyle(.borderedProminent) }
                    }.foregroundStyle(.white).padding(12).frame(width: 220).background(Color.night.opacity(0.85), in: RoundedRectangle(cornerRadius: 12))
                }
                if let n = s.nextStep {
                    VStack(alignment: .leading, spacing: 8) { Text("Next step").bold().foregroundStyle(Color.sun); Text(n); Button { s.nextStepSeen() } label: { Text("Got it").frame(maxWidth: .infinity) }.buttonStyle(.borderedProminent) }
                        .foregroundStyle(.white).padding(14).frame(maxWidth: 260).background(Color.night.opacity(0.95), in: RoundedRectangle(cornerRadius: 12))
                }
                if !t.flying && !t.motorsOn { Button("Take off") { ask = .takeOff }.buttonStyle(.borderedProminent).controlSize(.large) }
                if t.motorsOn {
                    HStack {
                        if t.landingNeedsConfirm { Button("Ground is clear, land") { s.link.confirmLanding(done: Reply { if let e = $0 { s.say(text: "Landing failed: \(e)") } }) } } else { Button("Land") { ask = .land } }
                        Button("Home") { ask = .home }
                    }.buttonStyle(.borderedProminent).tint(.night)
                    // Never needs confirming: stopping must take one tap.
                    InstantButton(title: "STOP", color: .stop, size: 20) { s.stopNow() }.frame(width: 174, height: 54)
                }
            }
        }
    }
}

struct CameraPicture: View {
    @EnvironmentObject var model: Model
    let t: Telemetry
    var body: some View {
        if !model.simulated && t.connected { RealVideo() } else { SimCamera() }
    }
}

struct LaunchSheet: View {
    @EnvironmentObject var model: Model
    @ObservedObject var ticker: Ticker
    let mission: Mission
    let close: () -> Void
    @State private var part = 0
    @State private var carryOn = true
    @State private var error: String?
    @State private var allowed = false

    var body: some View {
        let s = model.session!, t = s.telemetry
        let from = t.flying ? t.home ?? t.position : t.position
        let parts = ForSwiftKt.splitForBatteries(m: mission, home: from ?? mission.waypoints[0].position)
        let m = parts[min(part, parts.count - 1)]
        let saved = model.progress(m.id)
        let check = MissionChecks.shared.check(m: m, home: from, terrain: model.terrain, limits: s.limits)
        let est = Estimator.shared.estimate(m: m, home: from)
        let route = m.waypoints.map(\.position) + [from].compactMap { $0 }.filter { GeoKt.distance(a: $0, b: m.waypoints[0].position) < 5000 }, top = m.waypoints.map(\.height).max() ?? 0
        let barred = model.airNotes(route, top).contains { $0.kind == .noFly }
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    if parts.count > 1 { Text("This needs \(parts.count) batteries. Choose a flight:"); Picker("Flight", selection: $part) { ForEach(parts.indices, id: \.self) { Text("Flight \($0 + 1)") } }.pickerStyle(.menu) }
                    Text("About \(model.time(est.seconds)) minutes and \(model.far(est.metres)), up to \(model.height(m.waypoints.map(\.height).max() ?? 0)) high.")
                    Text(mission.finish == .returnHome ? "It returns home when finished, at \(model.height(s.limits.returnHeight)) or higher." : "It hovers when finished.")
                    if saved != nil { Toggle("Carry on from where it stopped", isOn: $carryOn) }
                    ForEach(check.errors, id: \.self) { Label($0, systemImage: "xmark.octagon.fill").foregroundStyle(Color.stop) }
                    if model.terrainBusy { Label("Checking ground heights…", systemImage: "mountain.2").foregroundStyle(.secondary) }
                    ForEach(check.warnings, id: \.self) { Label($0, systemImage: "exclamationmark.triangle.fill").foregroundStyle(Color.sun) }
                    AirNotes(route: route, height: top)
                    if barred { Toggle("I have permission to fly here", isOn: $allowed) }
                    Text("Keep the drone in sight and your hands on the controller. Press Fn, move a stick or tap STOP to take over.")
                    if let error { Text(error).bold().foregroundStyle(Color.stop) }
                    Button { error = s.startMission(m: m, resume: carryOn ? saved : nil, terrain: model.terrain); if error == nil { close() } } label: { Text(t.flying ? "Start mission" : "Take off and start").frame(maxWidth: .infinity) }
                        .buttonStyle(.borderedProminent).controlSize(.large).disabled(!check.ok || !t.connected || (barred && !allowed))
                }.padding(20)
            }.navigationTitle(mission.name).navigationBarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel", action: close) } }
        }.presentationDetents([.large])
        // The plan may have been opened and flown before its ground heights arrived.
        .task(id: from == nil) {
            while model.terrainBusy && !Task.isCancelled { try? await Task.sleep(for: .seconds(0.3)) }
            let need = mission.waypoints.map(\.position) + [from].compactMap { $0 }.filter { GeoKt.distance(a: $0, b: mission.waypoints[0].position) < 5000 }
            if !Task.isCancelled, model.terrain?.covers(points: need) != true { _ = await model.fetchTerrain(need) }
        }
    }
}

/// A button that acts the moment it is touched. SwiftUI's wait for the finger to lift, and can lose the press if the
/// screen redraws or the finger slides meanwhile, which is not good enough for stopping a drone.
struct InstantButton: UIViewRepresentable {
    let title: String, color: Color, size: CGFloat, act: () -> Void
    final class Pressed: UIButton {
        var act = {}
        // VoiceOver and Voice Control press without touching.
        override func accessibilityActivate() -> Bool { act(); return true }
    }
    func makeUIView(context: Context) -> Pressed {
        var c = UIButton.Configuration.filled(); c.cornerStyle = .capsule; c.baseBackgroundColor = UIColor(color); c.baseForegroundColor = .white; c.contentInsets = .zero
        c.attributedTitle = AttributedString(title, attributes: AttributeContainer([.font: UIFont.systemFont(ofSize: size, weight: .black)]))
        let b = Pressed(configuration: c); b.accessibilityLabel = title
        b.addAction(UIAction { [weak b] _ in b?.act() }, for: .touchDown); return b
    }
    func updateUIView(_ b: Pressed, context: Context) { b.act = act }
    func sizeThatFits(_ p: ProposedViewSize, uiView: Pressed, context: Context) -> CGSize? { p.replacingUnspecifiedDimensions() }
}
