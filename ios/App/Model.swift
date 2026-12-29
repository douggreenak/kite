import KiteCore
import MapKit
import SwiftUI

/// Wall-clock time that never jumps while the app is running, so a clock update cannot upset a flight.
enum Clock {
    private static let base = Date().timeIntervalSince1970 - ProcessInfo.processInfo.systemUptime
    static func now() -> Int64 { Int64((base + ProcessInfo.processInfo.systemUptime) * 1000) }
}

/// Lets a Swift closure stand in for Kotlin's `Done`.
final class Reply: NSObject, Done {
    private let f: (String?) -> Void
    init(_ f: @escaping (String?) -> Void) { self.f = f }
    func done(error: String?) { f(error) }
}

/// Tells only the views that show live flight data to redraw. Redrawing everything on each tick made buttons miss taps.
@MainActor final class Ticker: ObservableObject { @Published fileprivate(set) var n = 0 }

@MainActor final class Model: ObservableObject {
    static let shared = Model()
    /// Flight numbers follow `fast`, 5 times a second. Maps follow `slow`, twice a second.
    let fast = Ticker(), slow = Ticker()
    private var ticks = 0, looked: Int32 = 0, slowLook: Int32 = 0
    @Published private(set) var inAir = false
    @Published private(set) var session: KiteSession!
    @Published private(set) var simulated = true
    @Published private(set) var missions: [Mission] = []
    @Published private(set) var logs: [URL] = []
    @Published var terrain: TerrainGrid?
    @Published private(set) var terrainBusy = false
    @Published var metric = UserDefaults.standard.bool(forKey: "metric") { didSet { UserDefaults.standard.set(metric, forKey: "metric") } }
    @Published var satellite = true
    /// Airspace around the last place that was asked about, and its shapes for the map.
    @Published private(set) var airspace: Airspace?
    @Published private(set) var airBusy = false
    private(set) var airShapes: [AirShape] = []
    private var airTried: Int64 = 0
    struct AirShape: Identifiable { let id: Int, kind: ZoneKind, shape: MKPolygon, ceiling: Double?, middle: GeoPoint }
    /// What the controller's Fn button does in manual flight.
    @Published var fnAction = ForSwiftKt.fnActionAt(index: Int32(UserDefaults.standard.integer(forKey: "fn"))) { didSet { d.set(Int(fnAction.ordinal), forKey: "fn"); session.fnAction = fnAction } }
    @Published var fnTwice = ForSwiftKt.fnActionAt(index: Int32(UserDefaults.standard.object(forKey: "fnTwice") as? Int ?? 3)) { didSet { d.set(Int(fnTwice.ordinal), forKey: "fnTwice"); session.fnTwice = fnTwice } }
    func resetSettings() {
        if session.telemetry.motorsOn { session.say(text: "Land before changing this."); return }
        session.resetSettings(); setLimits(height: session.limits.maxHeight); fnAction = session.fnAction; fnTwice = session.fnTwice
        for k in ["grid", "centre", "bars", "glare", "keepLive", "air", "voice", "corner", "pro"] { d.removeObject(forKey: k) }
    }
    /// Files already copied to Photos, so the album can offer only the new ones.
    private(set) var copied = Set(UserDefaults.standard.stringArray(forKey: "copied") ?? [])
    static func copyKey(_ f: CardFile) -> String { "\(f.name);\(f.bytes);\(f.date)" }
    func rememberCopied(_ f: CardFile) { copied.insert(Self.copyKey(f)); d.set(Array(copied), forKey: "copied") }
    /// The simulated controller has no buttons, so the screen stands in for them.
    func climb(_ metres: Double) { if simulated { sim.nudge(metres: metres) } }
    func pressFn() { if simulated { sim.buttons?.pressed(button: .function) } }
    private let sim = SimDrone(start: GeoPoint(lat: 64.8378, lon: -147.7164))
    private let store = Store()
    private var timer: Timer?
    private let d = UserDefaults.standard

