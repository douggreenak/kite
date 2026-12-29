import KiteCore
import MapKit
import Photos
import SwiftUI

extension Setting: @retroactive Identifiable {}
extension Color { static let shade = Color(red: 0.06, green: 0.09, blue: 0.125).opacity(0.6) }

/// HOME is the start. NORMAL is flying by hand. MAPPING has its own tabs.
enum Place { case home, normal, mapping, album, find, flights, settings, guide }

struct Root: View {
    @State private var place = Place.home
    @State private var fromFlying = false
    var body: some View {
        let home = { place = .home }
        switch place {
        case .home: HomeView { fromFlying = false; place = $0 }
        case .normal: NormalView(back: home) { fromFlying = true; place = .album }
        case .mapping: Tabs(home: home)
        case .album: AlbumView { place = fromFlying ? .normal : .home }
        case .find: FindView(back: home)
        case .flights: FlightsView(back: home)
        case .settings: SettingsView(back: home)
        case .guide: GuideView(back: home)
        }
    }
}

/// The first screen: fly normally, or map.
struct HomeView: View {
    @EnvironmentObject var model: Model
    @EnvironmentObject var drone: Drone
    let go: (Place) -> Void
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text("Kite").font(.largeTitle.bold())
                Text(model.simulated ? "Using the simulated drone" : drone.status).foregroundStyle(.secondary)
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 280), spacing: 14)], spacing: 14) {
                    big("Normal flying", "Camera, QuickShots, panoramas and every flight control", Color(red: 0.05, green: 0.35, blue: 0.54), .normal)
                    big("Mapping and missions", "Draw an area or a route and the drone flies it", Color(red: 0.17, green: 0.36, blue: 0.23), .mapping)
                }
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 150))], spacing: 10) {
                    ForEach([("Album", Place.album), ("Find my drone", .find), ("Flight records", .flights), ("How to fly", .guide), ("App settings", .settings)], id: \.0) { n, p in Button { go(p) } label: { Text(n).frame(maxWidth: .infinity) }.buttonStyle(.bordered).controlSize(.large) }
                }
                Text("New drone, or a firmware update waiting? Use DJI Fly or DJI Assistant 2 for that once. DJI does not let other apps do it.").font(.footnote).foregroundStyle(.secondary)
            }.padding(20)
        }.background(Color.night)
    }
    private func big(_ n: String, _ note: String, _ c: Color, _ p: Place) -> some View {
        Button { go(p) } label: { VStack(alignment: .leading, spacing: 6) { Text(n).font(.title2.bold()); Text(note).multilineTextAlignment(.leading) }.foregroundStyle(.white).frame(maxWidth: .infinity, minHeight: 96, alignment: .leading).padding(20).background(c, in: RoundedRectangle(cornerRadius: 16)) }.accessibilityLabel(n)
    }
}

/// Holds the questions and panels. It must not redraw with live data, or their buttons miss taps.
struct NormalView: View {
    @EnvironmentObject var model: Model
    let back: () -> Void, album: () -> Void
    enum Panel: Identifiable { case modes, menu, health, pick(Setting); var id: String { switch self { case .modes: "modes"; case .menu: "menu"; case .health: "health"; case .pick(let s): s.name } } }
    @State private var panel: Panel?
    @State private var ask: FlyView.Ask?
    @State private var noGps = false
    var body: some View {
        let s = model.session!
        NormalLive(ticker: model.fast, back: back, album: album, panel: $panel, ask: $ask, noGps: $noGps)
            .sheet(item: $panel) { p in
                switch p {
                case .modes: ModePanel(ticker: model.fast) { panel = nil }
                case .menu: FlightMenu(ticker: model.slow) { panel = nil }
                case .health: HealthPanel(ticker: model.slow) { panel = nil }
                case .pick(let k): PickOne(setting: k) { panel = nil }.presentationDetents([.medium])
                }
            }
            .alert("Take off without GPS?", isPresented: $noGps) { Button("Take off anyway") { s.takeOffWithoutGps() }; Button("Cancel", role: .cancel) {} } message: { Text("The drone will not know where home is and cannot return by itself. Outdoors, wait for GPS. Indoors, keep the light on and stay low.") }
            .alert(item: $ask) { FlyView.question($0, model) }
            .modifier(Flying()).statusBarHidden().persistentSystemOverlays(.hidden)
            .onAppear { Turning.allowed = .landscape }.onDisappear { Turning.allowed = .allButUpsideDown }
    }
}

