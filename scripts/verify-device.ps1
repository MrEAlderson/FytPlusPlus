<#
.SYNOPSIS
    Read-only diagnostics for FYT++ on a FYT head unit (FYT 7870 / DUDU7).

.DESCRIPTION
    Collects everything the HANDOFF.md device checklist needs in one run. Only reads state
    (getprop, dumpsys, logcat -d, pm list); it changes nothing on the device.

    Typical flow:
      1. Install the release APK, open FYT++ once, select an access mode.
      2. Do an ACC off/on cycle (and connect Bluetooth if you use Wi-Fi-on-BT).
      3. Run this script and read the "Verdict" lines.

.PARAMETER Serial
    adb serial (from `adb devices`), e.g. 192.168.1.50:5555. Optional if only one device is attached.

.PARAMETER OutFile
    Where to save the full report. Defaults to fytplusplus-device-report.txt in the current folder.

.EXAMPLE
    .\scripts\verify-device.ps1
    .\scripts\verify-device.ps1 -Serial 192.168.1.50:5555
#>
param(
    [string]$Serial = "",
    [string]$OutFile = "fytplusplus-device-report.txt"
)

$ErrorActionPreference = "Continue"
$Package = "de.marcely.fytplusplus"

$adb = $null
$cmd = Get-Command adb -ErrorAction SilentlyContinue
if ($null -ne $cmd) { $adb = $cmd.Source }
if ($null -eq $adb) {
    $candidate = Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe"
    if (Test-Path $candidate) { $adb = $candidate }
}
if ($null -eq $adb) {
    Write-Error "adb not found. Install Android platform-tools or add adb to PATH."
    exit 1
}

function Invoke-Adb {
    param([string[]]$AdbArgs)
    $all = @()
    if ($Serial -ne "") { $all += @("-s", $Serial) }
    $all += $AdbArgs
    $out = & $adb @all 2>&1 | ForEach-Object { "$_" }
    return ($out -join "`n")
}

function Invoke-Shell {
    param([string]$Command)
    return Invoke-Adb @("shell", $Command)
}

$report = New-Object System.Collections.Generic.List[string]
function Add-Section {
    param([string]$Title, [string]$Body)
    $report.Add("")
    $report.Add("===== $Title =====")
    $report.Add($Body)
}
$verdicts = New-Object System.Collections.Generic.List[string]
function Add-Verdict {
    param([string]$Text)
    $verdicts.Add($Text)
}

# ---------------------------------------------------------------- device
$devices = Invoke-Adb @("devices", "-l")
Add-Section "adb devices" $devices
$state = (Invoke-Adb @("get-state")).Trim()
if ($state -ne "device") {
    Write-Error "No usable device (adb get-state: '$state'). Connect the head unit (USB or 'adb connect <ip>:5555')."
    exit 1
}

$props = @(
    "ro.build.version.release", "ro.build.version.sdk", "ro.fyt.platform", "syu.fyt.platform",
    "ro.product.model", "ro.build.display.id",
    "ro.adb.secure", "service.adb.tcp.port", "persist.adb.tcp.port",
    "persist.lsec.launcher",
    # DUDU7 / Unisoc specifics (seen on a real FYT 7870 DUDU7, firmware DUDU7870_2609291559)
    "ro.customize.model", "ro.fota.version", "ro.dalvik.vm.native.bridge",
    "persist.lsec.cleanup_when_sleep", "persist.lsec.appid_ignore", "ro.fyt.sleep_airplane",
    "persist.sys.pwctl.enable", "persist.sys.pwctl.bgclean", "persist.sys.pwctl.appidle", "persist.sys.pwctl.appidle.force",
    "persist.duduos.launcher.mode", "sys.navi.packagename"
)
$propLines = @()
$propValues = @{}
foreach ($p in $props) {
    $v = (Invoke-Shell "getprop $p").Trim()
    $propValues[$p] = $v
    $propLines += "$p = $v"
}
Add-Section "System properties" ($propLines -join "`n")

if ($propValues["ro.fyt.platform"] -eq "" -and $propValues["syu.fyt.platform"] -eq "") {
    Add-Verdict "WARN  Neither ro.fyt.platform nor syu.fyt.platform is set: FYT++ will show the 'not supported' dialog."
} else {
    Add-Verdict "OK    FYT platform detected."
}

