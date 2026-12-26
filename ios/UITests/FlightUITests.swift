import XCTest

/// Drives the real screens in the simulator, flying the simulated drone.
final class FlightUITests: XCTestCase {
    let app = XCUIApplication()
    override func setUp() { continueAfterFailure = false; app.launch(); if !name.contains("test4") { tap("Mapping and missions") } }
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
        app.tabBars.buttons["Plan"].tap(); tap("Map an area"); XCTAssert(text("Drag to draw").waitForExistence(timeout: 10)); sleep(5)
        let w = app.windows.firstMatch
        w.coordinate(withNormalizedOffset: .init(dx: 0.3, dy: 0.15)).press(forDuration: 0.1, thenDragTo: w.coordinate(withNormalizedOffset: .init(dx: 0.65, dy: 0.32)))
        XCTAssert(text("photos").waitForExistence(timeout: 8)); shot("5-area")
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
        tap("Up"); sleep(5); tap("Video"); tap("Panorama"); XCTAssert(app.buttons["Start wide panorama"].waitForExistence(timeout: 5)); shot("24-panorama"); app.swipeUp(); tap("Start wide panorama")
        XCTAssert(app.buttons["STOP"].waitForExistence(timeout: 15)); XCTAssert(text(" of 9").waitForExistence(timeout: 10)); sleep(8); shot("25-panorama-flying"); tap("Fn"); XCTAssert(app.buttons["STOP"].waitForNonExistence(timeout: 8))
        tap("Panorama"); tap("QuickShots"); XCTAssert(text("Needs clear air").waitForExistence(timeout: 5)); shot("26-quickshots"); tap("Done")
        tap("Flight settings"); XCTAssert(text("Maximum height").waitForExistence(timeout: 5)); shot("27-safety"); tap("Camera"); sleep(1); shot("28-camera"); tap("Control"); sleep(1); shot("29-control"); tap("About"); XCTAssert(text("Simulated Mini 2").waitForExistence(timeout: 5)); tap("Done")
        tap("Land"); tap("Land now"); XCTAssert(app.buttons["Take off"].waitForExistence(timeout: 40)); tap("Album"); XCTAssert(app.buttons["DJI_0001.JPG"].waitForExistence(timeout: 8)); sleep(1); let screen = app.windows.firstMatch.frame; XCTAssert(screen.height > screen.width, "still sideways"); shot("30-album")
        tap("Back"); tap("Back"); tap("Find my drone"); XCTAssert(text("Last seen").waitForExistence(timeout: 5)); sleep(3); shot("31-find")
    }
}
