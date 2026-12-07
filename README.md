<h1><img align="center" src="https://github.com/user-attachments/assets/29faeed9-c42d-424c-b427-b6f92b1ce479" style="height: 2em; vertical-align: middle;" alt="Fyt++"></h1>
A utility app for FYT-based android headunits, such as 7870, 7862 and alike. Best known by DUDOS / DUDUAUTO.

### Screenshots

<p align="center">
  <img src="https://github.com/user-attachments/assets/1f8a7640-678a-46ce-8ca2-bc0dd884904d" width="48%" />
&nbsp;
  <img src="https://github.com/user-attachments/assets/cee991e2-8042-4507-bf8f-f0c12b8666d0" width="48%" /> 
</p>


### Features
* Auto-start apps
  * They start in the background as far as possible with reduced pop-ins
  * Optionally only make them start if you have internet connection
  * Choose between app's and services
  * Prevents FYT's auto killer for best stability:
    * Built-in keep alive
    * Supports fast-boot and cold-boot
* Change your launcher
  * DUDUOS and others have hidden code that enforces you to use their launcher
  * We overcome that and let you changed it anyways
  * However: DUDUOS's settings may break, although it's still stable to use. We are working on improving it
* Fast wifi-connect
  * Scenario: You automated hotspot starting on your phone when you connect via bluetooth to your headunit
  * The FYT would take a long time until it finally connects with your phone's hotspot
  * Fixed using this feature
* Fixes desynced extra dim
  * The headunit is very bright during the night
  * "extra dim" or "extra dark" in android lets you darken the screen even more
  * But it has a bug: Even when you have it on and re-enter the car, the headunit can start without working
  * Result: You get flashbanged and must scroll through the settings
  * Fixed using this feature
* Fixes a broken assistant button
  * Pressing it asks which app to use every time
  * Choose your assistant once and the button opens it
  * With Root, Shizuku or ADB no further setup is needed, otherwise pick FYT++ as "Always" once
  * Assistants with an overlay (an Android voice interaction service) show it; others open full screen
  * Hides Android's screen-edge flash by not letting the assistant read the screen (can be switched off)

<br />

### Requirements
* Root (recommended), Shizuku or ADB
* Android 9 or newer
* FYT device (UIS7870, UIS7862, UIS7862S, UIS8581A, DUDU etc)

Be noted that it only has been tested with DUDU 7 (UIS7870). I take no responsibility for issues,
although nothing worse than simply the feature to not working should occur.

<br />

### Installation
1. Download and install the latest APK from [releases](https://github.com/MrEAlderson/FytPlusPlus/releases)
2. Select root (recommended), Shizuku or ADB on the access page
   1. You don't know what to do? Then use [adb-auto-enable](https://github.com/mouldybread/adb-auto-enable). HOWEVER: Root is needed for all features, although this is the simplest way to get most out of FYT++ going
3. (Recommended): Go to "Misc" and enable "Keep FYT++ alive during sleep". This should improve the app's stability
