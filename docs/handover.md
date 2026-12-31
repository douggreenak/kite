# Handover

For whoever works on this next, person or agent. Written 31 December 2026, at version 1.2.1.

## Where things stand

- **Released:** [1.2.1](https://github.com/douggreenak/kite/releases/tag/v1.2.1). Four Splatter installers, `Kite-Android.apk` with a DJI key built in, and a demo APK.
- **Never flown.** Kite has only controlled the simulated drone. This is the biggest gap: see the [first-flight checklist](first-flight.md).
- **The owner flies with an Android phone.** iPhone work is on hold at the owner's request. An iPhone DJI key exists, but nothing has been installed on an iPhone.
- **What to do next** is in the pinned [Handover issue](https://github.com/douggreenak/kite/issues/87). Every open issue has a status label and a status comment.

| Label | Meaning |
|---|---|
| `status: untested on drone` | Built. What remains needs a real Mini 2 |
| `status: part built` | Some of it exists. The status comment says what is missing |
| `status: not built` | Nothing yet |
| `needs-owner` | Waits on a decision or action only the owner can take |

The statuses come from reading the code and docs, not from re-testing each item. Check before closing an issue.

## The code

| Where | What |
|---|---|
| `core/.../Session.kt` | One flight session: checks, missions, takeover, what the screens read |
| `core/.../Engine.kt`, `Pilot.kt`, `Shots.kt` | Mission steering, spoken alerts and fail-safes, QuickShots, panoramas and hyperlapses |
| `core/.../Mapping.kt`, `Mission.kt`, `Coverage.kt`, `Terrain.kt`, `Airspace.kt` | Planning, files, coverage, ground heights, FAA zones |
| `core/.../SimDrone.kt` | The simulated drone, including faults that real Mini 2 owners report |
| `android/src/dji/` | Everything that touches DJI's Android SDK. `android/src/demo/` is its stand-in |
| `ios/DJI/` | The same for iPhone. `ios/Demo/` is its stand-in |
| `desktop/.../Engine.kt`, `desktop/engine/` | Running the built-in photogrammetry engine |
| `desktop/.../Fleet.kt`, `FleetScreens.kt` | Sharing work between computers. TCP port 47655 |

[development.md](development.md) covers building, tests and releases. Read it too.

## Working on it

- **Do not build on the owner's main computer.** It has 15 GB shared with many services and other agents, and has frozen twice from builds or memory use. Check `free -h` before anything heavy. `/tmp` is held in memory there, so put large downloads on disk.
- **Use a Mac or GitHub instead.** The owner prefers the macOS VM (`ssh mac-vm`) over the Intel Mac, which may be offline.

| Script | Does |
|---|---|
| `tools/mac.sh TASKS` | Copies the project to a Mac and runs Gradle there. Example: `KITE_CORE_ONLY=1 tools/mac.sh :core:jvmTest` |
| `tools/ios-dji-setup.sh` | Prepares a Mac to type-check the iPhone DJI code |
| `tools/ios-dji-check.sh [--refresh]` | Type-checks that code in seconds, without Xcode |

`mac.sh` has run the core tests on the VM. The two `ios-dji` scripts are adapted from ones used on the Intel Mac and have not been run in this form. The VM has no Android SDK.

## Checks on GitHub

| Workflow | When | Covers |
|---|---|---|
| CI | Every push and pull request | Core tests, Android builds, screen tests in an emulator, the real app on ARM Android |
| iPhone | Changes to `ios/` or `core/` | Core tests, screen tests in six groups, a device build with DJI's SDK |
| Desktop | Changes to `desktop/` or `core/` | Tests and installers for four systems |
| Release | A `v*` tag, or by hand (no publishing) | Everything that ships, plus checks of the finished files |

- **"The job was not acquired by Runner"** means GitHub had no Apple-chip Mac free. It is not a code fault. Re-run with `gh run rerun RUN --failed`.
- **iPhone tests are slow** (about an hour) and occasionally miss a tap on a slow machine. Look at the screenshots in the run's artifacts before changing code.
- The release's `real-app` job starts the signed APK and requires DJI to accept the built-in key. Each run may count as another device against the key's activation limit, so CI uses a made-up key.

## Keys and signing

Nothing secret is in this repository. Never commit any of it.

| What | Where |
|---|---|
| DJI keys | GitHub secrets `DJI_KEY_ANDROID` and `DJI_KEY_IOS`. Both are registered to `io.github.douggreenak.kite` |
| Android signing key | GitHub secrets `ANDROID_KEYSTORE` and `ANDROID_KEYSTORE_PASS`. Without the same key, phones cannot update |
| The owner's own copies | The private credentials file their agent instructions point to |

DJI ties a key to the app ID, so changing the ID needs new keys and makes phones treat Kite as a new app.

## How the owner likes to work

- Merge finished work that passes its checks to `main` without asking.
- Native apps on every platform, not web pages in a window.
- Plain, short explanations. Screenshots and good docs matter.
- Ask before deleting anything you did not create.

## Safety rules for the code

- The pilot can always take over: Fn, a stick, STOP or the pause button. Keep that true for anything that flies the drone.
- Never bypass DJI's or the FAA's limits.
- Do not describe a feature as working on a drone until someone has seen it work on one.
