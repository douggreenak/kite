import KiteCore
import Photos
import SwiftUI

extension CardFile: @retroactive Identifiable {}
final class Files: NSObject, FilesReply { let f: ([CardFile], String?) -> Void; init(_ f: @escaping ([CardFile], String?) -> Void) { self.f = f }; func reply(files: [CardFile], error: String?) { f(files, error) } }
final class Part: NSObject, PartDone { let f: (Double) -> Void; init(_ f: @escaping (Double) -> Void) { self.f = f }; func at(fraction: Double) { f(fraction) } }

/// What is on the drone's memory card. Saved photos and videos go to Apple's Photos app.
struct AlbumView: View {
    @EnvironmentObject var model: Model
    let back: () -> Void
    @State private var files: [CardFile]?
    @State private var problem: String?
    @State private var note: String?
    @State private var picked = Set<String>()
    @State private var open: CardFile?
    @State private var remove: [CardFile] = []
    @State private var saving: String?
    @State private var part = 0.0
    @State private var playing = false
    @State private var editing = false
    @State private var joined: UIImage?
    private var last: [CardFile] { Array((files ?? []).filter { !$0.video }.prefix(Int(model.session.panoramaPhotos))) }
    @State private var lapsed = false
    /// The last hyperlapse's photos, oldest first.
    private var frames: [CardFile] { (files ?? []).filter { !$0.video }.prefix(Int(model.session.lapsePhotos)).reversed() }
    private var gallery: Gallery { model.session.link.gallery }
    static let dir: URL = { let u = FileManager.default.temporaryDirectory.appending(path: "card"); try? FileManager.default.createDirectory(at: u, withIntermediateDirectories: true); return u }()

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                if let problem { Text(problem).padding(20) } else if files == nil { ProgressView("Reading the card…").padding(20) } else if files!.isEmpty { Text("There is nothing on the card.").padding(20) }
                if let joined { Image(uiImage: joined).resizable().scaledToFit().frame(maxHeight: 240).accessibilityLabel("Joined panorama") }
                else if last.count > 1, saving == nil { HStack { Text("Your last panorama, \(last.count) photos").bold(); Spacer(); Button("Join into one picture") { join(last) }.buttonStyle(.borderedProminent).foregroundStyle(.black) }.padding(12).background(Color(red: 0.14, green: 0.32, blue: 0.42)) }
                if frames.count > 25, saving == nil, !lapsed { VStack(alignment: .leading) { Text("Your last hyperlapse, \(frames.count) photos").bold(); HStack { Button("Make video") { lapse(frames, best: false) }.buttonStyle(.borderedProminent).foregroundStyle(.black); Button("Best quality, slower") { lapse(frames, best: true) }.buttonStyle(.bordered) } }.frame(maxWidth: .infinity, alignment: .leading).padding(12).background(Color(red: 0.14, green: 0.32, blue: 0.42)) }
                ScrollView { LazyVGrid(columns: [GridItem(.adaptive(minimum: 110), spacing: 3)], spacing: 3) { ForEach(files ?? []) { f in
                    Color.clear.aspectRatio(1, contentMode: .fit).overlay { CardPicture(file: f, large: false) }.clipped() // the square first, or wide pictures cover their neighbours
                        .overlay(alignment: .bottomLeading) { if f.video { Text("▶ \(model.time(Double(f.seconds)))").font(.caption).padding(4).background(.black.opacity(0.6)) } }
                        .contentShape(Rectangle()).onTapGesture { open = f }.accessibilityElement().accessibilityLabel(f.name).accessibilityAddTraits(.isButton)
                        .overlay(alignment: .topTrailing) { Button { if picked.remove(f.id) == nil { picked.insert(f.id) } } label: { Image(systemName: picked.contains(f.id) ? "checkmark.circle.fill" : "circle").font(.title2).padding(6).shadow(radius: 2) }.accessibilityLabel("Select \(f.name)") }
                } } }
                if let note { Text(note).bold().foregroundStyle(Color.sun).padding(8) }
                bar((files ?? []).filter { picked.contains($0.id) })
            }
            .navigationTitle("Album").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Back", action: back) }
                ToolbarItem(placement: .primaryAction) { Button("Edit videos") { editing = true } }
                if let files, !files.isEmpty { ToolbarItem(placement: .primaryAction) { Button(picked.count == files.count ? "Select none" : "Select all") { picked = picked.count == files.count ? [] : Set(files.map(\.id)) } } }
            }
            .navigationDestination(item: $open) { f in
                VStack { if playing { RealVideo() } else { CardPicture(file: f, large: true) }
                    if f.video { HStack { Button(playing ? "Stop" : "Play") { if playing { stopPlaying() } else { note = nil; gallery.play(file: f, done: Reply { if let e = $0 { note = "It could not be played from the drone: \(e) Save it to the phone to watch it." } else { playing = true } }) } }.buttonStyle(.bordered); Text("Save it to the phone to trim or share it.").foregroundStyle(.secondary) } }; if let note { Text(note).bold().foregroundStyle(Color.sun) }; bar([f]) }.navigationTitle(f.name).navigationBarTitleDisplayMode(.inline).onDisappear(perform: stopPlaying)
            }
        }
        .fullScreenCover(isPresented: $editing) { VideoEdit() }
        .onAppear(perform: load)
        .onChange(of: model.inAir) { load() }
        // Whatever happens, the camera must go back to taking pictures.
        .onDisappear { stopPlaying(); gallery.cancelDownload(); gallery.close(done: Reply { _ in }) }
        .alert("Delete \(remove.count) from the drone?", isPresented: Binding(get: { !remove.isEmpty }, set: { if !$0 { remove = [] } })) {
            Button("Delete", role: .destructive) { let l = remove; gallery.delete(files: l, done: Reply { note = $0.map { "Delete failed: \($0)" } ?? "Deleted."; open = nil; load() }) }; Button("Cancel", role: .cancel) {}
        } message: { Text("They are erased from the memory card. This cannot be undone.") }
    }

    @ViewBuilder private func bar(_ l: [CardFile]) -> some View {
        if let saving { HStack { Text(saving); ProgressView(value: part); Button("Cancel") { self.saving = nil; gallery.cancelDownload() } }.padding(14) } else if !l.isEmpty {
            HStack { Button("Save to phone") { save(l, l.count) }.buttonStyle(.borderedProminent).foregroundStyle(.black); Button("Delete") { remove = l }.buttonStyle(.bordered); if l.count > 1, !l.contains(where: \.video) { Button("Join panorama") { join(l.sorted { $0.name < $1.name }) }.buttonStyle(.bordered) }; Text("\(l.count) selected, \(l.reduce(0) { $0 + $1.bytes } / 1_000_000) MB").font(.footnote) }.padding(14)
        } else { let new = (files ?? []).filter { !model.copied.contains(Model.copyKey($0)) }
            if !new.isEmpty { Button("Save \(new.count) new to phone, \(new.reduce(0) { $0 + $1.bytes } / 1_000_000) MB") { save(new, new.count) }.buttonStyle(.bordered).padding(14) }
        }
    }

    private func load() {
        problem = nil; files = nil; picked = []
        if model.session.telemetry.motorsOn { problem = "Land first. The live picture stops while the album is open."; return }
        if !model.session.telemetry.connected { problem = "Connect the drone to see what is on its card."; return }
        model.session.openCard(reply: Files { f, e in files = f; problem = e })
    }

    /// One at a time: the drone sends files slowly and only copes with one.
    private func save(_ l: [CardFile], _ all: Int) {
        guard let f = l.first else { saving = nil; picked = []; note = "\(all) saved to Photos."; return }
        saving = "Copying \(all - l.count + 1) of \(all)"; part = 0; note = nil
        let to = Self.dir.appending(path: f.name)
        gallery.download(file: f, path: to.path, progress: Part { part = $0 }, done: Reply { e in
            if saving == nil { return }
            if let e { saving = nil; note = e; return }
            Task { let e = await Phone.keep(to, video: f.video); try? FileManager.default.removeItem(at: to); if let e { saving = nil; note = e } else if saving != nil { model.rememberCopied(f); save(Array(l.dropFirst()), all) } }
        })
    }

    private func stopPlaying() { if playing { playing = false; gallery.stopPlaying(done: Reply { _ in }) } }

    /// Makes the last hyperlapse into a video, from the drone's small copies or, for the best picture, the photos themselves.
    private func lapse(_ l: [CardFile], best: Bool) {
        let dir = FileManager.default.temporaryDirectory.appending(path: "lapse"); try? FileManager.default.removeItem(at: dir); try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let paths = l.indices.map { dir.appending(path: "\($0).jpg") }; note = nil; part = 0; saving = "Copying"; var bad = 0
        func next(_ i: Int) {
            guard i < l.count else {
                saving = "Making the video"; part = 0; let f = DateFormatter(); f.dateFormat = "yyyyMMdd_HHmmss"; let to = FileManager.default.temporaryDirectory.appending(path: "HYPER_\(f.string(from: Date())).mp4")
                Task {
                    let have = paths.filter { FileManager.default.fileExists(atPath: $0.path) }
                    var e = await Task.detached { await Lapse.make(have, to) { p in DispatchQueue.main.async { part = p } } }.value; try? FileManager.default.removeItem(at: dir)
                    if e == nil, saving != nil { e = await Phone.keep(to, video: true) }; try? FileManager.default.removeItem(at: to)
                    if saving != nil { saving = nil; lapsed = e == nil; note = e ?? "Your hyperlapse is saved to Photos." }
                }
                return
            }
            saving = "Copying \(i + 1) of \(l.count)"; part = Double(i) / Double(l.count)
            let r = Reply { e in if saving == nil { return }; if let e { bad += 1; if bad > 5 { saving = nil; note = e; return } }; next(i + 1) }
            if best { gallery.download(file: l[i], path: paths[i].path, progress: Part { _ in }, done: r) } else { gallery.preview(file: l[i], path: paths[i].path, done: r) }
        }
        // Asked now, so that the phone can be left alone while it works.
        Task { if let no = await Phone.allowed() { saving = nil; note = no } else if saving != nil { next(0) } }
    }

    /// Copies a panorama's photos, joins them, and keeps only the joined picture on the phone.
    private func join(_ l: [CardFile]) {
        let dir = FileManager.default.temporaryDirectory.appending(path: "join"); try? FileManager.default.removeItem(at: dir); try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let paths = l.indices.map { dir.appending(path: "\($0).jpg") }; note = nil; saving = "Copying"
        func next(_ i: Int) {
            guard i < l.count else {
                saving = "Joining"; part = 0; let show = Part { p in DispatchQueue.main.async { part = p } }
                Task {
                    let r = await Task.detached { Panoramas.join(paths, show) }.value; try? FileManager.default.removeItem(at: dir)
                    if saving == nil { return }
                    if let f = r.file { let small = UIImage(contentsOfFile: f.path)?.preparingThumbnail(of: CGSize(width: 1600, height: 1600 / max(1, r.shape))); let e = await Phone.keep(f, video: false); joined = e == nil ? small : nil; note = e ?? "Your panorama is saved to Photos." } else { note = r.problem }
                    saving = nil; picked = []
                }
                return
            }
            saving = "Copying \(i + 1) of \(l.count)"; part = 0
            gallery.download(file: l[i], path: paths[i].path, progress: Part { part = $0 }, done: Reply { e in if saving == nil { return }; if let e { saving = nil; note = e } else { next(i + 1) } })
        }
        Task { if let no = await Phone.allowed() { saving = nil; note = no } else if saving != nil { next(0) } }
    }
}

