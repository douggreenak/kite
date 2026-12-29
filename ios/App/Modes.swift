import AVFoundation
import KiteCore
import SwiftUI

/// One of the small line drawings that both phones share.
struct Glyph: View {
    let lines: [[Vec2]]
    var size = 26.0
    var body: some View {
        Path { p in for l in lines { for (i, v) in l.enumerated() { let at = CGPoint(x: v.e * size / 24, y: v.n * size / 24); if i == 0 { p.move(to: at) } else { p.addLine(to: at) } } } }
            .stroke(style: StrokeStyle(lineWidth: 1.6 * size / 24, lineCap: .round, lineJoin: .round)).frame(width: size, height: size).accessibilityHidden(true)
    }
    static func now(_ s: KiteSession) -> [[Vec2]] {
        let g = Glyphs.shared
        if s.capture == .quickshot { return g.of(q: s.quick) }; if s.capture == .hyperlapse { return g.of(h: s.hyper) }; if s.capture == .panorama { return g.of(p: s.pano) }
        return g.of(c: s.capture)
    }
}

/// The camera modes, down the right side as in DJI Fly. The picture stays in view beside it.
struct ModePicker: View {
    @EnvironmentObject var model: Model
    @ObservedObject var ticker: Ticker
    let close: () -> Void
    @State private var error: String?
    @State private var turn = 0
    var body: some View {
        let s = model.session!, c = s.capture, t = s.telemetry, plan = s.setUp { model.height($0.doubleValue) }
        let no: String? = plan == nil ? nil : t.flying ? plan!.problem : "Take off first."
        HStack(spacing: 0) {
            Color.clear.contentShape(Rectangle()).onTapGesture(perform: close).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 6) {
                HStack { Text(c.group.title).font(.title3.bold()); Spacer(); Button("Done", action: close).bold() }
                ScrollView { VStack(alignment: .leading, spacing: 9) { choices(s, c); if let plan { about(s, t, plan, no) } }.frame(maxWidth: .infinity, alignment: .leading) }
                // Outside the scrolling part, so the warning and the button are always in view.
                if let plan {
                    Text(error ?? no ?? plan.space + " The drone cannot see obstacles.").font(.footnote.bold()).foregroundStyle(error != nil ? Color.stop : no != nil ? Color.sun : .white).fixedSize(horizontal: false, vertical: true)
                    Button { error = s.startShot(p: plan); if error == nil { close() } } label: { Text("Start \(plan.title.lowercased())").frame(maxWidth: .infinity) }.buttonStyle(.borderedProminent).foregroundStyle(.black).disabled(no != nil || s.missionActive)
                }
            }.padding(.horizontal, 14).padding(.vertical, 10).frame(width: 330).frame(maxHeight: .infinity).background(Color.night.opacity(0.95))
            VStack(spacing: 0) { ForEach(CaptureGroup.entries, id: \.name) { g in let on = g == c.group
                Button { if !on, let first = g.modes.first { change { s.choose(c: first) } } } label: { VStack(spacing: 2) { Glyph(lines: Glyphs.shared.of(g: g)); Text(g.title).font(.caption.weight(on ? .bold : .regular)) }.frame(maxWidth: .infinity, maxHeight: .infinity).contentShape(Rectangle()) }
                    .foregroundStyle(on ? Color.sky : .white).accessibilityLabel(g.title).accessibilityAddTraits(on ? .isSelected : [])
            } }.padding(.vertical, 6).frame(width: 92).background(Color.night)
        }.foregroundStyle(.white).id(turn < 0)
    }
    private func change(_ f: () -> Void) { f(); error = nil; turn += 1 }
    private func say(_ s: String) -> some View { Text(s).font(.footnote).foregroundStyle(.white.opacity(0.75)).fixedSize(horizontal: false, vertical: true) }

    @ViewBuilder private func choices(_ s: KiteSession, _ c: Capture) -> some View {
        let g = Glyphs.shared, metres = { (m: Double) in model.height(m) }
        if c.group == .photo {
            tiles(CaptureGroup.photo.modes, c, \.title, { g.of(c: $0) }) { m in change { s.choose(c: m) } }; say(c.note + ".")
            if c == .timed { option(s, .interval, "A photo every") } else { values("Timer", [0, 3, 5, 10], Int(s.delay), { $0 == 0 ? "Off" : "\($0) s" }) { d in change { s.delay = Int32(d) } } }
            option(s, .photoFormat); option(s, .photoShape)
        } else if c == .video { say(c.note + "."); option(s, .videoSize) }
        else if c == .quickshot {
            tiles(QuickShot.entries, s.quick, \.title, { g.of(q: $0) }) { q in change { s.quick = q } }; say(s.quick.note + ".")
            if s.quick != .circle { values("Distance", [20.0, 40, 60, 80], s.shotSize, metres) { d in change { s.shotSize = d } } }
        } else if c == .hyperlapse {
            tiles(Hyperlapse.entries, s.hyper, \.title, { g.of(h: $0) }) { h in change { s.hyper = h } }; say(s.hyper.note + ".")
            values("Length of the video", [3, 5, 8], Int(s.lapseSeconds), { "\($0) s" }) { n in change { s.lapseSeconds = Int32(n) } }
            if s.hyper == .forward || s.hyper == .rise { values("Distance", [10.0, 20, 40, 80], s.driftSize, metres) { d in change { s.driftSize = d } } }
        } else { tiles(Panorama.entries, s.pano, \.title, { g.of(p: $0) }) { p in change { s.pano = p } }; say(s.pano.note + ". After you land, open Album to join them into one picture.") }
    }
    @ViewBuilder private func about(_ s: KiteSession, _ t: Telemetry, _ plan: ShotPlan, _ no: String?) -> some View {
        let aimed = s.capture == .quickshot && s.quick != .rocket || s.capture == .hyperlapse && s.hyper == .circle
        if no == nil, aimed, let a = plan.subject, let b = t.position { say("Your subject is the spot in the middle of the picture, \(model.far(GeoKt.distance(a: a, b: b))) away.") }
        say("Press Fn, move a stick or tap STOP to stop at once.")
    }
    private func tiles<T: Hashable>(_ all: [T], _ now: T, _ name: @escaping (T) -> String, _ art: @escaping (T) -> [[Vec2]], _ pick: @escaping (T) -> Void) -> some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 90), spacing: 8)], alignment: .leading, spacing: 8) { ForEach(all, id: \.self) { x in
            Button { pick(x) } label: { VStack(spacing: 3) { Glyph(lines: art(x)); Text(name(x)).font(.caption.bold()).lineLimit(1).minimumScaleFactor(0.7) }.frame(maxWidth: .infinity, minHeight: 60).background(x == now ? Color.sky : Color(red: 0.14, green: 0.2, blue: 0.26), in: RoundedRectangle(cornerRadius: 10)).foregroundStyle(x == now ? .black : .white) }
                .accessibilityLabel(name(x)).accessibilityAddTraits(x == now ? .isSelected : [])
        } }
    }
    private func values<T: Hashable>(_ name: String, _ all: [T], _ now: T, _ say: @escaping (T) -> String, _ pick: @escaping (T) -> Void) -> some View { VStack(alignment: .leading, spacing: 4) { Text(name).font(.caption.bold()); Strip(all: all, now: now, say: say, pick: pick) } }
    @ViewBuilder private func option(_ s: KiteSession, _ k: Setting, _ name: String? = nil) -> some View { if let v = s.link.options[k], !v.choices.isEmpty { values(name ?? k.title, v.choices.map(\.id), v.value, { id in v.choices.first { $0.id == id }?.title ?? id }) { x in change { s.change(s: k, value: x) } } } }
}

