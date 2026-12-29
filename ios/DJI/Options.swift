import DJISDK
import KiteCore
import UIKit

// The numbers DJI uses for each value, taken from its headers.
private let shutters: [Int: String] = [0: "1/20000", 1: "1/16000", 2: "1/12800", 3: "1/10000", 4: "1/8000", 5: "1/6400", 6: "1/6000", 7: "1/5000", 8: "1/4000", 9: "1/3200", 10: "1/3000", 11: "1/2500", 12: "1/2000", 13: "1/1500", 14: "1/1600", 15: "1/1250", 16: "1/1000", 17: "1/800", 18: "1/750", 19: "1/725", 20: "1/640", 21: "1/500", 22: "1/400", 23: "1/350", 24: "1/320", 25: "1/250", 26: "1/240", 27: "1/200", 28: "1/180", 29: "1/160", 30: "1/125", 31: "1/120", 32: "1/100", 33: "1/90", 34: "1/80", 35: "1/60", 36: "1/50", 37: "1/45", 38: "1/40", 39: "1/30", 40: "1/25", 41: "1/20", 42: "1/15", 43: "1/12.5", 44: "1/10", 45: "1/8", 46: "1/6.25", 47: "1/6", 48: "1/5", 49: "1/4", 50: "1/3", 51: "1/2.5", 52: "0.3 s", 53: "1/2", 54: "1/1.67", 55: "1/1.25", 56: "Auto s", 57: "0.7 s", 58: "1 s", 59: "1.3 s", 60: "1.4 s", 61: "1.6 s", 62: "2 s", 63: "2.5 s", 64: "3 s", 65: "3.2 s", 66: "4 s", 67: "5 s", 68: "6 s", 69: "7 s", 70: "8 s", 71: "9 s", 72: "10 s", 73: "11 s", 74: "13 s", 75: "15 s", 76: "16 s", 77: "20 s", 78: "23 s", 79: "25 s", 80: "30 s"]
private let isos: [Int: String] = [1: "50", 2: "100", 3: "200", 4: "400", 5: "800", 6: "1600", 7: "3200", 8: "6400", 9: "12800", 10: "25600", 11: "51200", 12: "102400"]
private let brightness: [Int: String] = [1: "−5.0", 2: "−4.7", 3: "−4.3", 4: "−4.0", 5: "−3.7", 6: "−3.3", 7: "−3.0", 8: "−2.7", 9: "−2.3", 10: "−2.0", 11: "−1.7", 12: "−1.3", 13: "−1.0", 14: "−0.7", 15: "−0.3", 16: "0.0", 17: "+0.3", 18: "+0.7", 19: "+1.0", 20: "+1.3", 21: "+1.7", 22: "+2.0", 23: "+2.3", 24: "+2.7", 25: "+3.0", 26: "+3.3", 27: "+3.7", 28: "+4.0", 29: "+4.3", 30: "+4.7", 31: "+5.0"]
private let sizes: [Int: String] = [0: "336x256", 1: "640x360", 2: "640x480", 3: "640x512", 4: "720p", 5: "1080p", 6: "2048x1080", 7: "2.7K", 8: "2.7K", 9: "2.7K", 10: "3712x2088", 11: "3840x1572", 12: "4K", 13: "3944x2088", 14: "4096x2160", 15: "4608x2160", 16: "4608x2592", 17: "5280x2160", 18: "5280x2972", 19: "5472x3078", 20: "5760x3240", 21: "6016x3200", 22: "7680x4320"]
private let rates: [Int: String] = [0: "24", 1: "24", 2: "25", 3: "30", 4: "30", 5: "48", 6: "48", 7: "50", 8: "60", 9: "60", 10: "90", 11: "96", 12: "100", 13: "120", 14: "240", 15: "9"]

private typealias Back = DJICompletionBlock

