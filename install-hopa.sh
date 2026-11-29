
#!/bin/bash
set -e

PROJECT="/c/Work/hopa"
ANDROID="$PROJECT/apps/android"
APK="$ANDROID/app/build/outputs/apk/debug/app-debug.apk"
PACKAGE="com.hopa.android"

# Build APK
echo "Building Hopa..."
cd "$ANDROID"
./gradlew :app:assembleDebug

# Check APK
if [ ! -f "$APK" ]; then
    echo "APK not found"
    exit 1
fi

# Check emulator
echo "Checking emulator..."
adb devices
adb get-state

# Install
echo "Installing Hopa..."
adb install -r "$APK"

# Launch
echo "Launching Hopa..."
adb shell monkey -p "$PACKAGE" -c android.intent.category.LAUNCHER 1

echo "Done!"
