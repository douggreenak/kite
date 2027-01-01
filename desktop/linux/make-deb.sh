#!/bin/bash
# Makes Splatter's .deb from the app folder that createDistributable writes.
# The stock one gives the app Java's icon, a menu entry the dock cannot match and no command to start it.
# Arguments: the app folder, the folder to put the .deb in, the version.
set -euo pipefail
umask 022
here=$(cd "$(dirname "$0")" && pwd); app=$1 out=$2 v=$3
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT; chmod 755 "$T"
share=$T/usr/share
mkdir -p "$T/DEBIAN" "$T/opt" "$T/usr/bin" "$share/applications" "$share/metainfo" "$share/doc/splatter" "$share/icons/hicolor/512x512/apps" "$share/icons/hicolor/scalable/apps" "$out"

cp -a "$app" "$T/opt/splatter"
rm -f "$T/opt/splatter/lib/Splatter.png" "$T"/opt/splatter/lib/*.desktop   # Java's picture and its menu entry, not ours
ln -s /opt/splatter/bin/Splatter "$T/usr/bin/splatter"
cp "$here/../icons/splatter.png" "$share/icons/hicolor/512x512/apps/splatter.png"
cp "$here/../icons/splatter.svg" "$share/icons/hicolor/scalable/apps/splatter.svg"
cp "$here/splatter.desktop" "$share/applications/splatter.desktop"
sed "s/@VERSION@/$v/; s/@DATE@/$(date -u +%Y-%m-%d)/" "$here/io.github.douggreenak.splatter.metainfo.xml" > "$share/metainfo/io.github.douggreenak.splatter.metainfo.xml"
cat > "$share/doc/splatter/copyright" <<'TEXT'
Splatter: https://github.com/douggreenak/kite
No licence has been chosen yet.
The parts it is built with are listed in /opt/splatter/lib/app/resources/engine/LICENSES.txt
TEXT
find "$share" -type f -exec chmod 644 {} +

# The 3D tools need the C and C++ libraries of 2024 or later (Ubuntu 24.04, Debian 13, Mint 22), so older systems
# are told so by the installer instead of failing later. libvulkan1 is what splats use to reach the graphics card.
cat > "$T/DEBIAN/control" <<TEXT
Package: splatter
Version: $v-1
Architecture: amd64
Section: graphics
Priority: optional
Maintainer: Splatter project <douggreenak@users.noreply.github.com>
Homepage: https://github.com/douggreenak/kite
Installed-Size: $(du -sk --exclude=DEBIAN "$T" | cut -f1)
Depends: libc6 (>= 2.38), libstdc++6 (>= 13.2), libgcc-s1, libgomp1, libasound2t64 | libasound2, libbrotli1, libbz2-1.0, libcrypt1, libexpat1, libfontconfig1, libfreetype6, libgl1, libglvnd0, libglx0, libpng16-16t64 | libpng16-16, libvulkan1, libx11-6, libxau6, libxcb1, libxdmcp6, libxext6, libxi6, libxrender1, libxtst6, xdg-utils, zlib1g
Recommends: mesa-vulkan-drivers, libheif-examples, libnotify-bin
Description: Turn photos into Gaussian splats, 3D models and maps
 Splatter turns photos from a drone, phone or camera into Gaussian splats,
 3D models and aerial maps on your own computer.
TEXT
dpkg-deb --root-owner-group --build "$T" "$out/splatter_${v}_amd64.deb"