/// How to read, offer and change one setting through DJI's SDK.
private struct Item {
    let setting: Setting
    var choices: (DJIAircraft) -> [(String, String)] = { _ in [] }
    var read: ((DJIAircraft, @escaping (String?) -> Void) -> Void)?
    let write: (DJIAircraft, String, @escaping (Error?) -> Void) -> Void
}

private func sw(_ v: Bool, _ e: Error?) -> String? { e == nil ? (v ? "on" : "off") : nil }
private func num(_ v: String) -> Int { Int(v) ?? 0 }
/// Offers only the values this aircraft lists, in order.
private func offer(_ range: [NSNumber]?, _ names: [Int: String]) -> [(String, String)] { (range ?? []).compactMap { n in names[n.intValue].map { ("\(n.intValue)", $0) } } }
private func videoId(_ v: DJICameraVideoResolutionAndFrameRate) -> String { "\(v.resolution.rawValue);\(v.frameRate.rawValue)" }

private var channels: [Int] = []
/// Set on the main thread by what the gimbal reports.
var gimbalMode = DJIGimbalMode.unknown

private let items: [Item] = [
    Item(setting: .exposureMode, choices: { _ in [("\(DJICameraExposureMode.program.rawValue)", "Auto"), ("MANUAL", "Manual")] },
         read: { a, t in a.camera?.getExposureMode { m, e in t(e != nil ? nil : m == .manual ? "MANUAL" : "\(DJICameraExposureMode.program.rawValue)") } }, write: { a, v, r in a.camera?.setExposureMode(v == "MANUAL" ? .manual : .program, withCompletion: r) }),
    Item(setting: .exposureValue, choices: { offer($0.camera?.capabilities.exposureCompensationRange(), brightness) },
         read: { a, t in a.camera?.getExposureCompensation { v, e in t(e == nil ? "\(v.rawValue)" : nil) } }, write: { a, v, r in a.camera?.setExposureCompensation(DJICameraExposureCompensation(rawValue: .init(num(v)))!, withCompletion: r) }),
    Item(setting: .iso, choices: { offer($0.camera?.capabilities.isoRange(), isos) },
         read: { a, t in a.camera?.getISOWithCompletion { v, e in t(e == nil ? "\(v.rawValue)" : nil) } }, write: { a, v, r in a.camera?.setISO(DJICameraISO(rawValue: .init(num(v)))!, withCompletion: r) }),
    Item(setting: .shutter, choices: { offer($0.camera?.capabilities.shutterSpeedRange(), shutters) },
         read: { a, t in a.camera?.getShutterSpeed { v, e in t(e == nil ? "\(v.rawValue)" : nil) } }, write: { a, v, r in a.camera?.setShutterSpeed(DJICameraShutterSpeed(rawValue: .init(num(v)))!, withCompletion: r) }),
    Item(setting: .whiteBalance, choices: { _ in [("AUTO", "Auto"), ("SUNNY", "Sunny"), ("CLOUDY", "Cloudy"), ("BULB", "Light bulb"), ("TUBE", "Fluorescent")] + stride(from: 20, through: 100, by: 5).map { ("\($0)", "\($0)00 K") } },
         read: { a, t in a.camera?.getWhiteBalance { w, e in
             guard let w, e == nil else { t(nil); return }
             switch w.preset { case .sunny: t("SUNNY"); case .cloudy: t("CLOUDY"); case .indoorIncandescent: t("BULB"); case .indoorFluorescent: t("TUBE"); case .custom: t("\(w.colorTemperature)"); default: t("AUTO") } } },
         // The camera counts colour in hundreds of kelvin.
         write: { a, v, r in
             let preset: [String: DJICameraWhiteBalancePreset] = ["AUTO": .auto, "SUNNY": .sunny, "CLOUDY": .cloudy, "BULB": .indoorIncandescent, "TUBE": .indoorFluorescent]
             if let w = preset[v].flatMap({ DJICameraWhiteBalance(preset: $0) }) ?? UInt8(v).flatMap({ DJICameraWhiteBalance(customColorTemperature: $0) }) { a.camera?.setWhiteBalance(w, withCompletion: r) } }),
    // The Mini 2 allows up to 2x in 4K, 3x in 2.7K and 4x in 1080p and photos. It says so itself when a step is too much.
    Item(setting: .zoom, choices: { $0.camera?.isDigitalZoomSupported() == true ? ["1", "1.5", "2", "3", "4"].map { ($0, "\($0)×") } : [] },
         read: { a, t in a.camera?.getDigitalZoomFactor { v, e in t(e == nil ? String(format: "%g", v) : nil) } }, write: { a, v, r in a.camera?.setDigitalZoomFactor(Float(v) ?? 1, withCompletion: r) }),
    Item(setting: .videoSize, choices: { a in
             var seen = Set<String>()
             return (a.camera?.capabilities.videoResolutionAndFrameRateRange() ?? []).compactMap { v in sizes[Int(v.resolution.rawValue)].flatMap { s in rates[Int(v.frameRate.rawValue)].map { (videoId(v), "\(s) \($0) fps") } } }.filter { seen.insert($0.1).inserted } },
         read: { a, t in a.camera?.getVideoResolutionAndFrameRate { v, e in t(e == nil ? v.map(videoId) : nil) } },
         write: { a, v, r in let p = v.split(separator: ";").map { num(String($0)) }
             a.camera?.setVideoResolutionAndFrameRate(DJICameraVideoResolutionAndFrameRate(resolution: DJICameraVideoResolution(rawValue: .init(p[0]))!, frameRate: DJICameraVideoFrameRate(rawValue: .init(p[1]))!), withCompletion: r) }),
    Item(setting: .photoFormat, choices: { _ in [("JPEG", "JPEG"), ("BOTH", "JPEG + RAW")] }, read: { a, t in a.camera?.getPhotoFileFormat { v, e in t(e != nil ? nil : v == .rawAndJPEG ? "BOTH" : "JPEG") } }, write: { a, v, r in a.camera?.setPhotoFileFormat(v == "BOTH" ? .rawAndJPEG : .JPEG, withCompletion: r) }),
    Item(setting: .photoShape, choices: { _ in [("4:3", "4:3"), ("16:9", "16:9")] }, read: { a, t in a.camera?.getPhotoAspectRatio { v, e in t(e != nil ? nil : v == .ratio16_9 ? "16:9" : "4:3") } }, write: { a, v, r in a.camera?.setPhotoAspectRatio(v == "16:9" ? .ratio16_9 : .ratio4_3, withCompletion: r) }),
    // 255 means carry on until stopped.
    Item(setting: .interval, choices: { _ in [2, 3, 5, 7, 10, 15, 20, 30, 60].map { ("\($0)", "\($0) s") } }, read: { a, t in a.camera?.getPhotoTimeIntervalSettings { v, e in t(e == nil ? "\(v.timeIntervalInSeconds)" : nil) } },
         write: { a, v, r in a.camera?.setPhotoTimeIntervalSettings(DJICameraPhotoTimeIntervalSettings(captureCount: 255, timeIntervalInSeconds: UInt16(num(v))), withCompletion: r) }),
    Item(setting: .subtitles, read: { a, t in a.camera?.getVideoCaptionEnabled { t(sw($0, $1)) } }, write: { a, v, r in a.camera?.setVideoCaptionEnabled(v == "on", withCompletion: r) }),
    Item(setting: .antiFlicker, choices: { _ in [("AUTO", "Auto"), ("60", "60 Hz"), ("50", "50 Hz"), ("OFF", "Off")] }, read: { a, t in a.camera?.getAntiFlickerFrequency { v, e in t(e != nil ? nil : v == .frequency60Hz ? "60" : v == .frequency50Hz ? "50" : v == .frequencyDisabled ? "OFF" : "AUTO") } },
         write: { a, v, r in a.camera?.setAntiFlickerFrequency(v == "60" ? .frequency60Hz : v == "50" ? .frequency50Hz : v == "OFF" ? .frequencyDisabled : .frequencyAuto, withCompletion: r) }),
    Item(setting: .formatCard, write: { a, _, r in a.camera?.formatStorage(.sdCard, withCompletion: r) }),
    Item(setting: .resetCamera, write: { a, _, r in a.camera?.restoreFactorySettings(r) }),

    Item(setting: .beginner, read: { a, t in a.flightController?.getNoviceModeEnabled { t(sw($0, $1)) } }, write: { a, v, r in a.flightController?.setNoviceModeEnabled(v == "on", withCompletion: r) }),
    Item(setting: .lowBattery, choices: { _ in stride(from: 15, through: 50, by: 5).map { ("\($0)", "\($0)%") } }, read: { a, t in a.flightController?.getLowBatteryWarningThreshold { v, e in t(e == nil ? "\(v)" : nil) } }, write: { a, v, r in a.flightController?.setLowBatteryWarningThreshold(UInt8(num(v)), withCompletion: r) }),
    Item(setting: .smartReturn, read: { a, t in a.flightController?.getSmartReturnToHomeEnabled { t(sw($0, $1)) } }, write: { a, v, r in a.flightController?.setSmartReturnToHomeEnabled(v == "on", withCompletion: r) }),
    Item(setting: .frontLight, read: { a, t in a.flightController?.getLEDsEnabledSettings { l, e in t(sw(l.frontLEDsOn, e)) } }, write: { a, v, r in
        let l = DJIMutableFlightControllerLEDsSettings(); l.frontLEDsOn = v == "on"; l.rearLEDsOn = v == "on"; l.statusIndicatorOn = true; a.flightController?.setLEDsEnabledSettings(l, withCompletion: r) }),
    Item(setting: .propGuard, read: { a, t in a.flightController?.getPropellerCageProtectionEnabled { t(sw($0, $1)) } }, write: { a, v, r in a.flightController?.setPropellerCageProtectionEnabled(v == "on", withCompletion: r) }),
    Item(setting: .landingCheck, read: { a, t in a.flightController?.flightAssistant?.getLandingProtectionEnabled { t(sw($0, $1)) } }, write: { a, v, r in a.flightController?.flightAssistant?.setLandingProtectionEnabled(v == "on", withCompletion: r) }),
    Item(setting: .beep, read: { a, t in a.flightController?.getESCBeepEnabled { t(sw($0, $1)) } }, write: { a, v, r in a.flightController?.setESCBeepEnabled(v == "on", withCompletion: r) }),
    Item(setting: .compass, write: { a, _, r in a.flightController?.compass?.startCalibration(completion: r) }),
    Item(setting: .imu, write: { a, _, r in a.flightController?.startIMUCalibration(completion: r) }),

    // The gimbal has no way to ask for its mode, only to be told, so the last state it reported is used.
    Item(setting: .gimbalMode, choices: { _ in [("FOLLOW", "Follow"), ("FPV", "FPV")] }, read: { _, t in t(gimbalMode == .yawFollow ? "FOLLOW" : gimbalMode == .FPV ? "FPV" : nil) }, write: { a, v, r in a.gimbal?.setMode(v == "FPV" ? .FPV : .yawFollow, withCompletion: r) }),
    Item(setting: .gimbalUp, read: { a, t in a.gimbal?.getPitchRangeExtensionEnabled { t(sw($0, $1)) } }, write: { a, v, r in a.gimbal?.setPitchRangeExtensionEnabled(v == "on", withCompletion: r) }),
    Item(setting: .gimbalSpeed, choices: { _ in stride(from: 10, through: 100, by: 10).map { ("\($0)", "\($0)") } }, read: { a, t in a.gimbal?.getControllerMaxSpeed(on: .pitch) { v, e in t(e == nil ? "\(v)" : nil) } }, write: { a, v, r in a.gimbal?.setControllerMaxSpeed(num(v), on: .pitch, withCompletion: r) }),
    Item(setting: .gimbalSmooth, choices: { _ in stride(from: 0, through: 30, by: 5).map { ("\($0)", "\($0)") } }, read: { a, t in a.gimbal?.getControllerSmoothingFactor(on: .pitch) { v, e in t(e == nil ? "\(v)" : nil) } }, write: { a, v, r in a.gimbal?.setControllerSmoothingFactor(num(v), on: .pitch, withCompletion: r) }),
    Item(setting: .gimbalCalibrate, write: { a, _, r in a.gimbal?.startCalibration(completion: r) }),
    Item(setting: .stickMode, choices: { _ in [("1", "Mode 1"), ("2", "Mode 2"), ("3", "Mode 3")] }, read: { a, t in a.remoteController?.getAircraftMappingStyle { v, e in t(e != nil ? nil : v == .style1 ? "1" : v == .style3 ? "3" : v == .style2 ? "2" : nil) } },
         write: { a, v, r in a.remoteController?.setAircraftMappingStyle(v == "1" ? .style1 : v == "3" ? .style3 : .style2, withCompletion: r) }),
    Item(setting: .chargePhone, choices: { _ in [("ALWAYS", "Always"), ("AUTO", "When needed"), ("NEVER", "Never")] }, read: { a, t in a.remoteController?.getChargeMobileMode { v, e in t(e != nil ? nil : v == .always ? "ALWAYS" : v == .never ? "NEVER" : "AUTO") } },
         write: { a, v, r in a.remoteController?.setChargeMobileMode(v == "ALWAYS" ? .always : v == "NEVER" ? .never : .intelligent, withCompletion: r) }),
    Item(setting: .pair, write: { a, _, r in a.remoteController?.startPairing(completion: r) }),

    Item(setting: .band, choices: { $0.airLink?.ocuSyncLink == nil ? [] : [("DUAL", "Automatic"), ("2.4", "2.4 GHz"), ("5.8", "5.8 GHz")] }, read: { a, t in a.airLink?.ocuSyncLink?.getFrequencyBand { v, e in t(e != nil ? nil : v == .band2Dot4GHz ? "2.4" : v == .band5Dot8GHz ? "5.8" : "DUAL") } },
         write: { a, v, r in a.airLink?.ocuSyncLink?.setFrequencyBand(v == "2.4" ? .band2Dot4GHz : v == "5.8" ? .band5Dot8GHz : .bandDual, withCompletion: r) }),
    Item(setting: .channelMode, choices: { $0.airLink?.ocuSyncLink == nil ? [] : [("AUTO", "Automatic"), ("MANUAL", "Stay on this one")] }, read: { a, t in a.airLink?.ocuSyncLink?.getChannelSelectionMode { v, e in t(e != nil ? nil : v == .manual ? "MANUAL" : "AUTO") } },
         write: { a, v, r in a.airLink?.ocuSyncLink?.setChannelSelectionMode(v == "MANUAL" ? .manual : .auto, withCompletion: r) }),
    // Channels are half a megahertz below the middle of what they use. A few, evenly spread, are plenty to choose from.
    Item(setting: .channel, choices: { _ in channels.map { ("\($0)", "\($0) MHz") } }, read: { a, t in guard let l = a.airLink?.ocuSyncLink else { t(nil); return }
        l.getChannelNumberValidRange { g, e in
            if e != nil || g.length < 2 { t(nil); return }
            let all = (0...8).map { g.location + (g.length - 1) * $0 / 8 }; DispatchQueue.main.async { channels = all }
            l.getChannelNumber { v, e in t(e == nil ? "\(v)" : nil) } } },
         write: { a, v, r in a.airLink?.ocuSyncLink?.setChannelNumber(UInt(num(v)), withCompletion: r) }),
]

