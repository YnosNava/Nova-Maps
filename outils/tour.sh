#!/usr/bin/env bash
# Lancé par l'émulateur de GitHub Actions : installe, parcourt, récupère les captures.
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
adb shell am instrument -w fr.ynosnava.nova.dev.test/androidx.test.runner.AndroidJUnitRunner | tee tour.txt
mkdir -p captures
adb pull /sdcard/Android/data/fr.ynosnava.nova.dev/files/tour captures/ || true

# La version finale, réduite par R8 : elle doit s'ouvrir et calculer un trajet.
P=fr.ynosnava.nova
adb install -r app/build/outputs/apk/release/app-release.apk
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION POST_NOTIFICATIONS; do adb shell pm grant $P android.permission.$p; done
adb emu geo fix 2.3290 48.8020
adb shell am start -W -a android.intent.action.VIEW -d "geo:47.3220,5.0415" -n $P/.MainActivity
for i in $(seq 1 15); do adb emu geo fix 2.3290 48.8020 >/dev/null; sleep 2; done
adb exec-out screencap -p > captures/tour/30-version-finale.png
vivante=$(adb shell pidof $P)

adb logcat -d | grep -E "Nova|AndroidRuntime|TestRunner" | tail -200 > captures/journal.txt
echo "----- journal"; tail -60 captures/journal.txt
echo "version finale : ${vivante:-arrêtée}"
grep -q "^OK" tour.txt && [ -n "$vivante" ] && ! grep -q "FATAL EXCEPTION" captures/journal.txt
