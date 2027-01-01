# Building and changing Kite and Splatter

| Folder | What it holds |
|---|---|
| `core/` | Shared Kotlin: planning, the mission engine, safety checks and the simulated drone |
| `android/` | Android screens and DJI connection |
| `ios/` | iPhone screens and DJI connection |
| `desktop/` | Windows, Mac and Linux app |

Everything needs JDK 17. New to the project? Start with the [handover notes](handover.md).

## Flying a real drone

DJI requires a key for each app. It is free.

1. Sign in at [developer.dji.com](https://developer.dji.com) and create two Mobile SDK apps, one for Android and one for iOS. Use `io.github.douggreenak.kite` as the package name and bundle ID.
2. Android: add `djiKey=YOUR_KEY` to `local.properties`, then run `./gradlew :android:installDjiDebug` with your phone plugged in. Or leave the key out and paste it into the app.
3. iPhone: create `ios/Secrets.xcconfig` containing `DJI_APP_KEY = YOUR_KEY`, then follow [iPhone](#iphone).

You only need this to build Kite yourself. The [Android download](install.md#android) already has a key inside. Git ignores both files. Never commit a key. Then do the [first-flight checklist](first-flight.md).

## Android

Needs the Android SDK.

```
./gradlew :android:assembleDemoDebug    # simulated drone
./gradlew :android:assembleDjiDebug     # real drone
```

## iPhone

Needs a Mac with Xcode, XcodeGen and CocoaPods. Use Xcode 26.6, which is what the automatic builds use. The real-drone app does not build in Xcode 26.3, because of a fault in Apple's own files, and Xcode 16 is too old.

```
cd ios && xcodegen generate && pod install && open Kite.xcworkspace
```

Choose the **KiteDemo** scheme for the simulator, or **Kite** for a real iPhone. DJI's library does not run in the simulator on Apple chips. Set your own team under Signing.

## Computer app

Each system builds its own installer. `KITE_DESKTOP_ONLY=1` skips the Android SDK.

```
export KITE_DESKTOP_ONLY=1
./gradlew :desktop:run
./gradlew :desktop:packageMsi    # or packageDmg. On Linux, makeDeb
```

`Splatter --check` tests an installed copy without opening a window, and writes `check.txt` in the Splatter folder.

## Tests

```
./gradlew :core:jvmTest       # planning, flight and safety, on a simulated drone
./gradlew :desktop:test       # import, coverage, map, splat geometry, model and splat viewer, and the fleet
```

| Variable | Adds |
|---|---|
| `KITE_LIVE=1` | A check against the real USGS height service |
| `SPLATTER_ENGINE`, `KITE_HERE_PHOTOS`, `KITE_HERE_OUT` | A real map and model from your photos, with the built-in engine |
| `SPLATTER_ENGINE`, `KITE_MAP_PHOTOS`, `KITE_MAP_OUT` | A real map alone |
| `KITE_NODE`, `KITE_PHOTOS`, `KITE_OUT` | The same on another computer that runs NodeODM |
| `SPLATTER_ENGINE` or `KITE_NODE`, `KITE_SPLAT_PHOTOS`, `KITE_SPLAT_OUT` | A real splat. `KITE_SPLAT_MODE` is `DJI` or `OTHER`, `KITE_SPLAT_QUALITY` is `PREVIEW`, `STANDARD` or `HIGH` |
| `KITE_SHOTS`, `KITE_OUT` | A picture of every desktop screen |

GitHub also drives the Android and iPhone screens in emulators.

## Splats

`Splat.kt` straightens and shrinks the photos, writes a COLMAP dataset, and runs [Brush](https://github.com/ArthurBrussee/brush) as a separate program.

## The engine inside Splatter

`desktop/engine/engine.py` finds the camera positions with [COLMAP](https://github.com/colmap/colmap), then runs [OpenMVS](https://github.com/cdcseacave/openMVS) for the points and surface. `surface.py` makes the 3D model and cuts the maps from it. `flat.py` makes a map alone, from the points and the photos. They write the same files as OpenDroneMap, so the app reads both alike.

```
bash desktop/get-engine.sh                                             # gathers it for this kind of computer
export SPLATTER_ENGINE=$PWD/desktop/build/engine/common/engine         # use it with :desktop:run and the tests
```

Installers include that folder. Every download has a fixed checksum in `get-engine.sh` and `requirements.txt`. OpenMVS and Brush have no builds for Intel Macs, so pushing a tag like `openmvs-2.4.0` or `brush-0.3.0` makes one here.

## Making a release

1. Update the version in `android/build.gradle.kts` (raise `versionCode` too), `desktop/build.gradle.kts` and `ios/project.yml`.
2. Update `docs/release-notes.md`.
3. Push a tag: `git tag v1.3.1 && git push origin v1.3.1`.

Installed copies of Splatter offer the release GitHub marks as the latest, if its version is higher. So keep the installers' file names, and raise the version in `desktop/build.gradle.kts`, or they will not see it.

GitHub builds, checks and publishes every installer. A tag containing a dash is marked as a pre-release.

The DJI key goes into `Kite-Android.apk` from the repository secret `DJI_KEY_ANDROID`. Anyone can read a key out of an app, so treat it as public. A pilot can use their own instead, in Settings.

Run the Release workflow by hand to build and check everything without publishing.

The Android signing key is in the repository's secrets. Without the same key, phones cannot update an installed copy.
