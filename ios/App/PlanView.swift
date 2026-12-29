import KiteCore
import SwiftUI
import UniformTypeIdentifiers

struct PlanView: View {
    @EnvironmentObject var model: Model
    let fly: (Mission) -> Void
    @State private var editing: Mission?
    @State private var importing = false
    @State private var error: String?
    @State private var remove: Mission?

    /// A map or 3D model when there is a goal, otherwise a waypoint route.
    private func blank(_ goal: MappingPreset?) -> Mission {
        let n = model.missions.filter { $0.mapping?.preset.flat == goal?.flat }.count + 1
        return ForSwiftKt.blankMission(id: "m\(Clock.now())", name: (goal == nil ? "Route " : goal!.flat ? "Map " : "3D model ") + "\(n)", goal: goal)
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Button { editing = blank(.quickMap) } label: { Label("Make a map", systemImage: "map") }
                    Button { editing = blank(.terrain3d) } label: { Label("Make a 3D model", systemImage: "cube") }
                    Button { editing = blank(nil) } label: { Label("Waypoint route", systemImage: "point.topleft.down.to.point.bottomright.curvepath") }
                    Button { importing = true } label: { Label("Import a mission or KML", systemImage: "square.and.arrow.down") }
                    if let error { Text(error).foregroundStyle(Color.stop) }
                }
                Section("Saved") {
                    if model.missions.isEmpty {
                        Text("A map or a 3D model?").bold()
                        ForEach(["A map is a flat picture from straight above. It is much quicker to fly.", "A 3D model shows hills, buildings and trees from every side.", "1.  Choose one and draw a square around the area.", "2.  Look over the plan, then tap Fly. The drone takes the photos and comes home.", "3.  Put its memory card in your computer and open Splatter."], id: \.self) { Text($0).foregroundStyle(.secondary) }
                        Text("Or choose Waypoint route to fly from point to point, for video or inspections.").foregroundStyle(.secondary)
                    }
                    ForEach(model.missions) { m in
                        HStack {
                            Button { editing = m } label: { VStack(alignment: .leading) { Text(m.name).bold().foregroundStyle(.white); Text((m.kind == .mapping ? m.mapping?.preset.title ?? "Map" : "\(m.waypoints.count) waypoints") + ", " + model.far(m.length)).foregroundStyle(.secondary) } }
                            Spacer()
                            ShareLink(item: model.export("\(m.name).kite.json", m.toJson())) { Image(systemName: "square.and.arrow.up") }.buttonStyle(.borderless).accessibilityLabel("Share \(m.name)")
                        }.swipeActions { Button("Delete") { remove = m }.tint(.red) }
                    }
                }
            }.navigationTitle("Plan")
        }
        .fullScreenCover(item: $editing) { m in Editor(m: m, close: { editing = nil }) { editing = nil; fly($0) } }
        .fileImporter(isPresented: $importing, allowedContentTypes: [.json, .xml, .data]) { r in
            guard let u = try? r.get() else { return }
            let ok = u.startAccessingSecurityScopedResource(); defer { if ok { u.stopAccessingSecurityScopedResource() } }
            guard let text = try? String(contentsOf: u, encoding: .utf8) else { error = "Could not read that file."; return }
            if text.contains("<kml") {
                let p = KmlImport.shared.points(kml: text)
                if p.count < 3 { error = "That KML file has no outline in it." } else { let b = blank(.quickMap); error = nil; editing = b.withMapping(settings: b.mapping!.withArea(points: p)) }
            } else { do { model.save(try Mission.companion.fromJson(text: text)); error = nil } catch let e { error = e.localizedDescription } }
        }
        .alert("Delete \(remove?.name ?? "")?", isPresented: Binding(get: { remove != nil }, set: { if !$0 { remove = nil } })) { Button("Delete", role: .destructive) { if let r = remove { model.delete(r) } }; Button("Cancel", role: .cancel) {} } message: { Text("This cannot be undone.") }
    }
}

