import DJISDK
import DJIWidget
import KiteCore
import SwiftUI

/// Starts DJI's SDK and owns the one real aircraft.
@MainActor final class Drone: NSObject, ObservableObject {
    static let shared = Drone()
    static let isReal = true
    @Published var status = "Starting DJI's SDK…"
    private let dji = DjiLink()
    private var started = false
    var link: DroneLink? { dji }
    /// The newest picture from the drone.
    var frame: CVPixelBuffer? { Tap.shared.frame }

    func start() {
        guard !started else { return }
        started = true
        let key = Bundle.main.object(forInfoDictionaryKey: "DJISDKAppKey") as? String ?? ""
        if key.isEmpty { status = "This build has no DJI key, so it cannot connect to a drone."; return }
        DJISDKManager.registerApp(with: self)
    }

    fileprivate func connect(_ p: DJIBaseProduct?) {
        if let a = p as? DJIAircraft, a.flightController != nil { dji.attach(a); status = "Connected to \(a.model ?? "drone")." }
        else if p != nil { status = "Controller connected. Turn on the drone." }
    }
}

extension Drone: DJISDKManagerDelegate {
    nonisolated func appRegisteredWithError(_ error: Error?) {
        let text = error?.localizedDescription
        Task { @MainActor in
            if let text { self.started = false; self.status = "DJI did not accept the app key: \(text). The first start needs internet." }
            else { self.status = "Ready. Connect the controller."; DJISDKManager.startConnectionToProduct() }
        }
    }
    nonisolated func productConnected(_ product: DJIBaseProduct?) { Task { @MainActor in self.connect(product) } }
    nonisolated func productChanged(_ product: DJIBaseProduct?) { Task { @MainActor in self.connect(product) } }
    nonisolated func componentConnected(withKey key: String?, andIndex index: Int) { Task { @MainActor in self.connect(DJISDKManager.product()) } }
    nonisolated func productDisconnected() { Task { @MainActor in self.dji.detach(); self.status = "Drone disconnected." } }
    nonisolated func didUpdateDatabaseDownloadProgress(_ progress: Progress) {}
}

/// Translates between Kite and DJI's SDK. Everything is moved to the main thread, where the rest of Kite runs.
final class DjiLink: NSObject, DroneLink {
    private weak var craft: DJIAircraft?
    var buttons: ButtonListener?
    private var fnWas = false, pauseWas = false
    private var s = State()
    private let settings = DjiOptions()
    private(set) lazy var gallery: Gallery = DjiGallery { [weak self] in self?.craft?.camera }
    /// Plain Swift copy of the readings; Kotlin's version is immutable and has no defaults in Swift.
    fileprivate struct State {
        var connected = false, at: Int64 = 0, model = "", position: GeoPoint?, home: GeoPoint?
        var height = 0.0, north = 0.0, east = 0.0, up = 0.0, heading = 0.0, gimbal = 0.0
        var sats: Int32 = 0, gps = false, motors = false, flying = false, auto = false, confirm = false, mode = "", wind = false
        var battery: Int32 = 0, temp = 0.0, signal: Int32 = 0, sticks = false
        var recording = false, seconds: Int32 = 0, video = false, left: Int32 = 0, card = false, warnings: [String] = []
        var flightMode = DJIFlightMode.unknown
        var shooting = false, videoLeft: Int32 = 0, flightLeft: Int32 = 0, uplink: Int32 = 0, volts = 0.0
        var roll = 0.0, pitch = 0.0, returning = false, countdown: Int32 = 0, need: Int32 = 0, cycles: Int32 = 0, sensors = "", compass = false
    }

    var telemetry: Telemetry {
        Telemetry(connected: s.connected, updatedAt: s.at, model: s.model, position: s.position, home: s.home, height: s.height,
                  north: s.north, east: s.east, up: s.up, heading: s.heading, gimbalPitch: s.gimbal, satellites: s.sats, gpsGood: s.gps,
                  motorsOn: s.motors, flying: s.flying, automatic: s.auto, landingNeedsConfirm: s.confirm, mode: s.mode, windWarning: s.wind,
                  battery: s.battery, batteryTemp: s.temp, signal: s.signal, sticksMoved: s.sticks, recording: s.recording,
                  recordSeconds: s.seconds, videoMode: s.video, photosLeft: s.left, cardReady: s.card, warnings: s.warnings,
                  shooting: s.shooting, videoLeft: s.videoLeft, flightLeft: s.flightLeft, uplink: s.uplink, volts: s.volts,
                  roll: s.roll, pitch: s.pitch, returning: s.returning, returnCountdown: s.countdown, returnBattery: s.need, cycles: s.cycles,
                  sensorProblem: s.compass ? "Compass error. Move away from metal, or calibrate it in Safety." : s.sensors)
    }

