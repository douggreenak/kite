# Building and changing Kite

| Folder | What it holds |
|---|---|
| `core/` | Shared Kotlin: planning, the mission engine, safety checks and the simulated drone |
| `android/` | Android screens and DJI connection |
| `ios/` | iPhone screens and DJI connection |
| `desktop/` | Windows, Mac and Linux app |

Everything needs JDK 17.

## Flying a real drone

DJI requires a key for each app. It is free.

1. Sign in at [developer.dji.com](https://developer.dji.com) and create two Mobile SDK apps, one for Android and one for iOS. Use `com.bethelfairbanks.kite` as the package name and bundle ID.
2. Android: add `djiKey=YOUR_KEY` to `local.properties`, then run `./gradlew :android:installDjiDebug` with your phone plugged in.
3. iPhone: create `ios/Secrets.xcconfig` containing `DJI_APP_KEY = YOUR_KEY`, then follow [iPhone](#iphone).

Git ignores both files. Never commit a key. Then do the [first-flight checklist](first-flight.md).

## Android

Needs the Android SDK.

```
./gradlew :android:assembleDemoDebug    # simulated drone
./gradlew :android:assembleDjiDebug     # real drone
```

## iPhone

Needs a Mac with Xcode, XcodeGen and CocoaPods.

```
cd ios && xcodegen generate && pod install && open Kite.xcworkspace
```

Choose the **KiteDemo** scheme for the simulator, or **Kite** for a real iPhone. DJI's library does not run in the simulator on Apple chips. Set your own team under Signing.

## Computer app

Each system builds its own installer. `KITE_DESKTOP_ONLY=1` skips the Android SDK.

```
export KITE_DESKTOP_ONLY=1
./gradlew :desktop:run
./gradlew :desktop:packageMsi    # or packageDmg, packageDeb
```

`Kite --check` tests an installed copy without opening a window, and writes `check.txt` in the Kite folder.

## Tests

```
./gradlew :core:jvmTest       # planning, flight and safety, on a simulated drone
./gradlew :desktop:test       # import, coverage, map and viewer
```

| Variable | Adds |
|---|---|
| `KITE_LIVE=1` | A check against the real USGS height service |
| `KITE_NODE`, `KITE_PHOTOS`, `KITE_OUT` | A real model, built from your photos |
| `KITE_SHOTS`, `KITE_OUT` | A picture of every desktop screen |

GitHub also drives the Android and iPhone screens in emulators.

## Making a release

1. Update the version in `android/build.gradle.kts` (raise `versionCode` too), `desktop/build.gradle.kts` and `ios/project.yml`.
2. Update `docs/release-notes.md`.
3. Push a tag: `git tag v1.0.0-beta.2 && git push origin v1.0.0-beta.2`.

GitHub builds, checks and publishes every installer. A tag containing a dash is marked as a pre-release. The Android signing key is in the repository's secrets. Without the same key, phones cannot update an installed copy.
