# Dev helpers to drive a USB-connected phone by visible text (uses uiautomator, so it sees WebView content).
# Usage:  . .\tools\phone.ps1 ; Tap "Configurações" ; Shot name
$script:ShotDir = Join-Path $env:TEMP "digit-shots"
New-Item -ItemType Directory -Force $script:ShotDir | Out-Null

function Get-Ui {
    adb shell uiautomator dump /sdcard/ui.xml 2>&1 | Out-Null
    adb pull /sdcard/ui.xml (Join-Path $script:ShotDir "ui.xml") 2>&1 | Out-Null
    [xml](Get-Content (Join-Path $script:ShotDir "ui.xml") -Encoding UTF8)
}

function Find-Node([string]$Text, [switch]$Exact, [int]$Index = 0) {
    $ui = Get-Ui
    $nodes = $ui.SelectNodes("//node") | Where-Object {
        $label = "$($_.text)|$($_.'content-desc')"
        if ($Exact) { $_.text -eq $Text -or $_.'content-desc' -eq $Text } else { $label -like "*$Text*" }
    }
    $nodes | Select-Object -Index $Index
}

function Get-Center($node) {
    if (-not $node) { return $null }
    if ($node.bounds -match '\[(\d+),(\d+)\]\[(\d+),(\d+)\]') { return @([int](([int]$Matches[1] + [int]$Matches[3]) / 2), [int](([int]$Matches[2] + [int]$Matches[4]) / 2)) }
}

function Tap([string]$Text, [switch]$Exact, [int]$Index = 0) {
    $n = Find-Node $Text -Exact:$Exact -Index $Index
    $c = Get-Center $n
    if (-not $c) { Write-Host "não achei: $Text"; return $false }
    adb shell input tap $c[0] $c[1]; Start-Sleep -Milliseconds 900; return $true
}

function Type-Text([string]$Text) { adb shell input text ($Text -replace ' ', '%s'); Start-Sleep -Milliseconds 400 }

function Texts() { (Get-Ui).SelectNodes("//node") | Where-Object { $_.text -or $_.'content-desc' } | ForEach-Object { if ($_.text) { $_.text } else { $_.'content-desc' } } }

function Shot([string]$Name = "s") {
    $f = Join-Path $script:ShotDir "$Name.png"
    adb shell screencap -p /sdcard/dg.png; adb pull /sdcard/dg.png $f | Out-Null
    Add-Type -AssemblyName System.Drawing
    $i = [Drawing.Image]::FromFile($f); $b = New-Object Drawing.Bitmap $i, ([int]($i.Width / 3)), ([int]($i.Height / 3))
    $out = Join-Path $script:ShotDir "$Name-s.png"; $b.Save($out); $i.Dispose(); $b.Dispose(); $out
}