switch ($propValues["ro.adb.secure"]) {
    "0" { Add-Verdict "OK    ro.adb.secure=0: ADB mode (no RSA auth) can work." }
    "1" { Add-Verdict "WARN  ro.adb.secure=1: ADB mode will report 'authorization required'. Use Root or Shizuku." }
    default { Add-Verdict "INFO  ro.adb.secure not set; ADB mode result depends on adbd defaults." }
}
$tcpPort = $propValues["service.adb.tcp.port"]
if ($tcpPort -eq "" -or $tcpPort -eq "-1" -or $tcpPort -eq "0") { $tcpPort = $propValues["persist.adb.tcp.port"] }
if ($tcpPort -eq "" -or $tcpPort -eq "-1" -or $tcpPort -eq "0") {
    Add-Verdict "INFO  adbd TCP port not set: ADB mode needs adb over TCP enabled (e.g. port 5555)."
} else {
    Add-Verdict "INFO  adbd TCP port: $tcpPort (enter this in the Access tab)."
}

# ---------------------------------------------------------------- package
$pkgList = Invoke-Shell "pm list packages $Package"
if ($pkgList -notmatch [regex]::Escape($Package)) {
    Add-Verdict "FAIL  FYT++ ($Package) is not installed."
}
$pkgDump = Invoke-Shell "dumpsys package $Package"
$interesting = ($pkgDump -split "`n") | Where-Object { $_ -match "versionName|stopped=|enabled=|AutoStartReceiver|AutoStartAlarmReceiver|WifiBluetoothReceiver|ShizukuProvider" }
Add-Section "Package state" ($interesting -join "`n")
if ($pkgDump -match "stopped=true") {
    Add-Verdict "FAIL  Package is in STOPPED state (force-stopped, e.g. by the FYT sleep task killer). It receives no broadcasts and has no alarms until opened. Add FYT++ to the FYT 'do not kill on sleep' list."
} elseif ($pkgDump -match "stopped=false") {
    Add-Verdict "OK    Package is not force-stopped."
}

# ---------------------------------------------------------------- access methods
$su = (Invoke-Shell "command -v su || which su").Trim()
Add-Section "su binary" $su
if ($su -match "/su") { Add-Verdict "INFO  su binary present at $su (Root mode possible)." } else { Add-Verdict "INFO  No su binary found (Root mode unavailable)." }

$shizuku = (Invoke-Shell "pidof shizuku_server").Trim()
Add-Section "Shizuku server pid" $shizuku
if ($shizuku -match "^\d+") { Add-Verdict "INFO  Shizuku server is running (pid $shizuku)." } else { Add-Verdict "INFO  Shizuku server not running (must be started after every boot unless started via root)." }

# ---------------------------------------------------------------- sleep cleanup / power control (P1-7)
if ($propValues["ro.dalvik.vm.native.bridge"] -match "zygisk") {
    Add-Verdict "INFO  Magisk with Zygisk detected (native bridge libzygisk.so): Root mode is available; grant FYT++ in Magisk."
}
if ($propValues["persist.lsec.cleanup_when_sleep"] -eq "true") {
    if ($propValues["persist.lsec.appid_ignore"] -match [regex]::Escape($Package)) {
        Add-Verdict "OK    Sleep cleanup is on, but FYT++ is in persist.lsec.appid_ignore."
    } else {
        Add-Verdict "WARN  persist.lsec.cleanup_when_sleep=true and FYT++ is NOT in persist.lsec.appid_ignore ($($propValues['persist.lsec.appid_ignore'])). The firmware likely kills/force-stops FYT++ on ACC-off, so ACCON/alarms are lost until the app is opened. Check the package 'stopped' state after a sleep cycle."
    }
}
if ($propValues["persist.sys.pwctl.enable"] -eq "1" -and $propValues["persist.sys.pwctl.bgclean"] -eq "1") {
    Add-Verdict "INFO  Unisoc power controller is active (pwctl bgclean=1, appidle.force=$($propValues['persist.sys.pwctl.appidle.force'])): background apps may be cleaned/idled. Exempt FYT++ from battery optimization if the firmware offers it."
}
if ($propValues["ro.fyt.sleep_airplane"] -eq "1") {
    Add-Verdict "INFO  ro.fyt.sleep_airplane=1: Wi-Fi/BT are off during sleep and come back after ACC-on; Wi-Fi-dependent auto-start items wait for the reconnect."
}
if ($propValues["persist.lsec.launcher"] -eq "") {
    Add-Verdict "INFO  persist.lsec.launcher is unset (DUDU firmwares use persist.duduos.launcher.*): the launcher tab's FYT property write likely has no effect here; the Android home activity is what counts."
}

