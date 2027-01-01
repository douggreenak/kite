<p align="center"><img src="docs/images/kite-icon.png" width="110" alt="Kite app icon"> &nbsp; <img src="desktop/icons/splatter.png" width="110" alt="Splatter app icon"></p>
<h1 align="center">Kite and Splatter</h1>
<p align="center"><b>Kite</b> flies the DJI Mini 2 from your phone. Fly normally, as in DJI Fly, or use waypoints and mapping.<br><b>Splatter</b> turns the photos into a Gaussian splat, 3D model and map on your computer. It works with any other photos too.</p>
<p align="center"><b><a href="../../releases">Download</a></b> · <a href="docs/install.md">Install</a> · <a href="docs/user-guide.md">User guide</a> · <a href="docs/first-flight.md">First flight</a> · <a href="ROADMAP.md">Roadmap</a> · <a href="docs/handover.md">Handover</a></p>

> [!WARNING]
> **Kite has only flown a simulated drone.** Splatter is tested with real drone photos, but nobody has flown a real Mini 2 with Kite yet. Work through [the first-flight checklist](docs/first-flight.md) before trusting it with a mission.

![A 3D model built by Splatter, open in the viewer](docs/images/desktop-model.jpg)

## Download

| Device | File | Notes |
|---|---|---|
| Windows 10 or 11 | `Splatter-Windows.msi` | |
| Mac with an Apple chip | `Splatter-Mac-Apple-Silicon.dmg` | M1 or newer, macOS 15 or newer |
| Mac with an Intel chip | `Splatter-Mac-Intel.dmg` | macOS 13 or newer |
| Linux | `Splatter-Linux.deb` | Ubuntu 24.04, Debian 13, Mint 22 or newer |
| Android 8 or newer | `Kite-Android.apk` | Flies a real Mini 2 |
| Android 8 or newer | `Kite-Demo-Android.apk` | Simulated drone only |
| iPhone | None yet | [Build it with Xcode](docs/development.md#iphone) |

All files are on the [Releases page](../../releases). The [install guide](docs/install.md) covers the security warnings you will see. To fly a real drone, [connect it to Kite](docs/install.md#connect-your-drone). For iPhone, [build it with Xcode](docs/development.md#iphone).

## On your phone

![Normal flying: the camera view during a Rocket QuickShot, with STOP on the left](docs/images/android-normal.jpg)

| Plan a map or 3D model | Check before flying | Place waypoints | Fly |
|---|---|---|---|
| ![Drawing a square to map](docs/images/android-map-area.jpg) | ![Checks before launch](docs/images/android-checks.jpg) | ![Numbered waypoints](docs/images/android-waypoints.jpg) | ![Flight screen](docs/images/android-fly.jpg) |

The iPhone app has the same features:

| Plan a map or 3D model | Fly | Stopped with the Fn button |
|---|---|---|
| ![iPhone map planning](docs/images/iphone-map-area.jpg) | ![iPhone flight screen](docs/images/iphone-fly.jpg) | ![iPhone after stopping a mission](docs/images/iphone-stopped.jpg) |

- **Map or 3D model:** drag a square or trace a shape, and Kite works out the flight path. A map is one quick straight-down pass, about a third of the flying of a 3D model. Either can follow hills and split big areas across batteries
- **Waypoints:** set height, speed, camera angle, direction and actions for each point
- **Normal flying:** a full-screen camera view laid out like DJI Fly, with photo and video modes, manual exposure, zoom, QuickShots, hyperlapses, panoramas, a direction dial, spoken alerts, calibration, beginner mode, live streaming and find my drone. [Compare it with DJI Fly](docs/dji-fly.md)
- **Airspace:** FAA zones and height limits on the map, with a plain warning before you fly. United States only
- **Album:** play, save and delete what is on the drone, join a panorama into one picture, and trim or join videos
- **Safety:** checks before launch, one-tap STOP, the controller's Fn button stops the drone and holds position, and automatic stops for lost contact, weak GPS, low battery or strong wind

## On your computer

| Check your photos | See the results |
|---|---|
| ![Photo coverage map](docs/images/desktop-photos.jpg) | ![Finished aerial map](docs/images/desktop-results.jpg) |

- **Plan** on a big screen and send the plan to your phone
- **Import** photos from the memory card. Every copy is checked and the card is left unchanged
- **Find problems** such as blurry photos and missed ground, and plan a flight to fill the gaps
- **Make just a map**, quickly, or add the 3D model
- **Build** a 3D model, aerial map, height maps and point cloud on your own computer
- **Look around** the model or splat inside the app, and measure distances, heights and areas
- **Link several computers** into a fleet that shares the work, with live readings from each one
- **Join panoramas** from Kite or DJI Fly into one wide or 360° picture
- **Make Gaussian splats**, lifelike 3D scenes, from any DJI drone photos, including mapping flights

**Not only drones:** switch to Other photos mode to make a splat from a phone or any camera. A coloured label always shows which mode you are in.

| Two clear modes | A splat from 19 drone photos, at the quickest setting |
|---|---|
| ![DJI mode and Other photos mode](docs/images/desktop-modes.jpg) | ![A Gaussian splat in the viewer](docs/images/desktop-splat.jpg) |

**Everything is inside the app.** There is nothing else to install, no account, and photos never leave your computer. The background maps need the internet; building does not.

## What Kite cannot do

- **Update firmware or activate a new drone.** DJI does not let other apps do either, so keep DJI Fly for those
- **Unlock DJI's no-fly zones.** The drone still obeys them. Kite shows the FAA's airspace, not DJI's zones
- **Follow a moving subject.** The Mini 2 cannot do this in DJI Fly either
- **Calibrate the controller's sticks, or copy files over Wi-Fi.** DJI does not offer these to other apps
- **Add music, titles or effects to videos.** Use your phone's own editor

See the [roadmap](ROADMAP.md) and [issues](../../issues).

## More

- [Install guide](docs/install.md)
- [User guide](docs/user-guide.md)
- [First-flight checklist](docs/first-flight.md)
- [Building and changing the apps](docs/development.md)

The Mini 2 has no obstacle avoidance and cannot store a route, so your phone steers it for the whole mission. The pilot is always responsible for the flight.

Not affiliated with or endorsed by DJI. No licence has been chosen yet. Splats are made with [Brush](https://github.com/ArthurBrussee/brush). The 3D model shown was built from the [Brighton Beach sample photos](https://github.com/pierotofy/drone_dataset_brighton_beach).
