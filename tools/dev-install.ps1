# Builds nothing: installs the debug APK on a Xiaomi/HyperOS phone and accepts the security prompt (without ticking "remember").
param([string]$Apk = "$PSScriptRoot\..\app\build\outputs\apk\debug\app-debug.apk")
$Apk = (Resolve-Path $Apk).Path
$job = Start-Job { param($a) adb install -r $a 2>&1 } -ArgumentList $Apk
Start-Sleep 2.2
# The HyperOS dialog shows "Instalar" at this spot on a 1220x2712 screen; harmless elsewhere.
adb shell input tap 351 2474
Wait-Job $job -Timeout 90 | Out-Null
Receive-Job $job