/// Flying by hand with the whole screen for the picture, laid out the way DJI pilots know.
struct NormalLive: View {
    @EnvironmentObject var model: Model
    @EnvironmentObject var drone: Drone
    @ObservedObject var ticker: Ticker
    let back: () -> Void, album: () -> Void
    @Binding var panel: NormalView.Panel?
    @Binding var ask: FlyView.Ask?
    @Binding var noGps: Bool
    @AppStorage("grid") private var grid = true
    @AppStorage("centre") private var centre = false
    @AppStorage("bars") private var bars = false
    @AppStorage("glare") private var glare = false
    /// What the corner shows: 0 the map, 1 the dial, 2 nothing.
    @AppStorage("corner") private var corner = 0
    @State private var goTo: GeoPoint?
    @ObservedObject private var here = Here.shared
    @ObservedObject private var streamer = Streamer.shared
    @State private var pro = false
    @State private var mapBig = false
    @State private var spot: CGPoint?
    final class Touch { let from: Double; var moved = false, held = false, slid = false; init(from: Double) { self.from = from } }
    @State private var touch: Touch?
    @State private var tiltAt: Int64 = 0

    var body: some View {
        let s = model.session!, t = s.telemetry, busy = s.missionActive
        ZStack {
            Color.black.ignoresSafeArea()
            if mapBig { FlyMap(ticker: model.slow, launch: nil, goTo: $goTo).ignoresSafeArea() } else { picture(s, t, busy).ignoresSafeArea() }
            VStack(spacing: 6) {
                status(s, t)
                if let w = s.warning { note(w, .stop) }
                if t.returnCountdown > 0 { returning(s, t) }
                if let m = s.message, Clock.now() - s.messageAt < 6000 { note(m, .night.opacity(0.85)) }
                if mapBig { HStack { Spacer(); mapTools(s, t) }.padding(.trailing, 90) } else if bars, t.connected { HStack { Spacer(); Bars() }.padding(.trailing, 110) }
                Spacer(minLength: 0)
            }
            if t.connected {
                HStack { left(s, t); Spacer(); right(s, t, busy) }.padding(.horizontal, 12)
                VStack { Spacer(); ViewThatFits(in: .horizontal) { HStack(alignment: .bottom) { cornerView(t); place(t); Spacer(); exposure(s, t, busy).padding(.trailing, 80) }; VStack(alignment: .leading, spacing: 6) { exposure(s, t, busy); HStack(alignment: .bottom) { cornerView(t); place(t); Spacer() } } } }.padding(.horizontal, 12).padding(.bottom, 6)
            }
        }.foregroundStyle(.white).onChange(of: s.swaps) { mapBig.toggle() }
    }

    /// The drone has worked out that its battery is only just enough to get home, and goes by itself unless told not to.
    private func returning(_ s: KiteSession, _ t: Telemetry) -> some View {
        HStack(spacing: 12) { Text("The battery is only just enough to get home.\nReturning in \(t.returnCountdown) s").bold(); Button("Return now") { s.answerReturn(yes: true) }.buttonStyle(.borderedProminent).foregroundStyle(.black); Button("Stay here") { s.answerReturn(yes: false) }.buttonStyle(.bordered) }
            .padding(12).background(Color.night.opacity(0.95), in: RoundedRectangle(cornerRadius: 12))
    }
    private func mapTools(_ s: KiteSession, _ t: Telemetry) -> some View {
        HStack(spacing: 6) { small("Drone") { goTo = t.position }; if here.place != nil { small("Me") { goTo = here.place } }; small(model.satellite ? "Street map" : "Satellite") { model.satellite.toggle() }; if s.hasPath { small("Clear line") { s.clearPath() } } }
    }

