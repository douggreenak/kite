import KiteCore
import SwiftUI

struct FlightsView: View {
    @EnvironmentObject var model: Model
    var back: (() -> Void)?
    @State private var remove: URL?
    static func date(_ u: URL) -> String { Double(u.lastPathComponent.filter(\.isNumber)).map { Date(timeIntervalSince1970: $0 / 1000).formatted(date: .abbreviated, time: .standard) } ?? u.lastPathComponent }
    var body: some View {
        NavigationStack {
            List {
                if model.logs.isEmpty { Text("Each flight is saved here after landing. Nothing is uploaded.").foregroundStyle(.secondary) }
                if !model.logs.isEmpty { Text(model.totals).foregroundStyle(.secondary) }
                ForEach(model.logs, id: \.self) { u in NavigationLink(value: u) { VStack(alignment: .leading) { Text(Self.date(u)); if let a = model.about[u.lastPathComponent] { Text(a).font(.footnote).foregroundStyle(.secondary) } } }.swipeActions { Button("Delete") { remove = u }.tint(.red) } }
            }.navigationTitle(back == nil ? "Flights" : "Flight records").toolbar { if let back { ToolbarItem(placement: .cancellationAction) { Button("Back", action: back) } } }.navigationDestination(for: URL.self) { FlightView(url: $0) }
        }.onAppear { model.addUp() }.alert("Delete this flight?", isPresented: Binding(get: { remove != nil }, set: { if !$0 { remove = nil } })) { Button("Delete", role: .destructive) { if let r = remove { model.delete(log: r) } }; Button("Cancel", role: .cancel) {} } message: { Text("This cannot be undone.") }
    }
}

struct FlightView: View {
    @EnvironmentObject var model: Model
    let url: URL
    @State private var log: FlightLog?
    @State private var track: [GeoPoint] = []
    @State private var csv: URL?
    @State private var gpx: URL?
    @State private var moment = 0.0
    var body: some View {
        VStack {
            if let l = log {
                let x = l.samples.isEmpty ? nil : l.samples[min(l.samples.count - 1, max(0, Int(moment)))]
                MapCard(ticker: model.slow, content: MapContentData(track: track, then: x), focus: track.first)
                if let x, l.samples.count > 1 { VStack(alignment: .leading) { Text("\(model.time(Double(x.time - l.samples[0].time) / 1000))   \(model.height(x.height)) high   \(model.speed(x.speed))   battery \(x.battery)%").font(.footnote).monospacedDigit(); Slider(value: $moment, in: 0...Double(l.samples.count - 1)).accessibilityLabel("Moment of the flight") }.padding(.horizontal, 16) }
                List {
                    Text("\(model.time(Double(l.seconds))) minutes, \(model.far(l.metres)), top height \(model.height(l.topHeight)), \(l.photos.count) photos" + (l.simulated ? " (simulator)" : ""))
                    if let csv { ShareLink("Share CSV", item: csv) }
                    if let gpx { ShareLink("Share GPX", item: gpx) }
                    ForEach(Array(l.events.enumerated()), id: \.offset) { Text($0.element).foregroundStyle(.secondary) }
                }.frame(height: 280)
            } else { Text("This flight could not be opened.") }
        }.navigationTitle(FlightsView.date(url)).navigationBarTitleDisplayMode(.inline).onAppear {
            guard log == nil, let t = try? String(contentsOf: url, encoding: .utf8), let l = FlightLog.companion.fromJson(s: t) else { return }
            track = l.samples.map { GeoPoint(lat: $0.lat, lon: $0.lon) }; csv = model.export("\(l.id).csv", l.toCsv()); gpx = model.export("\(l.id).gpx", l.toGpx()); log = l
        }
    }
}

struct SettingsView: View {
    @EnvironmentObject var model: Model
    var back: (() -> Void)?
    @EnvironmentObject var drone: Drone
    @AppStorage("voice") private var voice = true
    var body: some View {
        NavigationStack {
            Form {
                Section("Drone") {
                    Text(drone.status)
                    if Drone.isReal { Toggle("Use the simulator instead of a real drone", isOn: Binding(get: { model.simulated }, set: { model.use(simulator: $0) })).disabled(model.inAir) }
                }
                LimitSettings()
                FnSettings()
                Section { Toggle("Metric units", isOn: $model.metric); Toggle("Spoken alerts while flying", isOn: $voice) } footer: { Text("Kite \(Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? ""). Not affiliated with DJI. Ground height comes from USGS and maps from Apple, which see the area you look at.") }
            }.navigationTitle("Settings").toolbar { if let back { ToolbarItem(placement: .cancellationAction) { Button("Back", action: back) } } }
        }
    }
}

/// Shared by both ways of flying.
struct LimitSettings: View {
    @EnvironmentObject var model: Model
    var body: some View {
        let l = model.session.limits
                Section { 
                    Slide("Maximum height", l.maxHeight, 20...500, 5, model.height) { model.setLimits(height: $0) }
                    Slide("Maximum distance", l.maxDistance, 50...8000, 50, model.far) { model.setLimits(distance: $0) }
                    Slide("Return home height", l.returnHeight, 20...300, 5, model.height) { model.setLimits(back: $0) }
                    Slide("Missions turn back at", Double(l.missionReserve), 20...60, 5, { "\(Int($0))% battery" }) { model.setLimits(reserve: $0) }
                    Picker("If the signal is lost", selection: Binding(get: { l.linkLoss }, set: { model.setLimits(loss: $0) })) { ForEach(LinkLossAction.entries, id: \.self) { Text($0 == .hover ? "Hover" : $0 == .land ? "Land" : "Return home").tag($0) } }
                } header: { Text("Flight limits") } footer: { Text("Set the return height above every tree and building nearby. The Mini 2 cannot see obstacles." + (l.maxHeight > 121 ? " Most countries, including the United States, only allow 400 ft (120 m) above the ground without permission. Missions stay below that." : "")) }
    }
}

struct FnSettings: View {
    @EnvironmentObject var model: Model
    var body: some View {
                Section {
                    Picker("When flying by hand", selection: $model.fnAction) { ForEach(FnAction.entries, id: \.self) { Text($0.title).tag($0) } }
                    Picker("Two quick presses", selection: $model.fnTwice) { ForEach(FnAction.entries, id: \.self) { Text($0.title).tag($0) } }
                } header: { Text("Fn button on the controller") } footer: { Text("Fn always stops the drone during a mission, takeoff, landing or return home. One press is enough." + (model.fnTwice == .nothing ? "" : " When you fly by hand, a single press waits a third of a second to see if there is a second one. Stopping never waits.")) }
    }
}
