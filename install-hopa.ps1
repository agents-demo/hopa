
$ErrorActionPreference = "Stop"

$Project = "C:\Workspace\openjiuwenothers\hopa"
$Android = "$Project\apps\android"
$APK = "$Android\app\build\outputs\apk\debug\app-debug.apk"
$ADB = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$Package = "com.hopa.android"

# 1. Build APK
Write-Host "Building Hopa..."
Set-Location $Android

.\gradlew.bat :app:assembleDebug

if ($LASTEXITCODE -ne 0) {
    throw "Build failed"
}

# 2. Verify APK exists
if (-not (Test-Path $APK)) {
    throw "APK not found: $APK"
}

# 3. Check emulator
Write-Host "Checking emulator..."
& $ADB devices

$State = & $ADB get-state
if ($State -ne "device") {
    throw "Emulator is not connected"
}

# 4. Install APK
Write-Host "Installing Hopa..."
& $ADB install -r $APK

if ($LASTEXITCODE -ne 0) {
    throw "Installation failed. Check host security policy."
}

# 5. Launch Hopa
Write-Host "Launching Hopa..."

& $ADB shell monkey -p $Package -c android.intent.category.LAUNCHER 1

Write-Host "Done!"