    private func picture(_ s: KiteSession, _ t: Telemetry, _ busy: Bool) -> some View {
        GeometryReader { g in
            ZStack {
                CameraPicture(t: t)
                if glare { Glare() }
                if grid { Path { p in for i in 1...2 { let x = g.size.width * Double(i) / 3, y = g.size.height * Double(i) / 3; p.move(to: .init(x: x, y: 0)); p.addLine(to: .init(x: x, y: g.size.height)); p.move(to: .init(x: 0, y: y)); p.addLine(to: .init(x: g.size.width, y: y)) } }.stroke(.white.opacity(0.35)) }
                if centre { Image(systemName: "plus").font(.title) }
                if let spot { Rectangle().stroke(Color.sun, lineWidth: 2).frame(width: 54, height: 54).position(spot) }
            }
            .contentShape(Rectangle())
            // One gesture for all three, so they never fight: a tap sets the brightness, holding still locks it, and dragging tilts the camera.
            .gesture(DragGesture(minimumDistance: 0).onChanged { d in
                if busy { return }
                if touch == nil { let n = Touch(from: t.gimbalPitch); touch = n; Task { try? await Task.sleep(for: .milliseconds(550)); if touch === n, !n.moved { n.held = true; set(s, d.startLocation, g.size, true) } } }
                guard let n = touch, !n.held else { return }
                if abs(d.translation.height) > 12 { n.moved = true } else if hypot(d.translation.width, d.translation.height) > 12 { n.slid = true }
                if n.moved, Clock.now() - tiltAt > 100 {
                    tiltAt = Clock.now()
                    let top: Double = s.link.options[.gimbalUp]?.on == true ? 20 : 0
                    let dragged = Double(d.translation.height / g.size.height) * 70
                    s.link.setGimbal(pitch: min(top, max(-90, n.from - dragged)), seconds: 0.2)
                }
            }.onEnded { d in if let n = touch, !n.moved, !n.held, !n.slid, !busy { set(s, d.location, g.size, false) }; touch = nil })
            .accessibilityLabel("Camera picture. Tap to set brightness, hold to lock it, drag to tilt.")
        }
    }

    private func set(_ s: KiteSession, _ p: CGPoint, _ z: CGSize, _ lock: Bool) {
        spot = p; s.meter(x: p.x / z.width, y: p.y / z.height, lock: lock)
        Task { try? await Task.sleep(for: .seconds(2.5)); if spot == p { spot = nil } }
    }
    private func tell(_ s: KiteSession, _ what: String) -> Reply { Reply { if let e = $0 { s.say(text: "\(what) failed: \(e)") } } }
    private func note(_ s: String, _ back: Color) -> some View { Text(s).fontWeight(.medium).padding(.horizontal, 12).padding(.vertical, 7).background(back, in: RoundedRectangle(cornerRadius: 8)) }

    private func status(_ s: KiteSession, _ t: Telemetry) -> some View {
        HStack(spacing: 12) {
            Button(action: back) { Image(systemName: "chevron.left").font(.title3.bold()).frame(width: 40, height: 40) }.accessibilityLabel("Back")
            HStack(spacing: 12) {
            if !t.connected { Text(model.simulated ? "Starting simulator…" : drone.status); Spacer() } else {
                VStack(alignment: .leading, spacing: 0) {
                    if model.simulated { Text("SIMULATOR").font(.caption2.bold()).foregroundStyle(Color.sun) }
                    Text(s.launching ? "Starting" : s.shot?.running == true ? s.shot!.plan.title : t.mode).bold().foregroundStyle(Color.sky).lineLimit(1)
                }
                Spacer(minLength: 0)
                if let l = streamer.state { Text(l.uppercased()).font(.caption.weight(.black)).foregroundStyle(Color.stop).fixedSize() }
                read("Battery", "\(t.battery)%", t.battery <= 25); if t.flightLeft > 0 { read("Left", model.time(Double(t.flightLeft)), t.flightLeft < 180) }
                read("Signal", "\(t.uplink > 0 ? min(t.signal, t.uplink) : t.signal)%", t.signal < 40); read("GPS", "\(t.satellites)", !t.gpsGood)
            }
            }.frame(minHeight: 40).contentShape(Rectangle()).onTapGesture { panel = .health }.accessibilityAction(named: "Drone status") { panel = .health }
            Button { panel = .menu } label: { Image(systemName: "ellipsis").font(.title3.bold()).frame(width: 40, height: 40) }.accessibilityLabel("Flight settings")
        }.padding(.horizontal, 8).background(Color.shade)
    }
    private func read(_ n: String, _ v: String, _ bad: Bool) -> some View { VStack(spacing: 0) { Text(n).font(.caption2).foregroundStyle(.white.opacity(0.7)); Text(v).font(.subheadline.bold()).monospacedDigit().foregroundStyle(bad ? Color.stop : .white) }.fixedSize().accessibilityElement(children: .combine) }