/// Values in one line that slides, already showing the one in use.
struct Strip<T: Hashable>: View {
    let all: [T], now: T, say: (T) -> String, pick: (T) -> Void
    var body: some View {
        ScrollViewReader { r in
            ScrollView(.horizontal, showsIndicators: false) { HStack(spacing: 6) { ForEach(all, id: \.self) { x in
                Button { pick(x) } label: { Text(say(x)).font(.footnote.bold()).padding(.horizontal, 12).frame(minWidth: 44, minHeight: 34).background(x == now ? Color.sky : Color(red: 0.14, green: 0.2, blue: 0.26), in: Capsule()).foregroundStyle(x == now ? .black : .white) }.accessibilityAddTraits(x == now ? .isSelected : []).id(x)
            } } }.onAppear { r.scrollTo(now, anchor: .center) }
        }
    }
}

/// Every value of one camera setting, above the camera bar, with the picture still in view to judge it by.
struct SettingStrip: View {
    let setting: Setting, value: String, close: () -> Void
    @EnvironmentObject var model: Model
    var body: some View {
        let v = model.session.link.options[setting]
        HStack(spacing: 10) {
            Text(setting.title).font(.footnote.bold())
            Strip(all: v?.choices.map(\.id) ?? [], now: value, say: { id in v?.choices.first { $0.id == id }?.title ?? id }) { model.session.change(s: setting, value: $0) }.id(setting.name)
            Button(action: close) { Image(systemName: "xmark").frame(width: 32, height: 32) }.accessibilityLabel("Close \(setting.title)")
        }.padding(.leading, 12).padding(.vertical, 5).frame(maxWidth: 440).background(Color.night.opacity(0.95), in: RoundedRectangle(cornerRadius: 10))
    }
}

