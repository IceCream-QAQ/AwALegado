#!/usr/bin/env bash
# Compile and link in the target EL userland, not against the runner's glibc.
set -euo pipefail
cd "$(dirname "$0")/.."
case "${1:-}" in
    amd64)   platform=amd64; cpu=x64;   rpmarch=x86_64; debarch=amd64 ;;
    aarch64) platform=arm64; cpu=arm64; rpmarch=aarch64; debarch=arm64 ;;
    *) echo 'Usage: bash scripts/linux-glibc.sh {amd64,aarch64} {glibc228,glibc234,glibc239}' >&2; exit 2 ;;
esac
case "${2:-}" in
    glibc228) el=8;  digest=e8a49c5403b687db05d4d67333fa45808fbe74f36e683cec7abb1f7d0f2338c6 ;;
    glibc234) el=9;  digest=bb5755f96bec05ff26165e779ec843d7167544be9e50770508f307019a6d05c4 ;;
    glibc239) el=10; digest=d24beedc58f79b9e0e9289fedaa4fcbcbe692b1438883a86f177fd7c51053ca8 ;;
    *) echo 'Expected glibc228, glibc234 or glibc239' >&2; exit 2 ;;
esac

out="${OUT_DIR:-$PWD/artifacts}/packages/linux-$1-$2"
mkdir -p "$out"
out="$(cd "$out" && pwd)"
name="AwALegado-linux-$1-$2"
sdk="$(dirname "$(readlink -f "$(command -v dotnet)")")"

# Only the portable SDK and JDK come from the runner. clang, crt objects,
# libc, libm and the RPM tooling all come from the same Rocky Linux release.
git archive HEAD | docker run --rm -i --platform "linux/$platform" -w /build \
    -v "$sdk:/opt/dotnet:ro" -v "${JAVA_HOME:?Set JAVA_HOME to JDK 21}:/opt/java:ro" \
    -v /usr/share/fonts:/usr/share/fonts/runner:ro -v "$out:/packages" \
    -e DOTNET_ROOT=/opt/dotnet -e JAVA_HOME=/opt/java \
    -e AWALEGADO_VERSION -e AWALEGADO_BUILD -e AWALEGADO_COMMIT \
    -e DOTNET_CLI_TELEMETRY_OPTOUT=1 -e DOTNET_NOLOGO=1 \
    "quay.io/rockylinux/rockylinux:$el@sha256:$digest" bash -ec '
        export PATH="$DOTNET_ROOT:$JAVA_HOME/bin:$PATH"
        python=python3
        if [[ "$1" == 8 ]]; then python=python3.11; fi
        if [[ "$1" == 10 ]]; then
            # EL10 mirrorlist can return HTTP 200 with no URLs. Use the
            # official base URLs packaged by Rocky, retaining its GPG checks.
            sed -i -E -e "s/^(mirrorlist|metalink)=/#&/" \
                -e "s|^#baseurl=https?://dl\.rockylinux\.org/|baseurl=https://dl.rockylinux.org/|" \
                /etc/yum.repos.d/rocky{,-extras}.repo
        fi
        dnf -y --setopt=install_weak_deps=False install "$python" tar gzip diffutils binutils clang gcc-c++ \
            zlib-devel rpm-build squashfs-tools libicu sqlite-libs openssl-libs krb5-libs tzdata fontconfig </dev/null
        tar -xf -
        getconf GNU_LIBC_VERSION
        dotnet --version
        java -version
        "$python" scripts/build.py "linux-$2"
        image="/build/artifacts/packages/linux-$2/$4.AppImage"
        test -x "$image"
        "$image" --appimage-extract
        "$python" scripts/linux-package.py rpm "$3" "$1" "$4.rpm"
        dnf -y --setopt=install_weak_deps=False install "./$4.rpm"
        rpm -V awalegado
        cmp squashfs-root/usr/bin/AwALegado /usr/bin/AwALegado
        /usr/bin/AwALegado --frames /tmp/installed 390 844
        rpm -e awalegado
        test ! -e /usr/bin/AwALegado
        cp "$image" "$4.rpm" /packages/
    ' bash "$el" "$cpu" "$rpmarch" "$name"

# The Debian package uses the exact EL8 payload, repacked on the Ubuntu runner.
if [[ "$el" == 8 ]]; then
    stage="$(mktemp -d)"
    trap 'rm -rf -- "$stage"' EXIT
    (cd "$stage" && "$out/$name.AppImage" --appimage-extract)
    python3 scripts/linux-package.py deb "$debarch" "$el" "$out/$name.deb" "$stage/squashfs-root/usr"
    docker run --rm --platform "linux/$platform" -v "$out:/packages:ro" \
        -v /usr/share/fonts:/usr/share/fonts/runner:ro debian:bookworm-slim sh -ec '
        export DEBIAN_FRONTEND=noninteractive
        apt-get update -qq
        apt-get install -y --no-install-recommends "/packages/$1.deb"
        dpkg --verify awalegado
        /usr/bin/AwALegado --frames /tmp/installed 390 844
        dpkg --remove awalegado
        test ! -e /usr/bin/AwALegado
    ' sh "$name"
fi