    func attach(_ a: DJIAircraft) {
        craft = a
        a.delegate = self; a.flightController?.delegate = self; a.battery?.delegate = self; a.gimbal?.delegate = self
        a.camera?.delegate = self; a.airLink?.delegate = self; a.remoteController?.delegate = self
        // The parts of the aircraft wake up at different times, so ask more than once.
        for wait in [0.5, 4, 10] { DispatchQueue.main.asyncAfter(deadline: .now() + wait) { [weak self, weak a] in if let self, let a, self.craft === a { self.settings.read(a) } } }
    }
    func detach() { craft = nil; s = State(); settings.clear() }

    fileprivate func update(_ change: @escaping (inout State) -> Void) {
        DispatchQueue.main.async { if self.craft != nil { change(&self.s) } }
    }

    private func onMain(_ f: @escaping () -> Void) { if Thread.isMainThread { f() } else { DispatchQueue.main.async(execute: f) } }

    private func finish(_ done: Done) -> DJICompletionBlock { { e in let t = e?.localizedDescription; DispatchQueue.main.async { done.done(error: t) } } }
    private func fc(_ done: Done, _ use: (DJIFlightController) -> Void) { if let f = craft?.flightController { use(f) } else { done.done(error: "Not connected.") } }
    private func camera(_ done: Done, _ use: (DJICamera) -> Void) { if let c = craft?.camera { use(c) } else { done.done(error: "The camera is not ready.") } }

    func poll(now: Int64) {}
    func takeOff(done: Done) { fc(done) { $0.startTakeoff(completion: finish(done)) } }
    func land(done: Done) { fc(done) { $0.startLanding(completion: finish(done)) } }
    func confirmLanding(done: Done) { fc(done) { $0.confirmLanding(completion: finish(done)) } }
    func goHome(done: Done) { fc(done) { $0.startGoHome(completion: finish(done)) } }
    func cancelAutomatic(done: Done) {
        fc(done) { f in
            switch s.flightMode {
            case .autoTakeoff, .assistedTakeoff: f.cancelTakeoff(completion: finish(done))
            case .autoLanding, .confirmLanding: f.cancelLanding(completion: finish(done))
            default: f.cancelGoHome(completion: finish(done))
            }
        }
    }
    func setHomeHere(done: Done) { fc(done) { $0.setHomeLocationUsingAircraftCurrentLocationWithCompletion(finish(done)) } }

    func setHome(place: GeoPoint, done: Done) { fc(done) { $0.setHomeLocation(CLLocation(latitude: place.lat, longitude: place.lon), withCompletion: finish(done)) } }
    func answerReturn(yes: Bool, done: Done) { fc(done) { $0.confirmSmartReturn(toHomeRequest: yes, withCompletion: finish(done)) } }

    func applyLimits(limits: Limits, done: Done) {
        fc(done) { f in
            var errors: [String] = [], left = 5
            func one(_ what: String) -> DJICompletionBlock {
                { e in let t = e?.localizedDescription
                    DispatchQueue.main.async { if let t { errors.append("\(what): \(t)") }; left -= 1; if left == 0 { done.done(error: errors.first) } } }
            }
            f.setMaxFlightHeight(UInt(min(500, max(20, limits.maxHeight))), withCompletion: one("Maximum height"))
            f.setMaxFlightRadiusLimitationEnabled(true, withCompletion: one("Distance limit"))
            f.setMaxFlightRadius(UInt(min(8000, max(15, limits.maxDistance))), withCompletion: one("Maximum distance"))
            f.setGoHomeHeightInMeters(UInt(min(500, max(20, limits.returnHeight))), withCompletion: one("Return height"))
            let b: DJIConnectionFailSafeBehavior = limits.linkLoss == .hover ? .hover : limits.linkLoss == .land ? .landing : .goHome
            f.setConnectionFailSafeBehavior(b, withCompletion: one("Signal loss action"))
        }
    }