    private init() {
        sim.writer = { Picture.write($0, $1.doubleValue, $2.doubleValue, $3) }
        for u in files("missions").sorted(by: { modified($0) > modified($1) }) {
            if let t = try? String(contentsOf: u, encoding: .utf8), let m = try? Mission.companion.fromJson(text: t) { missions.append(m) }
        }
        store.changed = { [weak self] in Task { @MainActor in self?.refreshLogs() } }
        refreshLogs()
        use(simulator: !Drone.isReal || d.bool(forKey: "simulated"))
        let t = Timer(timeInterval: 0.1, repeats: true) { _ in MainActor.assumeIsolated { Model.shared.tick() } }
        RunLoop.main.add(t, forMode: .common) // keeps flying while the pilot scrolls or drags
        timer = t
    }

    private func tick() {
        session.tick(now: Clock.now()); ticks += 1
        if ticks % 30 == 0 { remember() }
        // Drawing is most of the work, so only do it when something looks different. Once a second is a safety net.
        if ticks % 2 == 0 { let l = session.look(); if l != looked || ticks % 10 == 0 { looked = l; fast.n += 1 } }
        if ticks % 5 == 0 { let l = session.look(); if l != slowLook || ticks % 20 == 0 { slowLook = l; slow.n += 1 }; LiveCopy.shared.follow(session.telemetry.recording && d.bool(forKey: "keepLive")) }
        if inAir != session.telemetry.motorsOn { inAir.toggle() }
    }

    /// Where the drone was last heard from. Saved every few seconds so it survives the phone dying.
    private(set) var lastSeen: (point: GeoPoint, at: Date)? = UserDefaults.standard.array(forKey: "seen").flatMap { $0 as? [Double] }.flatMap { $0.count == 3 ? (GeoPoint(lat: $0[0], lon: $0[1]), Date(timeIntervalSince1970: $0[2])) : nil }
    private func remember() {
        let t = session.telemetry
        guard t.connected, t.gpsGood, !session.stale, let p = t.position else { return }
        lastSeen = (p, Date()); d.set([p.lat, p.lon, Date().timeIntervalSince1970], forKey: "seen")
    }

    /// All flights together. Worked out in the background, because each one has to be read.
    @Published private(set) var totals = ""
    /// A line about each flight, by file name.
    @Published private(set) var about: [String: String] = [:]
    func addUp() {
        let l = logs, sim = simulated
        Task.detached {
            // A finished flight never changes, so each is read once and only its summary after that.
            let known = UserDefaults.standard.dictionary(forKey: "flights") as? [String: String] ?? [:]
            let all = l.compactMap { u -> (String, FlightSummary)? in let n = u.lastPathComponent
                if let s = known[n].flatMap({ FlightSummary.companion.from(s: $0) }) { return (n, s) }
                return (try? String(contentsOf: u, encoding: .utf8)).flatMap { FlightLog.companion.fromJson(s: $0) }.map { (n, FlightSummary.companion.of(l: $0)) } }
            UserDefaults.standard.set(Dictionary(all.map { ($0.0, $0.1.text) }, uniquingKeysWith: { a, _ in a }), forKey: "flights")
            let f = all.map(\.1).filter { !$0.simulated || sim }
            await MainActor.run { for (n, g) in all { self.about[n] = "\(self.time(Double(g.seconds))) minutes, \(self.far(g.metres)), \(g.photos) photos" + (g.simulated ? ", simulator" : "") } }
            let sec = f.reduce(0) { $0 + Int($1.seconds) }, m = f.reduce(0) { $0 + $1.metres }, n = f.count
            await MainActor.run { self.totals = "\(n) flights, \(sec / 3600) h \(sec / 60 % 60) min, \(self.far(m))" }
        }
    }

