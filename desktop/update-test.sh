#!/bin/bash
# Installs Splatter, offers it a higher version from a server on this computer and checks that it installs that by itself.
# Only for a build machine, because it really installs Splatter. Arguments: a folder with the installer, a folder with
# the higher one, and its version.
set -eu
V=$3; T=$(mktemp -d); mkdir "$T/feed" "$T/home"; PY=$(command -v python3 || command -v python); PORT=8765
case "$(uname -s)" in
  Linux) F=Splatter-Linux.deb ;;
  Darwin) [ "$(uname -m)" = arm64 ] && F=Splatter-Mac-Apple-Silicon.dmg || F=Splatter-Mac-Intel.dmg ;;
  *) F=Splatter-Windows.msi; PY=$(command -v python) ;;
esac
cp "$2"/* "$T/feed/$F"
( cd "$T/feed"; "$PY" - "$F" "$V" "$PORT" <<'PYTHON'
import sys, os, json, hashlib
f, v, port = sys.argv[1:]; d = open(f, "rb").read()
asset = {"name": f, "browser_download_url": f"http://127.0.0.1:{port}/{f}", "digest": "sha256:" + hashlib.sha256(d).hexdigest(), "size": len(d)}
json.dump({"tag_name": "v" + v, "body": "**New in " + v + "**", "assets": [asset]}, open("latest.json", "w"))
PYTHON
)
"$PY" -m http.server $PORT --bind 127.0.0.1 --directory "$T/feed" > "$T/server.log" 2>&1 & SERVER=$!
trap 'kill $SERVER 2>/dev/null || true' EXIT
sleep 2
export KITE_HOME="$T/home" SPLATTER_UPDATES="http://127.0.0.1:$PORT/latest.json"
case "$(uname -s)" in
  # A server has no desktop menu, and without this folder the installer cannot add Splatter to one.
  Linux) sudo mkdir -p /usr/share/desktop-directories; sudo apt-get install -y "$1"/*.deb; APP=/opt/splatter/bin/Splatter ;;
  Darwin) hdiutil attach -nobrowse -readonly -mountpoint "$T/dmg" "$1"/*.dmg > /dev/null; mkdir "$T/Applications"; ditto "$T/dmg/Splatter.app" "$T/Applications/Splatter.app"; hdiutil detach "$T/dmg" > /dev/null; APP="$T/Applications/Splatter.app/Contents/MacOS/Splatter" ;;
  *) export KITE_HOME="$(cygpath -w "$T/home")"; MSYS_NO_PATHCONV=1 msiexec /i "$(cygpath -w "$1"/*.msi)" /qn; APP="$(cygpath -u "$LOCALAPPDATA")/Splatter/Splatter.exe" ;;
esac
echo "Updating $APP"
"$APP" --update || { echo "Splatter could not start its update."; exit 1; }
# The new copy checks itself when it is installed, and writes what it found.
for i in $(seq 150); do grep -q "version: " "$T/home/check.txt" 2>/dev/null && break; sleep 2; done
echo "--- update.log"; cat "$T/home/.updates/update.log" 2>/dev/null || true
echo "--- check.txt"; cat "$T/home/check.txt" 2>/dev/null || { echo "The new copy never started."; exit 1; }
grep -q "version: $V" "$T/home/check.txt" || { echo "Splatter was not updated to $V."; exit 1; }
! grep -q ^FAIL "$T/home/check.txt" || { echo "The updated copy is not healthy."; exit 1; }
echo "Splatter updated itself to $V."