    func setControl(enabled: Bool, done: Done) {
        fc(done) { f in
            if enabled {
                f.rollPitchControlMode = .velocity; f.verticalControlMode = .velocity
                f.yawControlMode = .angle; f.rollPitchCoordinateSystem = .ground
            }
            f.setVirtualStickModeEnabled(enabled, withCompletion: finish(done))
        }
    }
    func send(command c: StickCommand) {
        // DJI's naming: in ground coordinates "pitch" is speed along Y (east) and "roll" is speed along X (north).
        let d = DJIVirtualStickFlightControlData(pitch: Float(c.east), roll: Float(c.north), yaw: Float(c.heading), verticalThrottle: Float(c.up))
        craft?.flightController?.send(d, withCompletion: nil)
    }
    func setGimbal(pitch: Double, seconds: Double) {
        let r = DJIGimbalRotation(pitchValue: NSNumber(value: pitch), rollValue: nil, yawValue: nil, time: seconds, mode: .absoluteAngle, ignore: true)
        craft?.gimbal?.rotate(with: r, completion: nil)
    }
    func setVideoMode(video: Bool, done: Done) {
        camera(done) { c in
            if c.isFlatCameraModeSupported() { c.setFlatMode(video ? .videoNormal : .photoSingle, withCompletion: finish(done)) }
            else { c.setMode(video ? .recordVideo : .shootPhoto, withCompletion: finish(done)) }
        }
    }
    func takePhoto(done: Done) { camera(done) { $0.startShootPhoto(completion: finish(done)) } }
    func startVideo(done: Done) {
        let record = { self.camera(done) { $0.startRecordVideo(completion: self.finish(done)) } }
        if s.video { record(); return }
        setVideoMode(video: true, done: Reply { if let e = $0 { done.done(error: e) } else { record() } })
    }
    func stopVideo(done: Done) { camera(done) { $0.stopRecordVideo(completion: finish(done)) } }
    func lockExposure(locked: Bool, done: Done) { camera(done) { $0.setAELock(locked, withCompletion: finish(done)) } }

    var options: [Setting: SettingState] { settings.values }
    var info: [Info] { settings.info }
    func readOptions() { if let a = craft { settings.read(a) } }
    func change(setting: Setting, value: String, done: Done) { if let a = craft { settings.change(a, setting, value, done) } else { done.done(error: "Not connected.") } }
    func setPhotoMode(mode: PhotoMode, done: Done) {
        camera(done) { c in
            if c.isFlatCameraModeSupported() { c.setFlatMode(mode == .bracket ? .photoAEB : mode == .timed ? .photoInterval : .photoSingle, withCompletion: finish(done)); return }
            let end = finish(done)
            c.setMode(.shootPhoto) { e in if e != nil { end(e) } else { c.setShootPhotoMode(mode == .bracket ? .AEB : mode == .timed ? .interval : .single, withCompletion: end) } }
        }
    }
    func stopPhotos(done: Done) { camera(done) { $0.stopShootPhoto(completion: finish(done)) } }
    /// The camera measures light on a grid 12 wide and 8 high.
    func meterAt(x: Double, y: Double, done: Done) {
        camera(done) { c in let end = finish(done)
            c.setMeteringMode(.spot) { e in if e != nil { end(e) } else { c.setSpotMeteringTargetRowIndex(UInt8(min(7, max(0, y * 8))), columnIndex: UInt8(min(11, max(0, x * 12))), withCompletion: end) } } }
    }
}

