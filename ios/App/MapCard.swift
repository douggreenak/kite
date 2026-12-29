import KiteCore
import MapKit
import SwiftUI

extension GeoPoint { var c: CLLocationCoordinate2D { .init(latitude: lat, longitude: lon) } }

struct MapContentData { var route: [Waypoint] = [], area: [GeoPoint] = [], selected = -1, numbered = false, track: [GeoPoint] = []
    /// A moment of an old flight, shown in place of the live drone.
    var then: LogSample? }

/// The map. While `onDraw` is set, dragging draws instead of moving the map; it gets the start, the current point and the corner grabbed, or -1.
struct MapCard: View {
    @EnvironmentObject var model: Model
    @ObservedObject var ticker: Ticker
    var content: MapContentData
    var focus: GeoPoint?
    var onTap: ((GeoPoint, Int) -> Void)?
    var onDraw: ((GeoPoint, GeoPoint, Int) -> Void)?
    /// Set this to move the map there. It goes back to nil.
    var goTo: Binding<GeoPoint?> = .constant(nil)
    @State private var camera = MapCameraPosition.automatic
    @State private var grabbed: Int?
    @State private var seen: MKCoordinateRegion?
    @AppStorage("air") private var air = true
    /// The FAA's limit in each box, once the map is close enough to have room for it.
    private var limits: [Model.AirShape] {
        guard air, onTap != nil || onDraw != nil, let r = seen, r.span.latitudeDelta < 0.12 else { return [] }
        return Array(model.airShapes.lazy.filter { $0.ceiling != nil && abs($0.middle.lat - r.center.latitude) < r.span.latitudeDelta / 2 && abs($0.middle.lon - r.center.longitude) < r.span.longitudeDelta / 2 }.prefix(24))
    }

    var body: some View {
        let t = model.session.telemetry
        MapReader { proxy in
            Map(position: $camera, interactionModes: onDraw == nil ? [.pan, .zoom] : []) {
                if air { ForEach(model.airShapes) { z in let c = z.kind == .noFly ? Color.stop : z.kind == .controlled ? .blue : .sun; MapPolygon(z.shape).foregroundStyle(c.opacity(z.kind == .noFly ? 0.26 : 0.12)).stroke(c, lineWidth: 1.3) } }
                ForEach(limits) { z in Annotation("", coordinate: z.middle.c) { Text(model.height(z.ceiling!)).font(.caption2.bold()).foregroundStyle(.white).padding(3).background(.blue.opacity(0.6), in: RoundedRectangle(cornerRadius: 4)) } }
                if content.area.count > 2 { MapPolygon(coordinates: content.area.map(\.c)).foregroundStyle(Color.sun.opacity(0.22)).stroke(Color.sun, lineWidth: 3) }
                if content.track.count > 1 { MapPolyline(coordinates: content.track.map(\.c)).stroke(.orange, lineWidth: 3) }
                if content.route.count > 1 { MapPolyline(coordinates: content.route.map(\.position.c)).stroke(Color.sky, lineWidth: 3) }
                ForEach(Array(content.area.enumerated()), id: \.offset) { _, p in Annotation("", coordinate: p.c) { Circle().fill(Color.sun).stroke(.white, lineWidth: 2).frame(width: 18) } }
                if content.numbered { ForEach(Array(content.route.enumerated()), id: \.offset) { i, w in Annotation("", coordinate: w.position.c) {
                    Text("\(i + 1)").font(.caption.bold()).foregroundStyle(.white).frame(width: 28, height: 28).background(i == content.selected ? Color.orange : Color(red: 0.05, green: 0.35, blue: 0.54), in: Circle()).overlay(Circle().stroke(.white, lineWidth: 2)) } } }
                if content.then == nil, let me = Here.shared.place { Annotation("", coordinate: me.c) { Circle().fill(Color.sky).stroke(.white, lineWidth: 2).frame(width: 13).accessibilityLabel("You") } }
                if content.then == nil, let h = t.home { Annotation("", coordinate: h.c) { Image(systemName: "house.circle.fill").font(.title2).foregroundStyle(.white, .green).accessibilityLabel("Home point") } }
                if let p = content.then.map({ GeoPoint(lat: $0.lat, lon: $0.lon) }) ?? t.position { Annotation("", coordinate: p.c) { Image(systemName: "location.north.circle.fill").font(.title).foregroundStyle(.white, Color.stop).rotationEffect(.degrees(content.then?.heading ?? t.heading)).accessibilityLabel("Drone") } }
            }
            .mapStyle(model.satellite ? .hybrid : .standard).mapControlVisibility(.hidden).onMapCameraChange { seen = $0.region }
            .onTapGesture { at in
                guard let onTap, let c = proxy.convert(at, from: .local) else { return }
                onTap(GeoPoint(lat: c.latitude, lon: c.longitude), content.numbered ? near(content.route.map(\.position), at, proxy, 24) : -1)
            }
            .overlay { if let onDraw {
                Color.clear.contentShape(Rectangle()).gesture(DragGesture(minimumDistance: 4).onChanged { g in
                    let corner = grabbed ?? near(content.area, g.startLocation, proxy, 32); grabbed = corner
                    if let a = proxy.convert(g.startLocation, from: .local), let b = proxy.convert(g.location, from: .local) { onDraw(GeoPoint(lat: a.latitude, lon: a.longitude), GeoPoint(lat: b.latitude, lon: b.longitude), corner) }
                }.onEnded { _ in grabbed = nil })
            } }
        }
        .onChange(of: goTo.wrappedValue) { if let p = goTo.wrappedValue { withAnimation { camera = .region(MKCoordinateRegion(center: p.c, latitudinalMeters: 500, longitudinalMeters: 500)) }; goTo.wrappedValue = nil } }
        .onAppear { if let p = focus ?? t.position { camera = .region(MKCoordinateRegion(center: p.c, latitudinalMeters: 700, longitudinalMeters: 700)) } }
    }

    private func near(_ pts: [GeoPoint], _ at: CGPoint, _ proxy: MapProxy, _ reach: CGFloat) -> Int {
        let d = pts.enumerated().compactMap { i, p in proxy.convert(p.c, to: .local).map { (i, hypot($0.x - at.x, $0.y - at.y)) } }
        return d.min { $0.1 < $1.1 }.flatMap { $0.1 < reach ? $0.0 : nil } ?? -1
    }
}

/// What the FAA says about flying here. Red needs special permission, and blue needs an authorization.
struct AirNotes: View {
    @EnvironmentObject var model: Model
    let route: [GeoPoint], height: Double
    var body: some View {
        let l = model.airNotes(route, height)
        Group {
            if model.airBusy, model.airspace?.near(points: route) != true { Label("Checking airspace…", systemImage: "airplane").foregroundStyle(.secondary) }
            else if l.isEmpty { Label("No airspace restrictions found here.", systemImage: "checkmark.circle").foregroundStyle(.secondary) }
            ForEach(l, id: \.text) { n in Label(n.text, systemImage: n.kind == .noFly ? "nosign" : n.kind == .controlled ? "airplane" : "exclamationmark.triangle.fill").foregroundStyle(n.kind == .noFly ? Color.stop : n.kind == .controlled ? .sky : .sun) }
        }.task(id: route) { await model.fetchAirspace(route) }
    }
}
