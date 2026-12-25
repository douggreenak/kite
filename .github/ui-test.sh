#!/bin/bash
# Installs the demo app, runs the screen tests and collects screenshots.
set -u
P=com.bethelfairbanks.kite.demo
adb install -r android/build/outputs/apk/demo/debug/android-demo-debug.apk
adb install -r android/build/outputs/apk/androidTest/demo/debug/android-demo-debug-androidTest.apk
adb logcat -c
adb shell am instrument -w $P.test/androidx.test.runner.AndroidJUnitRunner | tee result.txt
adb pull /sdcard/Android/data/$P/files/shots shots || mkdir -p shots
adb logcat -d -s AndroidRuntime:E Mbgl:W Mbgl-HttpRequest:V > shots/crashes.txt
grep -q '^OK (' result.txt
