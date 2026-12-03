<#
.SYNOPSIS
Scene 1 of the family board with the Windows UI, on this PC, against a local backend (family W2.5).

.DESCRIPTION
Starts the real backend with Postgres in Docker (the backend test harness's BoardSceneServe), with a
group of two holders of board.private: "Dad" is this PC, running the real HOPA window, and "Mom" is
a headless sidecar (--board-check) that this script drives. Nothing touches your real household,
your HOPA data or your phone: the window's sidecar uses a fresh data directory.

The scene:
  1. Mom's device creates the parents' key and offers it to the PC. On the PC, open
     Family board > Parents' key and compare the code with the one this script prints.
  2. Mom assigns a critical pickup, starting in -LeadMinutes, to Dad.
  3. The PC shows Windows toasts asking Dad to confirm. Do not answer at first.
  4. Nobody answers, so Mom's device gets the escalation (this script prints it).
  5. Answer "I'm on it" on the PC's toast: Mom's escalation is withdrawn by its key.

-NoPrompts opens the window but asks nothing: it waits -KeyWaitSeconds for the key comparison,
writes marker files (window.pid, escalation, passed) into the scene folder for a UI Automation
driver, and stops the backend once the scene is over.

-Unattended checks the script itself: Dad is a second headless sidecar instead of the window, and
answers by itself once Mom has the escalation. No window, no questions.

Needs Docker running, JDK 17 (JAVA_HOME) and the .NET 10 SDK.

.EXAMPLE
powershell -ExecutionPolicy Bypass -File tools/scripts/board-scene-local.ps1
#>
param(
    [int]$Port = 8787,
    [int]$LeadMinutes = 15,
    [switch]$SkipBuild,
    [switch]$Unattended,
    [switch]$NoPrompts,
    [int]$KeyWaitSeconds = 90
)

$ErrorActionPreference = "Stop"
$root = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$android = Join-Path $root "apps/android"
$lib = Join-Path $root "apps/windows/sidecar/build/install/hopa-windows-sidecar/lib"
$scene = Join-Path ([IO.Path]::GetTempPath()) ("hopa-board-scene-" + (Get-Date -Format "yyyyMMdd-HHmmss"))
New-Item -ItemType Directory -Force $scene | Out-Null
$transcript = Join-Path $scene "scene-transcript.txt"

function Say([string]$text, [string]$color = "Gray") { Write-Host $text -ForegroundColor $color }
function Note([string]$line) { Add-Content -Path $transcript -Value $line -Encoding utf8 }
function Now-Iso { [DateTime]::UtcNow.ToString("yyyy-MM-ddTHH:mm:ss.fffZ") }

# Java 17: JAVA_HOME, else a JDK 17 under ~/.jdks (where IntelliJ and the setup guide put it), else
# java on the PATH. The window's sidecar inherits JAVA_HOME from this process.
function Find-Jdk17 {
    if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME "bin/java.exe"))) { return $env:JAVA_HOME }
    $jdks = Join-Path $env:USERPROFILE ".jdks"
    if (Test-Path $jdks) {
        $found = Get-ChildItem $jdks -Directory | Where-Object { $_.Name -match "17" -and (Test-Path (Join-Path $_.FullName "bin/java.exe")) } |
            Sort-Object Name -Descending | Select-Object -First 1
        if ($found) { return $found.FullName }
    }
    $onPath = Get-Command java -ErrorAction SilentlyContinue
    if ($onPath) { return Split-Path (Split-Path $onPath.Source -Parent) -Parent }
    throw "No JDK 17 found: set JAVA_HOME, or install one under $jdks"
}

# The .NET 10 SDK the repository pins (global.json): DOTNET_ROOT, ~/.dotnet10, or dotnet on the PATH.
function Find-DotNet {
    foreach ($candidate in @($env:DOTNET_ROOT, (Join-Path $env:USERPROFILE ".dotnet10"))) {
        if ($candidate -and (Test-Path (Join-Path $candidate "dotnet.exe"))) {
            if ((& (Join-Path $candidate "dotnet.exe") --list-sdks) -match "^10\.") { return $candidate }
        }
    }
    $onPath = Get-Command dotnet -ErrorAction SilentlyContinue
    if ($onPath -and ((& dotnet --list-sdks) -match "^10\.")) { return Split-Path $onPath.Source -Parent }
    throw "No .NET 10 SDK found: install 10.0.201 (see global.json) or set DOTNET_ROOT"
}

