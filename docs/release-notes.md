**New in 1.3.0**

- **Splatter updates itself.** It tells you when there is a new version, shows what is new, then downloads and installs it. Install this version by hand: later ones arrive inside Splatter
- **Splats from photos of plain things,** such as a white bed sheet, no longer stop with "The photos could not be matched"
- Kite has not changed since 1.2.1

**New in 1.2.1**

- **No DJI key to set up.** Kite for Android now has one built in. You can still use your own in Settings
- **Kite installs beside the old one.** Its internal name changed, so Android treats it as a new app. Flights, plans and settings do not move across. Delete the old Kite once you no longer need them

**New in 1.2**

**Kite**

- **Camera modes laid out like DJI Fly:** Photo, Video, QuickShots, Hyperlapse and Pano slide in beside the picture, each with its own choices
- **Every camera setting in one bar.** Tap one and pick a value while you watch the picture
- **Hyperlapse:** still, circle, forward or rise. Kite takes the photos and makes a steady video
- **Vertical panorama**
- **Small iPhones:** the photo count and flight time stay in view while you plan, and the camera settings no longer cover other buttons
- The iPhone's flying screen now shows the camera angle too
- The iPhone asks to save to Photos before it starts joining a panorama or making a video, not after

**Splatter**

- **Fleet:** link several computers and they share the work. The main computer shows how hard each one is working, and helpers show it too. [How to set it up](https://github.com/douggreenak/kite/blob/main/docs/user-guide.md#share-the-work-between-computers)
- **3D models and splats now open inside Splatter,** not in a web browser
- Menus and keyboard shortcuts
- The computer stays awake while it is working
- Fixed: finding details in photos could run out of memory on computers with many processor cores and little memory

**You can now fly a real drone with the download.** Install `Kite-Android.apk` and plug in your controller. [How to set it up](https://github.com/douggreenak/kite/blob/main/docs/install.md#connect-your-drone).

> **Nobody has flown a real drone with Kite yet.** It has been tested with a simulated one. Work through the [first-flight checklist](https://github.com/douggreenak/kite/blob/main/docs/first-flight.md), outdoors, with nobody nearby.

**Ready for faults other people have reported with real Mini 2s**

- Black or frozen picture on Pixel and newer Samsung phones: Kite notices and switches decoder
- The camera stops answering: a map flight stops instead of leaving a hole in the map
- The memory card shows nothing: Kite explains what to do instead of waiting forever
- Return home does nothing when the drone is very close: Kite tells you to land it yourself
- Plugging in the controller while Kite is already open now connects

**New in 1.1:** Kite's normal flying was checked against every feature in DJI's Mini 2 manual, and the gaps were filled. [See the full comparison](https://github.com/douggreenak/kite/blob/main/docs/dji-fly.md).

- **Direction dial:** shows where the drone is around you and which way it points
- **Spoken alerts** for home point, battery, signal, wind and limits
- **Low battery return** now asks you first: **Return now** or **Stay here**
- **Drone status:** tap the top bar for battery health, sensors, GPS and warnings
- **Hold to lock brightness,** and change EV while filming
- **Fn can do a second job** with two quick presses. Stopping still takes one press and never waits
- **Move the home point to where you are**
- **How to fly,** a short guide, and playback of past flights
- **Save new** in the album copies only what the phone does not have
- More settings: propeller guard, landing check, beeper, camera movement, channel, units and reset
- The controller's photo and video button now changes Kite's camera mode too
- **Lighter on the phone:** the flying screen redraws only what changes

**Changed in 1.0.1:** when one of the FAA's servers is slow, Kite now shows the airspace it already has and keeps asking for the rest. Before, it could show only "Checking airspace…" for up to a minute.

**1.0 is the first full release.** Everything planned for replacing DJI Fly is now in Kite, apart from the few things DJI does not let other apps do.

Splatter is tested with real drone photos.

**New in Kite, on Android and iPhone**

- **Map or 3D model:** choose which one you want. A map flight takes about a third of the time, because Kite flies it higher and faster, with fewer lines and the quickest direction
- **Airspace:** FAA zones and height limits on the map, and a plain warning before you fly. United States only
- **Panoramas:** the album joins the photos into one wide or 360° picture
- **Videos:** play them from the drone, then trim and join them on your phone
- **Live streaming on iPhone.** Android already had it
- **STOP acts the moment you touch it,** instead of when your finger lifts
- A histogram, an overexposure warning, and a small copy of each video saved to your phone while the drone records

**New in Splatter**

- **Make just a map:** a sharp aerial map and height maps without waiting for a 3D model. Brightness is evened out between photos
- **Join panoramas** from Kite or DJI Fly
- Airspace on the planning map

**What Kite and Splatter do**

- Fly normally, with QuickShots, panoramas and every setting the Mini 2 reports
- Draw a square for a map or 3D model, or place waypoints. Fn, a stick or STOP ends any automatic flight at once
- Turn photos from a DJI drone, a phone or any camera into maps, 3D models you can measure and Gaussian splats, all on your own computer

**Keep DJI Fly for firmware updates and activating a new drone.**

| Device | Download |
|---|---|
| Windows 10 or 11 | `Splatter-Windows.msi` |
| Mac with an Apple chip, macOS 15 or newer | `Splatter-Mac-Apple-Silicon.dmg` |
| Mac with an Intel chip, macOS 13 or newer | `Splatter-Mac-Intel.dmg` |
| Ubuntu 24.04, Debian 13 or newer | `Splatter-Linux.deb` |
| Android 8 or newer, to fly a real Mini 2 | `Kite-Android.apk` |
| Android 8 or newer, simulator only | `Kite-Demo-Android.apk` |

There is no iPhone download, because Apple does not allow one outside the App Store, TestFlight or Xcode.

**Windows and Mac show a security warning the first time**, because the app has no paid certificate. The install guide shows how to continue.
