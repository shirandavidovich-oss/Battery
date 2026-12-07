#!/bin/sh
# Runs inside the emulator job: installs the test build, runs tests/../androidTest, pulls screenshots.
set -x
# the pretend Sunsynk, started here so it lives as long as the emulator does
nohup java -Dfile.encoding=UTF-8 -cp /tmp/fake FakeSunsynk 8765 > /tmp/fake.log 2>&1 &
for i in 1 2 3 4 5 6 7 8 9 10; do curl -sf http://127.0.0.1:8765/__writes && break; sleep 1; done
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
