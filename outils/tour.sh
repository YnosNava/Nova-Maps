#!/usr/bin/env bash
# Lancé par l'émulateur de GitHub Actions : installe, parcourt, récupère les captures.
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
adb shell am instrument -w fr.ynosnava.nova.dev.test/androidx.test.runner.AndroidJUnitRunner | tee tour.txt
mkdir -p captures
adb pull /sdcard/Android/data/fr.ynosnava.nova.dev/files/tour captures/ || true
adb logcat -d | grep -E "Nova|AndroidRuntime|Mbgl|TestRunner" | tail -200 > captures/journal.txt
echo "----- journal"; tail -80 captures/journal.txt
grep -q "^OK" tour.txt
