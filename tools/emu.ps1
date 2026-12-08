function Seed([string]$Primary="mock-fast",[int]$Budget=48000,[int]$Stall=30,[bool]$Confirm=$true,[string]$Secondary="mock-b"){
  $env:ANDROID_SERIAL=$(if ($env:EMU) { $env:EMU } else { "emulator-5554" })
  adb shell am force-stop ai.digit.agent
  $s = @{ providers = @(@{id="p1";name="Mock A";kind="OPENAI_COMPATIBLE";baseUrl="http://127.0.0.1:8799/v1";model=$Primary;vision=$true}, @{id="p2";name="Mock B";kind="OPENAI_COMPATIBLE";baseUrl="http://127.0.0.1:8799/v1";model=$Secondary;vision=$true}); activeProviderId="p1"; fallbackProviderId="p2"; stallSeconds=$Stall; contextBudgetTokens=$Budget; confirmSensitive=$Confirm; maxSteps=30 } | ConvertTo-Json -Depth 5 -Compress
  $esc = $s.Replace("&","&amp;").Replace('"',"&quot;")
  $xml = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>`n<map>`n    <string name=`"app_settings`">$esc</string>`n</map>`n"
  [IO.File]::WriteAllText("$env:TEMP\settings.xml", $xml, (New-Object Text.UTF8Encoding $false))
  adb push $env:TEMP\settings.xml /data/local/tmp/settings.xml | Out-Null
  adb shell "run-as ai.digit.agent cp /data/local/tmp/settings.xml shared_prefs/settings.xml"
  adb shell am start -n ai.digit.agent/com.harnessmobile.app.ui.MainActivity | Out-Null
  Start-Sleep 4
}
function SendMsg([string]$Text){
  $env:ANDROID_SERIAL=$(if ($env:EMU) { $env:EMU } else { "emulator-5554" })
  adb shell input tap 300 1990; Start-Sleep 0.5; Type-Text $Text; Tap "Enviar" -Exact | Out-Null
}
function LastConversation(){
  $env:ANDROID_SERIAL=$(if ($env:EMU) { $env:EMU } else { "emulator-5554" })
  $id = (adb shell "run-as ai.digit.agent ls -t files/conversations").Split("`n")[0].Trim()
  $j = adb shell "run-as ai.digit.agent cat files/conversations/$id" | Out-String
  $j | ConvertFrom-Json
}
function SendMsg([string]$Text){
  $env:ANDROID_SERIAL=$(if ($env:EMU) { $env:EMU } else { "emulator-5554" })
  $n = $null; for ($i=0; $i -lt 8 -and -not $n; $i++) { $n = (Get-Ui).SelectNodes("//node[@class='android.widget.EditText']") | Select-Object -First 1; if (-not $n) { Start-Sleep 2 } }
  $c = Get-Center $n; adb shell input tap $c[0] $c[1]; Start-Sleep 0.6; Type-Text $Text
  adb shell input keyevent KEYCODE_BACK 2>$null | Out-Null; Start-Sleep 0.5
  Tap "Enviar" -Exact | Out-Null
}



