import KiteCore
import MapKit
import SwiftUI

extension GeoPoint { var c: CLLocationCoordinate2D { .init(latitude: lat, longitude: lon) } }

struct MapContentData { var route: [Waypoint] = [], area: [GeoPoint] = [], selected = -1, numbered = false, track: [GeoPoint] = [] }

/// The map. While `onDraw` is set, dragging draws instead of moving the map; it gets the start, the current point and the corner grabbed, or -1.
struct MapCard: View {
    @EnvironmentObject var model: Model
    @ObservedObject var ticker: Ticker
    var content: MapContentData
    var focus: GeoPoint?
    var onTap: ((GeoPoint, Int) -> Void)?
    var onDraw: ((GeoPoint, GeoPoint, Int) -> Void)?
    @State private var camera = MapCameraPosition.automatic
    @State private var grabbed: Int?

    var body: some View {
        let t = model.session.telemetry
        MapReader { proxy in
            Map(position: $camera, interactionModes: onDraw == nil ? [.pan, .zoom] : []) {
                if content.area.count > 2 { MapPolygon(coordinates: content.area.map(\.c)).foregroundStyle(Color.sun.opacity(0.22)).stroke(Color.sun, lineWidth: 3) }
                if content.track.count > 1 { MapPolyline(coordinates: content.track.map(\.c)).stroke(.orange, lineWidth: 3) }
                if content.route.count > 1 { MapPolyline(coordinates: content.route.map(\.position.c)).stroke(Color.sky, lineWidth: 3) }
                ForEach(Array(content.area.enumerated()), id: \.offset) { _, p in Annotation("", coordinate: p.c) { Circle().fill(Color.sun).stroke(.white, lineWidth: 2).frame(width: 18) } }
                if content.numbered { ForEach(Array(content.route.enumerated()), id: \.offset) { i, w in Annotation("", coordinate: w.position.c) {
                    Text("\(i + 1)").font(.caption.bold()).foregroundStyle(.white).frame(width: 28, height: 28).background(i == content.selected ? Color.orange : Color(red: 0.05, green: 0.35, blue: 0.54), in: Circle()).overlay(Circle().stroke(.white, lineWidth: 2)) } } }
                if let h = t.home { Annotation("", coordinate: h.c) { Image(systemName: "house.circle.fill").font(.title2).foregroundStyle(.white, .green).accessibilityLabel("Home point") } }
                if let p = t.position { Annotation("", coordinate: p.c) { Image(systemName: "location.north.circle.fill").font(.title).foregroundStyle(.white, Color.stop).rotationEffect(.degrees(t.heading)).accessibilityLabel("Drone") } }
            }
            .mapStyle(model.satellite ? .hybrid : .standard).mapControlVisibility(.hidden)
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
        .onAppear { if let p = focus ?? t.position { camera = .region(MKCoordinateRegion(center: p.c, latitudinalMeters: 700, longitudinalMeters: 700)) } }
    }

    private func near(_ pts: [GeoPoint], _ at: CGPoint, _ proxy: MapProxy, _ reach: CGFloat) -> Int {
        let d = pts.enumerated().compactMap { i, p in proxy.convert(p.c, to: .local).map { (i, hypot($0.x - at.x, $0.y - at.y)) } }
        return d.min { $0.1 < $1.1 }.flatMap { $0.1 < reach ? $0.0 : nil } ?? -1
    }
}
