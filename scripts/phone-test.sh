#!/bin/bash
# Проверка на виртуальном телефоне. Снимки попадают в папку shots
set -e
P=com.caxarnm.claudewidgets; mkdir -p shots
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w $P.test/androidx.test.runner.AndroidJUnitRunner | tee shots/test.txt
adb pull /sdcard/Android/data/$P/files/shots/. shots/ || true
adb uninstall $P.test; adb uninstall $P
adb install app/build/outputs/apk/release/app-release.apk
adb logcat -c
adb shell am start -W -n $P/.ui.MainActivity; sleep 20
adb exec-out screencap -p > shots/app-1.png
adb shell input swipe 500 1500 500 300; sleep 2; adb exec-out screencap -p > shots/app-2.png
adb shell input swipe 500 1500 500 300; sleep 2; adb exec-out screencap -p > shots/app-3.png
adb logcat -d -b crash > shots/crash.txt
adb shell pidof $P || { echo "Приложение закрылось"; cat shots/crash.txt; exit 1; }
grep -q '^OK (' shots/test.txt || { echo "Проверка виджетов не прошла"; exit 1; }
if grep -q "$P" shots/crash.txt; then cat shots/crash.txt; exit 1; fi