$env:JAVA_HOME = Find-Jdk17
$env:PATH = "$(Join-Path $env:JAVA_HOME 'bin');$env:PATH"
if (-not $env:GRADLE_OPTS) {
    # Proxies and TLS inspection: let Java use the system proxy and the Windows certificate store.
    $env:GRADLE_OPTS = "-Djava.net.useSystemProxies=true -Djavax.net.ssl.trustStoreType=Windows-ROOT"
}
if (-not $Unattended) {
    $env:DOTNET_ROOT = Find-DotNet
    $env:PATH = "$env:DOTNET_ROOT;$env:PATH"
}
Say "Java: $env:JAVA_HOME" DarkGray

if (-not $SkipBuild) {
    Say "1/4 building the sidecar and the window" Cyan
    Push-Location $android
    try {
        & .\gradlew.bat -p ../windows/sidecar installDist --no-daemon -q
        if ($LASTEXITCODE -ne 0) { throw "the sidecar build failed" }
    } finally { Pop-Location }
    if (-not $Unattended) {
        & dotnet build (Join-Path $root "apps/windows/Hopa.Windows") -c Debug -v quiet -nologo
        if ($LASTEXITCODE -ne 0) { throw "the window build failed" }
    }
}
$exe = $null
if (-not $Unattended) {
    # The newest build: an older target framework's folder may still hold a build without the board.
    $exe = Get-ChildItem (Join-Path $root "apps/windows/Hopa.Windows/bin/Debug") -Recurse -Filter "Hopa.Windows.exe" |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1
    Say "Window: $($exe.FullName)" DarkGray
    if ($null -eq $exe) { throw "Hopa.Windows.exe is not built; run without -SkipBuild" }
}

Say "2/4 starting the local backend (Postgres in Docker); this takes a minute or two" Cyan
$env:HOPA_SCENE_DIR = $scene
$env:HOPA_SCENE_PORT = "$Port"
$server = Start-Process -FilePath (Join-Path $android "gradlew.bat") -WorkingDirectory $root -PassThru -NoNewWindow `
    -RedirectStandardOutput (Join-Path $scene "backend.log") -RedirectStandardError (Join-Path $scene "backend.err") `
    -ArgumentList "-p", "services/backend", ":test", "--rerun", "--tests", "com.hopa.backend.board.BoardSceneServe", "--no-daemon"
$sceneFile = Join-Path $scene "scene.json"
$deadline = (Get-Date).AddMinutes(8)
while (-not (Test-Path $sceneFile)) {
    if ($server.HasExited) { throw "the backend stopped; see $scene\backend.log" }
    if ((Get-Date) -gt $deadline) { throw "the backend did not start in 8 minutes; see $scene\backend.log" }
    Start-Sleep -Seconds 2
}
Start-Sleep -Milliseconds 300
$info = Get-Content $sceneFile -Raw | ConvertFrom-Json

# A headless device: a sidecar driven by NDJSON commands, one answer each.
$answers = "board-check.ready", "ticked", "synced", "proposed", "refused", "answered", "items", "board-check.error"
$java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME "bin/java.exe" } else { "java" }
$script:escalation = $null
$script:withdrawn = $false
$script:announced = $false
$script:dadAlert = $null

function Start-Device([string]$name, [string]$dir) {
    $start = New-Object System.Diagnostics.ProcessStartInfo
    $start.FileName = $java
    $start.Arguments = "-cp `"$lib\*`" com.hopa.sidecar.MainKt --board-check --data-dir `"$dir`""
    $start.RedirectStandardInput = $true
    $start.RedirectStandardOutput = $true
    $start.RedirectStandardError = $true
    $start.UseShellExecute = $false
    $start.CreateNoWindow = $true
    $process = [System.Diagnostics.Process]::Start($start)
    $device = [pscustomobject]@{ Name = $name; Process = $process; Errors = $process.StandardError.ReadToEndAsync() }
    Read-Device $device | Out-Null
    return $device
}

