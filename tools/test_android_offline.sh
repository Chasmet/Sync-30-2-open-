#!/usr/bin/env bash
set -euo pipefail
app=fr.chk.sync30open
dest=/sdcard/Android/data/$app/files/validation
mkdir -p evidence
trap 'adb logcat -d -s Sync30Test:I AndroidRuntime:E libc:F > evidence/logcat.txt || true' EXIT
adb install app/build/outputs/apk/debug/app-debug.apk
adb install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell mkdir -p "$dest"
adb push reference/musetalk-reference.zip "$dest/model.zip"
adb push fixtures/data/video/sun.mp4 "$dest/video.mp4"
adb push fixtures/data/audio/eng.wav "$dest/voice.wav"
adb shell cmd connectivity airplane-mode enable
adb shell svc wifi disable
adb shell svc data disable
adb shell settings get global airplane_mode_on | tr -d '\r' | grep -x 1
adb shell am instrument -w -e seconds 5 "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee evidence/instrumentation.txt
grep -F 'OK (1 test)' evidence/instrumentation.txt
adb pull "$dest/result.mp4" evidence/android-5s.mp4
