#!/bin/sh
# Runs inside the emulator job: installs the test build, runs tests/../androidTest, pulls screenshots.
set -x
APK=app/build/outputs/apk/emu/app-emu.apk
TEST_APK=app/build/outputs/apk/androidTest/emu/app-emu-androidTest.apk
ls -la app/build/outputs/apk/*/ app/build/outputs/apk/androidTest/*/ || true
adb install -r -g "$APK"
adb install -r -g "$TEST_APK"
adb logcat -c
adb shell am instrument -w -r com.shiran.battery.test/androidx.test.runner.AndroidJUnitRunner > /tmp/instrument.txt 2>&1
adb logcat -d > /tmp/logcat.txt 2>&1
cat /tmp/instrument.txt
mkdir -p shots
adb pull /sdcard/Android/data/com.shiran.battery/files/shots/. shots/ || true
ls -la shots
grep -q "FATAL EXCEPTION" /tmp/logcat.txt && { echo "the app crashed:"; grep -A 30 "FATAL EXCEPTION" /tmp/logcat.txt; exit 1; }
grep -q "^OK (" /tmp/instrument.txt || { echo "emulator test failed"; exit 1; }
echo "emulator test passed"
