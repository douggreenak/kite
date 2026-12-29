import AVFoundation
import HaishinKit
import KiteCore
import Photos
import RTMPHaishinKit
import SwiftUI
import VideoToolbox

/// Turns pictures from one kind into another.
enum Picture {
    static func image(_ d: Data, _ w: Int, _ h: Int, clear: Bool = false) -> CGImage? {
        guard let p = CGDataProvider(data: d as CFData) else { return nil }
        return CGImage(width: w, height: h, bitsPerComponent: 8, bitsPerPixel: 32, bytesPerRow: w * 4, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGBitmapInfo(rawValue: (clear ? CGImageAlphaInfo.premultipliedFirst : .noneSkipFirst).rawValue | CGBitmapInfo.byteOrder32Little.rawValue), provider: p, decode: nil, shouldInterpolate: true, intent: .defaultIntent)
    }
    static func pixels(_ i: CGImage, _ w: Int, _ h: Int) -> Data {
        var d = Data(count: w * h * 4)
        d.withUnsafeMutableBytes { b in
            let c = CGContext(data: b.baseAddress, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.noneSkipFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue)
            c?.interpolationQuality = .high; c?.draw(i, in: CGRect(x: 0, y: 0, width: w, height: h))
        }
        return d
    }
    static func buffer(_ d: Data, _ w: Int, _ h: Int) -> CVPixelBuffer? {
        var b: CVPixelBuffer?; CVPixelBufferCreate(nil, w, h, kCVPixelFormatType_32BGRA, [kCVPixelBufferIOSurfacePropertiesKey: [:]] as CFDictionary, &b)
        guard let b else { return nil }
        CVPixelBufferLockBaseAddress(b, []); defer { CVPixelBufferUnlockBaseAddress(b, []) }
        let row = CVPixelBufferGetBytesPerRow(b)
        d.withUnsafeBytes { s in if let from = s.baseAddress, let to = CVPixelBufferGetBaseAddress(b) { for y in 0..<h { memcpy(to + y * row, from + y * w * 4, w * 4) } } }
        return b
    }
    /// The simulator writes its photos with this, marked with where the camera pointed as DJI's are.
    static func write(_ p: Pixels, _ yaw: Double, _ pitch: Double, _ path: String) -> String? {
        guard let i = image(PicturesKt.pictureData(p: p), Int(p.width), Int(p.height)), let j = UIImage(cgImage: i).jpegData(compressionQuality: 0.9) else { return "Could not make the picture." }
        do { try PicturesKt.aimedPhoto(jpeg: j, yaw: yaw, pitch: pitch).write(to: URL(fileURLWithPath: path)); return nil } catch { return "Could not save it. Is the phone full?" }
    }
}

/// The newest picture from the camera, for the histogram, the saved copy and live streams.
enum LiveFrame {
    @MainActor static func now(_ width: Int) async -> CVPixelBuffer? {
        let m = Model.shared
        if !m.simulated { return Drone.shared.frame }
        let t = m.session.telemetry
        return await Task.detached { Picture.buffer(PicturesKt.simFrame(t: t, width: Int32(width)), width, width * 9 / 16) }.value
    }
}

/// A pretend landscape stands in for video. It is drawn in the background, so it never slows the flying.
struct SimCamera: View {
    @State private var image: CGImage?
    var body: some View {
        GeometryReader { g in if let image { Image(decorative: image, scale: 1).resizable().scaledToFill().frame(width: g.size.width, height: g.size.height).clipped() } else { Color(red: 0.09, green: 0.19, blue: 0.25) } }
            .task { while !Task.isCancelled {
                let t = Model.shared.session.telemetry
                image = await Task.detached { Picture.image(PicturesKt.simFrame(t: t, width: 320), 320, 180) }.value
                try? await Task.sleep(for: .milliseconds(150))
            } }
    }
}

