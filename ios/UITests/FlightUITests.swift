import XCTest

/// Drives the real screens in the simulator, flying the simulated drone.
final class FlightUITests: XCTestCase {
    let app = XCUIApplication()
    override func setUp() { continueAfterFailure = false; app.launch() }
    private func shot(_ n: String) { let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = n; a.lifetime = .keepAlways; add(a) }
    private func tap(_ n: String, _ wait: Double = 10) { let b = app.buttons[n].firstMatch; XCTAssert(b.waitForExistence(timeout: wait), "no button \(n)"); b.tap() }
    private func text(_ part: String) -> XCUIElement { app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", part)).firstMatch }

    func test1ManualFlight() {
        XCTAssert(text("SIMULATOR").waitForExistence(timeout: 10)); shot("1-fly")
        tap("Take off"); tap("Take off now"); XCTAssert(app.buttons["STOP"].waitForExistence(timeout: 15)); XCTAssert(text("Normal").waitForExistence(timeout: 10)); shot("2-hovering")
        tap("Land"); tap("Land now"); XCTAssert(app.buttons["Take off"].waitForExistence(timeout: 20))
        app.tabBars.buttons["Flights"].tap(); sleep(5); shot("3-flights"); app.tabBars.buttons["Settings"].tap(); sleep(1); shot("4-settings")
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
}
