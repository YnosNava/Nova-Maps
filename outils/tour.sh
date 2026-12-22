#!/usr/bin/env bash
# Lancé par l'émulateur de GitHub Actions : installe, parcourt, récupère les captures.
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
if curl -sf -H "Authorization: Bearer $GH_TOKEN" "https://api.github.com/repos/YnosNava/Nova-Maps/releases?per_page=10" -o versions.json; then
  adb shell mkdir -p /sdcard/Android/data/fr.ynosnava.nova.dev/files; adb push versions.json /sdcard/Android/data/fr.ynosnava.nova.dev/files/versions.json
fi
adb shell am instrument -w fr.ynosnava.nova.dev.test/androidx.test.runner.AndroidJUnitRunner | tee tour.txt
mkdir -p captures
adb pull /sdcard/Android/data/fr.ynosnava.nova.dev/files/tour captures/ || true

# La mise à jour : une version de numéro supérieur, installée par l'appli elle-même.
D=fr.ynosnava.nova.dev
adb push suivante.apk /sdcard/Android/data/$D/files/suivante.apk
adb shell appops set $D REQUEST_INSTALL_PACKAGES allow
timeout 120 adb shell am instrument -w -e class fr.ynosnava.nova.UpdateTest#remplace $D.test/androidx.test.runner.AndroidJUnitRunner
sleep 5
maj=$(adb shell dumpsys package $D | grep -o "versionCode=[0-9]*" | head -1)
echo "mise à jour : $maj"
adb pull /sdcard/Android/data/$D/files/tour captures/ || true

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
grep -q "^OK" tour.txt && [ "$maj" = "versionCode=2" ] && [ -n "$vivante" ] && ! grep -q "FATAL EXCEPTION" captures/journal.txt
