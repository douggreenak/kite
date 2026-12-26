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

You only do this once for each version.

## Linux

```
sudo apt install ./Splatter-Linux.deb
```

## Android

The download is **Kite Demo**. It flies a simulated drone, so you can learn the app safely. It cannot connect to a real one.

1. Open `Kite-Demo-Android.apk` on your phone.
2. If asked, allow your browser or files app to install apps.
3. Open **Kite Demo**.

To fly a real Mini 2, [build the full version with your own DJI key](development.md#flying-a-real-drone).

## iPhone

There is no download. Apple only allows installs through the App Store, TestFlight or Xcode. With a Mac you can [build it yourself](development.md#iphone).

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
