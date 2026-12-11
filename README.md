<h1><img align="center" src="https://github.com/user-attachments/assets/29faeed9-c42d-424c-b427-b6f92b1ce479" style="height: 2em; vertical-align: middle;" alt="Fyt++"></h1>
A utility app for FYT-based android headunits, such as 7870, 7862 and alike. Best known by DUDOS / DUDUAUTO.

### Screenshots

<p align="center">
  <img src="https://github.com/user-attachments/assets/1f8a7640-678a-46ce-8ca2-bc0dd884904d" width="48%" />
&nbsp;
  <img src="https://github.com/user-attachments/assets/cee991e2-8042-4507-bf8f-f0c12b8666d0" width="48%" /> 
</p>


### Features

**Your head unit, the way it should have worked from the start.** Fix the daily annoyances, make your music sound better and decide what happens when you turn the key.

#### 🚀 Starts with your car
* **Auto-start** your apps, screens and services, after a normal boot as well as a fast boot
* **Stays out of your way:** apps start in the background, with an experimental hidden screen (root) against splash screens
* **Only when it makes sense:** optionally wait for a Wi-Fi internet connection
* **Keeps them running:** optional periodic checks start apps again that the firmware killed
* **Survives sleep:** FYT++ protects itself from the firmware's app killer

#### 🔊 Sounds better on the road
* **Speed-adaptive volume:** louder as you drive faster, with a curve you drag into shape
* **Adaptive leveler:** quiet songs come up, sudden peaks are held back
* **Loudness compensation:** keeps bass and treble full at low volume
* **De-esser:** softens harsh "s" sounds

The leveler and de-esser have a simple mode without root. Their advanced modes need root and load an effect into the head unit's audio system (supported units only). A fault there can stop the sound until you reboot, and the app asks before switching it on.

#### 📶 Connects by itself
* **Wi-Fi with Bluetooth:** as soon as your phone connects via Bluetooth, the head unit joins its hotspot, without the long wait
* **Android Auto popup fix**: stops the phone's stuck "Connecting to Android Auto" notification. It disables CarLink, including wired Android Auto, while it is on

#### 🏠 Your home screen and buttons
* **Choose your launcher,** even if DUDUOS or another firmware insists on its own
* **Keep DUDU usable** *(experimental)*: shows your launcher on top of DUDU, so DUDU's settings and system info keep working
* **Assistant button fix:** pick your assistant once, instead of being asked on every press
* **Extra Dim fix:** no more night-time flashbang because the screen forgot it should be dimmed

#### 🧰 Made to be easy
* **Clear overview:** every feature in one list, with its current state and what access it needs
* **Built-in updates:** get new versions right in the app
* **Event history:** see what FYT++ did and when, and filter for problems
* **For tinkerers:** canbox logger (decodes Raise Hyundai/Kia) and diagnostics export
* Light and dark theme

<br />

### Requirements
* Root (recommended), Shizuku or ADB. Several features also work without any of them; auto-start needs one
* Android 9 or newer
* FYT device (UIS7870, UIS7862, UIS7862S, UIS8581A, DUDU etc)

Be noted that it only has been tested with DUDU 7 (UIS7870). I take no responsibility for issues,
although nothing worse than simply the feature to not working should occur.

<br />

### Installation
1. Download and install the latest APK from [releases](https://github.com/MrEAlderson/FytPlusPlus/releases)
2. Select root (recommended), Shizuku or ADB under **Settings > Access**
   1. You don't know what to do? Then use [adb-auto-enable](https://github.com/mouldybread/adb-auto-enable). HOWEVER: Root is needed for all features ([how to root DUDU 7](HowTo-Root.md)), although this is the simplest way to get most out of FYT++ going
