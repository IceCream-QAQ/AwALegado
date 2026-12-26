#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
if ! command -v dotnet >/dev/null; then
    export DOTNET_ROOT="$HOME/.dotnet"
    export PATH="$DOTNET_ROOT:$PATH"
fi
if [[ -z "${JAVA_HOME:-}" ]]; then
    JAVA_HOME="$(/usr/libexec/java_home -v 21 2>/dev/null || /usr/libexec/java_home)"
    export JAVA_HOME
fi
export PATH="$JAVA_HOME/bin:$PATH"
out="${OUT_DIR:-$PWD/artifacts}"
rid="osx-$(uname -m)"
if [[ "$rid" == osx-x86_64 ]]; then rid=osx-x64; fi

# Keep restored packages and generated native code out of the signed bundle.
dotnet restore AwALegado.slnx -r "$rid" "$@"
dotnet run --project Tests -c Release --no-restore
dotnet publish Desktop/AwALegado.csproj -r "$rid" -c Release --no-restore -o "$out/$rid"
app="$out/AwALegado.app"
mkdir -p "$app/Contents/MacOS" "$app/Contents/Resources" "$out/check"
cp Desktop/Info.plist "$app/Contents/"
cp assets/AwALegado.icns "$app/Contents/Resources/"
cp -R licenses "$app/Contents/Resources/"
install -m 755 "$out/$rid/AwALegado" "$app/Contents/MacOS/AwALegado"
plutil -lint "$app/Contents/Info.plist"
codesign --force --sign - --timestamp=none "$app"
codesign --verify --strict "$app"
"$app/Contents/MacOS/AwALegado" --frames "$out/check/app"
"$app/Contents/MacOS/AwALegado" --frames "$out/check/phone" 390 844
"$app/Contents/MacOS/AwALegado" --frames "$out/check/tablet" 768 1024
ditto -c -k --keepParent "$app" "$out/AwALegado-$rid.zip"
printf 'Built %s\n' "$app"
