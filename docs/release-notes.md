**Kite now has Normal flying, made to replace DJI Fly.** Choose it when Kite opens. It has a full-screen camera view, photo and video modes, manual exposure, zoom, QuickShots, panoramas, the drone's album, the drone's settings, and find my drone. Mapping and waypoints are where they were, under **Mapping and missions**.

- Fn, a stick or STOP ends a QuickShot or panorama at once, as it does for missions
- Panorama photos are not joined together yet, and there is no airspace map yet
- Firmware updates and activating a new drone still need DJI Fly, because DJI does not let other apps do them

**Splatter now does everything by itself.** Maps, 3D models and splats need nothing else installed: no Docker, no extra downloads and no account. Building works without the internet, and your photos stay on your computer.

- On a ten-year-old PC with built-in graphics, 18 drone photos became a Terrain map and 3D model in about 8 minutes, and a Quick look splat in 10
- If you close Splatter while it is building, it carries on from the last finished step
- DJI mode leaves out pictures that did not come from the drone, such as a saved map
- The point cloud is now a LAS file, which opens in the same programs as before
- The download is bigger, because all the tools are inside

If you installed Docker only for Splatter, you can remove it. A faster computer running NodeODM can still help, from Settings.

**Both apps now show you what to do next.**

- Splatter: drop photos anywhere in the window. It works out what kind they are and names the project. One button then makes the map, 3D model and splat, and the results open when they are ready
- Splatter: rename or delete a project from **More**
- Kite: mapping starts with the plan, checks ground heights by itself, and tells you what to do with the photos after you land
- Expert settings are still there, under **Advanced settings**

**New to Splatter?** It was called Kite in the first beta. It turns photos from a DJI drone, a phone or any camera into maps, measurable 3D models and Gaussian splats. Your projects stay where they are when you update.

> **Kite has only flown a simulated drone.** The Android download is the demo, which cannot connect to a real one.

| Device | Download |
|---|---|
| Windows 10 or 11 | `Splatter-Windows.msi` |
| Mac with an Apple chip, macOS 15 or newer | `Splatter-Mac-Apple-Silicon.dmg` |
| Mac with an Intel chip, macOS 13 or newer | `Splatter-Mac-Intel.dmg` |
| Debian or Ubuntu | `Splatter-Linux.deb` |
| Android 8 or newer | `Kite-Demo-Android.apk` |

There is no iPhone download, because Apple does not allow one outside the App Store, TestFlight or Xcode.

**Windows and Mac show a security warning the first time**, because the app has no paid certificate. The install guide shows how to continue.
