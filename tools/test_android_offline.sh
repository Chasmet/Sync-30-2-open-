#!/usr/bin/env bash
set -euo pipefail
app=fr.chk.sync30open
dest=files/validation
mkdir -p evidence
trap 'adb logcat -d -s Sync30Test:I AndroidRuntime:E libc:F > evidence/logcat.txt || true' EXIT
adb install app/build/outputs/apk/debug/app-debug.apk
adb install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell run-as "$app" mkdir -p "$dest"
adb exec-in "run-as $app sh -c 'cat > $dest/model.zip'" < reference/musetalk-reference.zip
adb exec-in "run-as $app sh -c 'cat > $dest/video.mp4'" < fixtures/cutaway.mp4
adb exec-in "run-as $app sh -c 'cat > $dest/voice.wav'" < fixtures/data/audio/eng.wav
adb shell cmd connectivity airplane-mode enable
adb shell svc wifi disable
adb shell svc data disable
adb shell settings get global airplane_mode_on | tr -d '\r' | grep -x 1
adb shell am instrument -w -e class fr.chk.sync30open.BackgroundRenderTest -e seconds 5 "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee evidence/instrumentation.txt
grep -F 'OK (1 test)' evidence/instrumentation.txt
adb exec-out run-as "$app" cat "$dest/result.mp4" > evidence/android-5s.mp4