/// Reads every setting. One the aircraft does not have answers with an error, or not at all, and stays hidden.
final class DjiOptions {
    private(set) var values: [Setting: SettingState] = [:]
    private(set) var info: [Info] = []
    private var turn = 0
    private func post(_ f: @escaping () -> Void) { DispatchQueue.main.async(execute: f) }

    func clear() { turn += 1; values = [:]; info = [] }

    func read(_ a: DJIAircraft) {
        let mine = turn
        for i in items {
            guard let read = i.read else {
                let there: Bool = switch i.setting.page { case .camera: a.camera != nil; case .safety: a.flightController != nil; default: i.setting == .pair ? a.remoteController != nil : a.gimbal != nil }
                if there { values[i.setting] = SettingState(value: "", choices: []) }
                continue
            }
            read(a) { v in
                guard let v else { return }
                self.post {
                    guard mine == self.turn else { return }
                    var c = i.choices(a).map { Choice(id: $0.0, title: $0.1) }
                    if i.setting.kind == .choice { if c.isEmpty { return }; if !c.contains(where: { $0.id == v }) { c.insert(Choice(id: v, title: v), at: 0) } }
                    self.values[i.setting] = SettingState(value: v, choices: c)
                }
            }
        }
        func note(_ n: String, _ v: String?) { post { if mine == self.turn, let v, !v.isEmpty { self.info.removeAll { $0.name == n }; self.info.append(Info(name: n, value: v)) } } }
        note("Aircraft", a.model); a.getFirmwarePackageVersion { v, _ in note("Firmware", v) }
        a.flightController?.getSerialNumber { v, _ in note("Aircraft serial number", v) }; a.remoteController?.getFirmwareVersion { v, _ in note("Controller firmware", v) }; a.battery?.getSerialNumber { v, _ in note("Battery serial number", v) }
    }

