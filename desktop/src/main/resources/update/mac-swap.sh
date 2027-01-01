#!/bin/bash
# Copies Splatter out of the disk image over the old copy, which is kept until the new one is in place.
set -e
m=$(mktemp -d)
hdiutil attach -nobrowse -readonly -noautoopen -mountpoint "$m" "$1" >/dev/null
trap 'hdiutil detach "$m" >/dev/null' EXIT
rm -rf "$2.new" "$2.old"
ditto "$m/Splatter.app" "$2.new"
[ ! -e "$2" ] || mv "$2" "$2.old"
mv "$2.new" "$2" || { mv "$2.old" "$2"; exit 1; }
rm -rf "$2.old"