/// Red stripes where the picture is too bright to hold any detail.
struct Glare: View {
    @State private var image: CGImage?
    var body: some View {
        GeometryReader { g in if let image { Image(decorative: image, scale: 1).resizable().aspectRatio(contentMode: Model.shared.simulated ? .fill : .fit).frame(width: g.size.width, height: g.size.height).clipped() } }.allowsHitTesting(false)
            .task { while !Task.isCancelled {
                if let b = await LiveFrame.now(240) { image = await Task.detached { var i: CGImage?; VTCreateCGImageFromCVPixelBuffer(b, options: nil, imageOut: &i); return i.flatMap { Picture.image(PicturesKt.glareMarks(picture: Picture.pixels($0, 240, 135), width: 240), 240, 135, clear: true) } }.value }
                try? await Task.sleep(for: .milliseconds(300))
            } }
    }
}

/// How bright the picture is. Bars piled up at either end mean lost detail in the shadows or the sky.
struct Bars: View {
    @State private var v: [Float] = []
    var body: some View {
        Canvas { c, s in let w = s.width / Double(max(1, v.count))
            for (i, x) in v.enumerated() { let h = s.height * Double(truncating: x as NSNumber); c.fill(Path(CGRect(x: Double(i) * w, y: s.height - h, width: w, height: h)), with: .color(i == 0 || i == v.count - 1 ? .sun : .white)) } }
            .frame(width: 120, height: 50).padding(6).background(Color.shade, in: RoundedRectangle(cornerRadius: 6)).allowsHitTesting(false).accessibilityElement().accessibilityLabel("Histogram")
            .task { while !Task.isCancelled {
                if let b = await LiveFrame.now(96) { v = await Task.detached { var i: CGImage?; VTCreateCGImageFromCVPixelBuffer(b, options: nil, imageOut: &i); return i.map { PicturesKt.brightness(picture: Picture.pixels($0, 96, 54)).map(\.floatValue) } ?? [] }.value }
                try? await Task.sleep(for: .milliseconds(400))
            } }
    }
}

/// Puts files in Apple's Photos app, where people look for them.
enum Phone {
    /// Asks for permission the first time. Returns what is wrong, if anything.
    static func allowed() async -> String? {
        let ok = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
        return ok == .authorized || ok == .limited ? nil : "Let Kite add to Photos in the iPhone's Settings, then try again."
    }
    static func keep(_ file: URL, video: Bool) async -> String? {
        if let no = await allowed() { return no }
        do { try await PHPhotoLibrary.shared().performChanges { PHAssetCreationRequest.forAsset().addResource(with: video ? .video : .photo, fileURL: file, options: nil) } } catch { return "Could not save it: \(error.localizedDescription)" }
        try? FileManager.default.removeItem(at: file); return nil
    }
}

/// Saves a small copy of the live picture for as long as the drone is recording.
@MainActor final class LiveCopy {
    static let shared = LiveCopy()
    private var work: Task<Void, Never>?
    func follow(_ on: Bool) {
        if on == (work != nil) { return }
        if !on { work?.cancel(); work = nil; return }
        work = Task {
            let f = DateFormatter(); f.dateFormat = "yyyyMMdd_HHmmss"
            let to = FileManager.default.temporaryDirectory.appending(path: "LIVE_\(f.string(from: Date())).mp4")
            guard let w = try? AVAssetWriter(outputURL: to, fileType: .mp4) else { return }
            let i = AVAssetWriterInput(mediaType: .video, outputSettings: [AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: 960, AVVideoHeightKey: 540, AVVideoScalingModeKey: AVVideoScalingModeResizeAspect, AVVideoCompressionPropertiesKey: [AVVideoAverageBitRateKey: 4_000_000]])
            i.expectsMediaDataInRealTime = true; let a = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: i, sourcePixelBufferAttributes: nil); w.add(i)
            guard w.startWriting() else { Model.shared.session.say(text: "The live picture could not be saved."); return }
            w.startSession(atSourceTime: .zero); let began = CACurrentMediaTime(); var n = 0
            while !Task.isCancelled {
                if let b = await LiveFrame.now(320), i.isReadyForMoreMediaData, a.append(b, withPresentationTime: CMTime(seconds: CACurrentMediaTime() - began, preferredTimescale: 6000)) { n += 1 }
                try? await Task.sleep(for: .milliseconds(60))
            }
            i.markAsFinished(); await w.finishWriting()
            if n > 5, w.status == .completed { if let e = await Phone.keep(to, video: true) { Model.shared.session.say(text: e) } } else { try? FileManager.default.removeItem(at: to) }
        }
    }
}