# ---------------------------------------------------------------- broadcasts (P1-7)
$broadcasts = Invoke-Shell "dumpsys activity broadcasts history"
$bLines = ($broadcasts -split "`n")
$accLines = $bLines | Where-Object { $_ -match "ACCON|ACCOFF|glsx|systemui\.bt|BOOT_COMPLETED" } | Select-Object -First 60
Add-Section "Broadcast history (ACC / BT / BOOT)" ($accLines -join "`n")
if (($accLines | Where-Object { $_ -match "com\.glsx\.boot\.ACCON" }).Count -gt 0) {
    Add-Verdict "OK    com.glsx.boot.ACCON seen in broadcast history (the firmware sends it)."
    if (($bLines | Where-Object { $_ -match "fytplusplus" }).Count -gt 0) {
        Add-Verdict "OK    FYT++ appears as a broadcast receiver in history."
    } else {
        Add-Verdict "WARN  ACCON was sent but FYT++ does not appear as a receiver. The firmware may send it as an implicit background broadcast. Check logcat below; if AutoStartReceiver never logs, dynamic registration from a foreground service is needed."
    }
} else {
    Add-Verdict "INFO  No ACCON in broadcast history. Do an ACC off/on cycle and run again (history is short), or the firmware uses a different action name (look for 'acc' entries above)."
}
$accNames = $bLines | Where-Object { $_ -match "(?i)act=\S*acc\S*" } | ForEach-Object { if ($_ -match "act=(\S+)") { $Matches[1] } } | Sort-Object -Unique
if ($accNames) { Add-Section "ACC-like actions seen" ($accNames -join "`n") }

# ---------------------------------------------------------------- alarms (P1-4)
$alarms = Invoke-Shell "dumpsys alarm"
$alarmLines = ($alarms -split "`n") | Where-Object { $_ -match "fytplusplus" } | Select-Object -First 30
Add-Section "Alarms for FYT++" ($alarmLines -join "`n")
if (($alarmLines | Where-Object { $_ -match "ELAPSED_WAKEUP|RTC_WAKEUP" }).Count -gt 0) {
    Add-Verdict "WARN  A *_WAKEUP alarm is registered for FYT++ (expected non-wakeup ELAPSED). Is an old build installed?"
} elseif ($alarmLines.Count -gt 0) {
    Add-Verdict "OK    Periodic alarm registered (non-wakeup)."
} else {
    Add-Verdict "INFO  No FYT++ alarm registered (periodic check disabled, or the app was force-stopped)."
}

# ---------------------------------------------------------------- Wi-Fi fast connect
$wifiStatus = Invoke-Shell "cmd wifi status"
Add-Section "cmd wifi status" $wifiStatus
$savedNetworks = Invoke-Shell "cmd wifi list-networks"
Add-Section "Saved Wi-Fi networks (cmd wifi list-networks)" $savedNetworks
$country = (Invoke-Shell "cmd wifi get-country-code").Trim()
$throttle = (Invoke-Shell "settings get global wifi_scan_throttle_enabled").Trim()
$airplane = (Invoke-Shell "settings get global airplane_mode_on").Trim()
Add-Section "Wi-Fi settings" "country code: $country`nwifi_scan_throttle_enabled: $throttle`nairplane_mode_on: $airplane"
if ($savedNetworks -match "Exception") {
    Add-Verdict "WARN  'cmd wifi list-networks' failed over adb; FYT++ then skips its 'is the hotspot saved?' check."
}
if ($country -match "code:\s*(00)?\s*$" -or $country -match "null") {
    Add-Verdict "INFO  No Wi-Fi country code set ($country): 5 GHz channels are scanned passively (slower) and some may be unusable. A 2.4 GHz phone hotspot is found faster."
}
Add-Verdict "INFO  App Wi-Fi scan throttling: $(if ($throttle -eq '0') { 'off' } else { 'on (default)' }). FYT++ scans via 'cmd wifi start-scan', which is exempt either way."

