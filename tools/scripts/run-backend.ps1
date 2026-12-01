#!/usr/bin/env pwsh
# Bring the HOPA backend up locally: Docker Desktop, a Postgres container and the
# gateway, with the environment a phone + PC pairing run needs.
#
#   .\tools\scripts\run-backend.ps1                 # up
#   .\tools\scripts\run-backend.ps1 -Status
#   .\tools\scripts\run-backend.ps1 -Stop           # stop the gateway (DB stays)
#   .\tools\scripts\run-backend.ps1 -Stop -StopDb   # stop the DB too
#   .\tools\scripts\run-backend.ps1 -Restart
#   .\tools\scripts\run-backend.ps1 -Rebuild        # installDist first
#   .\tools\scripts\run-backend.ps1 -Reset -Yes     # drop the DB volume and start over
#   .\tools\scripts\run-backend.ps1 -PublicHost 192.168.1.20:8081
#
# The console admin password is generated once and kept in
# services/backend/.runtime/admin-password.txt: AdminSeed re-hashes the env
# password on every boot, so a fresh random value per run would silently change
# the console login. Pass -AdminPassword to use your own.
#
# The QR a PC shows carries HOPA_PUBLIC_HOST / HOPA_PUBLIC_SCHEME, not the URL
# the PC dialled. A local run must point them at the backend the phone can reach:
# 127.0.0.1 with `adb reverse tcp:<port> tcp:<port>`, or the LAN address.

[CmdletBinding()]
param(
    [switch]$Status,
    [switch]$Stop,
    [switch]$Restart,
    [switch]$Rebuild,
    [switch]$Reset,
    [switch]$Yes,
    [switch]$StopDb,
    [int]$Port = 8081,
    [int]$DbPort = 55432,
    [string]$Container = 'hopa-local-pg',
    [string]$DbName = 'hopa',
    [string]$DbUser = 'postgres',
    [string]$DbPassword = 'hopa',
    [string]$AdminEmail = 'admin@hopa.test',
    [string]$AdminPassword = '',
    [string]$PublicHost = '',
    [ValidateSet('ws', 'wss')]
    [string]$PublicScheme = 'ws'
)

$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$backend = Join-Path $root 'services\backend'
$runtime = Join-Path $backend '.runtime'
$pidFile = Join-Path $runtime 'backend.pid'
$outLog = Join-Path $runtime 'backend.out.log'
$errLog = Join-Path $runtime 'backend.err.log'
$passwordFile = Join-Path $runtime 'admin-password.txt'
$lib = Join-Path $backend 'build\install\hopa-backend\lib'
$gradlew = Join-Path $root 'apps\android\gradlew.bat'
$consoleUrl = "http://127.0.0.1:$Port/console"
$healthUrl = "http://127.0.0.1:$Port/v1/health"

function Write-Step([string]$Text) {
    Write-Host "==> $Text"
}

# Native commands write diagnostics to stderr, and Windows PowerShell turns that
# into a terminating error under $ErrorActionPreference = 'Stop'. Run docker
# through here so "no such object" is a return code, not a crash.
function Invoke-Native([string]$File, [string[]]$Arguments) {
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $output = & $File @Arguments 2>&1
        $code = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $previous
    }
    return [pscustomobject]@{ Output = @($output); Code = $code }
}

function Test-DockerReady {
    if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { return $false }
    return ((Invoke-Native docker @('info')).Code -eq 0)
}

function Start-Docker {
    $candidates = @(
        (Join-Path $env:ProgramFiles 'Docker\Docker\Docker Desktop.exe')
    )
    if (${env:ProgramFiles(x86)}) {
        $candidates += (Join-Path ${env:ProgramFiles(x86)} 'Docker\Docker\Docker Desktop.exe')
    }
    $exe = $candidates | Where-Object { $_ -and (Test-Path $_) } | Select-Object -First 1
    if (-not $exe) {
        throw 'The Docker engine is not running and Docker Desktop was not found. Install Docker Desktop, or start the engine yourself.'
    }
    Write-Step "Starting Docker Desktop ($exe)"
    Start-Process -FilePath $exe | Out-Null
    for ($i = 0; $i -lt 90; $i++) {
        if (Test-DockerReady) { return }
        Start-Sleep -Seconds 2
    }
    throw 'Docker did not become ready within three minutes.'
}

function Get-ContainerState {
    if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
        throw 'docker is not on PATH; install Docker Desktop.'
    }
    $result = Invoke-Native docker @('inspect', '-f', '{{.State.Status}}', $Container)
    if ($result.Code -ne 0) { return 'missing' }
    return ([string]($result.Output | Select-Object -First 1)).Trim()
}

function Wait-Db {
    Write-Step "Waiting for Postgres ($Container, port $DbPort)"
    for ($i = 0; $i -lt 60; $i++) {
        $probe = Invoke-Native docker @('exec', $Container, 'pg_isready', '-U', $DbUser, '-d', $DbName)
        if ($probe.Code -eq 0) { return }
        Start-Sleep -Seconds 1
    }
    throw "Postgres in $Container did not accept connections within a minute."
}

