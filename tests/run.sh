#!/bin/sh
# Runs the logic tests on a computer: Crypto, SettingsBody and SunsynkApi (compile check), with a small org.json stand-in.
set -e
cd "$(dirname "$0")"
OUT=$(mktemp -d)
SRC=../app/src/main/java/com/shiran/battery
javac -d "$OUT" stubs/org/json/*.java $SRC/Crypto.java $SRC/SettingsBody.java $SRC/SunsynkApi.java LogicTest.java
java -cp "$OUT" LogicTest