    func change(_ a: DJIAircraft, _ s: Setting, _ value: String, _ done: Done) {
        guard let i = items.first(where: { $0.setting == s }) else { done.done(error: "This drone does not have it."); return }
        i.write(a, value) { e in let t = e?.localizedDescription
            self.post {
                if t == nil, s.kind != .action, let o = self.values[s] { self.values[s] = SettingState(value: value, choices: o.choices) }
                done.done(error: t)
                // Some settings change what others allow, such as manual exposure and zoom.
                if t == nil, s.page == .camera { self.read(a) }
            } }
    }
}

/// The memory card in the drone.
final class DjiGallery: NSObject, Gallery {
    private let camera: () -> DJICamera?
    private var files: [String: DJIMediaFile] = [:], busy: DJIMediaFile?, stopped = false
    init(_ camera: @escaping () -> DJICamera?) { self.camera = camera }
    private func post(_ f: @escaping () -> Void) { DispatchQueue.main.async(execute: f) }
    private func end(_ done: Done) -> (Error?) -> Void { { e in let t = e?.localizedDescription; self.post { done.done(error: t) } } }

    func open(reply: FilesReply) {
        guard let c = camera(), let m = c.mediaManager else { reply.reply(files: [], error: "The camera is not ready."); return }
        let list: (Error?) -> Void = { e in
            if let t = e?.localizedDescription { self.post { reply.reply(files: [], error: t) }; return }
            m.refreshFileList(of: .sdCard) { e in let t = e?.localizedDescription
                self.post {
                    if let t { reply.reply(files: [], error: t); return }
                    let all = m.sdCardFileListSnapshot() ?? []; self.files = Dictionary(all.map { ("\($0.index)-\($0.fileName)", $0) }, uniquingKeysWith: { a, _ in a })
                    reply.reply(files: all.sorted { $0.timeCreated > $1.timeCreated }.map { CardFile(id: "\($0.index)-\($0.fileName)", name: $0.fileName, date: $0.timeCreated, bytes: $0.fileSizeInBytes, video: $0.mediaType == .MP4 || $0.mediaType == .MOV, seconds: Int32($0.durationInSeconds)) }, error: nil)
                } }
        }
        if c.isFlatCameraModeSupported() { c.enterPlayback(completion: list) } else { c.setMode(.mediaDownload, withCompletion: list) }
    }
    private func picture(_ file: CardFile, _ path: String, _ done: Done, _ fetch: (DJIMediaFile, @escaping (Error?) -> Void) -> Void, _ get: @escaping (DJIMediaFile) -> UIImage?) {
        guard let f = files[file.id] else { done.done(error: "Not found."); return }
        fetch(f) { e in
            var t = e?.localizedDescription
            if t == nil { do { if let d = get(f)?.jpegData(compressionQuality: 0.88) { try d.write(to: URL(fileURLWithPath: path)) } else { t = "No picture." } } catch { t = error.localizedDescription } }
            self.post { done.done(error: t) }
        }
    }
    func thumbnail(file: CardFile, path: String, done: Done) { picture(file, path, done, { $0.fetchThumbnail(completion: $1) }) { $0.thumbnail } }
    func preview(file: CardFile, path: String, done: Done) { picture(file, path, done, { $0.fetchPreview(completion: $1) }) { $0.preview } }

