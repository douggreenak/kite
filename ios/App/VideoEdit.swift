import AVKit
import PhotosUI
import SwiftUI

struct Movie: Transferable {
    let url: URL
    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(contentType: .movie) { SentTransferredFile($0.url) } importing: { r in
            let to = FileManager.default.temporaryDirectory.appending(path: "clip-\(UUID().uuidString).\(r.file.pathExtension)")
            try FileManager.default.copyItem(at: r.file, to: to); return Movie(url: to)
        }
    }
}

/// One property to a line: the compiler on GitHub's Macs cannot start a struct whose properties share one.
struct Clip: Identifiable {
    let id = UUID()
    let url: URL
    let length: Double
    var from = 0.0
    var to: Double
}

/// Trims videos and puts them together. The originals are never changed.
struct VideoEdit: View {
    @EnvironmentObject var model: Model
    @Environment(\.dismiss) private var dismiss
    @State private var picks: [PhotosPickerItem] = []
    @State private var clips: [Clip] = []
    @State private var now: UUID?
    @State private var player = AVPlayer()
    @State private var note: String?
    @State private var busy = false
    private var k: Int? { clips.firstIndex { $0.id == now } }

    var body: some View {
        NavigationStack {
            VStack(spacing: 12) {
                if let k {
                    VideoPlayer(player: player).frame(maxHeight: .infinity)
                    if clips.count > 1 { ScrollView(.horizontal) { HStack { ForEach(Array(clips.enumerated()), id: \.element.id) { i, c in
                        Button("\(i + 1). \(model.time(c.to - c.from))") { now = c.id }.buttonStyle(.borderedProminent).tint(c.id == now ? .sky : Color(red: 0.14, green: 0.2, blue: 0.26)).foregroundStyle(c.id == now ? .black : .white) } } } }
                    Text("Keep \(model.time(clips[k].from)) to \(model.time(clips[k].to))").bold().monospacedDigit()
                    HStack { Text("Start"); Slider(value: Binding(get: { clips[k].from }, set: { clips[k].from = min($0, clips[k].to - 0.5); seek(clips[k].from) }), in: 0...clips[k].length).accessibilityLabel("Start") }
                    HStack { Text("End"); Slider(value: Binding(get: { clips[k].to }, set: { clips[k].to = max($0, clips[k].from + 0.5); seek(clips[k].to) }), in: 0...clips[k].length).accessibilityLabel("End") }
                    HStack {
                        PhotosPicker(selection: $picks, matching: .videos) { Text("Add another") }.buttonStyle(.bordered)
                        if clips.count > 1 { Button("Remove this one") { clips.remove(at: k); now = clips.first?.id }.buttonStyle(.bordered) }
                        Spacer()
                        if busy { ProgressView() } else { Button("Save") { Task { await save() } }.buttonStyle(.borderedProminent).foregroundStyle(.black).disabled(clips.count < 2 && clips[k].from == 0 && clips[k].to == clips[k].length) }
                    }
                } else {
                    Spacer(); Text("Choose videos to trim or join. Save them from the drone to Photos first.").multilineTextAlignment(.center).foregroundStyle(.secondary)
                    if busy { ProgressView() } else { PhotosPicker(selection: $picks, matching: .videos) { Text("Choose videos") }.buttonStyle(.borderedProminent).foregroundStyle(.black) }
                    Spacer()
                }
                if let note { Text(note).bold().foregroundStyle(Color.sun) }
            }.padding(16)
            .navigationTitle("Edit videos").navigationBarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .cancellationAction) { Button("Done") { dismiss() }.disabled(busy) } }
        }
        .onChange(of: picks) { let p = picks; if !p.isEmpty { picks = []; Task { await add(p) } } }
        .onChange(of: now) { if let k { player.replaceCurrentItem(with: AVPlayerItem(url: clips[k].url)); limit(k) } }
        .onDisappear { player.pause(); for c in clips { try? FileManager.default.removeItem(at: c.url) } }
    }

    /// Playing stops where the kept part ends.
    private func limit(_ k: Int) { player.currentItem?.forwardPlaybackEndTime = CMTime(seconds: clips[k].to, preferredTimescale: 600) }
    private func seek(_ s: Double) { player.pause(); if let k { limit(k) }; player.seek(to: CMTime(seconds: s, preferredTimescale: 600), toleranceBefore: .zero, toleranceAfter: .zero) }

    private func add(_ l: [PhotosPickerItem]) async {
        busy = true; note = nil; defer { busy = false }
        for i in l {
            guard let m = try? await i.loadTransferable(type: Movie.self), let d = try? await AVURLAsset(url: m.url).load(.duration), d.seconds > 0 else { note = "One of those videos could not be opened."; continue }
            let c = Clip(url: m.url, length: d.seconds, to: d.seconds); clips.append(c); if now == nil { now = c.id }
        }
    }

    private func save() async {
        busy = true; note = nil; player.pause(); defer { busy = false }
        let all = AVMutableComposition(), out = FileManager.default.temporaryDirectory.appending(path: "EDIT_\(Int(Date().timeIntervalSince1970)).mp4")
        guard let v = all.addMutableTrack(withMediaType: .video, preferredTrackID: kCMPersistentTrackID_Invalid) else { return }
        do {
            var size: CGSize?, at = CMTime.zero
            for c in clips {
                let a = AVURLAsset(url: c.url); guard let t = try await a.loadTracks(withMediaType: .video).first else { note = "One of those has no picture."; return }
                let s = try await t.load(.naturalSize)
                if let size, size != s { note = "These videos were filmed at different sizes, so they cannot be joined."; return }
                if size == nil { size = s; v.preferredTransform = try await t.load(.preferredTransform) }
                let r = CMTimeRange(start: CMTime(seconds: c.from, preferredTimescale: 600), end: CMTime(seconds: c.to, preferredTimescale: 600))
                try v.insertTimeRange(r, of: t, at: at)
                if let s = try await a.loadTracks(withMediaType: .audio).first { let w = all.tracks(withMediaType: .audio).first ?? all.addMutableTrack(withMediaType: .audio, preferredTrackID: kCMPersistentTrackID_Invalid); try w?.insertTimeRange(r, of: s, at: at) }
                at = at + r.duration
            }
            guard let e = AVAssetExportSession(asset: all, presetName: AVAssetExportPresetPassthrough) else { note = "The video could not be made."; return }
            e.outputURL = out; e.outputFileType = .mp4; await e.export()
            guard e.status == .completed else { note = "The video could not be made. \(e.error?.localizedDescription ?? "")"; return }
            note = await Phone.keep(out, video: true) ?? "Your new video is in Photos. The original is unchanged."
        } catch { note = "The video could not be made. \(error.localizedDescription)" }
    }
}