/// Asks the drone for one small picture at a time, because it answers slowly.
@MainActor private enum Line { static var last: Task<Void, Never>? }
private struct CardPicture: View {
    @EnvironmentObject var model: Model
    let file: CardFile, large: Bool
    @State private var image: UIImage?
    @State private var done = false
    var body: some View {
        ZStack { Color(red: 0.14, green: 0.2, blue: 0.26); if let image { Image(uiImage: image).resizable().aspectRatio(contentMode: large ? .fit : .fill) } else { Text(done ? file.name.replacingOccurrences(of: "DJI_", with: "") : "…").font(large ? .title3 : .caption).foregroundStyle(.secondary) } }
            .task(id: file.id) {
                let p = AlbumView.dir.appending(path: "\(large ? "big" : "small")-\(file.id.replacingOccurrences(of: "/", with: "_"))-\(file.bytes).jpg").path
                if !FileManager.default.fileExists(atPath: p) {
                    let before = Line.last, g = model.session.link.gallery
                    let mine = Task { @MainActor in
                        await before?.value
                        await withCheckedContinuation { (k: CheckedContinuation<Void, Never>) in
                            var over = false; let end = { if !over { over = true; k.resume() } }
                            let r = Reply { _ in end() }
                            if large { g.preview(file: file, path: p, done: r) } else { g.thumbnail(file: file, path: p, done: r) }
                            DispatchQueue.main.asyncAfter(deadline: .now() + 12) { end() }
                        }
                    }
                    Line.last = mine; await mine.value
                }
                image = UIImage(contentsOfFile: p); done = true
            }
    }
}

