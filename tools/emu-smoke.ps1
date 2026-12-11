# Smoke test on the Android emulator before a release: installs the APK, turns Accessibility back on, opens Digit,
# and fails if the app crashed or is not running. Saves a screenshot to tools\emu-out\.
# Use: .\tools\emu-smoke.ps1 [-Apk app\build\outputs\apk\release\app-release.apk] [-Serial emulator-5554]
param(
  [string]$Apk = "app\build\outputs\apk\release\app-release.apk",
  [string]$Serial = "emulator-5554",
  [int]$Wait = 20
)
$ErrorActionPreference = "Stop"
$pkg = "ai.digit.agent"
$out = Join-Path $PSScriptRoot "emu-out"
New-Item -ItemType Directory -Force $out | Out-Null

if (-not ((adb devices) -match "^$Serial\s+device")) { Write-Error "Emulador $Serial não está ligado. Ligue com: emulator -avd digit34 -no-snapshot-load -no-boot-anim -gpu swiftshader_indirect" }
if (-not (Test-Path $Apk)) { Write-Error "APK não encontrado: $Apk" }

Write-Host "Instalando $Apk…"
adb -s $Serial install -r $Apk | Out-Null
# Reinstalling turns Accessibility off.
adb -s $Serial shell settings put secure enabled_accessibility_services "$pkg/com.harnessmobile.app.device.HarnessAccessibilityService"
adb -s $Serial shell settings put secure accessibility_enabled 1
adb -s $Serial logcat -c
adb -s $Serial shell am start -n "$pkg/com.harnessmobile.app.ui.MainActivity" | Out-Null
Write-Host "Esperando $Wait s (o emulador é lento)…"
Start-Sleep $Wait

$problems = @()
$procId = (adb -s $Serial shell pidof $pkg).Trim()
if (-not $procId) { $problems += "o app não está rodando" }
$crash = adb -s $Serial logcat -d -b crash 2>$null | Select-String $pkg
if ($crash) { $problems += "crash no logcat:`n" + (($crash | Select-Object -First 15) -join "`n") }
$a11y = adb -s $Serial shell dumpsys accessibility | Select-String "Bound services:.*Digit"
if (-not $a11y) { $problems += "Acessibilidade do Digit não conectou" }

# screencap can return stale frames on this emulator; the console screenshot is reliable.
$shot = Join-Path $out "launch.png"
Remove-Item $shot -ErrorAction SilentlyContinue
adb -s $Serial emu screenrecord screenshot $shot | Out-Null
for ($i = 0; $i -lt 10 -and -not (Test-Path $shot); $i++) { Start-Sleep 1 }

$version = (adb -s $Serial shell dumpsys package $pkg | Select-String "versionName=").ToString().Trim()
if ($problems.Count) {
  Write-Host "Smoke no emulador FALHOU ($version):" -ForegroundColor Red
  $problems | ForEach-Object { Write-Host "- $_" }
  exit 1
}
Write-Host "Smoke no emulador ok ($version, pid $procId). Print: $shot" -ForegroundColor Green
