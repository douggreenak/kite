# Roadmap

Status: version 1.0. Everything below is built except what needs a real Mini 2 or what DJI does not let other apps do. Nothing has flown on a real drone yet, so every M0 hardware test and both field tests are still open.

The goal is Kite, an app for Android and iPhone that replaces DJI Fly for the DJI Mini 2, adds waypoints and 3D terrain mapping, and hands photos to a desktop companion that builds the 3D model.

## What shapes this plan

**1. The Mini 2 cannot store and fly a waypoint mission itself.** DJI support says it "does not support waypoint missions" and can only be automated with virtual stick, where the app sends continuous steering commands ([DJI's answer](https://github.com/dji-sdk/Mobile-SDK-Android/issues/1282)). Waypoints and mapping are still possible, but the phone must stay connected for the whole flight. If the link drops, the mission stops and the aircraft's fail-safe takes over.

**2. The SDK is at the end of its life.** The Mini 2 needs DJI Mobile SDK V4. The last Android release was [4.18 in October 2024](https://github.com/dji-sdk/Mobile-SDK-Android/releases), and DJI says V4 ["will no longer receive iterative updates"](https://github.com/dji-sdk/Mobile-SDK-Android/issues/1343). The [current V5 SDK](https://developer.dji.com/mobile-sdk/) does not list the Mini 2. Expect to install the app directly, since Google Play is probably not an option.

**3. A complete replacement may have a few exceptions.** First activation, firmware updates and geo-zone unlocking may still need DJI's software. QuickShots and panoramas may have to be rebuilt. The parity table below tracks this.

**4. The aircraft has no obstacle avoidance.** It only senses downward. Automated flights depend on good planning and a pilot watching, ready to take over.

M0 tests these points on a real aircraft before anything is built on them.

## Proposed design

These are recommendations until the decision issues in M0 are closed.

| Part | Proposal | Why |
|---|---|---|
| Android app | Kotlin, DJI SDK 4.18 | Builds on Linux |
| iPhone app | Swift, DJI SDK 4.16.2 | Needs a Mac, so GitHub builds it |
| Shared planner | Kotlin module used by both phones, and later the desktop | Flight path maths is written and tested once |
| Companion | Desktop app for Mac, Windows and Linux | Same language as the planner |
| 3D processing | OpenDroneMap, run through NodeODM | Mature and open source, so no photogrammetry engine to write |
| Phone to computer | Storage card for photos, local network for missions | No cloud account needed |

## How "draw a square" will work

1. Drag a square on the map and choose a map or a 3D model of terrain or structures.
2. The planner looks up ground elevation and picks height, speed, overlap and line direction.
3. For Terrain 3D it plans a straight-down grid, a crossing grid and angled passes. The angles reduce the dome-shaped warping that straight-down photos can cause, and they capture slopes.
4. It shows the route, photo count, flight time and number of batteries, and checks clearance.
5. The app flies it, tracks missing photos and resumes after battery swaps.
6. The companion imports the card, checks coverage and builds the model.

Rough numbers for a simple grid at 60 m, calculated from published camera specs and not yet flown:

| Item | Estimate |
|---|---|
| Ground detail | about 2.1 cm per pixel |
| Photo footprint | about 85 x 64 m |
| Photo spacing at 80% front overlap | about 13 m |
| Line spacing at 70% side overlap | about 25 m |
| Top speed at one JPEG every 2 s | about 6 m/s |
| Area per battery | about 8 to 10 hectares, and far less for Terrain 3D |

## DJI Fly parity

This is the plan from before Kite was built. For what Kite does now, see [Kite and DJI Fly, feature by feature](docs/dji-fly.md).

"In SDK" means the SDK 4.18 package contains a matching function. It does **not** mean the Mini 2 accepts it. Issue [#7](../../issues/7) tests each one.

| DJI Fly feature | Starting point | Issue |
|---|---|---|
| Live view and flight data | In SDK | [#14](../../issues/14), [#15](../../issues/15) |
| Takeoff, landing, return to home | In SDK | [#17](../../issues/17) |
| Height, distance and signal-loss settings | In SDK | [#18](../../issues/18) |
| Compass, IMU, gimbal and controller calibration | In SDK | [#19](../../issues/19) |
| Photo, video and manual exposure | In SDK | [#22](../../issues/22), [#23](../../issues/23), [#24](../../issues/24) |
| Media playback and download | In SDK | [#26](../../issues/26) |
| Transmission channel settings | In SDK | [#58](../../issues/58) |
| Live streaming | In SDK | [#60](../../issues/60) |
| QuickShots | Mode names in SDK; may need rebuilding | [#54](../../issues/54) |
| Panorama | Mode names in SDK; [reported unsupported at 4.16](https://dronedj.com/2022/01/03/dji-sdk-mini-2-se-air-2s/) | [#55](../../issues/55) |
| Geo zones and unlocking | [Reported unsupported at 4.16](https://dronedj.com/2022/01/03/dji-sdk-mini-2-se-air-2s/) | [#56](../../issues/56) |
| Firmware update | In SDK; high risk | [#57](../../issues/57) |
| First activation of a new aircraft | Probably needs DJI Fly | [#57](../../issues/57) |
| Find my drone, flight logs, tutorials | Built by this project | [#59](../../issues/59), [#21](../../issues/21), [#64](../../issues/64) |
| Editor and sharing | Built by this project, low priority | [#63](../../issues/63) |

## Milestones

Each milestone ends in something usable. M5 can run alongside M3 and M4, because it only needs photos.

### M0: Prove it works

Test the risky assumptions on a real Mini 2 and settle the big decisions. Nothing after this starts until the go/no-go issue is closed.

- [#1](../../issues/1) Register a DJI app key and activate SDK V4 on a phone
- [#2](../../issues/2) Confirm the Mini 2 connects and streams video through SDK V4
- [#3](../../issues/3) Measure virtual stick control on the Mini 2
- [#4](../../issues/4) Find out what the aircraft does when the app or link fails mid-mission
- [#5](../../issues/5) Measure photo capture timing and geotags through the SDK
- [#6](../../issues/6) Process one hand-flown photo set end to end
- [#7](../../issues/7) Test every DJI Fly feature against the SDK on a real Mini 2
- [#8](../../issues/8) Decide the phone platform
- [#9](../../issues/9) Decide the tech stack and repo layout
- [#10](../../issues/10) Choose a licence for the project
- [#11](../../issues/11) Go/no-go review

### M1: Safe manual flight

Connect, see the live view, read telemetry, take off, fly, return home and land without DJI Fly.

- [#12](../../issues/12) Set up the project, automated builds and tests
- [#13](../../issues/13) Connection and setup flow
- [#14](../../issues/14) Live camera view
- [#15](../../issues/15) Flight information display
- [#16](../../issues/16) Map with aircraft, pilot and home point
- [#17](../../issues/17) Takeoff, landing, return to home and emergency stop
- [#18](../../issues/18) Preflight checks and flight limits
- [#19](../../issues/19) Compass, IMU, gimbal and controller calibration
- [#20](../../issues/20) Simulated aircraft for testing
- [#21](../../issues/21) Flight logs

### M2: Camera and media

Full photo and video control, plus browsing and downloading media.

- [#22](../../issues/22) Photo modes and settings
- [#23](../../issues/23) Video recording and settings
- [#24](../../issues/24) Exposure, white balance and histogram
- [#25](../../issues/25) Gimbal control
- [#26](../../issues/26) Media gallery and download
- [#27](../../issues/27) Local recording of the live view

### M3: Waypoints

Plan and fly waypoint missions, with the phone steering the aircraft.

- [#28](../../issues/28) Mission file format
- [#29](../../issues/29) Waypoint flight engine
- [#30](../../issues/30) Pilot override and mission fail-safes
- [#31](../../issues/31) Waypoint editor
- [#32](../../issues/32) Mission checks before launch
- [#33](../../issues/33) Resume a mission after a battery swap
- [#34](../../issues/34) Waypoint field test
- [#35](../../issues/35) Terrain elevation data

### M4: Mapping

Draw a square and fly a capture pattern built for 3D terrain models.

- [#36](../../issues/36) Draw a mapping area
- [#37](../../issues/37) Mini 2 camera model and image detail calculator
- [#38](../../issues/38) Grid flight path generator
- [#39](../../issues/39) 3D terrain capture pattern
- [#40](../../issues/40) Terrain following
- [#41](../../issues/41) Split large areas across batteries
- [#42](../../issues/42) Mapping flight mode
- [#43](../../issues/43) Ground control points and accuracy
- [#44](../../issues/44) Mapping field test

### M5: Desktop companion

Turn a finished flight into a 3D model, orthophoto and elevation model on a computer.

- [#45](../../issues/45) Processing engine integration
- [#46](../../issues/46) Import a flight
- [#47](../../issues/47) Photo quality and coverage check
- [#48](../../issues/48) Processing presets matched to the computer
- [#49](../../issues/49) Mini 2 lens and rolling shutter calibration
- [#50](../../issues/50) 3D model and map viewer
- [#51](../../issues/51) Export results
- [#52](../../issues/52) Phone and companion sync
- [#53](../../issues/53) Plan missions on the computer

### M6: DJI Fly parity

Close the remaining gaps so DJI Fly is not needed day to day.

- [#54](../../issues/54) QuickShots
- [#55](../../issues/55) Panoramas
- [#56](../../issues/56) Airspace and geo-zone information
- [#57](../../issues/57) Firmware and first activation
- [#58](../../issues/58) Transmission settings
- [#59](../../issues/59) Find my drone
- [#60](../../issues/60) Live streaming
- [#61](../../issues/61) Flight modes, tuning and controller buttons
- [#62](../../issues/62) Battery and maintenance information
- [#63](../../issues/63) Editing and sharing
- [#64](../../issues/64) Beginner mode, tutorials and accessibility

### M7: Release

Hardening, field testing, documentation and distribution.

- [#65](../../issues/65) Decide how the app is distributed
- [#66](../../issues/66) Legal and safety guide
- [#67](../../issues/67) Security and privacy review
- [#68](../../issues/68) Beta test programme
- [#69](../../issues/69) User and developer guides
- [#70](../../issues/70) Version 1.0 release

## Main risks

| Risk | Effect | Response |
|---|---|---|
| DJI stops activating V4 apps | Project cannot work | Test first ([#1](../../issues/1)); a newer aircraft with SDK V5 is the fallback |
| Virtual stick is too imprecise | Poor overlap and weak models | Measure first ([#3](../../issues/3)); fly slower with more overlap |
| Link loss during a mission | Mission stops mid-flight | Fail-safes, clearance checks and resume ([#4](../../issues/4), [#30](../../issues/30), [#33](../../issues/33)) |
| New Android versions break the SDK | App stops working on new phones | Keep a known-good phone for flying ([#8](../../issues/8), [#65](../../issues/65)) |
| Computer runs out of memory | Processing fails on larger areas | Presets, splitting or a second computer ([#48](../../issues/48)) |
| No Mini 2 shutter profile in OpenDroneMap | Less accurate models | Measure and contribute one ([#49](../../issues/49)) |

## Not planned

- Bypassing geo zones, height limits or radio limits
- Automated flight out of the pilot's sight
- Other aircraft in version 1
- Certified survey results

## Sources

- [DJI support: Mini 2 is virtual stick only](https://github.com/dji-sdk/Mobile-SDK-Android/issues/1282)
- [DJI support: no further V4 updates](https://github.com/dji-sdk/Mobile-SDK-Android/issues/1343)
- [DJI Mobile SDK V4 for Android](https://github.com/dji-sdk/Mobile-SDK-Android) and [iOS](https://github.com/dji-sdk/Mobile-SDK-iOS)
- [DJI Mobile SDK V5 supported products](https://developer.dji.com/mobile-sdk/)
- [DroneDJ on SDK 4.16 and the Mini 2](https://dronedj.com/2022/01/03/dji-sdk-mini-2-se-air-2s/)
- [DJI Mini 2 support page and specs](https://www.dji.com/support/product/mini-2)
- [OpenDroneMap installation and hardware needs](https://docs.opendronemap.org/installation/)
- [OpenDroneMap rolling shutter table](https://github.com/OpenDroneMap/ODM/blob/master/opendm/rollingshutter.py)
- [FAA recreational flyer rules](https://www.faa.gov/uas/recreational_flyers)
