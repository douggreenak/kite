#!/bin/bash
# real-app-test.sh APK [built-in]: installs the app that flies a real drone, checks it opens and asks for a DJI key, then gives it a made-up key and checks that DJI turns it down.
# With "built-in", the app has its own key, and DJI must accept it. Only releases do this, because DJI may count each check as another phone using the key.
set -u
P=io.github.douggreenak.kite; mkdir -p real; adb install -g "$1" || exit 1
adb shell settings put global hide_error_dialogs 1; adb logcat -c
screen() { adb exec-out screencap -p > "real/$1.png"; adb shell uiautomator dump /sdcard/u.xml > /dev/null 2>&1; adb exec-out cat /sdcard/u.xml > "real/$1.xml"; }
at() { python3 - "$1" "$2" <<'P'
import re,sys
s=open(f'real/{sys.argv[1]}.xml',errors='replace').read()
for n in re.findall(r'<node [^>]*>',s):
    if sys.argv[2] in n:
        a,b,c,d=map(int,re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',n).groups()); print((a+c)//2,(b+d)//2); break
P
}
adb shell am start -W -n $P/kite.app.MainActivity; sleep 12; screen 1-open
if [ "${2:-}" = built-in ]; then
  for i in 1 2 3 4 5 6; do grep -q 'Ready. Connect the controller' real/1-open.xml && break; sleep 10; screen 1-open; done
  adb logcat -d > real/log.txt; adb logcat -d -b crash > real/crash.txt; grep -o 'text="[^"]*\(DJI\|Ready\)[^"]*"' real/1-open.xml; tail -40 real/crash.txt
  adb shell pidof $P || { echo "The app is not running"; exit 1; }
  grep -q 'Add your DJI key' real/1-open.xml && { echo "It still asks for a key"; exit 1; }
  grep -q 'Ready. Connect the controller' real/1-open.xml || { echo "DJI did not accept the built-in key"; exit 1; }
  exit 0
fi
grep -q 'Add your DJI key' real/1-open.xml || { adb logcat -d > real/log.txt; adb logcat -d -b crash | tee real/crash.txt | head -40; echo "It did not open and ask for a key"; exit 1; }
adb shell input tap $(at 1-open 'class="android.widget.EditText"'); sleep 2; adb shell input text 0123456789abcdef01234567; sleep 1; adb shell input keyevent BACK; sleep 2; screen 2-typed
adb shell input tap $(at 2-typed 'text="Save key"'); sleep 25; screen 3-answer
adb logcat -d > real/log.txt; adb logcat -d -b crash > real/crash.txt
grep -o 'text="[^"]*DJI[^"]*"' real/3-answer.xml; tail -40 real/crash.txt
adb shell pidof $P || { echo "The app is not running"; exit 1; }
# This answer comes from DJI's server, so it proves that DJI's libraries loaded and work.
grep -q 'DJI did not accept this key' real/3-answer.xml || { echo "DJI did not answer"; exit 1; }