    private func left(_ s: KiteSession, _ t: Telemetry) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            if !t.motorsOn { Button("Take off") { if t.gpsGood { ask = .takeOff } else { noGps = true } }.buttonStyle(.borderedProminent).controlSize(.large).foregroundStyle(.black) } else {
                if t.landingNeedsConfirm { Button("Ground is clear, land") { s.link.confirmLanding(done: tell(s, "Landing")) }.buttonStyle(.borderedProminent) } else { small("Land") { ask = .land } }
                if t.home != nil { small("Home") { ask = .home } }
                // The simulator has no sticks, and QuickShots need some height.
                if model.simulated, !s.automated { HStack(spacing: 6) { small("Up") { model.climb(5) }; small("Down") { model.climb(-5) } } }
                if s.automated { InstantButton(title: "STOP", color: .stop, size: 20) { s.stopNow() }.frame(width: 108, height: 54) }
            }
        }
    }
    private func small(_ n: String, _ go: @escaping () -> Void) -> some View { Button(n, action: go).bold().padding(.horizontal, 14).padding(.vertical, 9).background(Color.shade, in: Capsule()) }

    private func right(_ s: KiteSession, _ t: Telemetry, _ busy: Bool) -> some View {
        let going = t.recording || t.shooting, own = s.capture == .quickshot || s.capture == .panorama, film = s.capture == .video || t.recording
        return VStack(spacing: 10) {
            if let z = s.link.options[.zoom], !z.choices.isEmpty { small(z.title) { s.zoom() }.disabled(busy) }
            if !going { small(s.capture.title) { panel = .modes }.disabled(busy) }
            Button { if !going && own { panel = .modes } else { s.shutter() } } label: {
                ZStack { Circle().fill(.white).frame(width: 64)
                    if s.countdown > 0 { Text("\(s.countdown)").font(.title.weight(.black)).foregroundStyle(.black) } else if going { RoundedRectangle(cornerRadius: 5).fill(Color.stop).frame(width: 26, height: 26) } else { Circle().fill(film ? Color.stop : Color(white: 0.84)).frame(width: 50) } }
            }.disabled(busy).opacity(busy ? 0.4 : 1).accessibilityLabel(going ? "Stop" : film ? "Record video" : own ? "Set up" : "Take photo")
            if t.recording { Text(model.time(Double(t.recordSeconds))).bold().monospacedDigit() } else if let x = s.shot, x.running, x.total > 0 { Text("\(x.photos) of \(x.total)").bold() }
            small("Album", album).disabled(t.motorsOn || busy).opacity(t.motorsOn || busy ? 0.4 : 1)
            if model.simulated { InstantButton(title: "Fn", color: .shade, size: 17) { model.pressFn() }.frame(width: 48, height: 38) }
        }
    }

    /// Map, dial or nothing, as in DJI Fly.
    private func cornerView(_ t: Telemetry) -> some View {
        ZStack(alignment: .topTrailing) {
            if mapBig || corner == 0 { map(t) } else if corner == 1 { DialView(ticker: model.fast).frame(width: 112, height: 112).contentShape(Circle()).onTapGesture { mapBig.toggle() } }
            if !mapBig { Button { corner = (corner + 1) % 3 } label: { Text(["Dial", "Hide", "Map"][min(2, max(0, corner))]).font(.caption.bold()).padding(.horizontal, 9).padding(.vertical, 6).background(Color.night.opacity(0.85), in: RoundedRectangle(cornerRadius: 8)).contentShape(Rectangle()) }.offset(x: corner == 1 ? 14 : 4, y: -4).accessibilityLabel(["Show the dial", "Hide this", "Show the map"][min(2, max(0, corner))]) }
        }
    }
    private func map(_ t: Telemetry) -> some View {
        Group { if mapBig { CameraPicture(t: t) } else { FlyMap(ticker: model.slow, launch: nil).allowsHitTesting(false) } }.frame(width: 130, height: 86).clipShape(RoundedRectangle(cornerRadius: 10)).overlay(RoundedRectangle(cornerRadius: 10).stroke(.white.opacity(0.5)))
            .contentShape(Rectangle()).onTapGesture { mapBig.toggle() }.accessibilityElement().accessibilityLabel("Swap map and camera").accessibilityAddTraits(.isButton)
    }
    private func place(_ t: Telemetry) -> some View {
        VStack(alignment: .leading) { Text("H \(model.height(t.height))  D \(t.distanceHome.map { model.far($0.doubleValue) } ?? "–")").bold(); Text("\(model.speed(t.groundSpeed))  ↕\u{FE0E} \(model.speed(abs(t.up)))").font(.caption) }
            .monospacedDigit().fixedSize().padding(.horizontal, 10).padding(.vertical, 5).background(Color.shade, in: RoundedRectangle(cornerRadius: 8)).accessibilityElement(children: .combine)
    }
    private func exposure(_ s: KiteSession, _ t: Telemetry, _ busy: Bool) -> some View {
        let film = s.capture == .video || s.capture == .quickshot || t.recording, o = s.link.options
        let size: Setting = film ? .videoSize : .photoFormat
        let shown: [Setting] = pro ? [.exposureMode, .whiteBalance] + (o[.exposureMode]?.title == "Manual" ? [.iso, .shutter] : [.exposureValue]) + [size] : [.exposureValue, size]
        let short: [Setting: String] = [.exposureValue: "EV", .whiteBalance: "WB", .videoSize: "Quality", .photoFormat: "Format"]
        return HStack(spacing: 12) {
            if o[.exposureMode]?.title != "Manual" { Button { s.lockExposure(on: !s.exposureLocked) } label: { VStack(spacing: 0) { Text("AE").font(.caption2).foregroundStyle(.white.opacity(0.7)); Text(s.exposureLocked ? "Locked" : "Lock").font(.footnote.bold()).foregroundStyle(s.exposureLocked ? Color.sun : .white) } }.disabled(busy).accessibilityLabel(s.exposureLocked ? "Unlock brightness" : "Lock brightness") }
            // Brightness can be changed while filming. The rest cannot.
            ForEach(shown) { k in if let v = o[k] { Button { panel = .pick(k) } label: { VStack(spacing: 0) { Text(short[k] ?? k.title).font(.caption2).foregroundStyle(.white.opacity(0.7)); Text(v.title).font(.footnote.bold()) } }.disabled(busy || (t.recording && k != .exposureValue)) } }
            Text(!t.cardReady ? "No card" : film ? (t.videoLeft > 0 ? "\(model.time(Double(t.videoLeft))) left" : "") : "\(t.photosLeft) left").font(.caption).foregroundStyle(t.cardReady ? .white : Color.stop)
            Button(pro ? "PRO" : "AUTO") { pro.toggle() }.fontWeight(.black).foregroundStyle(Color.sky)
        }.fixedSize().padding(.horizontal, 10).padding(.vertical, 6).background(Color.shade, in: RoundedRectangle(cornerRadius: 8))
    }
}