struct Editor: View {
    @EnvironmentObject var model: Model
    @State var m: Mission
    let close: () -> Void
    let fly: (Mission) -> Void
    @State private var undo: [Mission] = []
    @State private var picked = -1
    @State private var drawing = false
    @State private var tracing = false
    @State private var plan: MappingPlan?
    @State private var note: String?
    @State private var again = 0
    @State private var more = false
    @AppStorage("air") private var air = true
    private struct Spots: Equatable { let points: [GeoPoint]; let again: Int }
    private var spots: [GeoPoint] { m.mapping?.area ?? m.waypoints.map(\.position) }

    /// Fetches ground heights once the drawing has stopped changing, so hills are checked before every flight.
    private func ground() async {
        guard spots.count >= (m.mapping != nil ? 3 : 1) else { note = nil; return }
        try? await Task.sleep(for: .seconds(1.2)); while model.terrainBusy && !Task.isCancelled { try? await Task.sleep(for: .seconds(0.3)) }
        if Task.isCancelled { return }
        let need = spots + [model.here].compactMap { $0 }.filter { GeoKt.distance(a: $0, b: spots[0]) < 5000 }
        if model.terrain?.covers(points: need) == true { note = nil; return }
        note = "Checking ground heights…"; let e = await model.fetchTerrain(need); if !Task.isCancelled { note = e }
    }

    private func change(_ n: Mission) { undo = (undo + [m]).suffix(40); m = n }
    private func replan() { plan = m.mapping.map { MappingPlanner.shared.plan(id: m.id, name: m.name, s: $0, takeoff: model.here, terrain: model.terrain) } }
    private var ready: Mission? { m.mapping != nil ? plan?.mission?.finishing(home: m.finish == .returnHome) : (m.waypoints.isEmpty ? nil : m) }

    var body: some View {
        GeometryReader { g in
            let wide = g.size.width > g.size.height
            let layout = wide ? AnyLayout(HStackLayout(spacing: 0)) : AnyLayout(VStackLayout(spacing: 0))
            layout { map; form.frame(width: wide ? 360 : nil, height: wide ? nil : g.size.height * 0.52) }
        }
        .onAppear { drawing = m.mapping?.area.isEmpty == true; replan() }
        .task(id: Spots(points: spots, again: again)) { await ground() }
        .task { await model.fetchAirspace(spots.isEmpty ? [model.here].compactMap { $0 } : spots) }
        .onChange(of: m) { replan() }.onChange(of: model.terrain) { replan() }
    }

    private var map: some View {
        MapCard(ticker: model.slow, content: MapContentData(route: ready?.waypoints ?? [], area: m.mapping?.area ?? [], selected: picked, numbered: m.mapping == nil), focus: m.mapping?.area.first ?? m.waypoints.first?.position,
            onTap: { p, hit in
                if let s = m.mapping { if tracing { change(m.withMapping(settings: s.withArea(points: s.area + [p]))) } }
                else if hit >= 0 { picked = hit } else { change(m.adding(point: p)); picked = m.waypoints.count - 1 }
            },
            onDraw: m.mapping != nil && drawing ? { a, b, corner in
                guard let s = m.mapping else { return }
                var area = s.area
                if corner >= 0 { area[corner] = b } else { area = Areas.shared.rectangle(a: a, b: b, rotationDeg: 0) }
                m = m.withMapping(settings: s.withArea(points: area))
            } : nil)
        .ignoresSafeArea(edges: .top)
        .overlay(alignment: .top) { if drawing || tracing { Text(tracing ? "Tap each corner of the area" : m.mapping?.area.isEmpty == true ? "Drag to draw a square" : "Drag a corner to adjust it, or drag elsewhere to redraw").padding(10).background(.regularMaterial, in: RoundedRectangle(cornerRadius: 10)).padding(10).allowsHitTesting(false) } }
        .overlay(alignment: .bottomTrailing) { Button { model.satellite.toggle() } label: { Image(systemName: "square.2.layers.3d").padding(10).background(.regularMaterial, in: Circle()) }.padding(12).accessibilityLabel("Change map style") }
    }

