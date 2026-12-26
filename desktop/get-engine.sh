#!/bin/bash
# Gathers everything Splatter needs to work by itself into desktop/build/engine: Python, COLMAP, OpenMVS and Brush.
# The installer includes that folder. Run it on the kind of computer the installer is for.
set -euo pipefail
cd "$(dirname "$0")"; HERE=$PWD; OUT=$HERE/build/engine/common/engine; DL=${ENGINE_CACHE:-$HERE/build/engine-downloads}; mkdir -p "$DL"
PY=https://github.com/astral-sh/python-build-standalone/releases/download/20261215/cpython-3.12.16%2B20261215; MVS=https://github.com/cdcseacave/openMVS/releases/download/v2.4.0; BR=https://github.com/ArthurBrussee/brush/releases/download/v0.3.0; OURS=https://github.com/douggreenak/kite/releases/download
case "$(uname -s)-$(uname -m)" in
  MINGW*|MSYS*|CYGWIN*) X=.exe; P=(win "$PY-x86_64-pc-windows-msvc-install_only_stripped.tar.gz" 51ce1061f62891598a63d3adefd55d4e6381ac82f2d2dbc7fe352511789831da); M=("$MVS/OpenMVS_Windows_x64.zip" 0c31660c15c9ebc4c106873cf67564d9570d404aef7a6403451da1b6178b2167); B=("$BR/brush-app-x86_64-pc-windows-msvc.zip" b68e3e9cf052d51bf3ee30776fa5a364de7f2ba13b58443128ff797bb7bcfcd6) ;;
  Linux-x86_64) X=; P=(linux "$PY-x86_64-unknown-linux-gnu-install_only_stripped.tar.gz" 482ab7e324d42b0701f9ae88a8a86e9591b84a9a89d69e91d760796474609aad); M=("$MVS/OpenMVS_Ubuntu_x64.zip" 7104ae1ddd6ca38fbca9e0e4a70b20af59e21e0b497eb7181c864fbf38ca8d00); B=("$BR/brush-app-x86_64-unknown-linux-gnu.tar.xz" 4f0f9a8785d1951c62df26aae247c02c5bba32b00f40b06df4e1c9b867399e20) ;;
  Darwin-arm64) X=; P=(arm "$PY-aarch64-apple-darwin-install_only_stripped.tar.gz" 608715a9847420a9928bdf8d2fb8138b85fdd688880a5f957c25513160597255); M=("$MVS/OpenMVS_macOS_arm64.zip" 3d4c616c97031b1ab6e2eecb0ddd5614fb99513c0782a32c9350602faf38799b); B=("$BR/brush-app-aarch64-apple-darwin.tar.xz" 65b2631398c839be3c1d4d7160fe2326389dec87830aac0710985e6690a1048c) ;;
  Darwin-x86_64) X=; P=(intel "$PY-x86_64-apple-darwin-install_only_stripped.tar.gz" c6383b7e07bfda82bde259e716b1a66b57e794601bc883c4a60a14d5685fa995); M=("$OURS/openmvs-2.4.0/openmvs-x86_64-apple-darwin.tar.xz" "cc101e7a7eb2d925d2669152839a4a0a0cb2f671791070e16d351c3743999103"); B=("$OURS/brush-0.3.0/brush-app-x86_64-apple-darwin.tar.xz" 0d042ca51be999740895804454d5e1b319db474529951be7f990324d103c034a) ;;
  *) echo "There is no engine for this kind of computer."; exit 1 ;;
esac
sum() { if command -v sha256sum >/dev/null; then sha256sum "$1"; else shasum -a 256 "$1"; fi | cut -d' ' -f1 | tr -d '\\'; }
get() { local f="$DL/$(basename "$1")"; [ -f "$f" ] && [ "$(sum "$f")" = "$2" ] || curl -fsSL --retry 5 --retry-all-errors -o "$f" "$1"; [ "$(sum "$f")" = "$2" ] || { echo "Wrong checksum: $1" >&2; exit 1; }; echo "$f"; }
open() { mkdir -p "$2"; case "$1" in *.zip) "$PYX" -m zipfile -e "$1" "$2" ;; *) tar xf "$1" -C "$2" ;; esac; }
rm -rf "$HERE/build/engine"; mkdir -p "$OUT/tools" "$OUT/brush" "$OUT/licenses"; T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
F=$(get "${P[1]}" "${P[2]}"); tar xzf "$F" -C "$OUT"
[ -n "$X" ] && PYX=$OUT/python/python.exe || PYX=$OUT/python/bin/python3
"$PYX" -m pip install -q --disable-pip-version-check --no-warn-script-location --no-compile --no-deps --only-binary :all: --require-hashes -r engine/requirements.txt
F=$(get "${M[0]}" "${M[1]}"); open "$F" "$T/mvs"
for t in InterfaceCOLMAP DensifyPointCloud ReconstructMesh TextureMesh; do cp "$(find "$T/mvs" -type f -name "$t$X" | head -1)" "$OUT/tools/"; done
[ -z "$X" ] || find "$T/mvs" -name '*.dll' ! -name 'pyOpenMVS*' ! -name 'boost_python*' ! -name 'python3*' ! -name 'glfw*' -exec cp {} "$OUT/tools/" \;
F=$(get "${B[0]}" "${B[1]}"); open "$F" "$T/brush"; cp "$(find "$T/brush" -type f -name "brush_app$X" | head -1)" "$OUT/brush/"
cp engine/*.py engine/LICENSES.txt "$OUT/"; find "$T" -maxdepth 4 -type f \( -iname 'LICENSE*' -o -iname 'COPYRIGHT*' \) | while read -r f; do cp "$f" "$OUT/licenses/$(basename "$(dirname "$f")")-$(basename "$f")"; done
# Parts of Python that are never used here.
S=$(dirname "$(find "$OUT/python" -type d -name site-packages | head -1)"); rm -rf "$S"/{test,idlelib,tkinter,turtledemo,ensurepip,lib2to3} "$S"/site-packages/{pip,pip-*} "$OUT"/python/{tcl,include,share}
# Not on Windows, where "lib" is also "Lib", and this would take away threading.py.
[ -n "$X" ] || rm -rf "$OUT"/python/lib/{tcl*,tk*,itcl*,thread*,libtcl*,libtk*}
find "$OUT" -type d \( -name __pycache__ -o -name tests \) -prune -exec rm -rf {} +
[ "${P[0]}" != linux ] || strip "$OUT"/tools/* "$OUT"/brush/*  # leaves out debugging details, two thirds of the size
chmod -R u+rwX "$OUT"; [ -n "$X" ] || chmod +x "$OUT"/tools/* "$OUT"/brush/*; du -sh "$OUT"
cd "$T" && SPLATTER_TOOLS="$OUT/tools" "$PYX" -I -B "$OUT/engine.py" --check