    static func dir(_ n: String) -> URL {
        let u = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: n)
        try? FileManager.default.createDirectory(at: u, withIntermediateDirectories: true); return u
    }
    private func files(_ n: String) -> [URL] { (try? FileManager.default.contentsOfDirectory(at: Self.dir(n), includingPropertiesForKeys: [.contentModificationDateKey])) ?? [] }
    private func modified(_ u: URL) -> Date { (try? u.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast }
    private func file(_ m: Mission) -> URL { Self.dir("missions").appending(path: m.id.map { $0.isLetter || $0.isNumber || $0 == "-" ? String($0) : "_" }.joined() + ".json") }

    var here: GeoPoint? { session.telemetry.home ?? session.telemetry.position }

    func use(simulator: Bool) {
        if session?.telemetry.motorsOn == true { return }
        session?.finishLog()
        simulated = simulator || Drone.shared.link == nil
        d.set(simulated, forKey: "simulated")
        session = KiteSession(link: simulated ? sim : Drone.shared.link!, store: store, simulated: simulated)
        session.applyLimits(l: savedLimits()); session.fnAction = fnAction; session.fnTwice = fnTwice
    }

    private func savedLimits() -> Limits {
        func v(_ k: String, _ e: Double) -> Double { d.object(forKey: k) == nil ? e : d.double(forKey: k) }
        let loss = LinkLossAction.entries[min(2, max(0, Int(v("linkLoss", Double(LinkLossAction.returnHome.ordinal)))))]
        return Limits(maxHeight: v("maxHeight", 120), maxDistance: v("maxDistance", 500), returnHeight: v("returnHeight", 40), linkLoss: loss, missionReserve: Int32(v("reserve", 30)))
    }
    func setLimits(height: Double? = nil, distance: Double? = nil, back: Double? = nil, loss: LinkLossAction? = nil, reserve: Double? = nil) {
        let o = session.limits
        let l = Limits(maxHeight: height ?? o.maxHeight, maxDistance: distance ?? o.maxDistance, returnHeight: back ?? o.returnHeight, linkLoss: loss ?? o.linkLoss, missionReserve: reserve.map { Int32($0) } ?? o.missionReserve)
        d.set(l.maxHeight, forKey: "maxHeight"); d.set(l.maxDistance, forKey: "maxDistance"); d.set(l.returnHeight, forKey: "returnHeight")
        d.set(Double(l.linkLoss.ordinal), forKey: "linkLoss"); d.set(Double(l.missionReserve), forKey: "reserve")
        session.applyLimits(l: l); objectWillChange.send()
    }

    func save(_ m: Mission) {
        try? m.toJson().write(to: file(m), atomically: true, encoding: .utf8)
        missions.removeAll { $0.id == m.id }; missions.insert(m, at: 0); store.saveProgress(missionId: m.id, progress: nil)
    }
    func delete(_ m: Mission) { try? FileManager.default.removeItem(at: file(m)); missions.removeAll { $0.id == m.id }; store.saveProgress(missionId: m.id, progress: nil) }
    func progress(_ id: String) -> MissionProgress? { d.string(forKey: "progress-\(id)").flatMap { ForSwiftKt.progressFrom(text: $0) } }

    private func refreshLogs() { logs = files("flights").sorted { $0.lastPathComponent > $1.lastPathComponent } ; addUp() }
    func delete(log: URL) { try? FileManager.default.removeItem(at: log); refreshLogs() }

    /// Writes a file that the share sheet can hand to another app.
    func export(_ name: String, _ text: String) -> URL {
        let u = FileManager.default.temporaryDirectory.appending(path: name.replacingOccurrences(of: "/", with: "-"))
        try? text.write(to: u, atomically: true, encoding: .utf8); return u
    }

    /// Downloads ground height around the points from the US Geological Survey. Returns a problem, or nil.
    func fetchTerrain(_ points: [GeoPoint]) async -> String? {
        if terrainBusy || points.isEmpty { return nil }
        terrainBusy = true; defer { terrainBusy = false }
        let r = TerrainRequest(points: points, marginMetres: 250)
        do {
            for b in 0..<r.batches {
                var q = URLRequest(url: URL(string: r.url)!, timeoutInterval: 40)
                q.httpMethod = "POST"; q.httpBody = r.body(batch: b).data(using: .utf8)
                q.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
                let (data, _) = try await URLSession.shared.data(for: q)
                if !r.accept(batch: b, reply: String(decoding: data, as: UTF8.self)) { return "No ground data here. It only covers the United States." }
            }
        } catch { return "Could not download ground data. Check your internet connection." }
        guard let t = r.result() else { return "No ground data here." }
        terrain = t; return nil
    }

    /// Downloads airspace from the FAA, unless what is here already covers the points. Waits a minute before trying again after a failure.
    func fetchAirspace(_ points: [GeoPoint]) async {
        if airBusy || points.isEmpty || !Airspace.companion.covered(p: points[0]) || airspace?.fits(points: points, now: Clock.now()) == true { return }
        if Clock.now() - airTried < 60_000, airTried > 0, airspace?.near(points: points) != false { return }
        airBusy = true; airTried = Clock.now()
        // Runs on its own, because the screen that asked cancels its work each time the drone moves a little.
        await Task { await downloadAirspace(points) }.value
    }
    private func downloadAirspace(_ points: [GeoPoint]) async {
        defer { airBusy = false }
        let r = AirspaceRequest(points: points, marginMetres: 5000)
        var left = Set(0..<r.parts)
        // Whatever arrives is shown after the first try. The FAA's servers are sometimes slow, or fail once and then answer, so the rest is asked for again.
        for (wait, patience) in [(0, 8.0), (1, 20), (3, 20)] where !left.isEmpty {
            try? await Task.sleep(for: .seconds(wait))
            let had = left.count
            await withTaskGroup(of: (Int32, String?).self) { g in
                for i in left { let u = URL(string: r.url(part: i)); g.addTask { guard let u, let (d, _) = try? await URLSession.shared.data(for: URLRequest(url: u, timeoutInterval: patience)) else { return (i, nil) }; return (i, String(decoding: d, as: UTF8.self)) } }
                for await (i, s) in g { if let s, r.accept(part: i, reply: s) { left.remove(i) } }
            }
            if left.count < had { show(r.result(now: Clock.now()), points) }
        }
    }
    private func show(_ a: Airspace, _ points: [GeoPoint]) {
        // Never swap a full answer for a partial one.
        guard a.complete || airspace?.near(points: points) != true || airspace?.complete == false else { return }
        airShapes = a.zones.enumerated().map { i, z in
            let rings = z.rings.map { r in r.map(\.c) }, inner = rings.dropFirst().map { MKPolygon(coordinates: $0, count: $0.count) }
            return AirShape(id: i, kind: z.kind, shape: MKPolygon(coordinates: rings[0], count: rings[0].count, interiorPolygons: inner), ceiling: z.ceiling?.doubleValue, middle: z.middle)
        }
        airspace = a
    }
    /// What to tell the pilot about flying through these points up to this height.
    func airNotes(_ points: [GeoPoint], _ height: Double) -> [AirNote] {
        guard let p = points.first else { return [] }
        if !Airspace.companion.covered(p: p) { return [AirNote(kind: .caution, text: "Kite only has airspace data for the United States. Check the drone rules where you are.")] }
        if let a = airspace, a.near(points: points) { return a.notes(route: points, height: height, words: { self.height($0.doubleValue) }) }
        return airBusy ? [] : [AirNote(kind: .caution, text: "Airspace has not been checked. Connect to the internet, or check with the FAA's B4UFLY.")]
    }

    /// A flight cannot be supervised from the background, so hand the drone back to the pilot.
    func background() { if session.missionActive { session.pauseMission() } }

    // MARK: Words for numbers
    func height(_ m: Double) -> String { metric ? String(format: "%.0f m", m) : String(format: "%.0f ft", m * 3.28084) }
    func far(_ m: Double) -> String { metric ? (m < 1000 ? String(format: "%.0f m", m) : String(format: "%.2f km", m / 1000)) : (m < 304.8 ? String(format: "%.0f ft", m * 3.28084) : String(format: "%.2f mi", m / 1609.344)) }
    func speed(_ v: Double) -> String { metric ? String(format: "%.1f m/s", v) : String(format: "%.0f mph", v * 2.23694) }
    func area(_ a: Double) -> String { metric ? String(format: "%.2f ha", a / 10_000) : String(format: "%.2f acres", a / 4046.856) }
    func time(_ s: Double) -> String { String(format: "%d:%02d", Int(s) / 60, Int(s) % 60) }
}

final class Store: NSObject, SessionStore {
    var changed: (() -> Void)?
    func saveLog(log: FlightLog) {
        let u = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "flights/\(log.id).json")
        try? FileManager.default.createDirectory(at: u.deletingLastPathComponent(), withIntermediateDirectories: true)
        try? log.toJson().write(to: u, atomically: true, encoding: .utf8); changed?()
    }
    func saveProgress(missionId: String, progress: MissionProgress?) {
        if let progress { UserDefaults.standard.set(progress.save(), forKey: "progress-\(missionId)") } else { UserDefaults.standard.removeObject(forKey: "progress-\(missionId)") }
    }
}

extension Mission: @retroactive Identifiable {}
