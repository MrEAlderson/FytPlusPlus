# How to root DUDU 7 / FYT7870

## Important
- You will have to do this after every update, since it gets removed automatically
- **WARNING:** I have heard that the auto updater in the DUDU settings can cause a bootloop with root!! Always install updates with an usb stick if your headunit is rooted
- You won't lose any files or settings
- **Tip:** Installing the wrong Magisk module can cause bootloops. If this is ever the case, hold the "volume down" button on your steering wheel right before the dudu logo appears on boot and hold it. If your steering wheel buttons don't run through a canbox, I *assume* that connecting a keyboard via USB and clicking its "volume down" could work as well

## Instructions
<img height="344" alt="image" src="https://github.com/user-attachments/assets/5a41372e-186d-456d-8189-658c49d3de15" />

1. **On PC:** Download the zip file of your firmware version from the forum
   1. Open it. Inside is another large zip file called "6318_1.zip" or similar. Open that one
   2. Inside is a "payload.bin". Drag that out. You will need it next
   3. Use [payload dumper](https://github.com/rhythmcache/payload-dumper-gui) to get the boot.img
2. **On headunit:** Install [magisk](https://github.com/topjohnwu/magisk/releases)
   1. Open magisk, click on install, select the boot.img
   2. You will get another file. Move it to your pc
3. Connect your PC with the usb D port as on the screenshot. Only that one works!
4. **On headunit:** Open the android dev settings
   1. The pin is 7870
   2. The first setting at the top of the menu says something with host. Enable it
6. **On PC:** Download [adb](https://developer.android.com/tools/releases/platform-tools) and open your console/terminal inside it
   1. Run `adb list` (or `./adb list` on windows). It should list a device
   2. If not, you either need another cable, the dev setting is not on, or you used the wrong port
   3. My laptop has a usb C port and I had to do something weird to make it work: PORT D --> ([USB A to C adapter](https://m.media-amazon.com/images/I/61cvVlRFxnL._AC_SL1500_.jpg)) --> ([USB C to A cable](https://i5.walmartimages.com/asr/efd7b802-a673-46e8-9339-a275ab2603ba.77ec191b916ad4a518d82ec585a2ab85.jpeg)) --> ([USB C hub](https://m.media-amazon.com/images/I/71Z9T0VgGyL.jpg)) --> Laptop
7. Make sure you have the patched file from magisk on your PC!
8. **On PC:** Run `adb reboot-bootloader` (with ./ on windows)
   1. Your headunit's screen should turn black
   2. `adb list` should list your device again. If not, wait a little bit until it does
   3. Run `fastboot.exe flash boot_a .\magisk_patched--.....img`
   4. Run `fastboot.exe flash boot_b .\magisk_patched--.....img`
   5. Run `fastboot.exe reboot`

Your device is now rooted