/// Buttons that wrap onto more lines when they do not fit.
struct Chips<T: Hashable>: View {
    let all: [T], name: (T) -> String, now: T?, pick: (T) -> Void
    init(_ all: [T], _ now: T?, _ name: @escaping (T) -> String, _ pick: @escaping (T) -> Void) { self.all = all; self.now = now; self.name = name; self.pick = pick }
    var body: some View { LazyVGrid(columns: [GridItem(.adaptive(minimum: 96), spacing: 8)], alignment: .leading, spacing: 8) { ForEach(all, id: \.self) { x in
        Button { pick(x) } label: { Text(name(x)).lineLimit(1).minimumScaleFactor(0.7).frame(maxWidth: .infinity) }.buttonStyle(.borderedProminent).tint(x == now ? .sky : Color(red: 0.14, green: 0.2, blue: 0.26)).foregroundStyle(x == now ? .black : .white).accessibilityAddTraits(x == now ? .isSelected : []) } } }
}

private struct PickOne: View {
    @EnvironmentObject var model: Model
    let setting: Setting, close: () -> Void
    var body: some View {
        let v = model.session.link.options[setting]
        NavigationStack { ScrollView { Chips(v?.choices.map(\.id) ?? [], v?.value, { id in v?.choices.first { $0.id == id }?.title ?? id }) { model.session.change(s: setting, value: $0); close() }.padding(20) }
            .navigationTitle(setting.title).navigationBarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel", action: close) } } }
    }
}

/// Chooses what the shutter does, and sets up QuickShots and panoramas.
struct ModePanel: View {
    @EnvironmentObject var model: Model
    @ObservedObject var ticker: Ticker
    let close: () -> Void
    @AppStorage("quick") private var quick = 0
    @AppStorage("quickSize") private var size = 40.0
    @AppStorage("pano") private var pano = 0
    @State private var error: String?
    var body: some View {
        let s = model.session!, t = s.telemetry
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    Chips(Capture.entries, s.capture, \.title) { error = nil; s.choose(c: $0) }
                    Text(s.capture.note).foregroundStyle(.secondary)
                    switch s.capture {
                    case .photo, .bracket: Text("Timer"); Chips([0, 3, 5, 10], Int(s.delay), { $0 == 0 ? "Off" : "\($0) s" }) { s.delay = Int32($0) }
                    case .timed: options(s, .interval)
                    case .video: options(s, .videoSize)
                    default: move(s, t)
                    }
                }.padding(20)
            }
            // Outside the scrolling part, so the warning and the button are always in view on a sideways phone.
            .safeAreaInset(edge: .bottom) { if s.capture == .quickshot || s.capture == .panorama { let plan = shot(s, t).2, no = t.flying ? plan.problem : "Take off first."
                VStack(alignment: .leading, spacing: 8) {
                Text(error ?? no ?? plan.space + " The drone cannot see obstacles.").bold().foregroundStyle(error != nil ? Color.stop : no != nil ? Color.sun : .primary)
                Button { error = s.startShot(p: plan); if error == nil { close() } } label: { Text("Start \(plan.title.lowercased())").frame(maxWidth: .infinity) }.buttonStyle(.borderedProminent).controlSize(.large).foregroundStyle(.black).disabled(no != nil || s.missionActive)
                }.padding(.horizontal, 20).padding(.vertical, 8).background(.bar) } }
            .navigationTitle("Camera mode").navigationBarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done", action: close) } }
        }
    }
    @ViewBuilder private func options(_ s: KiteSession, _ k: Setting) -> some View { if let v = s.link.options[k] { Text(k.title); Chips(v.choices.map(\.id), v.value, { id in v.choices.first { $0.id == id }?.title ?? id }) { s.change(s: k, value: $0) } } }
    private func shot(_ s: KiteSession, _ t: Telemetry) -> (QuickShot, Panorama, ShotPlan) {
        let q = QuickShot.entries[min(max(quick, 0), QuickShot.entries.count - 1)], p = Panorama.entries[min(max(pano, 0), Panorama.entries.count - 1)]
        return (q, p, s.capture == .quickshot ? ShotPlan.companion.quick(q: q, size: size, t: t, limits: s.limits, words: { model.height($0.doubleValue) }) : ShotPlan.companion.panorama(p: p, t: t))
    }
    @ViewBuilder private func move(_ s: KiteSession, _ t: Telemetry) -> some View {
        let isQuick = s.capture == .quickshot, (q, p, plan) = shot(s, t)
        if isQuick {
            Chips(QuickShot.entries, q, \.title) { quick = Int($0.ordinal); error = nil }
            if q != .circle { Text("Distance"); Chips([20.0, 40, 60, 80], size, model.height) { size = $0 } }
            Text(q.note + ".")
        } else { Chips(Panorama.entries, p, \.title) { pano = Int($0.ordinal); error = nil } }
        let no = t.flying ? plan.problem : "Take off first."
        if no == nil {
            if isQuick, q != .rocket, let a = plan.subject, let b = t.position { Text("Your subject is the spot in the middle of the picture, \(model.far(GeoKt.distance(a: a, b: b))) away.") }
        }
        if !isQuick { Text("After you land, open Album to join the photos into one picture.").foregroundStyle(.secondary) }
        Text("Press Fn, move a stick or tap STOP to stop at once.")
    }
}