function Read-Device($device) {
    while ($true) {
        $line = $device.Process.StandardOutput.ReadLine()
        if ($null -eq $line) { throw "$($device.Name)'s device stopped" }
        Note "$($device.Name) < $line"
        $frame = $line | ConvertFrom-Json
        switch ($frame.type) {
            "alert.show" {
                Say "   $($device.Name)'s device shows an alert: $($frame.key)" Yellow
                if ($device.Name -eq "Mom" -and $frame.key -match ":e\d+$") { $script:escalation = $frame.key }
                if ($device.Name -eq "Dad") { $script:dadAlert = $frame.key }
            }
            "alert.cancel" {
                Say "   $($device.Name)'s device withdraws: $($frame.key)" Green
                if ($device.Name -eq "Mom" -and $frame.key -eq $script:escalation) { $script:withdrawn = $true }
            }
        }
        if ($answers -contains $frame.type) { return $frame }
    }
}

function Send-Device($device, $command) {
    $line = $command | ConvertTo-Json -Compress -Depth 6
    Note "$($device.Name) > $line"
    $device.Process.StandardInput.WriteLine($line)
    $device.Process.StandardInput.Flush()
    return Read-Device $device
}

function Stop-Device($device) {
    if ($null -eq $device) { return }
    try {
        $device.Process.StandardInput.WriteLine('{"type":"quit"}')
        $device.Process.WaitForExit(5000) | Out-Null
    } catch { }
    if (-not $device.Process.HasExited) { $device.Process.Kill() }
    $device.Errors.Result | Set-Content (Join-Path $scene "$($device.Name.ToLower()).log") -Encoding utf8
}

