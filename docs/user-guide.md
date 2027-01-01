# User guide

- [From flight to 3D model](#from-flight-to-3d-model)
- [Normal flying](#normal-flying)
- [Airspace](#airspace)
- [Album, panoramas and videos](#album-panoramas-and-videos)
- [Make a map or a 3D model](#make-a-map-or-a-3d-model)
- [Fly a waypoint route](#fly-a-waypoint-route)
- [During a flight](#during-a-flight)
- [When a mission stops](#when-a-mission-stops)
- [Import and check photos](#import-and-check-photos)
- [DJI mode and Other photos mode](#dji-mode-and-other-photos-mode)
- [Build a map or 3D model](#build-a-map-or-3d-model)
- [Make a Gaussian splat](#make-a-gaussian-splat)
- [Join a panorama](#join-a-panorama)
- [View and measure](#view-and-measure)
- [Updating Splatter](#updating-splatter)
- [Problems and answers](#problems-and-answers)

**Kite** is the phone app that flies the drone. **Splatter** is the computer app that plans maps and turns photos into splats and 3D models.

New here? Try everything with the simulated drone in Kite or Kite Demo first. Before flying a real one, do the [first-flight checklist](first-flight.md).

## From flight to 3D model

1. Plan the map on your phone or computer.
2. Fly it.
3. Put the drone's memory card in your computer and import the photos.
4. Fix any gaps with another short flight.
5. Choose **Next: build**, then **Make everything**.

After a mapping flight lands, Kite tells you what to do with the photos.

## Normal flying

<img src="images/android-home.jpg" width="220" align="right" alt="Kite's first screen">

Kite opens with two choices. **Normal flying** is for flying and filming by hand, as you would with DJI Fly. **Mapping and missions** has the maps and routes described below.

![The flying screen during a QuickShot](images/android-normal.jpg)

**On the screen**

| To do this | Do this |
|---|---|
| Set brightness for one spot | Tap the picture |
| Lock the brightness | Hold your finger on the picture, or tap **AE Lock** |
| Tilt the camera | Drag up or down on the picture |
| Swap the picture and the map | Tap the small map |
| Change what the shutter does | Tap the mode button above the shutter |
| Change a camera setting | Tap it in the bar at the bottom right, then pick a value above it |
| Set ISO, shutter speed and white balance | Tap **AUTO** to change it to **PRO** |
| See battery, GPS, sensors and warnings | Tap the top bar |
| Change the corner to a dial, or clear it | Tap **Dial**, **Hide** or **Map** in the corner |
| Open every other setting | Tap the three dots |

![Setting ISO by hand in PRO](images/android-pro.jpg)

![The direction dial in the corner](images/android-dial.jpg)

**The dial** shows the drone around you. The arrow points the way the drone faces, H is home, and the top is the way your phone faces. If the phone does not know where you are, the middle is home instead. If it has no compass, the top is north.

**Spoken alerts** tell you about the home point, low battery, weak or lost signal, wind and your limits, so you can watch the drone. Turn them off in **Safety**.

**Low battery:** when the battery is only just enough to get home, the drone counts down from 10 and then returns. Tap **Return now** or **Stay here**.

![Kite asking whether to return home on a low battery](images/android-return.jpg)

**Camera modes** slide in on the right, in the same groups as DJI Fly. The picture stays in view beside them.

| Group | What it has |
|---|---|
| Photo | Single, AEB (three photos from dark to bright) and Timed. Single and AEB can use a 3, 5 or 10 second timer |
| Video | Every size and frame rate the drone lists |
| QuickShots | Dronie, Rocket, Circle, Helix and Boomerang |
| Hyperlapse | Still, Circle, Forward and Rise |
| Pano | Vertical, Wide, 180° and Sphere |

![Choosing a QuickShot](images/android-quickshots.jpg)

**QuickShots, hyperlapses and panoramas** are flown by Kite, so the stop rules for missions apply: press Fn, move a stick or tap **STOP**. For a QuickShot, tilt the camera down until your subject is in the middle of the picture. Kite uses that spot on the ground, and does not follow a subject that moves. It tells you how much space the shot needs. The drone cannot see obstacles.

In the demo, use **Up** and **Down** on the screen to climb first. The simulator has no sticks.

After a panorama, land and open **Album** to join its photos into one picture.

![Choosing a hyperlapse](images/android-hyperlapse.jpg)

**Hyperlapse** takes a photo every 2.5 seconds, still or while drifting slowly, and Kite makes them into a steady video. A 5 second video takes about 6 minutes and 125 photos. Kite checks the battery and memory card first. Afterwards land, open **Album** and tap **Make video**. **Best quality** copies the full photos first, which takes much longer.

**Settings**

| Page | What is there |
|---|---|
| Safety | Airspace, height, distance and return limits, moving the home point, spoken alerts, beginner mode, low battery warning, propeller guard, landing check, lights, beeper, compass and motion sensor calibration |
| Control | Units, Fn button with one press or two, stick mode, camera movement, tilt speed and range, camera calibration, pairing the controller |
| Camera | Video size, photo format and shape, subtitles, anti-flicker, grid, histogram, saving the live picture, formatting the card |
| Signal | Radio band and channel, live streaming |
| About | Firmware version, serial numbers, battery health, and resetting every setting |

Kite only shows the settings your drone reports. You can raise the height limit above 400 ft (120 m) for normal flying where the law allows it. Missions always stay below that.

**Histogram:** bars showing how bright the picture is. Bars piled up at either end, shown in amber, mean lost detail in the shadows or the sky.

**Overexposure warning:** red stripes over parts that are too bright to hold any detail. Lower **EV** until they go.

**Save the live picture while recording** keeps a small copy of each video on your phone. You can share it before copying the full one from the drone.

**Find my drone:** shows where Kite last had contact, even after you close the app. If the drone is still connected, you can turn on its lights or make it beep.

**Learning to fly?** Tap **How to fly** on the first screen. **Flight records** can play back each flight on the map.

**Live streaming:** in **Signal**, enter the address with your stream key on the end, from your streaming service. Kite does not save the key. The stream has no sound, because the drone has no microphone.

Use DJI Fly for firmware updates and to activate a new drone. DJI does not let other apps do either. [Every DJI Fly feature, and whether Kite has it](dji-fly.md).

## Airspace

Kite shows the FAA's airspace on its maps and tells you about it before you take off or start a mission.

| Colour | Meaning |
|---|---|
| Red | You need special permission, for example in a temporary flight restriction |
| Blue | Controlled airspace. You need an FAA authorization, which an approved LAANC app often gives in seconds. The numbers are the FAA's height limits |
| Yellow | Take care, for example near a military training area |

To start a mission in a red area, tick **I have permission to fly here**. Kite never stops you flying by hand.

**Check with an FAA-approved app too, such as B4UFLY.** Kite needs the internet to get the zones and covers the United States only. It does not know about parks, local rules or DJI's own no-fly zones. A restriction can also start after Kite last checked.

## Album, panoramas and videos

Land first, then open **Album** to see what is on the drone. You can play a video, save things to the phone or delete them. **Save new** copies everything this phone does not have yet.

- **Panoramas:** after one finishes, the album offers **Join into one picture**. For an older one, tick its photos and choose **Join panorama**. A sphere becomes a 360° picture that Facebook and Google Photos let you look around in
- **Trim or join videos on Android:** open a video under **On this phone** and drag the ends of the bar. **Add another video** puts one after it
- **Trim or join videos on iPhone:** choose **Edit videos** in the album, then pick videos from Photos

<img src="images/android-album.jpg" width="520" alt="The album offering to join a panorama, and a video being trimmed">

Trimming keeps full quality and never changes the original. On Android a clip can start up to a second or so early. Videos can be joined only if they were filmed at the same size.

## Make a map or a 3D model

<img src="images/android-map-area.jpg" width="260" align="right" alt="A square area with its flight path">

1. Open **Mapping and missions** and choose **Make a map** or **Make a 3D model**. You can still switch between them after drawing the area.
2. Drag across the map to draw a square. Drag a corner to adjust it. For other shapes choose **Trace a shape** and tap each corner.
3. Check what it will make:

   | | Best for | Flight |
   |---|---|---|
   | Map | A flat picture from straight above that you can measure on | One pass, camera straight down |
   | 3D model, 3D terrain | Hills and ground shape | Straight-down grid plus an angled crossing grid |
   | 3D model, 3D structures | Buildings and cliffs | Straight-down grid plus two steeper angled grids |

4. Read the photo count, time and batteries, then change the height if you need to. Lower gives finer detail but takes longer.
5. Choose **Fly**.

**Hills:** turn on **Follow the ground up and down hills** to keep the same height above the slope. Take off from where you will really stand, because heights are measured from there. Kite downloads ground heights by itself when you draw an area or a route, so plan where you have internet. They cover the United States only, and do not include trees or buildings.

**Why a map is quicker:** a map flight goes higher and faster with fewer lines, and Kite picks the direction and starting corner that take the least time. A 12.85 acre example takes about 7 minutes and 90 photos as a map, and 26 minutes and 471 photos as a 3D model. Kite shows both times for your area. A map flight does not photograph walls well, so choose a 3D model if you may want one later. Heights from a map flight can bow up or down by a little across a large area, so use a 3D model flight where exact heights matter.

**Overlap** is under **Advanced settings**. The usual settings suit most places: 75% front and 65% side for a map, 80% and 70% for a 3D model. Raise both for forest, snow or other ground that looks alike.

**On a computer:** choose **Save for phone**, send the file to your phone, then use **Import** on the phone's Plan screen. You can also import a KML outline.

<br clear="right">

## Fly a waypoint route

<img src="images/android-waypoints.jpg" width="260" align="right" alt="A route with numbered points">

1. Open **Mapping and missions** and choose **Waypoint route**.
2. Tap the map to place points in order.
3. Tap a point to set its height, speed, camera tilt, direction and actions, such as taking a photo.
4. **Undo** takes back your last change.
5. Choose **Fly**.

The drone flies straight between points. Check that each line clears trees, wires and buildings.

<br clear="right">

## During a flight

<img src="images/android-fly.jpg" width="260" align="right" alt="Flight screen with controls">

Kite checks the plan before launch. Red items must be fixed. Yellow ones are yours to judge.

**To take over at any time:**

- Press **Fn** on the controller, once. The drone brakes and holds its position
- Move a stick on the controller
- Tap **STOP**. It never asks you to confirm
- Press the pause button on the controller

Fn also stops takeoff, landing and return home. A moving drone needs a few metres to brake, so press early. Press once: the controller may not report a double press to Kite.

When you fly by hand, Fn does what you choose in **Settings**: tilt the camera down or level, take a photo, start or stop video, or nothing. For two seconds after automatic flight it still means stop, so a second hurried press does no harm. The simulator has an Fn button on the screen to practise with.

Keep the drone in sight and your hands on the controller. The phone steers the drone all through a mission, so keep Kite open and the phone plugged in.

Tap the small map to swap it with the camera picture.

<br clear="right">

## When a mission stops

| Reason | What happens |
|---|---|
| You press Fn, move a stick or tap STOP | The mission pauses and you have control |
| Lost contact | The drone hovers, lands or returns home, as set in Settings |
| Weak GPS, strong wind or no progress | The mission pauses |
| Not flying where it was told | The mission pauses. Land and check the compass |
| Battery reaches your limit | The drone returns home |

Choose **Carry on** to continue from the same place. After changing the battery, open the plan again and leave **Carry on from where it stopped** on. Take off within 30 m of the first spot so heights stay right.

## Import and check photos

![Coverage map with photo positions](images/desktop-photos.jpg)

1. Put in the drone's memory card and choose **Import photos**. Or drop photos or a folder anywhere in the window.
2. Splatter names the project and works out whether the photos came from a DJI drone. To rename or delete a project, choose **More**.
3. Look over the photos, then choose **Next: build**.

Photos can come from any DJI flight, not only ones flown with Kite. You can also start by choosing **DJI drone** or **Phone or camera**.

Splatter copies photos and checks every copy. It never changes or deletes anything on the card.

On the map, green ground was photographed at least five times, orange too few times, and red was missed. If you flew a saved plan, Splatter compares with it automatically. Otherwise choose **Compare with a plan**. **Plan a flight to fill the gaps** makes a new plan for the weak parts. The map treats the ground as flat, so hills make it approximate.

## DJI mode and Other photos mode

![The two kinds of project](images/desktop-modes.jpg)

Every project is in one mode. A coloured label shows which, in the project list, at the top of the project and in the splat viewer.

| | DJI mode (blue) | Other photos mode (amber) |
|---|---|---|
| Photos from | Any DJI drone | A phone or any camera |
| Map and coverage check | Yes | No |
| Aerial map and heights, with or without a 3D model | Yes | No |
| Gaussian splat | Yes | Yes |

If the photos do not suit the mode, Splatter says so. **Switch to** at the top changes it at any time and keeps your photos and results.

## Build a map or 3D model

In **2. Build**, choose what to make. **Map** makes only the aerial map and height maps, which is much quicker. Splatter picks it for you when the photos all look straight down. You can add a 3D model or splat later. **Everything** makes the map and 3D model, then the splat. Then choose how much detail. For the map and 3D model together, the choices are:

| Detail | Use it for |
|---|---|
| Quick preview | Checking that the flight worked |
| Terrain | Most maps. Adds bare-ground and surface heights |
| High detail | Final results. Much slower and needs far more memory |

In our test, a quick preview of 19 photos took four to six minutes. Hundreds of photos can take hours.

A map alone of 18 photos, at Standard detail, took about four minutes on the same computer.

![A finished map with buttons to open it and save copies](images/desktop-map.jpg)

You can use the computer for other things. Splatter tells you when it is ready and opens the results. Keep it open until then. If you close it, it carries on from the last finished step when you reopen it.

## Make a Gaussian splat

A splat is a 3D picture made of soft coloured dots. It looks far more real than a 3D model, but you cannot measure it.

![Choosing what to make](images/desktop-splat-build.jpg)

1. Add photos. In DJI mode, photos from mapping flights work. One flight can make both a map and a splat.
2. Choose **Next: build**. In DJI mode choose **Gaussian splat**, or **Everything** for the map too.
3. Choose how much detail, then **Make the splat**.
4. Choose **Open the splat** when it is ready. **Next photo** and **Previous photo** move between the places the photos were taken, where a splat looks best.

Plain subjects, such as a bed sheet or a bare wall, give little to match. Splatter notices and looks closer, which takes a few minutes longer. Patterned things around the subject still help.

| Quality | On built-in Intel graphics from 2015 |
|---|---|
| Quick look | About 10 minutes for 19 photos |
| Standard | About an hour for 19 photos |
| High detail | Many hours. Better with a modern graphics card |

Splatter first finds where each photo was taken, then uses this computer's graphics card to make the splat. Keep it open until it finishes. If you close it, it carries on from the last finished step.

**Photos that work well**

- **From the drone:** the 3D terrain and 3D structures patterns are best. Straight-down photos make a good view from above, but walls and the sides of trees look smeared
- **From a phone or camera:** walk slowly around the subject and take 40 or more sharp photos. Each should show at least two thirds of the last. Go around again higher or lower
- Avoid moving things, mirrors, glass and changing light. 360° photos do not work

JPEG, PNG and TIFF photos all work. iPhone HEIC photos work on a Mac. On Windows, save them as JPEG first.

The saved PLY file opens in other splat software, such as SuperSplat.

## Share the work between computers

![The fleet on the main computer](images/desktop-fleet.jpg)

Splatter can use several computers on one project. They can be any mix of Windows, Mac and Linux on the same network, with the same version of Splatter.

1. On your main computer, choose **Fleet**, then **Start a fleet**. It shows a code.
2. On each other computer, choose **Fleet**. Under **Help another computer**, enter the code and choose **Start helping**. Splatter usually finds the main computer by itself. If not, type the address shown beside the code.
3. Build as usual on the main computer.

**What is shared:** finding details in the photos, comparing photos, and measuring depth. Joining everything into one model happens on the main computer. A splat is made on one computer, normally the one with the best graphics card. You can choose which.

**On the main computer** you see every computer's processor, memory, graphics card, disk, network, temperature and current work. **Pause** or **Disconnect** any of them.

![A helper](images/desktop-helper.jpg)

**A helper** shows the same readings for itself and the others. Its normal tools are hidden until you choose **Stop helping**.

**If a helper stops or drops out**, its work goes to another computer. Nothing is lost.

**Security:** the code encrypts everything sent, and only computers with the code can join. If someone has it who should not, choose **Options**, then **Make a new fleet code**.

Small projects gain little, because sending the photos takes time too. If a helper cannot connect, allow Splatter through the main computer's firewall (port 47655).

## Join a panorama

![A joined panorama in Splatter](images/desktop-panorama.jpg)

1. Choose **Panorama** on the left.
2. Choose all the photos of one panorama, or its folder. You can also drop them in the window. DJI Fly keeps each panorama in its own folder on the card, inside `DCIM/PANORAMA`.
3. Choose **Save a copy…** when it is ready.

A sphere becomes a 360° picture. The drone cannot look straight up, so Splatter fills in the top of the sky from the sky around it.

## View and measure

![A finished model in the viewer](images/desktop-model.jpg)

**Open the 3D model** and **Open the splat** each open a window in Splatter. Drag to turn, scroll to zoom and right-drag to move. The arrow, plus and minus keys work too, and Esc closes the window. **Measure distance** and **Measure area** work by clicking on the model.

Measurements are only as good as the drone's GPS. They suit planning and estimates, not legal surveys.

You can save copies for other software:

| File | Opens in |
|---|---|
| 3D model (GLB) | Blender, Windows 3D Viewer |
| Aerial map and heights (GeoTIFF) | QGIS, ArcGIS |
| Point cloud (LAS) | CloudCompare, QGIS |

## Updating Splatter

Splatter looks for a new version when it opens, and once a day while it stays open. When there is one it shows what is new and asks. Choose **Update now** and it downloads the update, installs it and opens again. Your projects are not changed.

- **Later** closes the question. **Update** stays at the bottom of the side bar until you do it.
- **Update now** waits while something is being built.
- On Linux, the computer asks for your password. On a Mac it does too, if someone else installed Splatter.
- **Settings** has **Check now**, and a switch to stop Splatter checking by itself.

Computers that share work need the same version, so update them all.

## Problems and answers

**"The computer ran out of memory."** Use Quick preview, or close other programs.

**"The photos could not be matched."** There was too little overlap, blur, or ground with nothing to match, such as water or fresh snow. Fly again with more overlap.

**The satellite map is blurry when zoomed out over Alaska.** The US Geological Survey has no sharper pictures at those levels. Zoom in, or choose **Map**.

**The satellite map is blank.** Check your internet connection. Computers keep places you have already looked at, so view the site before you travel.

**Something else?** [Open an issue](../../../issues). Say which device you use and what you expected.

## Privacy

Kite and Splatter have no accounts, adverts or tracking. Kite uses DJI's own software to talk to the drone, and that contacts DJI to check your key. Photos, plans and flights stay on your devices unless you share them or use an engine on another computer. Map, ground-height and airspace providers see which places you look at or plan to fly. In the United States those are USGS, OpenFreeMap and the FAA. Live streams go only to the address you enter. Splatter asks GitHub for the newest version when it opens, and sends nothing about you or your photos. You can switch that off in Settings. The version with DJI's library contacts DJI to check its key.