/// Every setting, in the same groups as DJI Fly.
struct FlightMenu: View {
    @EnvironmentObject var model: Model
    @ObservedObject var ticker: Ticker
    let close: () -> Void
    @State private var page = 0
    @State private var ask: (Setting, String)?
    @State private var live = false
    @State private var address = ""
    @ObservedObject private var streamer = Streamer.shared
    @AppStorage("grid") private var grid = true
    @AppStorage("centre") private var centre = false
    @AppStorage("bars") private var bars = false
    @AppStorage("glare") private var glare = false
    @AppStorage("keepLive") private var keepLive = false
    @AppStorage("air") private var air = true
    @AppStorage("voice") private var voice = true
    @State private var reset = false
    @ObservedObject private var here = Here.shared
    var body: some View {
        let s = model.session!, t = s.telemetry, now = Page.entries[page]
        NavigationStack {
            Form {
                if let m = s.message, Clock.now() - s.messageAt < 6000 { Text(m).bold().foregroundStyle(Color.sun) }
                if now == .safety { Section("Airspace here") { if let p = t.position { AirNotes(route: [p], height: s.limits.maxHeight) } else { Text("Waiting for GPS.") }; Toggle("Show airspace on the map", isOn: $air) }; LimitSettings(); Button("Set home to where the drone is") { s.link.setHomeHere(done: Reply { s.say(text: $0.map { "Setting home failed: \($0)" } ?? "Home is now where the drone is.") }) }.disabled(!t.gpsGood)
                    Section { Button("Set home to where I am") { if let p = here.good { s.setHome(place: p) } }.disabled(!t.gpsGood || here.good == nil) } footer: { Text("Move it if you have walked, or are on a boat. It needs a good GPS fix on this phone.") }
                    Toggle("Spoken alerts", isOn: $voice); LabeledContent("Compass and motion sensors") { Text(t.sensorProblem.isEmpty ? "Normal" : t.sensorProblem).foregroundStyle(t.sensorProblem.isEmpty ? .secondary : Color.stop) } }
                if now == .control { Toggle("Metric units", isOn: $model.metric); FnSettings(); Button("Camera down or level") { s.link.setGimbal(pitch: t.gimbalPitch < -45 ? 0 : -90, seconds: 1) } }
                if now == .camera { Section { Toggle("Grid lines", isOn: $grid); Toggle("Centre mark", isOn: $centre); Toggle("Histogram", isOn: $bars); Toggle("Overexposure warning", isOn: $glare); Toggle("Save the live picture while recording", isOn: $keepLive) } footer: { Text("Keeps a small copy of each video in Photos, ready to share before you copy the full one from the drone.") } }
                ForEach(Setting.entries.filter { $0.page == now }) { k in if let v = s.link.options[k] { row(s, t, k, v) } }
                if now == .transmission { Text("Picture signal \(t.signal)%" + (t.uplink > 0 ? ", control signal \(t.uplink)%" : "")); if streamer.state == nil { Button("Live stream…") { live = true }.disabled(!t.connected) } else { Button("Stop live stream", role: .destructive) { streamer.stop() } } }
                if now == .about {
                    LabeledContent("Kite", value: Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "")
                    ForEach(s.link.info, id: \.name) { LabeledContent($0.name, value: $0.value) }
                    LabeledContent("Battery", value: "\(t.battery)%, \(String(format: "%.1f", t.volts)) V, \(Int(t.batteryTemp.rounded())) °C" + (t.cycles > 0 ? ", used up \(t.cycles) times" : ""))
                    Button("Reset all settings", role: .destructive) { reset = true }.disabled(t.motorsOn)
                    Text("Use DJI Fly to update firmware or activate a new drone. DJI does not let other apps do it.").foregroundStyle(.secondary)
                }
            }.navigationTitle("Flight settings").navigationBarTitleDisplayMode(.inline).toolbar {
                // In the title bar, so changing pages never needs scrolling back up.
                ToolbarItem(placement: .principal) { Picker("Page", selection: $page) { ForEach(Page.entries.indices, id: \.self) { Text(Page.entries[$0].title).tag($0) } }.pickerStyle(.segmented).frame(minWidth: 480) }
                ToolbarItem(placement: .confirmationAction) { Button("Done", action: close) }
            }
        }
        .onAppear { s.link.readOptions() }
        .onChange(of: keepLive) { if keepLive { Task { if await PHPhotoLibrary.requestAuthorization(for: .addOnly) == .denied { s.say(text: "Let Kite add to Photos in the iPhone's Settings to use this.") } } } }
        .alert("Reset all settings?", isPresented: $reset) { Button("Reset", role: .destructive) { model.resetSettings() }; Button("Cancel", role: .cancel) {} } message: { Text("Camera, limits, Fn button and screen options go back to how they came. Your photos, plans and flight records stay.") }
        .alert("Live stream", isPresented: $live) { SecureField("rtmp:// address", text: $address).textInputAutocapitalization(.never); Button("Go live") { streamer.start(address.trimmingCharacters(in: .whitespaces)); address = "" }.disabled(!address.trimmingCharacters(in: .whitespaces).hasPrefix("rtmp")); Button("Cancel", role: .cancel) {} } message: { Text("Paste the server address with your stream key on the end, from YouTube, Facebook or another service. Anyone with it can stream as you, so Kite does not keep it.") }
        .alert(ask.map { $0.0.title + "?" } ?? "", isPresented: Binding(get: { ask != nil }, set: { if !$0 { ask = nil } }), presenting: ask) { a in Button(a.0.kind == .action ? "Start" : "Change") { s.change(s: a.0, value: a.1) }; Button("Cancel", role: .cancel) {} } message: { Text($0.0.ask ?? "") }
    }
    private func row(_ s: KiteSession, _ t: Telemetry, _ k: Setting, _ v: SettingState) -> some View {
        let locked = k.onGround && t.motorsOn, off = locked || s.missionActive || (t.recording && k.page == .camera && k != .exposureValue)
        let put = { (x: String) in if k.needsAsking { ask = (k, x) } else { s.change(s: k, value: x) } }
        return Section {
            Group {
                switch k.kind {
                case .switch_: Toggle(k.title, isOn: Binding(get: { v.on }, set: { put($0 ? "on" : "off") }))
                case .action: Button(k.title) { put("") }
                default: Picker(k.title, selection: Binding(get: { v.value }, set: put)) { ForEach(v.choices, id: \.id) { Text($0.title).tag($0.id) } }
                }
            }.disabled(off)
        } footer: { if locked { Text("Land to change this.") } else if let n = k.note { Text(n) } }
    }
}

