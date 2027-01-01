#!/bin/bash
# Waits for Splatter to close, puts the new copy where the old one was and opens it again.
for p in "$1" "$2"; do [ "$p" = 0 ] && continue; for i in $(seq 300); do kill -0 "$p" 2>/dev/null || break; sleep 0.2; done; done
dmg=$3; app=$4; then=${5:-}; swap="$(dirname "$0")/mac-swap.sh"
if [ -w "$(dirname "$app")" ] && { [ ! -e "$app" ] || [ -w "$app" ]; }; then /bin/bash "$swap" "$dmg" "$app"
else
  # Someone else installed it, so the Mac asks for an administrator's password.
  osascript -e 'on run a' -e 'do shell script "/bin/bash " & quoted form of item 1 of a & " " & quoted form of item 2 of a & " " & quoted form of item 3 of a with prompt "Splatter wants to install its update." with administrator privileges' -e 'end run' "$swap" "$dmg" "$app"
fi
echo "The installer ended with $?"
if [ -n "$then" ]; then "$app/Contents/MacOS/Splatter" "--$then"; else open -n "$app"; fi
