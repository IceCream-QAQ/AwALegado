#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
case "${1:-}" in
    linux-musl-x64) arch=amd64; label=amd64 ;;
    linux-musl-arm64) arch=arm64; label=aarch64 ;;
    *) echo 'Usage: bash scripts/linux-musl.sh linux-musl-{x64,arm64}' >&2; exit 2 ;;
esac

# Keep the runner's JS actions on Ubuntu. Use native Alpine build tools and
# libraries for both linking and running the application, including X11.
sdk=mcr.microsoft.com/dotnet/sdk:10.0.405-alpine3.24-aot@sha256:e4be83b20d621e67254c8f1f196565b9e1a00d4a5c40f5134261c9026d7f2901
out="${OUT_DIR:-$PWD/artifacts}/packages/linux-$label-musl"
mkdir -p "$out"
out="$(cd "$out" && pwd)"

# A fresh tree prevents reuse of glibc build outputs or host NuGet caches.
git archive HEAD | docker run --rm -i --platform "linux/$arch" -v "$out:/packages" -w /build \
    -e AWALEGADO_VERSION -e AWALEGADO_BUILD -e AWALEGADO_COMMIT \
    -e DOTNET_CLI_TELEMETRY_OPTOUT=1 -e DOTNET_NOLOGO=1 -e DOTNET_SYSTEM_GLOBALIZATION_INVARIANT=0 \
    "$sdk" sh -ec '
        tar -xf -
        apk add --no-cache bash binutils curl python3 openjdk21-jdk squashfs-tools \
            icu-libs icu-data-full sqlite-libs tzdata font-noto-cjk fontconfig xvfb-run \
            libx11 libxext libxi libxcursor libxrandr libxfixes libxrender libxkbcommon \
            mesa-dri-gallium mesa-egl mesa-gles
        export JAVA_HOME=/usr/lib/jvm/java-21-openjdk
        python3 scripts/build.py "$1"
        set -- artifacts/packages/"$1"/*.AppImage
        AWAUI_LINUX_BACKEND=x11 LIBGL_ALWAYS_SOFTWARE=1 xvfb-run -a \
            timeout 90 "$1" --appimage-extract-and-run --window-check
        cp "$1" /packages/
    ' sh "$1"
