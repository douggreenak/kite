#!/bin/bash
# Waits for Splatter to close, installs the new version and opens it again.
for p in "$1" "$2"; do [ "$p" = 0 ] && continue; for i in $(seq 300); do kill -0 "$p" 2>/dev/null || break; sleep 0.2; done; done
deb=$3; app=$4; then=${5:-}
# Installing needs an administrator. pkexec asks for the password in a window of its own.
if [ "$(id -u)" = 0 ]; then apt-get install -y "$deb"
elif sudo -n true 2>/dev/null; then sudo -n apt-get install -y "$deb"
elif command -v pkexec >/dev/null; then pkexec apt-get install -y "$deb"
else xdg-open "$deb"; fi
echo "The installer ended with $?"
if [ -n "$then" ]; then "$app" "--$then"; else nohup "$app" >/dev/null 2>&1 & fi
