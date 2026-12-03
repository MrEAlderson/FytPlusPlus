# Fyt++
A utility app for FYT-based android headunits, such as 7870, 7862 and alike. Best known by DUDOS / DUDUAUTO.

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

### Requirements
* Root (recommended), Shizuku or ADB
* Android 9 or newer
* FYT device (UIS7870, UIS7862, UIS7862S, UIS8581A, DUDU etc)

Be noted that it only has been tested with DUDU 7 (UIS7870). I take no responsibility for issues,
although nothing worse than simply the feature to not working should occur.

### Installation
1. Download and install the latest APK from [releases](https://github.com/MrEAlderson/FytPlusPlus/releases)
2. Select root (recommended), Shizuku or ADB on the access page
   1. You don't know what to do? Then use [adb-auto-enable](https://github.com/mouldybread/adb-auto-enable). HOWEVER: Root is needed for all features, although this is the simplest way to get most out of FYT++ going
3. (Recommended): Go to "Misc" and enable "Keep FYT++ alive during sleep". This should improve the app's stability