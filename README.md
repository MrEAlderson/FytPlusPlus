<div align="center">

<img src="https://github.com/user-attachments/assets/29faeed9-c42d-424c-b427-b6f92b1ce479" height="96" alt="Fyt++">

A utility app for FYT-based android headunits, such as 7870, 7862 and alike.<br />
Best known by DUDOS / DUDUAUTO.

[![Latest release](https://img.shields.io/github/v/release/MrEAlderson/FytPlusPlus?label=release)](https://github.com/MrEAlderson/FytPlusPlus/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/MrEAlderson/FytPlusPlus/total)](https://github.com/MrEAlderson/FytPlusPlus/releases)
[![Android 9 or newer](https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white)](#requirements)

[Features](#features) · [Requirements](#requirements) · [Installation](#installation)

</div>

<table>
  <tr>
    <td width="50%" align="center"><a href="docs/screenshots/auto-start.png"><img alt="Screenshot of: Auto start" src="docs/screenshots/preview/auto-start.png" /></a><br />Auto start</td>
    <td width="50%" align="center"><a href="docs/screenshots/speed-adaptive-volume.png"><img alt="Screenshot of: Speed-adaptive volume" src="docs/screenshots/preview/speed-adaptive-volume.png" /></a><br />Speed-adaptive volume</td>
  </tr>
  <tr>
    <td width="50%" align="center"><a href="docs/screenshots/tunnel-positioning.png"><img alt="Screenshot of: Tunnel positioning" src="docs/screenshots/preview/tunnel-positioning.png" /></a><br />Tunnel positioning</td>
    <td width="50%" align="center"><a href="docs/screenshots/low-battery-warning.png"><img alt="Screenshot of: Low battery warning" src="docs/screenshots/preview/low-battery-warning.png" /></a><br />Low battery warning</td>
  </tr>
  <tr>
    <td width="50%" align="center"><a href="docs/screenshots/privacy.png"><img alt="Screenshot of: Privacy" src="docs/screenshots/preview/privacy.png" /></a><br />Privacy</td>
    <td width="50%" align="center"><a href="docs/screenshots/wifi-with-bluetooth.png"><img alt="Screenshot of: Wi-Fi with Bluetooth" src="docs/screenshots/preview/wifi-with-bluetooth.png" /></a><br />Wi-Fi with Bluetooth</td>
  </tr>
</table>

<p align="center">And there's a lot more to discover, see the <a href="#features">full list</a> below.<br /><sub>Click an image to see the whole screen</sub></p>

## Features

### Auto start
* Starts your apps, screens and services, after a normal boot as well as a fast boot
* They start in the background as far as possible. With root there is also an experimental hidden screen, so that splash screens don't pop up
* Optionally waits until there is internet over Wi-Fi
* Optionally checks from time to time and restarts apps that the firmware killed
* FYT++ protects itself from the firmware's app killer, so it survives sleep

### Sound
* Speed-adaptive volume: gets louder as you drive faster. You drag the curve into shape
  * Takes the speed from the car if your canbox reports it, otherwise from GPS. You can also choose one of them
  * Enhanced smoothness glides instead of changing in whole volume steps. Needs Vector (LSPosed) and a unit with the AK7739 sound chip
* Adaptive leveler: raises quiet songs and holds back sudden peaks
* Loudness compensation: keeps bass and treble at low volume
* De-esser: softens harsh "s" sounds
* Dead sound fix: sometimes the sound chip loses its settings, for example while the engine starts, and everything stays silent until you reboot. This brings the sound back by itself. Needs root and a unit with the AK7739 sound chip

The leveler and de-esser have a simple mode that works without root. Their advanced modes need root and load an effect into the head unit's audio system (supported units only). A fault there can stop the sound until you reboot, and the app asks before switching it on.

### Car and driving
* Low battery warning: tells you when the car battery gets low
  * You choose the limit, and there is a history of the last 7 days
  * Can stay quiet while the engine is off
  * Measures nothing while the car is off
* Tunnel positioning: when GPS is lost, your position moves on with the car's speed from the canbox
  * Works for every navigation app
  * Needs a canbox that reports the car's speed to the head unit; many profiles do
  * The advanced mode needs root with the Vector module. It puts the speed into Android's own GPS, which keeps running. Positions are then also steadied while GPS works, and apps see no mock location
* Real sleep (experimental, in Settings > Developer): the firmware keeps the processor awake while the car is parked, which drains the battery. This lets it really sleep and measures whether that helped. Needs root and Vector (LSPosed)

### Phone and Wi-Fi
* Wi-Fi with Bluetooth: joins your phone's hotspot as soon as the phone connects via Bluetooth. Normally that takes a long time
* Android Auto popup fix: gets rid of the "Connecting to Android Auto" notification that is stuck on the phone. While it is on, CarLink is disabled, including wired Android Auto

### Launcher, buttons and screen
* Default launcher: use the one you want, even though DUDUOS and others force their own
* Keep DUDU usable (experimental): shows your launcher on top of DUDU, so that DUDU's settings and system info keep working
* DUDU settings as an app of its own, so that you can open them from any launcher (found under Default launcher)
* Assistant button fix: pick your assistant once, instead of being asked every time you press the button
* Extra Dim fix: the head unit sometimes forgets that Extra Dim is on when you get back into the car, and you get flashbanged at night. This turns it back on

### Privacy
Needs root. Nothing here is changed unless you choose it.
* GPS assistance: the firmware asks a server in China for satellite data, which often fails in other countries. You can use public stations near you instead, or turn it off
* Internet check: ask only Google and not Huawei, like most phones do
* File Manager sharing: DUDU's File Manager can share files over Wi-Fi without a password, so anyone on the same network can read, change and delete them. This can be blocked

### Other
* All features are in one list that shows their state and what access they need
* New versions can be installed from within the app
* An event history shows what FYT++ did and when
* Light and dark theme

<details>
<summary>Tools under Settings > Developer</summary>

* Canbox logger (decodes Raise Hyundai/Kia)
* Generic diagnostics, call diagnostics, microphone test and Wi-Fi lab
* Canbox update retry (experimental)
* Canbox extras, only for a Raise canbox with patched firmware in a Hyundai i30 PD

</details>

## Requirements
* Root (recommended), Shizuku or ADB. Several features also work without any of them; auto-start needs one
* Android 9 or newer
* FYT device (UIS7870, UIS7862, UIS7862S, UIS8581A, DUDU etc)

Be noted that it only has been tested with DUDU 7 (UIS7870). I take no responsibility for issues,
although nothing worse than simply the feature to not working should occur.

## Installation
1. Download and install the latest APK from [releases](https://github.com/MrEAlderson/FytPlusPlus/releases)
2. Select root (recommended), Shizuku or ADB under **Settings > Access**
   1. You don't know what to do? Then use [adb-auto-enable](https://github.com/mouldybread/adb-auto-enable). HOWEVER: Root is needed for all features ([how to root DUDU 7](HowTo-Root.md)), although this is the simplest way to get most out of FYT++ going