$mom = $null
$dad = $null
try {
    $mom = Start-Device "Mom" (Join-Path $scene "mom")
    Send-Device $mom @{ type = "clock"; at = (Now-Iso) } | Out-Null
    $synced = Send-Device $mom @{ type = "sync" }
    if (-not $synced.ok) { throw "Mom's device could not start its board" }
    Say "   Mom's device: board started, parents' key: $($synced.keys)" Gray

    if ($Unattended) {
        Say "3/4 starting Dad's device headless (unattended check)" Cyan
        $dad = Start-Device "Dad" (Join-Path $scene "pc")
        Send-Device $dad @{ type = "clock"; at = (Now-Iso) } | Out-Null
        $dadSync = Send-Device $dad @{ type = "sync" }
        Say "   Dad's device: board started, parents' key: $($dadSync.keys)" Gray
    } else {
        Say "3/4 opening HOPA as Dad's PC (its own data folder: $scene\pc)" Cyan
        $env:HOPA_DATA_DIR = Join-Path $scene "pc"
        $env:HOPA_SIDECAR_LIB = $lib
        $window = Start-Process -FilePath $exe.FullName -PassThru
        Set-Content (Join-Path $scene "window.pid") $window.Id
        Remove-Item Env:HOPA_DATA_DIR
        Start-Sleep -Seconds 8
        Send-Device $mom @{ type = "sync" } | Out-Null

        Say ""
        Say "In HOPA: Family board > Parents' key. The code there should be:" White
        Say "      $($info.momFingerprint)" White
        Say "If it matches, press 'The codes match'. The page then says the PC holds the key." White
        Say "(This PC's own code is $($info.pcFingerprint).)" DarkGray
        if ($NoPrompts) { Start-Sleep -Seconds $KeyWaitSeconds }
        else { Read-Host "Press Enter when done (or to go on without it)" | Out-Null }
    }

    Say "4/4 Mom assigns a critical pickup to Dad, starting in $LeadMinutes minutes" Cyan
    $itemId = "pickup-" + ([Guid]::NewGuid().ToString("N").Substring(0, 8))
    $startAt = [DateTime]::UtcNow.AddMinutes($LeadMinutes).ToString("yyyy-MM-ddTHH:mm:00.000Z")
    $endAt = [DateTime]::UtcNow.AddMinutes($LeadMinutes + 30).ToString("yyyy-MM-ddTHH:mm:00.000Z")
    Send-Device $mom @{ type = "clock"; at = (Now-Iso) } | Out-Null
    $item = @{ id = $itemId; type = "event"; title = "Kindergarten pickup"; start = $startAt; end = $endAt; importance = "critical" }
    $create = Send-Device $mom @{ type = "propose"; scope = "shared"; op = @{ v = 1; kind = "create"; item = $item } }
    if ($create.type -ne "proposed") { throw "Mom's create was refused: $($create.code)" }
    $assignOp = @{ v = 1; kind = "assign"; itemId = $itemId; version = 1; ownerId = $info.dadMemberId }
    $assign = Send-Device $mom @{ type = "propose"; scope = "shared"; op = $assignOp }
    if ($assign.type -ne "proposed") { throw "Mom's assignment was refused: $($assign.code)" }
    Send-Device $mom @{ type = "sync" } | Out-Null

    if (-not $Unattended) {
        Say ""
        Say "Now on the PC: the pickup is on Family board > My day, and Windows toasts ask Dad to confirm." White
        Say "Do NOT answer yet. Wait until this window says Mom got the escalation." White
        Say "Then press 'I'm on it' on the PC's toast (or on the pickup in My day)." White
        Say "Press Q here to stop early." DarkGray
    }
    $until = (Get-Date).AddMinutes($LeadMinutes + 5)
    while (-not $script:withdrawn -and (Get-Date) -lt $until) {
        if (-not $Unattended -and -not $NoPrompts -and [Console]::KeyAvailable -and [Console]::ReadKey($true).Key -eq "Q") { break }
        if ($dad) {
            Send-Device $dad @{ type = "sync" } | Out-Null
            Send-Device $dad @{ type = "clock"; at = (Now-Iso) } | Out-Null
        }
        Send-Device $mom @{ type = "sync" } | Out-Null
        Send-Device $mom @{ type = "clock"; at = (Now-Iso) } | Out-Null
        if ($script:escalation -and -not $script:announced) {
            $script:announced = $true
            Set-Content (Join-Path $scene "escalation") $script:escalation
            Say ""
            if ($dad) {
                Say "Mom got the escalation; Dad's device answers 'confirm' on its last alert" White
                $answer = Send-Device $dad @{ type = "answer"; key = $script:dadAlert; action = "confirm" }
                Say "   Dad's device: $($answer.type)" Gray
                Send-Device $dad @{ type = "sync" } | Out-Null
            } else {
                Say "Mom got the escalation. Now answer 'I'm on it' on the PC." White
            }
        }
        Start-Sleep -Seconds $(if ($script:announced) { 5 } else { 15 })
    }

    if ($script:withdrawn) {
        Say ""
        Say "Scene 1 passed: Dad answered and Mom's escalation was withdrawn by its key." Green
        Set-Content (Join-Path $scene "passed") $script:escalation
        $items = Send-Device $mom @{ type = "items" }
        Say "   Mom's board: $(($items.items | ForEach-Object { "$($_.id) confirmed=$($_.confirmed)" }) -join ', ')" Gray
    } else {
        Say "Scene 1 did not finish (no escalation withdrawn); see $transcript" Red
    }
    if (-not $Unattended) {
        Say ""
        Say "Still in the same HOPA window, for the rest of W2.5:" White
        Say "  - a normal chat turn, for example: say hello" White
        Say "  - an action through ActionExecutor, for example: open Notepad (approve it when asked)" White
        Say "Take screenshots of the board pages, the toast and the chat. Close HOPA when done." White
        if (-not $NoPrompts) { Read-Host "Press Enter to stop the local backend" | Out-Null }
    }
} finally {
    Stop-Device $dad
    Stop-Device $mom
    New-Item -ItemType File -Force (Join-Path $scene "stop") | Out-Null
    $server.WaitForExit(60000) | Out-Null
    Say "Transcript: $transcript" DarkGray
}
if ($Unattended -and -not $script:withdrawn) { exit 1 }