    private var form: some View {
        VStack(spacing: 0) {
            HStack {
                Button("Close", action: close); Spacer()
                Button("Undo") { if let l = undo.popLast() { m = l; picked = -1 } }.disabled(undo.isEmpty); Spacer()
                Button("Save") { if let r = ready { model.save(r); close() } }.disabled(ready == nil); Spacer()
                Button("Fly") { if let r = ready { model.save(r); fly(r) } }.buttonStyle(.borderedProminent).disabled(ready == nil).accessibilityIdentifier("fly-mission")
            }.padding(12)
            // Kept out of the list, so that small phones always show it.
            if let s = m.mapping { summary(s) }
            Form {
                if let s = m.mapping { mapping(s) } else { waypoint }
                if let note { Text(note).foregroundStyle(Color.sun); if !model.terrainBusy { Button("Try again") { again += 1 } } }
                if let r = ready { AirNotes(route: r.waypoints.map(\.position), height: r.waypoints.map(\.height).max() ?? 0) }
                Toggle("Show airspace on the map", isOn: $air)
                Toggle("Return home when finished", isOn: Binding(get: { m.finish == .returnHome }, set: { change(m.finishing(home: $0)) }))
                LabeledContent("Name") {
                    TextField("Name", text: Binding(get: { m.name }, set: { m = m.renamed(to: String($0.prefix(60))) })).multilineTextAlignment(.trailing)
                }
            }.contentMargins(.top, 8, for: .scrollContent)
        }.background(Color.night)
    }