# ---------------------------------------------------------------- Extra Dim
# Run this right when the screen does not match the Extra Dim setting: it shows which layer is out of step.
$rbcActivated = (Invoke-Shell "settings get secure reduce_bright_colors_activated").Trim()
$rbcLevel = (Invoke-Shell "settings get secure reduce_bright_colors_level").Trim()
$rbcPersist = (Invoke-Shell "settings get secure reduce_bright_colors_persist_across_reboots").Trim()
$setupComplete = (Invoke-Shell "settings get secure user_setup_complete").Trim()
Add-Section "Extra Dim settings" "reduce_bright_colors_activated: $rbcActivated`nreduce_bright_colors_level: $rbcLevel`nreduce_bright_colors_persist_across_reboots: $rbcPersist`nuser_setup_complete: $setupComplete"
$colorDisplay = Invoke-Shell "dumpsys color_display"
Add-Section "dumpsys color_display" $colorDisplay
Add-Section "SurfaceFlinger color matrix" (Invoke-Shell "dumpsys SurfaceFlinger | grep -i colorTransformMatrix")
if ($setupComplete -ne "1") {
    Add-Verdict "WARN  user_setup_complete is '$setupComplete' (not 1): Android's ColorDisplayService waits for it and applies no Extra Dim change until then."
}
$rbcService = $null
if ($colorDisplay -match "(?s)Reduce bright colors:\s*Activated:\s*(true|false)") { $rbcService = $Matches[1] }
$rbcWanted = if ($rbcActivated -eq "1") { "true" } else { "false" }
if ($null -eq $rbcService) {
    Add-Verdict "INFO  Could not read Extra Dim from 'dumpsys color_display' (see that section)."
} elseif ($rbcService -ne $rbcWanted) {
    Add-Verdict "WARN  Extra Dim setting is $rbcActivated but ColorDisplayService has Activated: $rbcService. Android missed a change; 'Re-apply now' in FYT++ fixes it."
} else {
    Add-Verdict "INFO  Extra Dim: setting and ColorDisplayService agree (Activated: $rbcService). If the screen does not match right now, the display hardware lost the tint; 'Re-apply now' in FYT++ fixes it."
}

# ---------------------------------------------------------------- CarLink (wireless Android Auto / CarPlay)
# Best run while the phone shows "Connecting to Android Auto" with "Disable CarLink" switched on.
$carLinkPkg = Invoke-Shell "dumpsys package com.syu.carlink | grep -iE 'versionName|flags=|installed=|enabled='"
Add-Section "CarLink package" $carLinkPkg
$carLinkPs = Invoke-Shell "ps -A -o USER,PID,PPID,NAME | grep -iE 'carlink|zlink|carplay|blink|gocsdk|com\.syu\.bt|hostapd'"
Add-Section "CarLink / Bluetooth module processes" $carLinkPs
$carLinkApps = Invoke-Shell "pm list packages | grep -iE 'carlink|zlink|zjinnova|carplay|androidauto|projection|easyconn|carbit'"
Add-Section "Possible Android Auto / CarPlay apps" $carLinkApps
Add-Section "CarLink / Bluetooth properties" (Invoke-Shell "getprop | grep -iE 'carlink|zlink|blink|fyt\.bluetooth|rw\.zj|lsec\.(disable_apps|iphone|bt|carlink)|init\.svc'")
Add-Section "Bluetooth module serial ports" (Invoke-Shell "ls -lZ /dev/auto_serial /dev/rf_serial /dev/BT_serial /dev/zj_bt_serial /dev/pts 2>&1")
Add-Section "Who has the serial ports open (needs root)" (Invoke-Shell "su -c 'for d in /proc/[0-9]*; do ls -l `$d/fd 2>/dev/null | grep -qE `"pts/|ptmx|ttyS|serial`" && echo `$d `$(cat `$d/comm)  `$(ls -l `$d/fd 2>/dev/null | grep -oE `"/dev/(pts/[0-9]+|ptmx|ttyS[0-9]+|[A-Za-z_]*serial)`" | sort -u); done'")
$btAa = Invoke-Shell "dumpsys bluetooth_manager | grep -iE '4de17a00|android ?auto|carlink'"
Add-Section "Android Auto service in Android's Bluetooth" $btAa
$carLinkRuns = ($carLinkPs -split "`n") | Where-Object { $_ -match "com\.syu\.carlink(\s|:|$)" }
if ($carLinkPkg -match "PERSISTENT") {
    Add-Verdict "INFO  com.syu.carlink is a PERSISTENT app: disabling or force-stopping it does not end its process."
}
if ($carLinkRuns) {
    Add-Verdict "WARN  com.syu.carlink is running and can answer the phone. If 'Disable CarLink' is on, restart the unit."
} else {
    Add-Verdict "INFO  com.syu.carlink is not running. If the phone still shows 'Connecting to Android Auto', the offer comes from elsewhere (see the CarLink sections) or from the phone's memory of the car: remove the car in Android Auto, unpair and pair again."
}
if ($btAa) {
    Add-Verdict "WARN  Android's own Bluetooth stack mentions an Android Auto service; see 'Android Auto service in Android's Bluetooth'."
}