function Ensure-Db {
    if (-not (Test-DockerReady)) { Start-Docker }
    $state = Get-ContainerState
    switch ($state) {
        'running' { Write-Step "Postgres is running ($Container, port $DbPort)" }
        'missing' {
            Write-Step "Creating Postgres container $Container on port $DbPort"
            $created = Invoke-Native docker @(
                'run', '-d', '--name', $Container,
                '-e', "POSTGRES_PASSWORD=$DbPassword",
                '-e', "POSTGRES_DB=$DbName",
                '-p', "${DbPort}:5432",
                '-v', "${Container}-data:/var/lib/postgresql/data",
                'postgres:16'
            )
            if ($created.Code -ne 0) { throw "docker run failed: $($created.Output -join ' ')" }
        }
        default {
            Write-Step "Starting Postgres container $Container ($state)"
            $started = Invoke-Native docker @('start', $Container)
            if ($started.Code -ne 0) { throw "docker start $Container failed: $($started.Output -join ' ')" }
        }
    }
    Wait-Db
}

function Test-BackendHealth {
    try {
        $health = Invoke-RestMethod -Uri $healthUrl -TimeoutSec 2
        return ($health.ok -eq $true)
    } catch {
        return $false
    }
}

function Get-Health {
    try { return Invoke-RestMethod -Uri $healthUrl -TimeoutSec 3 } catch { return $null }
}

function Get-BackendPid {
    if (-not (Test-Path $pidFile)) { return $null }
    $saved = (Get-Content $pidFile | Select-Object -First 1).Trim()
    if (-not $saved) { Remove-Item $pidFile -Force -ErrorAction SilentlyContinue; return $null }
    $proc = Get-Process -Id $saved -ErrorAction SilentlyContinue
    if (-not $proc) { Remove-Item $pidFile -Force -ErrorAction SilentlyContinue; return $null }
    return $proc.Id
}

function Get-ListenerPid {
    $conn = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue |
        Select-Object -First 1
    if ($conn) { return $conn.OwningProcess }
    return $null
}

function Stop-Backend {
    $stopped = $false
    $saved = Get-BackendPid
    if ($saved) {
        $savedInfo = Get-CimInstance Win32_Process -Filter "ProcessId=$saved" -ErrorAction SilentlyContinue
        if ($savedInfo -and $savedInfo.CommandLine -match 'com\.hopa\.backend\.MainKt') {
            Write-Step "Stopping the backend (pid $saved)"
            Stop-Process -Id $saved -Force
            $stopped = $true
        }
    }
    Remove-Item $pidFile -Force -ErrorAction SilentlyContinue
    $listener = Get-ListenerPid
    if ($listener) {
        $info = Get-CimInstance Win32_Process -Filter "ProcessId=$listener" -ErrorAction SilentlyContinue
        if ($info -and $info.CommandLine -match 'com\.hopa\.backend\.MainKt') {
            Write-Step "Stopping the backend (pid $listener)"
            Stop-Process -Id $listener -Force
            $stopped = $true
        } else {
            $name = if ($info) { $info.Name } else { 'unknown' }
            throw "Port $Port is held by PID $listener ($name), which is not the HOPA backend."
        }
    }
    # The socket is released a beat after the process dies; a restart should not
    # mistake that for another service.
    for ($i = 0; $i -lt 40; $i++) {
        if (-not (Get-ListenerPid)) { break }
        Start-Sleep -Milliseconds 250
    }
    return $stopped
}

function Resolve-AdminPassword {
    if ($AdminPassword) { return $AdminPassword }
    if ($env:HOPA_ADMIN_PASSWORD) { return $env:HOPA_ADMIN_PASSWORD }
    if (Test-Path $passwordFile) {
        $saved = (Get-Content $passwordFile -Raw).Trim()
        if ($saved) { return $saved }
    }
    $generated = [guid]::NewGuid().ToString('N').Substring(0, 24)
    New-Item -ItemType Directory -Force -Path $runtime | Out-Null
    Set-Content -Path $passwordFile -Value $generated -NoNewline
    return $generated
}

function Show-Summary([string]$Password) {
    $health = Get-Health
    Write-Host ''
    Write-Host 'HOPA backend is up'
    Write-Host "  console   $consoleUrl"
    Write-Host "  health    $healthUrl"
    Write-Host "  admin     $AdminEmail"
    if ($Password) { Write-Host "  password  $Password" }
    Write-Host "  database  postgres://${DbUser}:${DbPassword}@127.0.0.1:${DbPort}/${DbName}"
    if ($health) { Write-Host "  status    ok=$($health.ok) db=$($health.db) version=$($health.version)" }
    Write-Host "  logs      $outLog"
    Write-Host "            $errLog"
    Write-Host ''
    Write-Host 'Stop with: .\tools\scripts\run-backend.ps1 -Stop'
}