    @ViewBuilder private func summary(_ s: MappingSettings) -> some View {
        if let p = plan, p.mission != nil {
            VStack(alignment: .leading, spacing: 2) {
                Text("\(model.area(p.areaSquareMetres)), \(p.photoCount) photos").bold()
                Text("About \(Int((p.estimate.seconds / 60).rounded())) minutes, \(p.estimate.batteries) \(p.estimate.batteries == 1 ? "battery" : "batteries")")
                if let solid = MappingPlanner.shared.secondsFor3D(s: s, takeoff: nil, terrain: model.terrain), solid.doubleValue > p.estimate.seconds { Text("As a 3D model: \(Int((solid.doubleValue / 60).rounded())) minutes").foregroundStyle(.secondary) }
            }.font(.subheadline).frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 16).padding(.bottom, 8)
        } else if let e = plan?.error { Text(e).font(.subheadline).foregroundStyle(Color.sun).frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 16).padding(.bottom, 8) }
    }

    @ViewBuilder private func mapping(_ s: MappingSettings) -> some View {
        let set = { (n: MappingSettings) in change(m.withMapping(settings: n)) }
        Section {
            HStack {
                Button(drawing ? "Done drawing" : "Draw a square") { drawing.toggle(); tracing = false }; Spacer()
                Button(tracing ? "Done tracing" : "Trace a shape") { tracing.toggle(); drawing = false; if tracing { set(s.withArea(points: [])) } }
            }.buttonStyle(.borderless)
            Picker("Make", selection: Binding(get: { s.preset.flat }, set: { set(s.withGoal(goal: $0 ? .quickMap : .terrain3d)) })) { Text("Map").tag(true); Text("3D model").tag(false) }.pickerStyle(.segmented)
            if !s.preset.flat { Picker("Best for", selection: Binding(get: { s.preset }, set: { set(s.withGoal(goal: $0)) })) { ForEach(MappingPreset.entries.filter { !$0.flat }, id: \.self) { Text($0.title).tag($0) } } }
            Text(s.preset.summary).font(.footnote).foregroundStyle(.secondary)
            if let p = plan, p.mission != nil { Text(String(format: "Detail: %.1f cm per pixel", p.detailCm)) }
        }
        Section {
            Slide("Height above ground", s.heightAboveGround, 15...120, 1, model.height) { set(s.withHeight(m: $0)) }
            Toggle("Follow the ground up and down hills", isOn: Binding(get: { s.followTerrain }, set: { set(s.withTerrain(on: $0)) }))
            Button(more ? "Hide advanced settings" : "Advanced settings") { more.toggle() }
            if more {
            Slide("Front overlap", s.frontOverlap, 0.6...0.9, 0.01, percent) { set(s.withFront(v: $0)) }
            Slide("Side overlap", s.sideOverlap, 0.5...0.9, 0.01, percent) { set(s.withSide(v: $0)) }
            Slide("Top speed", s.maxSpeed, 2...10, 0.5, model.speed) { set(s.withSpeed(v: $0)) }
            Toggle("Choose the quickest line direction", isOn: Binding(get: { s.lineBearing == nil }, set: { set(s.withBearing(v: $0 ? nil : 0)) }))
            if let b = s.lineBearing { Slide("Line direction", b.doubleValue, 0...179, 1, degrees) { set(s.withBearing(v: KotlinDouble(value: $0))) } }
            }
        }
    }
    private func percent(_ v: Double) -> String { "\(Int((v * 100).rounded()))%" }
    private func degrees(_ v: Double) -> String { "\(Int(v.rounded()))°" }

    @ViewBuilder private var waypoint: some View {
        if m.waypoints.indices.contains(picked) {
            let w = m.waypoints[picked], i = picked
            let put = { (n: Waypoint) in var p = m.waypoints; p[i] = n; change(m.withPoints(points: p)) }
            Section("Point \(i + 1) of \(m.waypoints.count)") {
                Slide("Height above takeoff", w.height, 3...120, 1, model.height) { put(w.withHeight(height: $0)) }
                if i > 0 { Slide("Speed to this point", w.speed, 1...10, 0.5, model.speed) { put(w.withSpeed(speed: $0)) } }
                Slide("Camera tilt", w.gimbalPitch, -90...20, 5, degrees) { put(w.tilted(pitch: $0)) }
                Toggle("Face the way it is flying", isOn: Binding(get: { w.heading == nil }, set: { put(w.facing(heading: $0 ? nil : 0)) }))
                if let h = w.heading { Slide("Facing", (h.doubleValue + 360).truncatingRemainder(dividingBy: 360), 0...359, 5, degrees) { put(w.facing(heading: KotlinDouble(value: GeoKt.wrapDeg(a: $0)))) } }
                ForEach(WaypointAction.entries, id: \.self) { a in
                    Toggle(a == .takePhoto ? "Take a photo" : a == .startVideo ? "Start video" : a == .stopVideo ? "Stop video" : "Wait 5 seconds", isOn: Binding(get: { w.actions.contains(a) }, set: { _ in put(w.toggling(action: a)) }))
                }
                HStack {
                    Button("Earlier") { var p = m.waypoints; p.swapAt(i, i - 1); change(m.withPoints(points: p)); picked = i - 1 }.disabled(i == 0); Spacer()
                    Button("Later") { var p = m.waypoints; p.swapAt(i, i + 1); change(m.withPoints(points: p)); picked = i + 1 }.disabled(i == m.waypoints.count - 1); Spacer()
                    Button("Delete point", role: .destructive) { var p = m.waypoints; p.remove(at: i); picked = -1; change(m.withPoints(points: p)) }
                }.buttonStyle(.borderless)
            }
        } else { Text(m.waypoints.isEmpty ? "Tap the map to place the first point." : "\(m.waypoints.count) points, \(model.far(m.length)). Tap the map to add another, or tap a point to change it.") }
    }
}

/// Keeps a drag local and commits once, so one drag is one undo step.
struct Slide: View {
    let label: String, value: Double, range: ClosedRange<Double>, step: Double, show: (Double) -> String, set: (Double) -> Void
    @State private var live: Double?
    init(_ l: String, _ v: Double, _ r: ClosedRange<Double>, _ s: Double, _ show: @escaping (Double) -> String, _ set: @escaping (Double) -> Void) { label = l; value = v; range = r; step = s; self.show = show; self.set = set }
    var body: some View {
        VStack { HStack { Text(label); Spacer(); Text(show(live ?? value)).bold() }
            Slider(value: Binding(get: { live ?? value }, set: { live = $0 }), in: range, step: step) { editing in if !editing, let l = live { set(l); live = nil } }.accessibilityLabel(label) }
    }
}