# ---------------------------------------------------------------- logs
$log = Invoke-Adb @("logcat", "-d", "-v", "time", "-s",
    "AutoStartReceiver:*", "AutoStartExecutor:*", "AutoStartCoordinator:*",
    "WifiBluetoothReceiver:*", "WifiFastConnect:*", "ExtraDimResync:*", "CarLinkDisableManager:*", "AppScope:*")
$logLines = ($log -split "`n") | Select-Object -Last 200
Add-Section "FYT++ logcat (last 200 lines)" ($logLines -join "`n")
if (($logLines | Where-Object { $_ -match "Received broadcast action: com\.glsx\.boot\.ACCON" }).Count -gt 0) {
    Add-Verdict "OK    AutoStartReceiver received ACCON (P1-7 resolved: manifest receiver works)."
}
if (($logLines | Where-Object { $_ -match "Uncaught exception in background job" }).Count -gt 0) {
    Add-Verdict "FAIL  Uncaught background exception logged by AppScope. See the logcat section."
}
$btEvents = $logLines | Where-Object { $_ -match "Bluetooth event: " }
if ($btEvents.Count -gt 0) {
    Add-Verdict "OK    FYT Bluetooth event received $($btEvents.Count)x. Its extras (for telling connect from disconnect) are logged: $(($btEvents | Select-Object -Last 1) -replace '^.*Bluetooth event: ', '')"
} else {
    Add-Verdict "INFO  No FYT Bluetooth event logged yet. Connect the phone via Bluetooth with the display on and run again."
}
$fastConnect = $logLines | Where-Object { $_ -match "WifiFastConnect" -and $_ -match "Connected to Wi-Fi|not found|not saved|visible but|Stopped|Failed|Wi-Fi is off" } | Select-Object -Last 1
if ($fastConnect) { Add-Verdict "INFO  Last Wi-Fi fast connect: $($fastConnect -replace '^.*WifiFastConnect\(\s*\d+\):\s*', '')" }
if (($logLines | Where-Object { $_ -match "Privileged scan failed" }).Count -gt 0) {
    Add-Verdict "WARN  'cmd wifi start-scan' failed in the selected access mode; FYT++ fell back to throttled app scans. See the logcat section."
}
if (($logLines | Where-Object { $_ -match "Received broadcast action: com\.glsx\.boot\.ACCOFF" }).Count -gt 0) {
    Add-Verdict "OK    AutoStartReceiver received ACCOFF (fast connect stops and never re-enables Wi-Fi while the car switches off)."
}
$extraDim = $logLines | Where-Object { $_ -match "ExtraDimResync" -and $_ -match "re-applied|Re-sent|re-apply|Skipped|Could not|Failed|another app|not available" } | Select-Object -Last 1
if ($extraDim) { Add-Verdict "INFO  Last Extra Dim re-apply: $($extraDim -replace '^.*ExtraDimResync\(\s*\d+\):\s*', '')" }
if (($logLines | Where-Object { $_ -match "Skipping auto-start from" }).Count -gt 0) {
    Add-Verdict "INFO  Duplicate auto-start triggers were coalesced (expected on cold boot: BOOT + ACCON)."
}

# ---------------------------------------------------------------- battery (P1-4)
$battery = Invoke-Shell "dumpsys batterystats --charged $Package"
$wake = ($battery -split "`n") | Where-Object { $_ -match "(?i)wake|alarm" } | Select-Object -First 30
Add-Section "Battery stats (wakeups/alarms)" ($wake -join "`n")

# ---------------------------------------------------------------- output
$header = @("FYT++ device report", "Generated: $(Get-Date -Format s)", "", "Verdict:") + ($verdicts | ForEach-Object { "  $_" })
$full = ($header + $report) -join "`r`n"
Set-Content -Path $OutFile -Value $full -Encoding UTF8

Write-Output "Verdict:"
$verdicts | ForEach-Object { Write-Output "  $_" }
Write-Output ""
Write-Output "Full report saved to $((Resolve-Path $OutFile).Path)"
