#!/bin/sh
# Runs on a computer: the logic tests, then the whole button against a fake Sunsynk server.
# Android's own org.json is replaced by a small stand-in (tests/stubs).
set -e
cd "$(dirname "$0")"
OUT=$(mktemp -d)
SRC=../app/src/main/java/com/shiran/battery
javac -encoding UTF-8 -d "$OUT" stubs/org/json/*.java $SRC/Crypto.java $SRC/SettingsBody.java $SRC/SunsynkApi.java \
    $SRC/BackupController.java LogicTest.java FakeSunsynk.java FlowTest.java
echo "== logic"; java -Dfile.encoding=UTF-8 -cp "$OUT" LogicTest
echo "== whole button vs fake Sunsynk"; java -Dfile.encoding=UTF-8 -cp "$OUT" FlowTest
