#!/bin/bash
# Opens the finished installer and runs Splatter's own check from inside it, so what is tested is what people download.
set -eu
B=$PWD/desktop/build/compose/binaries/main; T=$(mktemp -d); export KITE_HOME="$T/home" KITE_CHECK_ENGINE=1 KITE_CHECK_SPLAT=1
case "$(uname -s)" in
  Linux) dpkg-deb -x "$B"/deb/*.deb "$T/in"; X=$T/in/opt/splatter/bin/Splatter; ls "$T"/in/usr/share/applications/splatter.desktop "$T"/in/usr/share/icons/hicolor/512x512/apps/splatter.png ;;
  Darwin) hdiutil attach -nobrowse -readonly -mountpoint "$T/in" "$B"/dmg/*.dmg > /dev/null; trap 'hdiutil detach "$T/in" > /dev/null' EXIT; X=$T/in/Splatter.app/Contents/MacOS/Splatter ;;
  *) export KITE_HOME="$(cygpath -w "$T/home")"; MSYS_NO_PATHCONV=1 msiexec /a "$(cygpath -w "$B"/msi/*.msi)" /qn "TARGETDIR=$(cygpath -w "$T/in")"; X=$(find "$T/in" -name Splatter.exe | head -1) ;;
esac
echo "Checking $X"; F=0; # With the model the tests made, if there is one.
P=$(find "${RUNNER_TEMP:-/nowhere}/photos" -iname 'DJI_*.jpg' 2>/dev/null | head -1); M=$(find "${RUNNER_TEMP:-/nowhere}" -name odm_textured_model_geo.glb 2>/dev/null | head -1); A=(); if [ -n "$P" ] && [ -n "$M" ]; then if command -v cygpath > /dev/null; then P=$(cygpath -w "$P"); M=$(cygpath -w "$M"); fi; A=("$P" "$M"); fi
"$X" --check ${A[@]+"${A[@]}"} || F=1
sleep 2; cat "$T/home/check.txt"; if grep -q ^FAIL "$T/home/check.txt"; then F=1; fi; exit $F