extension DjiLink: DJIBaseProductDelegate, DJIFlightControllerDelegate, DJIBatteryDelegate, DJIGimbalDelegate, DJICameraDelegate, DJIAirLinkDelegate, DJIRemoteControllerDelegate {
    func flightController(_ fc: DJIFlightController, didUpdate st: DJIFlightControllerState) {
        func point(_ l: CLLocation?) -> GeoPoint? {
            guard let c = l?.coordinate, CLLocationCoordinate2DIsValid(c), c.latitude != 0 || c.longitude != 0 else { return nil }
            return GeoPoint(lat: c.latitude, lon: c.longitude)
        }
        let model = craft?.model ?? "DJI drone", compass = fc.compass?.hasError ?? false
        let good = [DJIGPSSignalLevel.level4, .level5].contains(st.gpsSignalLevel) && st.satelliteCount >= 8
        let auto: [DJIFlightMode] = [.autoTakeoff, .assistedTakeoff, .autoLanding, .goHome, .confirmLanding, .motorsJustStarted]
        update {
            $0.connected = true; $0.at = Clock.now(); $0.model = model
            $0.position = point(st.aircraftLocation); $0.home = st.isHomeLocationSet ? point(st.homeLocation) : nil
            // DJI reports north, east and down.
            $0.height = st.altitude; $0.north = Double(st.velocityX); $0.east = Double(st.velocityY); $0.up = -Double(st.velocityZ)
            $0.heading = st.attitude.yaw; $0.sats = Int32(st.satelliteCount); $0.gps = good; $0.motors = st.areMotorsOn; $0.flying = st.isFlying
            $0.flightMode = st.flightMode; $0.auto = auto.contains(st.flightMode); $0.confirm = st.isLandingConfirmationNeeded
            $0.mode = st.flightModeString; $0.wind = st.windWarning == .level2
            let left = Int(st.goHomeAssessment.remainingFlightTime); $0.flightLeft = (1...7200).contains(left) ? Int32(left) : 0
            let g = st.goHomeAssessment, need = Int(g.batteryPercentageNeededToGoHome)
            $0.roll = st.attitude.roll; $0.pitch = st.attitude.pitch; $0.returning = [.goHome].contains(st.flightMode); $0.compass = compass; $0.need = (1...99).contains(need) ? Int32(need) : 0
            $0.countdown = g.smartRTHState == .countingDown ? Int32(min(60, max(1, g.smartRTHCountdown))) : 0
        }
    }
    func flightController(_ fc: DJIFlightController, didUpdate i: DJIIMUState) {
        let all = [i.gyroscopeState, i.accelerometerState]
        let w = i.calibrationState == .calibrating ? "Calibrating the motion sensors, \(min(100, max(0, i.calibrationProgress)))%."
            : all.contains { [.calibrationFailed, .dataException, .largeBias].contains($0) } ? "The motion sensors need calibrating, in Safety."
            : all.contains(.warmingUp) ? "The motion sensors are warming up. Wait before you take off." : ""
        update { $0.sensors = w }
    }
    func battery(_ battery: DJIBattery, didUpdate st: DJIBatteryState) { update { $0.battery = Int32(st.chargeRemainingInPercent); $0.cycles = Int32(min(5000, st.numberOfDischarges)); $0.temp = st.temperature; $0.volts = Double(st.voltage) / 1000 } }
    func gimbal(_ gimbal: DJIGimbal, didUpdate st: DJIGimbalState) { let m = st.mode; DispatchQueue.main.async { gimbalMode = m }; update { $0.gimbal = Double(st.attitudeInDegrees.pitch) } }
    func airLink(_ airLink: DJIAirLink, didUpdateUplinkSignalQuality quality: UInt) { update { $0.uplink = Int32(quality) } }
    func airLink(_ airLink: DJIAirLink, didUpdateDownlinkSignalQuality quality: UInt) { update { $0.signal = Int32(quality) } }
    func remoteController(_ rc: DJIRemoteController, didUpdate st: DJIRCHardwareState) {
        // Full travel is 660. Ignore the small offset of a stick at rest.
        let all = [st.leftStick.horizontalPosition, st.leftStick.verticalPosition, st.rightStick.horizontalPosition, st.rightStick.verticalPosition]
        let pause = st.pauseButton.isClicked.boolValue || st.goHomeButton.isClicked.boolValue
        // DJI reports the Mini 2 controller's Fn button as C1. The others are watched in case a firmware differs.
        let fn = st.c1Button.isClicked.boolValue || st.c2Button.isClicked.boolValue || st.fnButton.isClicked.boolValue
        let moved = pause || all.contains { abs($0) > 60 }
        // Acted on the moment it goes down: this may be the pilot avoiding a tree.
        onMain {
            if fn && !self.fnWas { self.buttons?.pressed(button: .function) }
            if pause && !self.pauseWas { self.buttons?.pressed(button: .pause) }
            self.fnWas = fn; self.pauseWas = pause
        }
        update { $0.sticks = moved }
    }
    func camera(_ camera: DJICamera, didUpdate st: DJICameraSystemState) {
        update { $0.recording = st.isRecording; $0.shooting = st.isShootingIntervalPhoto; $0.seconds = Int32(st.currentVideoRecordingTimeInSeconds); $0.video = st.mode == .recordVideo || st.flatCameraMode == .videoNormal }
    }
    func camera(_ camera: DJICamera, didUpdate st: DJICameraStorageState) {
        update { $0.card = st.isInserted && !st.isFull && !st.hasError && !st.isReadOnly && !st.isInvalidFormat; $0.left = Int32(clamping: st.availableCaptureCount); $0.videoLeft = Int32(clamping: st.availableRecordingTimeInSeconds) }
    }
    func product(_ product: DJIBaseProduct, didUpdateDiagnosticsInformation info: [Any]) {
        let w = info.compactMap { ($0 as? DJIDiagnostics)?.reason }
        update { $0.warnings = w }
    }
}

