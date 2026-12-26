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
    private var gallery: Gallery { model.session.link.gallery }
    static let dir: URL = { let u = FileManager.default.temporaryDirectory.appending(path: "card"); try? FileManager.default.createDirectory(at: u, withIntermediateDirectories: true); return u }()

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                if let problem { Text(problem).padding(20) } else if files == nil { ProgressView("Reading the card…").padding(20) } else if files!.isEmpty { Text("There is nothing on the card.").padding(20) }
                ScrollView { LazyVGrid(columns: [GridItem(.adaptive(minimum: 110), spacing: 3)], spacing: 3) { ForEach(files ?? []) { f in
                    CardPicture(file: f, large: false).aspectRatio(1, contentMode: .fit).clipped()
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
                if let files, !files.isEmpty { ToolbarItem(placement: .primaryAction) { Button(picked.count == files.count ? "Select none" : "Select all") { picked = picked.count == files.count ? [] : Set(files.map(\.id)) } } }
            }
            .navigationDestination(item: $open) { f in
                VStack { CardPicture(file: f, large: true); if f.video { Text("To play a video, save it to the phone first.").foregroundStyle(.secondary) }; if let note { Text(note).bold().foregroundStyle(Color.sun) }; bar([f]) }.navigationTitle(f.name).navigationBarTitleDisplayMode(.inline)
            }
        }
        .onAppear(perform: load)
        .onChange(of: model.inAir) { load() }
        // Whatever happens, the camera must go back to taking pictures.
        .onDisappear { gallery.cancelDownload(); gallery.close(done: Reply { _ in }) }
        .alert("Delete \(remove.count) from the drone?", isPresented: Binding(get: { !remove.isEmpty }, set: { if !$0 { remove = [] } })) {
            Button("Delete", role: .destructive) { let l = remove; gallery.delete(files: l, done: Reply { note = $0.map { "Delete failed: \($0)" } ?? "Deleted."; open = nil; load() }) }; Button("Cancel", role: .cancel) {}
        } message: { Text("They are erased from the memory card. This cannot be undone.") }
    }

    @ViewBuilder private func bar(_ l: [CardFile]) -> some View {
        if let saving { HStack { Text(saving); ProgressView(value: part); Button("Cancel") { self.saving = nil; gallery.cancelDownload() } }.padding(14) } else if !l.isEmpty {
            HStack { Button("Save to phone") { save(l, l.count) }.buttonStyle(.borderedProminent).foregroundStyle(.black); Button("Delete") { remove = l }.buttonStyle(.bordered); Text("\(l.count) selected, \(l.reduce(0) { $0 + $1.bytes } / 1_000_000) MB").font(.footnote) }.padding(14)
        }
    }

    private func load() {
        problem = nil; files = nil; picked = []
        if model.session.telemetry.motorsOn { problem = "Land first. The live picture stops while the album is open."; return }
        if !model.session.telemetry.connected { problem = "Connect the drone to see what is on its card."; return }
        gallery.open(reply: Files { f, e in files = f; problem = e })
    }

    /// One at a time: the drone sends files slowly and only copes with one.
    private func save(_ l: [CardFile], _ all: Int) {
        guard let f = l.first else { saving = nil; picked = []; note = "\(all) saved to Photos."; return }
        saving = "Copying \(all - l.count + 1) of \(all)"; part = 0; note = nil
        let to = Self.dir.appending(path: f.name)
        gallery.download(file: f, path: to.path, progress: Part { part = $0 }, done: Reply { e in
            if saving == nil { return }
            if let e { saving = nil; note = e; return }
            PHPhotoLibrary.requestAuthorization(for: .addOnly) { ok in
                guard ok == .authorized || ok == .limited else { DispatchQueue.main.async { saving = nil; note = "Let Kite add to Photos in the iPhone's Settings, then try again." }; return }
                PHPhotoLibrary.shared().performChanges({ PHAssetCreationRequest.forAsset().addResource(with: f.video ? .video : .photo, fileURL: to, options: nil) }) { _, e in
                    try? FileManager.default.removeItem(at: to); let t = e?.localizedDescription
                    DispatchQueue.main.async { if let t { saving = nil; note = "Could not save it: \(t)" } else if saving != nil { save(Array(l.dropFirst()), all) } }
                }
            }
        })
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