/// Makes a hyperlapse's photos, oldest first, into a steady video.
enum Lapse {
    private static func read(_ f: URL, _ want: Int) -> CGImage? {
        guard let s = CGImageSourceCreateWithURL(f as CFURL, nil) else { return nil }
        return CGImageSourceCreateThumbnailAtIndex(s, 0, [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceThumbnailMaxPixelSize: want] as CFDictionary)
    }
    private static func wide(_ f: URL) -> Int { guard let s = CGImageSourceCreateWithURL(f as CFURL, nil), let p = CGImageSourceCopyPropertiesAtIndex(s, 0, nil) as? [CFString: Any] else { return 0 }; return p[kCGImagePropertyPixelWidth] as? Int ?? 0 }
    /// The part of a picture with the shape of the video.
    private static func middle(_ i: CGImage) -> CGImage { let h = min(i.height, i.width * 9 / 16), w = min(i.width, h * 16 / 9); return i.cropping(to: CGRect(x: (i.width - w) / 2, y: (i.height - h) / 2, width: w, height: h)) ?? i }

    static func make(_ photos: [URL], _ to: URL, _ progress: @escaping @Sendable (Double) -> Void) async -> String? {
        let steady = Steady(), sw = Int(Steady.companion.W), sh = Int(Steady.companion.H), zoom = Steady.companion.ZOOM; var good: [URL] = []
        for (n, f) in photos.enumerated() { autoreleasepool { if let i = read(f, 320) { PicturesKt.steadyAdd(s: steady, picture: Picture.pixels(middle(i), sw, sh)); good.append(f) } }; progress(0.4 * Double(n + 1) / Double(photos.count)) }
        if good.count < 10 { return "Too few of the photos could be read." }
        let w = wide(good[0]) >= 1900 ? 1920 : 960, h = w * 9 / 16
        guard let out = try? AVAssetWriter(outputURL: to, fileType: .mp4) else { return "The video could not be made." }
        let input = AVAssetWriterInput(mediaType: .video, outputSettings: [AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: w, AVVideoHeightKey: h, AVVideoCompressionPropertiesKey: [AVVideoAverageBitRateKey: w > 1000 ? 16_000_000 : 4_000_000]])
        input.expectsMediaDataInRealTime = false
        let a = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: nil); out.add(input)
        guard out.startWriting() else { return "The video could not be made: \(out.error?.localizedDescription ?? "")" }
        out.startSession(atSourceTime: .zero); let bw = Double(w), bh = Double(h), zw = bw * zoom, zh = bh * zoom
        for (n, f) in good.enumerated() {
            let frame: CVPixelBuffer? = autoreleasepool {
                guard let i = read(f, w) else { return nil }
                let m = steady.move(i: Int32(n)); var b: CVPixelBuffer?
                CVPixelBufferCreate(nil, w, h, kCVPixelFormatType_32BGRA, [kCVPixelBufferIOSurfacePropertiesKey: [:]] as CFDictionary, &b)
                guard let b else { return nil }
                CVPixelBufferLockBaseAddress(b, []); defer { CVPixelBufferUnlockBaseAddress(b, []) }
                let c = CGContext(data: CVPixelBufferGetBaseAddress(b), width: w, height: h, bitsPerComponent: 8, bytesPerRow: CVPixelBufferGetBytesPerRow(b), space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.noneSkipFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue)
                // Core Graphics measures upwards from the bottom.
                c?.interpolationQuality = .high; c?.draw(middle(i), in: CGRect(x: (bw - zw) / 2 + m.e * zw, y: (bh - zh) / 2 - m.n * zh, width: zw, height: zh)); return b
            }
            while !input.isReadyForMoreMediaData, out.status == .writing { try? await Task.sleep(for: .milliseconds(10)) }
            if let frame { a.append(frame, withPresentationTime: CMTime(value: CMTimeValue(n), timescale: CMTimeScale(Hyperlapse.companion.RATE))) }
            progress(0.4 + 0.6 * Double(n + 1) / Double(good.count))
        }
        input.markAsFinished(); await out.finishWriting()
        return out.status == .completed ? nil : "The video could not be made: \(out.error?.localizedDescription ?? "")"
    }
}