function Show-Status {
    $state = if (Get-Command docker -ErrorAction SilentlyContinue) { Get-ContainerState } else { 'docker-missing' }
    Write-Host "Postgres   $Container  $state  (port $DbPort)"
    $backendPid = Get-BackendPid
    if (-not $backendPid) { $backendPid = Get-ListenerPid }
    $health = Get-Health
    if ($backendPid -and $health) {
        Write-Host "Backend    pid $backendPid  ok=$($health.ok) db=$($health.db) version=$($health.version)"
        Write-Host "Console    $consoleUrl"
        Write-Host "Admin      $AdminEmail"
        if (Test-Path $passwordFile) { Write-Host "Password   $passwordFile" }
    } elseif ($backendPid) {
        Write-Host "Backend    pid $backendPid  not answering on $healthUrl"
    } else {
        Write-Host 'Backend    not running'
    }
    if (Test-Path $errLog) { Write-Host "Logs       $errLog" }
}

function Invoke-Reset {
    if (-not $Yes) {
        throw "This drops $Container and its volume. Re-run with -Reset -Yes."
    }
    Stop-Backend | Out-Null
    Write-Step "Removing container $Container and its volume"
    Invoke-Native docker @('rm', '-f', $Container) | Out-Null
    Invoke-Native docker @('volume', 'rm', "${Container}-data") | Out-Null
}

if ($Status) {
    Show-Status
    return
}

if ($Reset) {
    Invoke-Reset
}

if ($Stop -or $StopDb) {
    if ($Stop) { Stop-Backend | Out-Null }
    if ($StopDb) {
        $state = Get-ContainerState
        if ($state -ne 'missing') {
            Write-Step "Stopping Postgres container $Container"
            Invoke-Native docker @('stop', $Container) | Out-Null
        }
    }
    Write-Step 'Stopped'
    return
}

if ($Restart) {
    Stop-Backend | Out-Null
}

if (Get-ListenerPid) {
    $backendPid = Get-BackendPid
    if ($backendPid -and (Test-BackendHealth)) {
        Write-Step "Backend already running (pid $backendPid)"
        Show-Summary $null
        return
    }
    throw "Port $Port is already in use. Use -Restart to replace it."
}

Ensure-Db

$jar = Get-ChildItem $lib -Filter 'backend*.jar' -ErrorAction SilentlyContinue | Select-Object -First 1
if ($Rebuild -or -not $jar) {
    Write-Step 'Building the backend (installDist)'
    & $gradlew -p $backend installDist --console=plain
    if ($LASTEXITCODE -ne 0) { throw 'installDist failed' }
}

$java = 'java'
if ($env:JAVA_HOME) {
    $candidate = Join-Path $env:JAVA_HOME 'bin\java.exe'
    if (Test-Path $candidate) { $java = $candidate }
}

$resolvedPassword = Resolve-AdminPassword
$resolvedHost = if ($PublicHost) { $PublicHost } else { "127.0.0.1:$Port" }

New-Item -ItemType Directory -Force -Path $runtime | Out-Null

$env:DATABASE_URL = "postgres://${DbUser}:${DbPassword}@127.0.0.1:${DbPort}/${DbName}"
$env:PORT = "$Port"
$env:HOPA_ADMIN_EMAIL = $AdminEmail
$env:HOPA_ADMIN_PASSWORD = $resolvedPassword
$env:HOPA_ADMIN_LOOKUPS = 'true'
$env:HOPA_PUBLIC_HOST = $resolvedHost
$env:HOPA_PUBLIC_SCHEME = $PublicScheme

Write-Step "Starting the backend on port $Port (public host $resolvedHost, scheme $PublicScheme)"
$startArgs = "-cp `"$lib\*`" com.hopa.backend.MainKt"
# A cmd launcher, not Start-Process redirection: PowerShell 5.1 keeps the host
# alive while a redirected child still runs, which would leave this script
# hanging after the summary. cmd owns the redirection and exits with java.
$launcherFile = Join-Path $runtime 'start-backend.cmd'
$stdinFile = Join-Path $runtime 'backend.stdin'
if (-not (Test-Path $stdinFile)) { New-Item -ItemType File -Path $stdinFile | Out-Null }
$launcherLines = @(
    '@echo off',
    "`"$java`" $startArgs > `"$outLog`" 2> `"$errLog`" < `"$stdinFile`""
)
Set-Content -Path $launcherFile -Value $launcherLines -Encoding ASCII
$launcher = Start-Process -FilePath $launcherFile -WorkingDirectory $root -WindowStyle Hidden -PassThru

for ($i = 0; $i -lt 60; $i++) {
    if (Test-BackendHealth) {
        $backendPid = Get-ListenerPid
        if ($backendPid) { Set-Content -Path $pidFile -Value $backendPid -NoNewline }
        Show-Summary $resolvedPassword
        return
    }
    if ($launcher.HasExited) {
        $tail = if (Test-Path $errLog) { Get-Content $errLog -Tail 20 } else { @() }
        throw "The backend exited during boot.`n$($tail -join "`n")"
    }
    Start-Sleep -Seconds 1
}

$tail = if (Test-Path $errLog) { Get-Content $errLog -Tail 20 } else { @() }
throw "The backend did not answer $healthUrl within a minute.`n$($tail -join "`n")"
