import XCTest

/// Drives the real screens in the simulator, flying the simulated drone.
final class FlightUITests: XCTestCase {
    let app = XCUIApplication()
    override func setUp() { continueAfterFailure = false; app.launch(); if !["test4", "test5", "test6", "test7", "test8", "test9"].contains(where: name.contains) { tap("Mapping and missions") } }
    private func shot(_ n: String) { let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = n; a.lifetime = .keepAlways; add(a) }
    private func tap(_ n: String, _ wait: Double = 10) { let b = app.buttons[n].firstMatch; XCTAssert(b.waitForExistence(timeout: wait), "no button \(n)"); b.tap() }
    private func text(_ part: String) -> XCUIElement { app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", part)).firstMatch }

    func test1ManualFlight() {
        app.tabBars.buttons["Fly"].tap(); XCTAssert(text("SIMULATOR").waitForExistence(timeout: 10)); shot("1-fly")
        tap("Take off"); tap("Take off now"); XCTAssert(app.buttons["STOP"].waitForExistence(timeout: 15)); XCTAssert(text("Normal").waitForExistence(timeout: 10)); shot("2-hovering")
        tap("Land"); tap("Land now"); XCTAssert(app.buttons["Take off"].waitForExistence(timeout: 20))
        app.tabBars.buttons["Flights"].tap(); XCTAssert(text("photos, simulator").waitForExistence(timeout: 10), "no details for the flight"); shot("3-flights"); app.tabBars.buttons["Settings"].tap(); sleep(1); shot("4-settings")
    }
    func test2MapAnArea() {
        app.tabBars.buttons["Plan"].tap(); tap("Make a map"); XCTAssert(text("Drag to draw").waitForExistence(timeout: 10)); sleep(5)
        let w = app.windows.firstMatch
        w.coordinate(withNormalizedOffset: .init(dx: 0.3, dy: 0.15)).press(forDuration: 0.1, thenDragTo: w.coordinate(withNormalizedOffset: .init(dx: 0.65, dy: 0.32)))
        XCTAssert(text("photos").waitForExistence(timeout: 8)); XCTAssert(text("As a 3D model").waitForExistence(timeout: 5)); shot("5-map"); tap("3D model"); XCTAssert(text("3D terrain").waitForExistence(timeout: 5)); shot("5-area")
        tap("fly-mission"); XCTAssert(app.buttons["Take off and start"].waitForExistence(timeout: 8)); shot("6-launch")
        tap("Take off and start"); XCTAssert(text("% done").waitForExistence(timeout: 25)); sleep(25); shot("7-mission")
        tap("Fn"); XCTAssert(app.buttons["Carry on"].waitForExistence(timeout: 5)); shot("8-stopped-by-fn")
        tap("Carry on"); XCTAssert(app.buttons["Carry on"].waitForNonExistence(timeout: 10)); tap("STOP"); XCTAssert(app.buttons["Carry on"].waitForExistence(timeout: 5))
    }
    func test3Waypoints() {
        app.tabBars.buttons["Plan"].tap(); tap("Waypoint route"); sleep(4)
        let w = app.windows.firstMatch
        for (x, y) in [(0.3, 0.15), (0.6, 0.2), (0.5, 0.38)] { w.coordinate(withNormalizedOffset: .init(dx: x, dy: y)).tap(); sleep(1) }
        XCTAssert(text("3").waitForExistence(timeout: 5)); shot("9-waypoints")
    }
    /// Normal flying: photos, video, a panorama stopped by Fn, settings, then the album.
    func test4NormalFlying() {
        shot("20-home"); tap("Normal flying"); XCTAssert(text("SIMULATOR").waitForExistence(timeout: 10)); shot("21-normal")
        tap("Take off"); tap("Take off now"); XCTAssert(app.buttons["Land"].waitForExistence(timeout: 15)); XCTAssert(text("Normal").waitForExistence(timeout: 10)); XCTAssert(app.buttons["STOP"].waitForNonExistence(timeout: 8)) // stays for two seconds after takeoff
        tap("Take photo"); XCTAssert(text("Photo taken").waitForExistence(timeout: 5)); shot("22-photo")
        tap("Photo"); shot("23-modes"); tap("Video"); tap("Done"); tap("Record video"); sleep(3); tap("Stop"); XCTAssert(app.buttons["Record video"].waitForExistence(timeout: 5))
        tap("Up"); sleep(5); tap("Video"); tap("Pano"); XCTAssert(app.buttons["Start wide panorama"].waitForExistence(timeout: 5)); shot("24-panorama"); tap("Start wide panorama")
        XCTAssert(app.buttons["STOP"].waitForExistence(timeout: 15)); XCTAssert(text(" of 9").waitForExistence(timeout: 10)); sleep(8); shot("25-panorama-flying"); tap("Fn"); XCTAssert(app.buttons["STOP"].waitForNonExistence(timeout: 8))
        tap("Pano"); tap("QuickShots"); XCTAssert(text("Needs clear air").waitForExistence(timeout: 5)); shot("26-quickshots"); tap("Done")
        tap("Flight settings"); XCTAssert(text("Airspace here").waitForExistence(timeout: 5) || text("AIRSPACE HERE").exists); scrollTo(text("Maximum height")); shot("27-safety"); tap("Camera"); sleep(1); shot("28-camera"); tap("Control"); sleep(1); shot("29-control"); tap("About"); XCTAssert(text("Simulated Mini 2").waitForExistence(timeout: 5)); tap("Done")
        tap("Land"); tap("Land now"); XCTAssert(app.buttons["Take off"].waitForExistence(timeout: 40)); tap("Album"); XCTAssert(app.buttons["DJI_0001.JPG"].waitForExistence(timeout: 8)); sleep(1); let screen = app.windows.firstMatch.frame; XCTAssert(screen.height > screen.width, "still sideways"); shot("30-album")
        tap("Back"); tap("Back"); tap("Find my drone"); XCTAssert(text("Last seen").waitForExistence(timeout: 5)); sleep(3); shot("31-find")
    }
    /// iOS asks once before an app may add to Photos.
    /// A slow machine can miss a tap, so this checks that the switch moved.
    private func turnOn(_ s: XCUIElement) { scrollTo(s); for _ in 0..<3 where s.value as? String != "1" { s.switches.firstMatch.tap(); sleep(2); if XCUIApplication(bundleIdentifier: "com.apple.springboard").buttons["Allow"].exists { return } }; XCTAssertEqual(s.value as? String, "1", "the switch stayed off") }
    private func allowPhotos() { let b = XCUIApplication(bundleIdentifier: "com.apple.springboard").buttons["Allow"].firstMatch; if b.waitForExistence(timeout: 6) { b.tap() } }
    /// The list on screen.
    private var list: XCUIElement { let l = app.collectionViews.allElementsBoundByIndex.last { $0.isHittable }; return l ?? app }
    /// Whether drags must be given in upright coordinates. Not known until one has moved a list.
    private var upright: Bool?
    /// Drags the list along its empty left margin, where there are no controls to change by accident.
    /// `swipeUp` misses when the screen is sideways: XCTest turns its direction but not its starting point, so this checks that the list moved.
    private func dragUp() {
        let l = list, f = l.frame, x = f.minX + f.width * 0.05, low = f.minY + f.height * 0.8, high = f.minY + f.height * 0.42
        let place = { let c = l.cells.firstMatch; return c.exists ? c.label + "\(c.frame)" : "" }, before = place()
        for turned in upright.map({ [$0] }) ?? [false, true] {
            let height = app.windows.firstMatch.frame.height, zero = app.coordinate(withNormalizedOffset: .zero)
            let at = { (y: CGFloat) in zero.withOffset(turned ? CGVector(dx: height - y, dy: x) : CGVector(dx: x, dy: y)) }
            at(low).press(forDuration: 0.05, thenDragTo: at(high), withVelocity: .slow, thenHoldForDuration: 0.1)
            if place() != before { upright = turned; return }
        }
    }
    /// Whether the middle of something is on screen and below the title bar. `isHittable` stops the test for some things that are scrolled away.
    private func seen(_ e: XCUIElement) -> Bool {
        guard e.exists else { return false }
        let f = e.frame, screen = app.windows.firstMatch.frame, bar = app.navigationBars.firstMatch
        return f.width > 0 && f.height > 0 && f.midX > screen.minX && f.midX < screen.maxX && f.midY > (bar.exists ? bar.frame.maxY : screen.minY) && f.midY < screen.maxY - 12
    }
    private func scrollTo(_ e: XCUIElement) { for _ in 0..<12 where !seen(e) { dragUp() }; XCTAssert(e.waitForExistence(timeout: 3), "not found: \(e)") }

    /// Airspace, the histogram, then a live stream that keeps going while filming.
    func test9LiveStream() {
        tap("Normal flying"); XCTAssert(text("SIMULATOR").waitForExistence(timeout: 10)); tap("Flight settings"); XCTAssert(text("Airspace here").waitForExistence(timeout: 5) || text("AIRSPACE HERE").exists); XCTAssert(text("Controlled airspace at").waitForExistence(timeout: 60), "no airspace"); shot("32-airspace")
        tap("Camera"); let bars = app.switches["Histogram"].firstMatch; turnOn(bars); sleep(1)
        tap("Signal"); let live = app.buttons["Live stream…"].firstMatch; scrollTo(live); live.tap(); let a = app.secureTextFields.firstMatch; XCTAssert(a.waitForExistence(timeout: 5)); a.tap(); a.typeText("rtmp://127.0.0.1/live/test"); shot("34-live-question"); tap("Go live"); XCTAssert(app.buttons["Stop live stream"].waitForExistence(timeout: 10)); tap("Done")
        XCTAssert(text("LIVE").waitForExistence(timeout: 40), "not streaming")
        tap("Take off"); tap("Take off now"); XCTAssert(app.buttons["Land"].waitForExistence(timeout: 15)); XCTAssert(app.buttons["STOP"].waitForNonExistence(timeout: 12)); for _ in 0..<3 { tap("Up"); sleep(3) }; shot("35-live-histogram")
        tap("Photo"); tap("Video"); tap("Done"); tap("Record video"); sleep(9); tap("Stop"); XCTAssert(app.buttons["Record video"].waitForExistence(timeout: 5)); XCTAssert(text("LIVE").exists, "the stream stopped")
        tap("Flight settings"); tap("Signal"); let stop = app.buttons["Stop live stream"].firstMatch; scrollTo(stop); stop.tap(); tap("Done")
    }
    /// A saved copy of the live picture, a whole panorama joined into one, then trimming a video.
    func test5PanoramaAndVideo() {
        tap("Normal flying"); XCTAssert(text("SIMULATOR").waitForExistence(timeout: 10)); tap("Flight settings")
        tap("Camera"); let keep = app.switches["Save the live picture while recording"].firstMatch; turnOn(keep); allowPhotos(); sleep(1); shot("33-camera-options"); tap("Done")
        tap("Take off"); tap("Take off now"); XCTAssert(app.buttons["Land"].waitForExistence(timeout: 15)); XCTAssert(app.buttons["STOP"].waitForNonExistence(timeout: 12)); for _ in 0..<3 { tap("Up"); sleep(3) }
        tap("Photo"); tap("Video"); tap("Done"); tap("Record video"); sleep(9); tap("Stop"); XCTAssert(app.buttons["Record video"].waitForExistence(timeout: 5))
        tap("Video"); tap("Pano"); tap("Start wide panorama"); XCTAssert(app.buttons["STOP"].waitForExistence(timeout: 15)); XCTAssert(app.buttons["STOP"].waitForNonExistence(timeout: 180))
        tap("Land"); tap("Land now"); XCTAssert(app.buttons["Take off"].waitForExistence(timeout: 60)); tap("Album"); XCTAssert(text("Your last panorama, 9 photos").waitForExistence(timeout: 15)); sleep(1); shot("36-album-panorama")
        tap("Join into one picture"); XCTAssert(text("Your panorama is saved").waitForExistence(timeout: 180)); shot("37-panorama-joined")
        tap("Edit videos"); tap("Choose videos"); let v = app.images.matching(NSPredicate(format: "label CONTAINS[c] 'video'")).firstMatch; XCTAssert(v.waitForExistence(timeout: 20)); sleep(2); shot("38-choose-video")
        // Apple's picker belongs to another app, so its pictures can only be touched by place. Its button has had two names.
        v.coordinate(withNormalizedOffset: .init(dx: 0.5, dy: 0.5)).tap(); sleep(1); let add = app.navigationBars["Videos"].buttons.matching(NSPredicate(format: "label IN {'Add', 'Done'}")).firstMatch; XCTAssert(add.waitForExistence(timeout: 5)); add.tap()
        let from = app.sliders["Start"]; XCTAssert(from.waitForExistence(timeout: 20)); sleep(2); from.adjust(toNormalizedSliderPosition: 0.4); sleep(1); shot("39-trim"); tap("Save"); XCTAssert(text("Your new video is in Photos").waitForExistence(timeout: 30)); shot("40-trimmed")
    }
    /// Every mode's panel, the full camera bar, then a hyperlapse made into a video.
    func test8ModesAndHyperlapse() {
        let has = { (start: String) in self.app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", start)).firstMatch }
        let open = { (start: String) in let b = has(start); XCTAssert(b.waitForExistence(timeout: 5), start); b.tap() }
        tap("Normal flying"); XCTAssert(text("SIMULATOR").waitForExistence(timeout: 10)); tap("Take off"); tap("Take off now"); XCTAssert(app.buttons["Land"].waitForExistence(timeout: 15)); XCTAssert(app.buttons["STOP"].waitForNonExistence(timeout: 12)); for _ in 0..<2 { tap("Up"); sleep(3) }
        open("AUTO, change"); open("White balance,"); sleep(1); shot("50-white-balance"); tap("Close White balance"); open("Exposure,"); tap("Manual"); open("ISO,"); tap("200"); XCTAssert(app.buttons["ISO, 200"].waitForExistence(timeout: 5)); shot("51-manual"); open("Exposure,"); tap("Auto"); open("PRO, change")
        tap("Photo"); tap("AEB"); sleep(1); shot("52-photo-modes"); tap("Timed"); XCTAssert(text("A photo every").waitForExistence(timeout: 5)); shot("53-timed"); tap("Pano"); tap("Vertical"); XCTAssert(app.buttons["Start vertical panorama"].waitForExistence(timeout: 5)); shot("54-pano")
        tap("QuickShots"); tap("Helix"); sleep(1); shot("55-quickshots"); tap("Hyperlapse"); tap("Circle"); sleep(1); shot("56-hyperlapse"); tap("Still"); tap("3 s"); tap("Start still hyperlapse"); XCTAssert(app.buttons["STOP"].waitForExistence(timeout: 15)); XCTAssert(text(" of 75").waitForExistence(timeout: 20)); shot("57-hyperlapse-flying"); XCTAssert(app.buttons["STOP"].waitForNonExistence(timeout: 300))
        tap("Land"); tap("Land now"); XCTAssert(app.buttons["Take off"].waitForExistence(timeout: 60)); tap("Album"); XCTAssert(text("Your last hyperlapse, 75 photos").waitForExistence(timeout: 20)); shot("58-album-hyperlapse"); tap("Make video"); allowPhotos(); XCTAssert(text("Your hyperlapse is saved").waitForExistence(timeout: 180)); shot("59-hyperlapse-saved")
    }

    /// How much work the flying screen makes for the phone while the drone hovers. Written down, not judged, because test machines differ.
    func test6Effort() {
        tap("Normal flying"); tap("Take off"); tap("Take off now"); XCTAssert(app.buttons["Land"].waitForExistence(timeout: 15)); XCTAssert(app.buttons["STOP"].waitForNonExistence(timeout: 12))
        let o = XCTMeasureOptions(); o.iterationCount = 3
        measure(metrics: [XCTCPUMetric(application: app)], options: o) { sleep(6) }
    }
    /// The guide, dial, drone status, brightness lock, large map and a flight played back.
    func test7DialAndStatus() {
        tap("How to fly"); XCTAssert(text("Before you go").waitForExistence(timeout: 5)); shot("50-guide"); tap("Back")
        tap("Normal flying"); tap("Take off"); tap("Take off now"); XCTAssert(app.buttons["Land"].waitForExistence(timeout: 15)); XCTAssert(app.buttons["STOP"].waitForNonExistence(timeout: 12)); tap("Up"); sleep(3)
        tap("Show the dial"); let dial = app.otherElements.matching(NSPredicate(format: "label BEGINSWITH 'Direction dial'")).firstMatch; XCTAssert(dial.waitForExistence(timeout: 5)); sleep(1); shot("51-dial"); tap("Hide this"); shot("52-hidden"); tap("Show the map")
        text("SIMULATOR").tap(); XCTAssert(text("Needed to get home").waitForExistence(timeout: 5)); shot("53-status"); scrollTo(text("Compass and motion sensors")); tap("Done")
        tap("Lock brightness"); tap("Unlock brightness"); XCTAssert(app.buttons["Lock brightness"].waitForExistence(timeout: 5))
        let w = app.windows.firstMatch; w.coordinate(withNormalizedOffset: .init(dx: 0.45, dy: 0.5)).press(forDuration: 1.2); XCTAssert(app.buttons["Unlock brightness"].waitForExistence(timeout: 5), "holding did not lock"); shot("54-held-to-lock"); tap("Unlock brightness")
        tap("Swap map and camera"); tap("Street map"); sleep(3); shot("55-map"); tap("Satellite"); tap("Swap map and camera"); XCTAssert(app.buttons["Satellite"].waitForNonExistence(timeout: 5))
        tap("Land"); tap("Land now"); XCTAssert(app.buttons["Take off"].waitForExistence(timeout: 60)); sleep(4); tap("Back"); tap("Flight records"); let row = text("photos, simulator"); XCTAssert(row.waitForExistence(timeout: 10)); row.tap(); let m = app.sliders["Moment of the flight"]; XCTAssert(m.waitForExistence(timeout: 10)); m.adjust(toNormalizedSliderPosition: 0.6); sleep(3); shot("56-replay")
    }
}
