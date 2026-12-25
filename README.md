# <img src="ios/App/Assets.xcassets/AppIcon.appiconset/icon.png" width="44" alt=""> Kite

Fly the DJI Mini 2 from Android or iPhone, with waypoints and 3D terrain mapping, then turn the photos into a 3D model on a Mac or PC.

> **Early build. It has only flown a simulated drone.** Nobody has flown a real Mini 2 with it yet. Work through [the first-flight checklist](docs/first-flight.md) before trusting it with a mission.

## What works in the simulator

- **Fly:** takeoff, landing, return home, one-tap stop, photo, video, camera tilt, flight information and a live map
- **Map an area:** drag a square or trace a shape, choose a goal, and get a flight path. Flat, 3D terrain and 3D structure patterns, terrain following, and splitting across batteries
- **Waypoints:** height, speed, camera angle, heading and actions for each point
- **Safety:** checks before launch, and automatic stops for lost contact, weak GPS, low battery, strong wind or flying the wrong way. Moving a control stick takes over
- **Flight log:** each flight saved on the phone, with CSV and GPX export

## The Mac and PC app

- **Plan:** draw a square or trace a shape on satellite pictures, then save the plan for your phone
- **Import:** copies photos from the drone's card, checks every copy, and leaves the card unchanged
- **Check:** flags blurry, dark and bright photos, shows which ground was covered, and plans a flight to fill gaps
- **Build:** makes a 3D model, aerial map, height maps and point cloud with [OpenDroneMap](https://opendronemap.org)
- **View:** turn the model in your browser, and measure distances, heights and areas

Building models needs [Docker Desktop](https://www.docker.com/products/docker-desktop/) on the same computer, or the address of another computer running NodeODM. As a guide, allow 16 GB of memory for about 250 photos.

The installers are not signed yet, so Mac and Windows warn the first time you open the app.

Not built yet: media gallery, manual exposure, calibration, QuickShots, panoramas and firmware updates. See the [roadmap](ROADMAP.md) and [issues](../../issues).

## Two versions of each app

| Version | Drone | Needs a DJI key |
|---|---|---|
| **Kite Demo** | Simulated only | No |
| **Kite** | Real Mini 2, or simulated | Yes |

## Setting up the real version

1. Sign in at [developer.dji.com](https://developer.dji.com) and create two Mobile SDK apps, one for Android and one for iOS. Use `com.bethelfairbanks.kite` as the package name and bundle ID.
2. Android: add `djiKey=YOUR_KEY` to `local.properties`.
3. iPhone: create `ios/Secrets.xcconfig` containing `DJI_APP_KEY = YOUR_KEY`.

Git ignores both files. Never commit a key.

## Building

Android needs JDK 17 and the Android SDK:

```
./gradlew :android:assembleDemoDebug    # simulated drone
./gradlew :android:assembleDjiDebug     # real drone
./gradlew :core:jvmTest                 # planner and flight tests
```

The computer app needs only JDK 17. Each system builds its own installer:

```
export KITE_DESKTOP_ONLY=1             # skips the Android SDK
./gradlew :desktop:run                  # start it
./gradlew :desktop:packageDmg           # Mac
./gradlew :desktop:packageMsi           # Windows
./gradlew :desktop:packageDeb           # Linux
```

iPhone needs a Mac with Xcode, JDK 17, XcodeGen and CocoaPods:

```
cd ios && xcodegen generate && pod install && open Kite.xcworkspace
```

## How it fits together

- `core/`: shared Kotlin code for planning, the mission engine, safety checks and the simulated drone
- `android/`: Android screens and DJI connection
- `ios/`: iPhone screens and DJI connection
- `desktop/`: Mac, Windows and Linux app

The Mini 2 cannot store a route, so the phone steers it throughout a mission and must stay connected. It has no obstacle avoidance. The pilot is always responsible for the flight.

Not affiliated with or endorsed by DJI. No licence has been chosen yet.
