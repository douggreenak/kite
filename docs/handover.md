# Handover

For whoever works on this next, person or agent. Written 31 December 2026, at version 1.3.0.

## Where things stand

- **Released:** [1.3.0](https://github.com/douggreenak/kite/releases/tag/v1.3.0). Four Splatter installers, `Kite-Android.apk` with a DJI key built in, and a demo APK.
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

**Build, test, sign and release with GitHub Actions.** You need access to this repository with `gh`, and nothing else: no credentials file, no SSH to other computers and no local Android or Apple tools.

1. Make a branch and push it.
2. Open a pull request. The checks below run on it.
3. Read failures with `gh run view RUN --log-failed`, and fetch screenshots and builds with `gh run download RUN`.
4. Merge when everything passes.

**Do not build on the owner's main computer,** if that is where you run. It has 15 GB shared with many services and other agents, and has frozen twice from builds or memory use. `/tmp` is held in memory there, so download large run files to disk.

## Checks on GitHub

| Workflow | Runs on | Covers |
|---|---|---|
| CI | Every pull request and push to `main` | Core tests, Android builds (APKs in the artifacts), screen tests in an emulator with screenshots, the real app on ARM Android |
| iPhone | Pull requests touching `ios/`, `core/` or build files, and pushes to `main` | Core tests, screen tests in six groups, a device build with DJI's SDK |
| Desktop | Changes to `desktop/` or `core/` | Tests, a real map from sample photos, installers for four systems |
| Release | A `v*` tag, or by hand | Everything that ships, plus checks of the finished files. Only a tag publishes |

Start any of the four by hand on a branch with `gh workflow run NAME --ref BRANCH`.

- **To get a signed Android build without releasing,** run Release by hand and download its `android` artifact.
- **"The job was not acquired by Runner"** means GitHub had no Apple-chip Mac free. It is not a code fault. Re-run with `gh run rerun RUN --failed`.
- **iPhone tests are slow** (about an hour) and occasionally miss a tap on a slow machine. Look at the screenshots in the run's artifacts before changing code.
- **Release runs use the real DJI key.** The `real-app` job requires DJI to accept it, and each run may count as another device against the key's activation limit, so run it only when needed. CI uses a made-up key.
- No workflow draws the Splatter screens. Add one if you change them and need pictures.

## Sample photos

The release [`sample-indoor`](https://github.com/douggreenak/kite/releases/tag/sample-indoor) holds 30 phone photos of a small object on a bed, for testing Splatter's **Other photos** mode. Location data has been removed. They are not drone photos, so they do not test DJI mode or maps.

**The owner wants them removed from GitHub once you have them.** Download them to your own computer, check the download, then delete the release and its tag:

```
gh release download sample-indoor -R douggreenak/kite -D DIR
(cd DIR && sha256sum splatter-sample-indoor.zip)   # must match the digest below
gh release delete sample-indoor -R douggreenak/kite --cleanup-tag --yes
```

SHA-256: `9f6c7fcbf5d2d53600a7fc8fddf0c86a68bb8d7906998d1afa6053c2c872a673`

Keep your copy outside the repository and never commit the photos. GitHub's runners cannot reach your copy, so run tests that need these photos on your own computer. Remove this section once the release is gone.

## Keys and signing

You do not need to see any key. The workflows read them from the repository's secrets. Never commit one.

| Secret | What it is |
|---|---|
| `DJI_KEY_ANDROID`, `DJI_KEY_IOS` | DJI app keys, registered to `io.github.douggreenak.kite`. No workflow uses the iOS one yet |
| `ANDROID_KEYSTORE`, `ANDROID_KEYSTORE_PASS` | Signs the Android app. Without the same key, phones cannot update |

GitHub never shows a secret again after it is saved, so do not delete or overwrite these. If one must change, ask the owner. DJI ties a key to the app ID, so changing the ID needs new keys and makes phones treat Kite as a new app.

## How the owner likes to work

- Merge finished work that passes its checks to `main` without asking.
- Native apps on every platform, not web pages in a window.
- Plain, short explanations. Screenshots and good docs matter.
- Ask before deleting anything you did not create.

## Safety rules for the code

- The pilot can always take over: Fn, a stick, STOP or the pause button. Keep that true for anything that flies the drone.
- Never bypass DJI's or the FAA's limits.
- Do not describe a feature as working on a drone until someone has seen it work on one.
