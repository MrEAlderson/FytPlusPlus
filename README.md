<h1><img align="center" src="https://github.com/user-attachments/assets/29faeed9-c42d-424c-b427-b6f92b1ce479" style="height: 2em; vertical-align: middle;" alt="Fyt++"></h1>
A utility app for FYT-based android headunits, such as 7870, 7862 and alike. Best known by DUDOS / DUDUAUTO.

### Screenshots

<p align="center">
  <img width="48%" alt="Screenshot of: Wi-Fi with Bluetooth" src="https://github.com/user-attachments/assets/0083d9a1-b649-4cf6-b23e-a5c8b20bc3fb" />
  &nbsp;
  <img width="48%" alt="Screenshot of: De-esser" src="https://github.com/user-attachments/assets/c071f6c1-37a1-4be0-95c1-fbdc041ebb0c" />
  <img width="48%"alt="Screenshot of: Assistant button fix" src="https://github.com/user-attachments/assets/bec2ceb3-17f6-4aed-b41c-9917978ebd9e" />
  &nbsp;
  <img width="48%" alt="Screenshot of: Auto start" src="https://github.com/user-attachments/assets/4820c743-fd72-489a-a894-231195c6bdc6" />
</p>


### Features

**Your head unit, the way it should have worked from the start.** Fix the daily annoyances, make your music sound better and decide what happens when you turn the key.

#### 🚀 Starts with your car
* **Auto-start** your apps, screens and services, after a normal boot as well as a fast boot
* **Stays out of your way:** apps start in the background, with an experimental hidden screen (root) against splash screens
* **Only when it makes sense:** optionally wait for a Wi-Fi internet connection
* **Keeps them running:** optional periodic checks start apps again that the firmware killed
* **Low battery warning:** tells you when the car battery gets low, with a limit you choose and a history of the last 7 days. Measures nothing while the car is off
* **Survives sleep:** FYT++ protects itself from the firmware's app killer
* **Dead sound fix:** when the sound chip loses its settings, for example while the engine starts, the sound comes back by itself instead of after a reboot. Needs root and a unit with the AK7739 sound chip

#### 📍 Keeps your position in tunnels
* **Tunnel positioning:** when GPS is lost, the position moves on with the car's speed from the canbox, for every navigation app. Needs a Raise Hyundai/Kia canbox that reports speed

Its advanced mode needs root with the Vector module: the speed then goes into Android's own GPS, which keeps running, so positions are also steadied while GPS works and apps see no mock location.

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
* **DUDU settings as an app** *(under Default launcher)*: open them from any launcher, without going through DUDU's own
* **Assistant button fix:** pick your assistant once, instead of being asked on every press
* **Extra Dim fix:** no more night-time flashbang because the screen forgot it should be dimmed

#### 🧰 Made to be easy
* **Clear overview:** every feature in one list, with its current state and what access it needs
* **Built-in updates:** get new versions right in the app
* **Event history:** see what FYT++ did and when, and filter for problems
* **Real sleep** *(experimental, Settings > Developer)*: the firmware keeps the processor awake while the car is parked, which drains the battery. This lets it really sleep, and measures whether that helped. Needs root and Vector (LSPosed)
* **For tinkerers** (Settings > Developer): canbox logger (decodes Raise Hyundai/Kia), generic and call diagnostics, and the canbox extras (only for a Raise canbox in a Hyundai i30 PD)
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
