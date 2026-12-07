#!/bin/bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
BUILD="$ROOT/build/windows-package"
DIST="$ROOT/dist"
JAR="$ROOT/build/libs/hopper.jar"
LLVM_MINGW_URL="https://github.com/mstorsjo/llvm-mingw/releases/download/20261202/llvm-mingw-20261202-ucrt-macos-universal.tar.xz"

if [[ ! -f "$JAR" ]]; then
  echo "Missing $JAR. Run ./gradlew shadowJar first." >&2
  exit 1
fi

if ! command -v x86_64-w64-mingw32-gcc >/dev/null 2>&1; then
  echo "x86_64-w64-mingw32-gcc is not installed." >&2
  exit 1
fi

mkdir -p "$BUILD" "$DIST"

if [[ -x "$BUILD/runtime/bin/javaw.exe" && ! -x "$BUILD/x64/runtime/bin/javaw.exe" ]]; then
  mkdir -p "$BUILD/x64"
  mv "$BUILD/runtime" "$BUILD/x64/runtime"
fi

ensure_arm_compiler() {
  if command -v aarch64-w64-mingw32-gcc >/dev/null 2>&1; then
    return
  fi
  local tool="$BUILD/llvm-mingw"
  if [[ ! -x "$tool/bin/aarch64-w64-mingw32-gcc" ]]; then
    echo "Downloading ARM64 Windows cross-compiler..."
    curl -fL --retry 3 -o "$BUILD/llvm-mingw.tar.xz" "$LLVM_MINGW_URL"
    rm -rf "$BUILD/llvm-mingw-src" "$tool"
    mkdir -p "$BUILD/llvm-mingw-src"
    tar -xJf "$BUILD/llvm-mingw.tar.xz" -C "$BUILD/llvm-mingw-src"
    local src
    src="$(find "$BUILD/llvm-mingw-src" -mindepth 1 -maxdepth 1 -type d | head -1)"
    mv "$src" "$tool"
  fi
  export PATH="$tool/bin:$PATH"
}

fetch_jre() {
  local id="$1"
  local arch="$2"
  local dest="$BUILD/$id"
  if [[ -x "$dest/runtime/bin/javaw.exe" ]]; then
    return
  fi
  echo "Downloading Windows JRE 21 ($id)..."
  mkdir -p "$dest"
  curl -fL --retry 3 -o "$dest/jre.zip" \
    "https://api.adoptium.net/v3/binary/latest/21/ga/windows/${arch}/jre/hotspot/normal/eclipse?project=jdk"
  rm -rf "$dest/jre-src" "$dest/runtime"
  mkdir -p "$dest/jre-src"
  unzip -q "$dest/jre.zip" -d "$dest/jre-src"
  local src
  src="$(find "$dest/jre-src" -mindepth 1 -maxdepth 1 -type d | head -1)"
  mv "$src" "$dest/runtime"
}

stage_arch() {
  local id="$1"
  local prefix="$2"
  local jre_arch="$3"
  local dest="$BUILD/$id"
  local stage="$BUILD/stage-$id"

  fetch_jre "$id" "$jre_arch"

  cat > "$dest/launcher.rc" <<EOF
1 ICON "$BUILD/hopper.ico"
1 24 "$ROOT/windows/hopper.manifest"
EOF

  echo "Building Hopper.exe ($id)..."
  "$prefix-windres" "$dest/launcher.rc" -O coff -o "$dest/launcher.res"
  "$prefix-gcc" -Os -s -mwindows -municode -o "$dest/Hopper.exe" \
    "$ROOT/windows/launcher.c" "$dest/launcher.res"

  rm -rf "$stage"
  mkdir -p "$stage"
  cp "$JAR" "$stage/hopper.jar"
  cp "$dest/Hopper.exe" "$stage/Hopper.exe"
  cp -R "$dest/runtime/." "$stage/runtime/"
}

python3 "$ROOT/windows/png2ico.py" "$ROOT/src/main/resources/app-icon.png" "$BUILD/hopper.ico"
ensure_arm_compiler
stage_arch x64 x86_64-w64-mingw32 x64
stage_arch arm64 aarch64-w64-mingw32 aarch64

python3 - "$BUILD" "$JAR" <<'PY'
import struct
import sys
import zipfile
from pathlib import Path

build = Path(sys.argv[1])
jar = Path(sys.argv[2])

def machine(path: Path) -> int:
    data = path.read_bytes()
    pe = struct.unpack_from("<I", data, 0x3C)[0]
    return struct.unpack_from("<H", data, pe + 4)[0]

expected = {
    build / "stage-x64/Hopper.exe": 0x8664,
    build / "stage-x64/runtime/bin/javaw.exe": 0x8664,
    build / "stage-arm64/Hopper.exe": 0xAA64,
    build / "stage-arm64/runtime/bin/javaw.exe": 0xAA64,
}
for path, want in expected.items():
    got = machine(path)
    if got != want:
        raise SystemExit(f"{path} machine {got:#x}, expected {want:#x}")

names = set(zipfile.ZipFile(jar).namelist())
required = [
    "skiko-windows-x64.dll",
    "skiko-windows-arm64.dll",
    "wintun/amd64/wintun.dll",
    "wintun/arm64/wintun.dll",
    "com/sun/jna/win32-x86-64/jnidispatch.dll",
    "com/sun/jna/win32-aarch64/jnidispatch.dll",
]
missing = [name for name in required if name not in names]
if missing:
    raise SystemExit("hopper.jar is missing: " + ", ".join(missing))
print("Native libraries match x64 and ARM64.")
PY

echo "Building Hopper-Setup.exe..."
if command -v makensis >/dev/null 2>&1; then
  (cd "$ROOT" && makensis windows/hopper.nsi)
else
  docker run --rm \
    -v "$ROOT:/work" \
    -w /work \
    debian:bookworm-slim \
    bash -c "apt-get update -qq && apt-get install -y -qq nsis >/dev/null && makensis windows/hopper.nsi"
fi

file "$DIST/Hopper-Setup.exe"
file "$BUILD/stage-x64/Hopper.exe" "$BUILD/stage-arm64/Hopper.exe"
echo "Installer: $DIST/Hopper-Setup.exe"