    func download(file: CardFile, path: String, progress: PartDone, done: Done) {
        guard let f = files[file.id] else { done.done(error: "Not found."); return }
        FileManager.default.createFile(atPath: path, contents: nil)
        guard let out = FileHandle(forWritingAtPath: path) else { done.done(error: "Could not save it. Is the phone full?"); return }
        busy = f; stopped = false; var got: Int64 = 0, ended = false; let q = DispatchQueue(label: "kite.download")
        func finish(_ t: String?) { if ended { return }; ended = true; try? out.close(); if t != nil { try? FileManager.default.removeItem(atPath: path) }; self.post { self.busy = nil; done.done(error: t) } }
        f.fetchData(withOffset: 0, update: q) { data, complete, e in
            if ended { return }
            if let e { finish(e.localizedDescription); return }
            if let data { do { try out.write(contentsOf: data); got += Int64(data.count) } catch { finish("Could not save it. Is the phone full?"); f.stopFetchingFileData(completion: nil); return } }
            let part = file.bytes > 0 ? Double(got) / Double(file.bytes) : 0; self.post { progress.at(fraction: part) }
            if complete { finish(file.bytes > 0 && got != file.bytes ? "The download was not complete. Try again." : nil) }
        }
    }
    func play(file: CardFile, done: Done) {
        guard let f = files[file.id], let m = camera()?.mediaManager else { done.done(error: "The camera is not ready."); return }
        if m.isVideoPlaybackSupported() { m.playVideo(f, withCompletion: end(done)) } else { done.done(error: "This drone cannot do it.") }
    }
    func stopPlaying(done: Done) { if let m = camera()?.mediaManager { m.stop(completion: end(done)) } else { done.done(error: nil) } }
    func cancelDownload() { busy?.stopFetchingFileData(completion: nil); busy = nil }
    func delete(files l: [CardFile], done: Done) {
        guard let m = camera()?.mediaManager else { done.done(error: "The camera is not ready."); return }
        m.delete(l.compactMap { files[$0.id] }) { failed, e in let t = e?.localizedDescription ?? (failed.isEmpty ? nil : "\(failed.count) could not be deleted."); self.post { done.done(error: t) } }
    }
    func close(done: Done) {
        files = [:]
        guard let c = camera() else { done.done(error: nil); return }
        if c.isFlatCameraModeSupported() { c.exitPlayback(completion: end(done)) } else { c.setMode(.shootPhoto, withCompletion: end(done)) }
    }
}