/// Where the drone was last heard from. It works with no signal and after Kite is closed.
struct FindView: View {
    @EnvironmentObject var model: Model
    let back: () -> Void
    var body: some View {
        NavigationStack {
            Group {
                if let l = model.lastSeen {
                    VStack(alignment: .leading, spacing: 12) {
                        Map(initialPosition: .region(MKCoordinateRegion(center: l.point.c, latitudinalMeters: 300, longitudinalMeters: 300))) { Marker("Drone", systemImage: "location.north.fill", coordinate: l.point.c); UserAnnotation() }.mapStyle(.hybrid)
                        VStack(alignment: .leading, spacing: 8) {
                            Text("Last seen \(l.at.formatted(date: .abbreviated, time: .standard))").bold(); Text(String(format: "%.6f, %.6f", l.point.lat, l.point.lon)).textSelection(.enabled)
                            Button("Open in Maps") { let i = MKMapItem(placemark: MKPlacemark(coordinate: l.point.c)); i.name = "Drone"; i.openInMaps() }.buttonStyle(.borderedProminent).foregroundStyle(.black)
                            if model.session.telemetry.connected, model.session.link.options[.frontLight] != nil { Button("Turn on its lights") { model.session.change(s: .frontLight, value: "on") } }
                            if model.session.telemetry.connected, !model.session.telemetry.motorsOn, let b = model.session.link.options[.beep] { Button(b.on ? "Stop beeping" : "Make it beep") { model.session.change(s: .beep, value: b.on ? "off" : "on"); model.objectWillChange.send() } }
                        }.padding(16)
                    }
                } else { Text("Kite has not seen a drone with GPS yet.") }
            }.navigationTitle("Find my drone").navigationBarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .cancellationAction) { Button("Back", action: back) } }
        }
    }
}
