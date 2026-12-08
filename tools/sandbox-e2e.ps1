# End-to-end check of the sandbox on a device or emulator, with the scripted model server:
#   node tools/mock-llm.mjs 8799     (other terminal)
#   .\tools\sandbox-e2e.ps1 [-Serial emulator-5554]
# It seeds two models (mock-fast fills the form right, mock-erra types a bad e-mail), runs "Preencher formulário" with each,
# approving whatever the policy asks, resets in between, and prints both results and the scoreboard.
param([string]$Serial = "emulator-5554")
$ErrorActionPreference = "Stop"
$env:ANDROID_SERIAL = $Serial; $env:EMU = $Serial
. "$PSScriptRoot\phone.ps1"; . "$PSScriptRoot\emu.ps1"
adb reverse tcp:8799 tcp:8799 | Out-Null

function Visible($text) {
    # Clickable nodes first: a <select> and its <label> both read "Modelo", only the select opens the list.
    (Get-Ui).SelectNodes("//node") | Where-Object { ($_.text -eq $text -or $_.'content-desc' -eq $text) -and $_.bounds -ne '[0,0][0,0]' } |
        Sort-Object { if ($_.clickable -eq 'true') { 0 } else { 1 } } | Select-Object -First 1
}
function Press($text) {
    for ($i = 0; $i -lt 4; $i++) {
        $n = Visible $text
        if ($n) { $c = Get-Center $n; adb shell input tap $c[0] $c[1]; return $true }
        adb shell input swipe 540 1500 540 900 250; Start-Sleep -Milliseconds 400
    }
    throw "não achei na tela: $text"
}
function Status() { (Texts | Where-Object { $_ -match 'Cenário (passou|falhou)|Aguardando sua aprovação|^Erro|Plano' } | Select-Object -First 1) }

function RunScenario($modelLabel) {
    adb shell input swipe 540 600 540 1900 250; Start-Sleep -Milliseconds 400
    if ($modelLabel) {
        Press "Modelo" | Out-Null; Start-Sleep 1
        Press $modelLabel | Out-Null; Start-Sleep 1
    }
    Press "Rodar" | Out-Null
    $asked = @()
    for ($i = 0; $i -lt 40; $i++) {
        Start-Sleep 2
        $s = Status
        if ($s -match 'Aguardando sua aprovação: (\S+)') { $asked += $Matches[1]; Press "Permitir" | Out-Null; continue }
        if ($s -match 'Cenário') { return @{ status = $s; asked = $asked } }
    }
    throw "tempo esgotado esperando o run"
}

Seed -Primary "mock-fast" -Secondary "mock-erra"
adb shell run-as ai.digit.agent rm -rf files/sandbox files/runs 2>$null
adb shell am force-stop ai.digit.agent; adb shell am start -n ai.digit.agent/com.harnessmobile.app.ui.MainActivity | Out-Null
for ($i = 0; $i -lt 10 -and -not ((Visible "SANDBOX") -or (Visible "Entrar na sandbox (apps falsos)")); $i++) { Start-Sleep 2 }
if (-not (Visible "SANDBOX")) { Press "Entrar na sandbox (apps falsos)" | Out-Null; Start-Sleep 2 }
$front = adb shell dumpsys activity activities | Select-String 'topResumedActivity' | Select-Object -First 1

$a = RunScenario $null
"Modelo A (mock-fast): $($a.status) · aprovações pedidas: $($a.asked -join ', ')"
Press "Resetar dados falsos" | Out-Null; Start-Sleep 1
$b = RunScenario "Mock B · mock-erra"
"Modelo B (mock-erra): $($b.status) · aprovações pedidas: $($b.asked -join ', ')"

$after = adb shell dumpsys activity activities | Select-String 'topResumedActivity' | Select-Object -First 1
"App em primeiro plano antes/depois: $("$front".Trim()) | $("$after".Trim())"
"Runs gravados:"; adb shell run-as ai.digit.agent ls files/sandbox
$run = (adb shell run-as ai.digit.agent ls files/sandbox | Where-Object { $_ -match '^\d{8}-' } | Select-Object -First 1).Trim()
"Arquivos do run $($run):"; adb shell run-as ai.digit.agent ls "files/sandbox/$run"

Press "Placar" | Out-Null; Start-Sleep 2
"Placar:"; Texts | Where-Object { $_ -match 'mock-|%|Modelo|Acerto' } | Select-Object -First 12