/// DJI's own decoder, which knows the Mini 2's unusual video stream.
struct RealVideo: UIViewRepresentable {
    final class Feed: NSObject, DJIVideoFeedListener {
        func videoFeed(_ feed: DJIVideoFeed, didUpdateVideoData data: Data) {
            data.withUnsafeBytes { b in
                guard let p = b.bindMemory(to: UInt8.self).baseAddress else { return }
                DJIVideoPreviewer.instance()?.push(UnsafeMutablePointer(mutating: p), length: Int32(data.count))
            }
        }
    }
    func makeCoordinator() -> Feed { Feed() }
    /// Only the view that is showing now may turn the picture off, because a new one can appear before the old one goes.
    private static weak var showing: UIView?
    func makeUIView(context: Context) -> UIView {
        let v = UIView(); v.backgroundColor = .black; Self.showing = v
        DJIVideoPreviewer.instance()?.unregistFrameProcessor(Tap.shared); DJIVideoPreviewer.instance()?.registFrameProcessor(Tap.shared)
        DJIVideoPreviewer.instance()?.setView(v)
        DJISDKManager.videoFeeder()?.primaryVideoFeed.add(context.coordinator, with: nil)
        DJIVideoPreviewer.instance()?.start()
        return v
    }
    func updateUIView(_ v: UIView, context: Context) {}
    static func dismantleUIView(_ v: UIView, coordinator: Feed) {
        DJISDKManager.videoFeeder()?.primaryVideoFeed.remove(coordinator)
        if showing === v { DJIVideoPreviewer.instance()?.unregistFrameProcessor(Tap.shared); DJIVideoPreviewer.instance()?.unSetView() }
    }
}

/// Keeps the newest decoded picture for the histogram, the saved copy and live streams.
final class Tap: NSObject, VideoFrameProcessor {
    static let shared = Tap()
    private let lock = NSLock(); private var last: CVPixelBuffer?
    var frame: CVPixelBuffer? { lock.lock(); defer { lock.unlock() }; return last }
    func videoProcessorEnabled() -> Bool { true }
    func videoProcessFrame(_ frame: UnsafeMutablePointer<VideoFrameYUV>!) {
        guard let f = frame?.pointee, let b = f.cv_pixelbuffer_fastupload.map({ Unmanaged<CVPixelBuffer>.fromOpaque($0).takeUnretainedValue() }) ?? Self.copy(f) else { return }
        lock.lock(); last = b; lock.unlock()
    }
    /// The software decoder gives separate planes instead of a ready picture.
    private static func copy(_ f: VideoFrameYUV) -> CVPixelBuffer? {
        guard UInt(f.frameType) == VPFrameTypeYUV420Planer.rawValue, let y = f.luma, let u = f.chromaB, let v = f.chromaR, f.width > 0, f.height > 0 else { return nil }
        let w = Int(f.width), h = Int(f.height); var b: CVPixelBuffer?
        CVPixelBufferCreate(nil, w, h, kCVPixelFormatType_420YpCbCr8Planar, [kCVPixelBufferIOSurfacePropertiesKey: [:]] as CFDictionary, &b)
        guard let b else { return nil }
        CVPixelBufferLockBaseAddress(b, []); defer { CVPixelBufferUnlockBaseAddress(b, []) }
        for (i, (from, step)) in [(y, Int(f.lumaSlice)), (u, Int(f.chromaBSlice)), (v, Int(f.chromaRSlice))].enumerated() {
            guard let to = CVPixelBufferGetBaseAddressOfPlane(b, i) else { return nil }
            let row = CVPixelBufferGetBytesPerRowOfPlane(b, i), wide = i == 0 ? w : w / 2, tall = i == 0 ? h : h / 2, stride = step > 0 ? step : wide
            for r in 0..<tall { memcpy(to + r * row, from + r * stride, wide) }
        }
        return b
    }
}
