# Install Kite and Splatter

Download files from the [Releases page](../../../releases). Click **Assets** if the list is closed.

Splatter is the computer app and Kite is the phone app. Splatter is not signed with a paid Apple or Microsoft certificate, so your computer warns you the first time. Only continue if the file came from this project's Releases page.

## Windows

1. Open `Splatter-Windows.msi`.
2. If Windows says it protected your PC, choose **More info**, then **Run anyway**.
3. Open **Splatter** from the Start menu.

It installs only for you, and does not need an administrator.

## Mac

1. Choose the right file. Open the Apple menu, then **About This Mac**. "Chip: Apple" needs `Splatter-Mac-Apple-Silicon.dmg`. "Processor: Intel" needs `Splatter-Mac-Intel.dmg`.
2. Open the file and drag Splatter into Applications.
3. Open Splatter. macOS will block it. Choose **Done**.
4. Open **System Settings**, then **Privacy & Security**. Scroll down and choose **Open Anyway** beside Splatter.

You only do this the first time. After that, Splatter [updates itself](user-guide.md#updating-splatter).

## Linux

Needs Ubuntu 24.04, Debian 13, Linux Mint 22 or newer, on an Intel or AMD computer.

1. Download `Splatter-Linux.deb`.
2. Open a terminal and run:

```
sudo apt install ~/Downloads/Splatter-Linux.deb
```

3. Open **Splatter** from your apps, or type `splatter`.

apt may add a note that the download was "performed unsandboxed". That is harmless.

To remove it: `sudo apt remove splatter`. Your projects stay in the Splatter folder.

## Android

There are two apps. You can have both.

| Download | Use it to |
|---|---|
| `Kite-Android.apk` | Fly your real Mini 2. It also has the simulator |
| `Kite-Demo-Android.apk` | Try Kite with a simulated drone only |

Open the file on your phone. If asked, allow your browser or files app to install apps.

### Connect your drone

**The first time you open Kite, be online.** It checks in with DJI, then says **Ready**.

1. Close DJI Fly completely: open its **App info** and tap **Force stop**. Only one app can use the controller.
2. Turn on the controller and the drone.
3. Plug the phone into the controller. If Android asks which app to open, choose **Kite**.
4. Kite says **Connected**.

**Before you take off, work through the [first-flight checklist](first-flight.md).** Kite has not flown a real drone yet.

**If Kite asks for a DJI key,** DJI did not accept the one built in. Your own is free:

1. Tap **Copy package name**, then **Open DJI's site**. Sign in, and register as a developer if asked.
2. Choose **Create App**, then **Mobile SDK** and **Android**. Paste the package name that Kite copied. The name and description can be anything.
3. Open the email from DJI and tap the link to activate the app.
4. Copy the **App Key** from DJI's site into Kite and tap **Save key**.

**If the picture is black or frozen,** wait 20 seconds. Kite notices and tries another way of showing it. If it stays black, unplug the phone and plug it in again.

## iPhone

There is no download, for the simulator or a real drone. Apple only allows installs through the App Store, TestFlight or Xcode. With a Mac you can [build it yourself](development.md#iphone).

## Building models and splats

Everything is inside Splatter. There is nothing else to install, and building works without the internet.

As a rough guide, allow 16 GB of memory for 250 photos at the Terrain setting. **Splats** also use the graphics card. Built-in graphics work, slowly. Update your graphics driver first. On Linux your account must be allowed to use the graphics card (`sudo usermod -aG render $USER`, then sign in again), or it will be extremely slow.

**Using a faster computer (optional).** Another computer can do the photo matching and 3D models. Run this there with Docker, then enter its address, such as `192.168.1.20:3000`, in Splatter's Settings:

```
docker run -d -p 3000:3000 --name nodeodm opendronemap/nodeodm:3.6.2
```

Anyone on your network can use it, so only do this on a network you trust.

## Check a download

`SHA256SUMS.txt` lists a fingerprint for each file. Compare it with:

- Windows: `certutil -hashfile Splatter-Windows.msi SHA256`
- Mac: `shasum -a 256 Splatter-Mac-Intel.dmg`
- Linux: `sha256sum Splatter-Linux.deb`

## Uninstall

- Windows: **Settings**, **Apps**, **Splatter**, **Uninstall**
- Mac: drag Splatter from Applications to the Trash
- Linux: `sudo apt remove splatter`
- Android: hold the icon, then **Uninstall**. This also deletes plans and flight logs saved on the phone

On a computer, your projects stay in the `Splatter` folder in your home folder, or `Kite` if you started with the first beta, until you delete them.