/// Sends the live picture to YouTube, Facebook or another service. DJI's iPhone toolkit cannot, so Kite does it itself.
@MainActor final class Streamer: ObservableObject {
    static let shared = Streamer()
    @Published private(set) var state: String?
    private var work: Task<Void, Never>?
    func stop() { work?.cancel(); work = nil; state = nil }

    func start(_ address: String) {
        // The part after the last slash is the stream key. A key can carry settings after a question mark.
        let q = address.firstIndex(of: "?") ?? address.endIndex
        guard let cut = address[..<q].lastIndex(of: "/"), address[..<cut].filter({ $0 == "/" }).count >= 2 else { say("That address has no stream key on the end."); return }
        let server = String(address[..<cut]), key = String(address[address.index(after: cut)...])
        stop(); state = "Connecting"
        work = Task {
            let c = RTMPConnection(), s = RTMPStream(connection: c)
            // Silence goes with the picture: the drone has no microphone, and most services want sound.
            let format = AVAudioFormat(standardFormatWithSampleRate: 44_100, channels: 1)!, quiet = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: 1024)!; quiet.frameLength = 1024
            // The library tells the service what is in the stream as it starts, so it must have seen a picture and sound by then.
            var last: CVPixelBuffer?
            for _ in 0..<50 where last == nil && !Task.isCancelled { last = await LiveFrame.now(640); if last == nil { try? await Task.sleep(for: .milliseconds(200)) } }
            if Task.isCancelled { return }
            guard let first = last.flatMap(Self.sample) else { state = nil; work = nil; say("There is no camera picture to stream yet."); return }
            do {
                try await s.setVideoSettings(VideoCodecSettings(videoSize: CGSize(width: 1280, height: 720), bitRate: 3_000_000, profileLevel: kVTProfileLevel_H264_Main_AutoLevel as String, scalingMode: .letterbox, maxKeyFrameIntervalDuration: 2, allowFrameReordering: false))
                await s.append(first); await s.append(quiet, when: AVAudioTime(hostTime: mach_absolute_time()))
                _ = try await c.connect(server); _ = try await s.publish(key)
            } catch { try? await c.close(); if !Task.isCancelled { state = nil; work = nil; say("The live stream could not start. Check the address and the internet connection.") }; return }
            if Task.isCancelled { try? await c.close(); return }
            // Services drop a stream that starts with sound alone, so sound waits until a picture has really gone out.
            let began = mach_absolute_time(), before = await s.info.byteCount; var sent = 0, showing = false
            while !Task.isCancelled {
                guard await c.connected else { state = nil; work = nil; say("The live stream stopped. The connection was lost."); break }
                if let b = await LiveFrame.now(640) { last = b }
                if let last, let x = Self.sample(last) { await s.append(x) }
                if !showing, await s.info.byteCount > before + 2000 { showing = true; state = "Live" }
                while showing, Double(sent * 1024) / 44_100 < AVAudioTime.seconds(forHostTime: mach_absolute_time() - began) { await s.append(quiet, when: AVAudioTime(hostTime: began + AVAudioTime.hostTime(forSeconds: Double(sent * 1024) / 44_100))); sent += 1 }
                try? await Task.sleep(for: .milliseconds(30))
            }
            _ = try? await s.close(); try? await c.close()
        }
    }
    private func say(_ t: String) { Model.shared.session.say(text: t) }
    private static func sample(_ b: CVPixelBuffer) -> CMSampleBuffer? {
        var f: CMVideoFormatDescription?; CMVideoFormatDescriptionCreateForImageBuffer(allocator: nil, imageBuffer: b, formatDescriptionOut: &f)
        guard let f else { return nil }
        var t = CMSampleTimingInfo(duration: .invalid, presentationTimeStamp: CMClockGetTime(CMClockGetHostTimeClock()), decodeTimeStamp: .invalid), s: CMSampleBuffer?
        CMSampleBufferCreateReadyWithImageBuffer(allocator: nil, imageBuffer: b, formatDescription: f, sampleTiming: &t, sampleBufferOut: &s); return s
    }
}
