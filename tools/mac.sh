#!/bin/bash
# mac.sh TASKS: copies the project to a Mac over SSH and runs Gradle there.
# KITE_MAC picks the Mac (default: mac-vm, then intel-mac). The Mac needs a JDK 17 in ~/kite-test/jdk
# (ios-dji-setup.sh fetches one). Android tasks also need an SDK in ~/kite-test/android-sdk; set KITE_CORE_ONLY=1 or KITE_DESKTOP_ONLY=1 otherwise.
ROOT=$(cd "$(dirname "$0")/.." && pwd)
HOST=${KITE_MAC:-$(ssh -o BatchMode=yes -o ConnectTimeout=6 mac-vm true 2>/dev/null && echo mac-vm || echo intel-mac)}
rsync -a --delete --exclude .git --exclude build --exclude .gradle --exclude .kotlin --exclude Pods --exclude local.properties --exclude Secrets.xcconfig --exclude .claude-uploads "$ROOT/" "$HOST":kite-test/work/ || exit 1
ssh -o BatchMode=yes "$HOST" "cd ~/kite-test/work && export JAVA_HOME=~/kite-test/jdk/Contents/Home GRADLE_USER_HOME=~/kite-test/gradle ANDROID_HOME=~/kite-test/android-sdk${KITE_CORE_ONLY:+ KITE_CORE_ONLY=1}${KITE_DESKTOP_ONLY:+ KITE_DESKTOP_ONLY=1} $(env | grep -E "^KITE_(SHOTS|LOOK|OUT|FLEET_CODE)=" | tr "\n" " ") && nice ./gradlew $(printf '%q ' "$@") --console=plain --max-workers=3 2>&1" | grep -vE '^> Task .*(UP-TO-DATE|SKIPPED|NO-SOURCE)?$|^$|Daemon|^w:' | cut -c1-300 | tail -${N:-40}