/// Reads each photo at the size that is needed, joins them, and writes one JPEG.
enum Panoramas {
    final class Loader: NSObject, PhotoData {
        let files: [URL]; init(_ f: [URL]) { files = f }
        func load(index: Int32, width: Int32, height: Int32) -> Data? {
            guard let s = CGImageSourceCreateWithURL(files[Int(index)] as CFURL, nil), let i = CGImageSourceCreateThumbnailAtIndex(s, 0, [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceThumbnailMaxPixelSize: max(width, height)] as CFDictionary) else { return nil }
            return Picture.pixels(i, Int(width), Int(height))
        }
    }
    static func join(_ l: [URL], _ progress: PartDone) -> (file: URL?, shape: Double, problem: String?) {
        let heads = l.map { u -> Data in guard let h = try? FileHandle(forReadingFrom: u) else { return Data() }; defer { try? h.close() }; return (try? h.read(upToCount: 262_144)) ?? Data() }
        let r = PicturesKt.joinPhotos(heads: heads, photos: Loader(l), maxWidth: 6000, progress: progress), w = Int(r.width), h = Int(r.height)
        guard let p = r.picture else { return (nil, 1, r.problem ?? "They could not be joined.") }
        guard let i = Picture.image(p, w, h), var j = UIImage(cgImage: i).jpegData(compressionQuality: 0.92) else { return (nil, 1, "The picture could not be made.") }
        if r.sphere { j = PicturesKt.spherePhoto(jpeg: j, width: r.width, height: r.height) }
        let f = DateFormatter(); f.dateFormat = "yyyyMMdd_HHmmss"; let to = FileManager.default.temporaryDirectory.appending(path: "PANO_\(f.string(from: Date())).jpg")
        do { try j.write(to: to); return (to, Double(w) / Double(max(1, h)), nil) } catch { return (nil, 1, "Could not save it. Is the phone full?") }
    }
}
