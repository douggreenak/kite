#!/bin/bash
# Starts Android on an ARM Linux machine, so DJI's libraries run as they do on a phone. An emulator on a PC cannot run them.
set -eu
sudo apt-get update -q > /dev/null; sudo apt-get install -qy adb > /dev/null 2>&1
sudo modprobe binder_linux
docker run -d --privileged --name android -p 5555:5555 redroid/redroid:14.0.0_64only-latest androidboot.redroid_width=1080 androidboot.redroid_height=2400 androidboot.redroid_dpi=420 androidboot.redroid_gpu_mode=guest 2>/dev/null
export ANDROID_SERIAL=localhost:5555; echo "ANDROID_SERIAL=$ANDROID_SERIAL" >> "$GITHUB_ENV"
for i in $(seq 60); do adb connect $ANDROID_SERIAL > /dev/null 2>&1 || true; [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && { echo "Android is up"; adb shell getprop ro.product.cpu.abilist; exit 0; }; sleep 3; done
docker logs android | tail; exit 1
