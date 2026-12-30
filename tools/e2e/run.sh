#!/usr/bin/env bash
# Runs the app on a connected phone or emulator against tools/mock-immich, then checks that
# exactly the right files arrived, byte for byte. Usage: tools/e2e/run.sh (after ./gradlew
# assembleDebug assembleDebugAndroidTest and npm ci in tools/mock-immich)
set -euo pipefail
cd "$(dirname "$0")/../.."
APP=io.github.gmengass.foldersync.debug
mkdir -p build/e2e

node tools/mock-immich/server.js & SERVER=$!
finish() {
  adb pull /sdcard/e2e-shots build/e2e/ >/dev/null 2>&1 || true
  adb logcat -d > build/e2e/logcat.txt 2>/dev/null || true
  kill "$SERVER" || true
}
trap finish EXIT

# A slow emulator's own "isn't responding" pop-ups would cover the app.
adb shell settings put global hide_error_dialogs 1
adb uninstall "$APP" >/dev/null 2>&1 || true
adb install app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell 'rm -rf /sdcard/DCIM/FolderSyncTest /sdcard/e2e-shots /sdcard/Download/folder-sync-list*'
adb shell mkdir -p /sdcard/DCIM /sdcard/e2e-shots
adb push tools/e2e/files /sdcard/DCIM/FolderSyncTest

part() {
  adb shell am instrument -w -e part "$1" -e class "io.github.gmengass.foldersync.EndToEndTest#$2" \
    "$APP.test/androidx.test.runner.AndroidJUnitRunner" | tee build/e2e/result.txt
  grep -q '^OK (' build/e2e/result.txt
}

part 1 part1_setUpSyncAndExport
curl -fsS http://127.0.0.1:2283/_assets | jq -r '.[] | "\(.sha1)  \(.filename)"' | sort > build/e2e/arrived.txt
(cd tools/e2e/files && sha1sum photo1.jpg clip.mp4 && cd sub && sha1sum photo2.jpg) | sort > build/e2e/expected.txt
diff build/e2e/expected.txt build/e2e/arrived.txt
echo "Exactly the expected files arrived, unchanged."

adb pull "$(adb shell 'ls /sdcard/Download/folder-sync-list*' | tr -d '\r')" build/e2e/list.jsonl
if grep -qE "good-key|2283" build/e2e/list.jsonl; then echo "The list must not hold the key or address"; exit 1; fi

curl -fsS -X POST http://127.0.0.1:2283/_delete/photo1.jpg
adb shell pm clear "$APP"
adb shell 'find /sdcard/DCIM/FolderSyncTest -type f -exec touch {} +'
sleep 6 # files that just changed wait for the next sync
part 2 part2_importOnAFreshApp
curl -fsS http://127.0.0.1:2283/_assets | jq -r '.[].filename' | sort > build/e2e/after-import.txt
diff <(printf 'clip.mp4\nphoto2.jpg\n') build/e2e/after-import.txt
echo "The deleted photo stayed deleted after the import."
