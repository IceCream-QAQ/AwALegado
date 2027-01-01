#!/usr/bin/env python3
"""Build one NativeAOT target on its native GitHub runner or a matching local host."""
import argparse
import filecmp
import hashlib
import os
from pathlib import Path
import platform
import plistlib
import re
import shutil
import struct
import subprocess
import sys
import tarfile
import tempfile
import zipfile

if __package__:
    from .versioning import build_version
else:
    from versioning import build_version

ROOT = Path(__file__).resolve().parents[1]
OUT = Path(os.environ.get("OUT_DIR", ROOT / "artifacts")).resolve()
TARGETS = ("win-x64", "linux-x64", "linux-arm64", "linux-musl-x64", "linux-musl-arm64",
           "osx-arm64", "android-arm64", "ios-arm64")
# Official AppImage type-2 runtimes. Verify the bytes before building or running the image.
RUNTIMES = {
    "x64": ("x86_64", 62, "617aa77314d57c8b8e4fae9c3f0b35af7b30d5529cb69e98f64f92510ed98a46"),
    "arm64": ("aarch64", 183, "9a72a744d221576c9347ec074243acc5c3c7568896b12714e0e82e9f0bf47900"),
}


def run(*args, cwd=ROOT):
    print("+", *args, flush=True)
    subprocess.run(args, cwd=cwd, check=True)


def require(ok, reason):
    if not ok:
        raise SystemExit(reason)


def verify_elf(header, machine):
    require(header[:6] == b"\x7fELF\x02\x01" and int.from_bytes(header[18:20], "little") == machine,
            "Unexpected ELF architecture")


def verify_exe(path):
    with path.open("rb") as stream:
        require(stream.read(2) == b"MZ", "Invalid Windows executable")
        stream.seek(60)
        stream.seek(struct.unpack("<I", stream.read(4))[0])
        require(stream.read(6) == b"PE\0\0\x64\x86", "Expected an amd64 PE")
        stream.seek(18 + 112 + 14 * 8, 1)
        require(stream.read(8) == bytes(8), "Managed PE found in NativeAOT output")


def verify_musl(binary, arch):
    # Inspect the real application, not the statically linked AppImage launcher.
    headers = subprocess.check_output(["readelf", "-lW", binary], text=True)
    loader = f"/lib/ld-musl-{arch}.so.1"
    require(loader in headers, f"Expected musl interpreter {loader}")
    versions = subprocess.check_output(["readelf", "-VW", binary], text=True)
    require("GLIBC_" not in versions, "Unexpected glibc requirement in musl executable")
    print(f"Verified {loader} and no GLIBC symbol versions", flush=True)


def verify_glibc(binary, baseline):
    # Compare numeric components, not strings (e.g. 2.9 is older than 2.28).
    info = subprocess.check_output(["readelf", "-VW", binary], text=True)
    versions = {tuple(map(int, v.split("."))) for v in re.findall(r"\bGLIBC_(\d+(?:\.\d+)+)", info)}
    require(versions and "GLIBC_PRIVATE" not in info, "Missing or private glibc ABI")
    highest = ".".join(map(str, max(versions)))
    require(max(versions) <= tuple(map(int, baseline.split("."))),
            f"ELF needs GLIBC_{highest}, exceeds requested glibc {baseline}")
    print(f"Verified GLIBC_{highest} <= {baseline}", flush=True)


def linux(rid, binary, work):
    platform_name, cpu = rid.rsplit("-", 1)
    arch, machine, digest = RUNTIMES[cpu]
    with binary.open("rb") as stream:
        verify_elf(stream.read(64), machine)
    if platform_name == "linux-musl":
        verify_musl(binary, arch)
        abi = "musl"
    else:
        libc = os.confstr("CS_GNU_LIBC_VERSION")
        require(libc and re.fullmatch(r"glibc 2\.\d+", libc), "Expected a glibc build host")
        baseline = libc.split()[1]
        verify_glibc(binary, baseline)
        abi = "glibc" + baseline.replace(".", "")
    runtime = work / "runtime"
    run("curl", "-fsSL", "--retry", "4", "-o", runtime,
        f"https://github.com/AppImage/type2-runtime/releases/download/continuous/runtime-{arch}")
    raw = runtime.read_bytes()
    require(hashlib.sha256(raw).hexdigest() == digest, "AppImage runtime changed. Verify the new upstream SHA-256.")
    verify_elf(raw, machine)
    require(raw[8:11] == b"AI\x02", "Expected a type-2 AppImage runtime")
    app = work / "AppDir"
    (app / "usr/bin").mkdir(parents=True)
    shutil.copy2(binary, app / "usr/bin/AwALegado")
    shutil.copytree(ROOT / "licenses", app / "usr/share/doc/awalegado")
    icons = app / "usr/share/icons/hicolor/256x256/apps"
    icons.mkdir(parents=True)
    shutil.copy2(ROOT / "assets/awalegado.png", icons)
    desktop = app / "usr/share/applications/awalegado.desktop"
    desktop.parent.mkdir(parents=True)
    (app / "awalegado.png").symlink_to((icons / "awalegado.png").relative_to(app))
    (app / ".DirIcon").symlink_to("awalegado.png")
    (app / "AppRun").symlink_to("usr/bin/AwALegado")
    (app / desktop.name).symlink_to(desktop.relative_to(app))
    desktop.write_text(
        "[Desktop Entry]\nType=Application\nName=Yuntu\nName[zh]=云图\nExec=AwALegado\n"
        "Icon=awalegado\nCategories=Office;Literature;\nTerminal=false\n"
        f"X-AppImage-Version={build_version().name}\n", encoding="utf-8")
    payload = work / "root.squashfs"
    run("mksquashfs", app, payload, "-noappend", "-all-root", "-no-progress", "-comp", "gzip")
    label = "amd64" if cpu == "x64" else "aarch64"
    image = work / f"AwALegado-linux-{label}-{abi}.AppImage"
    with image.open("wb") as dest, payload.open("rb") as src:
        dest.write(raw)
        shutil.copyfileobj(src, dest)
    image.chmod(0o755)
    run(image, "--appimage-extract-and-run", "--frames", work / "appimage", "390", "844")
    return [image]


def unsigned(binary):
    run("lipo", binary, "-verify_arch", "arm64")
    # Apple linkers may attach an ad-hoc signature automatically. Strip it
    # only from the distribution copy, after any local smoke tests.
    def signed():
        return subprocess.run(["codesign", "-d", binary], capture_output=True).returncode == 0
    if signed():
        run("codesign", "--remove-signature", binary)
    require(not signed(), f"Signature remains on {binary}")


def macos_dmg(bundle, work):
    # Keep the Finder metadata tools in this build's scratch directory. No
    # AppleScript, running Finder or Automation permission is needed on CI.
    tools = work / "dmg-tools"
    run(sys.executable, "-m", "pip", "install", "--disable-pip-version-check",
        "--require-hashes", "--only-binary=:all:", "--target", tools,
        "-r", ROOT / "scripts/dmg-requirements.txt")
    sys.path.insert(0, str(tools))
    try:
        from dmgbuild import build_dmg
        from ds_store import DSStore
        from mac_alias import Alias
    finally:
        sys.path.pop(0)

    # Use the two precompressed TIFF frames as-is to avoid re-encoding the artwork.
    width, height = 660, 440
    background = ROOT / "assets/DmgBackground.tiff"
    info = subprocess.check_output(["tiffutil", "-info", background], stderr=subprocess.STDOUT, text=True)
    frames = info.split("Directory at ")[1:]
    require(len(frames) == 2, "Expected standard and Retina DMG backgrounds")
    for scale, frame in enumerate(frames, 1):
        dpi = 72 * scale
        require(f"Image Width: {width * scale} Image Length: {height * scale}" in frame
                and f"Resolution: {dpi}, {dpi}" in frame,
                f"Incorrect dimensions or DPI for the {scale}x DMG background")

    dmg = work / "AwALegado-macos-arm64.dmg"
    icon = ROOT / "assets/DmgVolume.icns"
    locations = {bundle.name: (186, 196), "Applications": (474, 196)}
    build_dmg(str(dmg), "云图 Yuntu", lookForHiDPI=False, settings={
        "format": "UDZO", "filesystem": "HFS+",
        "files": [str(bundle)], "symlinks": {"Applications": "/Applications"},
        "icon": str(icon), "background": str(background),
        "window_rect": ((240, 160), (width, height)),
        "icon_locations": locations, "icon_size": 112, "text_size": 14,
        "hide_extensions": [bundle.name],
    })
    run("hdiutil", "verify", dmg)

    # Remount the compressed image at a different path to check its Finder metadata.
    mount = work / "mounted"
    mount.mkdir()
    run("hdiutil", "attach", "-readonly", "-nobrowse", "-noautoopen", "-mountpoint", mount, dmg)
    try:
        for src in bundle.rglob("*"):
            if src.is_file():
                require(filecmp.cmp(src, mount / bundle.name / src.relative_to(bundle), shallow=False),
                        f"Unexpected app contents in DMG: {src.name}")
        require(os.readlink(mount / "Applications") == "/Applications", "Invalid Applications link")
        require(filecmp.cmp(icon, mount / ".VolumeIcon.icns", shallow=False), "Unexpected volume icon")
        with DSStore.open(str(mount / ".DS_Store"), "r") as store:
            require(all(store[name]["Iloc"] == pos for name, pos in locations.items()),
                    "Unexpected DMG icon positions")
            target = Alias.from_bytes(store["."]["icvp"]["backgroundImageAlias"]).target
            image = mount / ".background.tiff"
            require(target.cnid == image.stat().st_ino and filecmp.cmp(background, image, shallow=False),
                    "Missing or incorrect Finder background")
    finally:
        run("hdiutil", "detach", mount)
    return dmg


def verify_apple_names(resources):
    # The iOS SDK may compile .strings files into binary property lists.
    for lang, name in (("en", "Yuntu"), ("zh-Hans", "云图"), ("zh-Hant", "云图")):
        strings = resources / f"{lang}.lproj/InfoPlist.strings"
        label = subprocess.check_output(
            ["plutil", "-extract", "CFBundleDisplayName", "raw", strings], encoding="utf-8").strip()
        require(label == name, f"Unexpected application name for {lang}: {label}")


def macos(binary, work):
    bundle = work / "AwALegado.app"
    contents = bundle / "Contents"
    (contents / "MacOS").mkdir(parents=True)
    shutil.copytree(ROOT / "licenses", contents / "Resources/licenses")
    for locale in (ROOT / "assets/Apple").glob("*.lproj"):
        shutil.copytree(locale, contents / "Resources" / locale.name)
    verify_apple_names(contents / "Resources")
    version = build_version()
    info = plistlib.loads((ROOT / "Desktop/Info.plist").read_bytes())
    info["CFBundleShortVersionString"] = version.numeric
    info["CFBundleVersion"] = version.build
    (contents / "Info.plist").write_bytes(plistlib.dumps(info, sort_keys=False))
    shutil.copy2(ROOT / "assets/AwALegado.icns", contents / "Resources")
    # AwAUI's macOS application menu uses the process name. The enclosing
    # bundle stays AwALegado.app so it replaces earlier installations.
    executable = contents / "MacOS" / info["CFBundleExecutable"]
    shutil.copy2(binary, executable)
    run("plutil", "-lint", contents / "Info.plist")
    unsigned(executable)
    tar = work / "AwALegado-macos-arm64.app.tar"
    with tarfile.open(tar, "w") as archive:
        archive.add(bundle, arcname=bundle.name)
    return [macos_dmg(bundle, work), tar]


def ios(project, work):
    # Package the device bundle directly, without an Xcode archive/export or a provisioning profile.
    bundle = project.parent / "bin/Release/net10.0-ios/ios-arm64/AwALegado.app"
    payload = work / "Payload"
    staged = payload / bundle.name
    shutil.copytree(bundle, staged, symlinks=True)
    with (staged / "Info.plist").open("rb") as src:
        info = plistlib.load(src)
    version = build_version()
    require(info["CFBundleShortVersionString"] == version.numeric and info["CFBundleVersion"] == version.build,
            "Unexpected iOS display version or build number")
    require(set(info["UIDeviceFamily"]) == {1, 2} and info["CFBundleSupportedPlatforms"] == ["iPhoneOS"],
            "Expected a device app supporting iPhone and iPad")
    verify_apple_names(staged)
    unsigned(staged / info["CFBundleExecutable"])
    require(not list(staged.rglob("embedded.mobileprovision")) and not list(staged.rglob("_CodeSignature")),
            "Unexpected signing material in app")
    require(not list(staged.rglob("*.dll")), "Managed assemblies found in iOS NativeAOT output")
    ipa = work / "AwALegado-ios-arm64-unsigned.ipa"
    run("ditto", "-c", "-k", "--norsrc", "--keepParent", payload, ipa)
    with zipfile.ZipFile(ipa) as archive:
        require("Payload/AwALegado.app/Info.plist" in archive.namelist() and archive.testzip() is None, "Invalid IPA")
    return [ipa]


def android(publish, work):
    signed = list(publish.glob("*-Signed.apk"))
    require(len(signed) == 1, f"Expected one debug-signed APK, got {list(publish.glob('*.apk'))}")
    apk = work / "AwALegado-android-arm64-debug.apk"
    shutil.copy2(signed[0], apk)
    sdk = Path(os.environ.get("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"])
    signer = "apksigner.bat" if os.name == "nt" else "apksigner"
    tools = sorted((sdk / "build-tools").glob(f"*/{signer}"))
    cert = subprocess.check_output([tools[-1], "verify", "--print-certs", apk], text=True)
    require("android debug" in cert.lower(), "Expected an Android debug signing certificate")
    with zipfile.ZipFile(apk) as archive:
        libs = [n for n in archive.namelist() if n.startswith("lib/") and n.endswith(".so")]
        require({n.split("/")[1] for n in libs} == {"arm64-v8a"}, f"Unexpected Android ABI: {libs}")
        require(not any("libcoreclr" in n or "libmonosgen" in n or "libassemblies." in n for n in libs),
                "Managed runtime detected, expected Android NativeAOT")
        require(any(archive.getinfo(n).file_size > 2_000_000 for n in libs), "Missing native app library")
        for name in libs:
            with archive.open(name) as lib:
                verify_elf(lib.read(64), 183)
        print("APK native libraries:", *libs)
    return [apk]


def build(rid, work, restore_args):
    project = ROOT / {"android-arm64": "Mobile/Android/AwALegado.Android.csproj",
                      "ios-arm64": "Mobile/iOS/AwALegado.iOS.csproj"}.get(rid, "Desktop/AwALegado.csproj")
    # Resolve the Android SDK with its nested global.json. DotKt and Reader stay on net10.0.
    cwd = project.parent
    publish = work / "publish"
    properties = ["-p:Configuration=Release", *build_version().properties(rid)]
    if rid != "osx-arm64":
        properties.append(f"-p:NuGetLockFilePath=obj/{rid}.packages.lock.json")
    if rid == "android-arm64" and os.environ.get("ANDROID_NDK_HOME"):
        properties.append("-p:AndroidNdkDirectory=" + os.environ["ANDROID_NDK_HOME"])
    # The Apple SDK selects its NativeAOT runtime pack during publish.
    # A standalone restore resolves the ordinary iOS runtime instead.
    if rid == "ios-arm64":
        run("dotnet", "publish", project, "-c", "Release", "-f", "net10.0-ios", "-r", rid,
            *properties, *restore_args, cwd=cwd)
        return ios(project, work)
    restore = ROOT / "AwALegado.slnx" if rid == "osx-arm64" else project
    run("dotnet", "restore", restore, "-r", rid, *properties, *restore_args, cwd=cwd)
    if rid == "osx-arm64":
        run("dotnet", "run", "--project", "Tests", "-c", "Release", "--no-restore")
    run("dotnet", "publish", project, "-c", "Release", "-r", rid, "--no-restore", *properties, "-o", publish, cwd=cwd)
    if rid == "android-arm64":
        return android(publish, work)
    binary = publish / ("AwALegado.exe" if rid == "win-x64" else "AwALegado")
    require(binary.is_file() and not list(publish.glob("*.dll")), "Expected a standalone NativeAOT executable")
    checks = OUT / "check" / rid
    checks.mkdir(parents=True, exist_ok=True)
    if rid == "osx-arm64":
        run(binary, "--frames", checks / "app")
        run(binary, "--frames", checks / "phone", "390", "844")
        run(binary, "--frames", checks / "tablet", "768", "1024")
        return macos(binary, work)
    if rid.startswith("linux-"):
        return linux(rid, binary, work)
    verify_exe(binary)
    exe = work / "AwALegado-windows-amd64.exe"
    shutil.copy2(binary, exe)
    run(exe, "--frames", checks / "app", "390", "844")
    return [exe]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("target", choices=TARGETS)
    parser.add_argument("--locked-mode", action="store_true", help="Use the checked-in macOS NuGet lockfiles")
    args, extra = parser.parse_known_args()
    if args.locked_mode:
        require(args.target == "osx-arm64", "The checked-in lockfiles target osx-arm64")
        extra.append("--locked-mode")
    require(all(x.startswith("-p:") or x == "--locked-mode" for x in extra), "Unexpected restore arguments")
    print("Host:", platform.system(), platform.machine(), "Target:", args.target, flush=True)
    target = OUT / "packages" / args.target
    target.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=OUT) as scratch:
        for output in build(args.target, Path(scratch), extra):
            digest = hashlib.sha256(output.read_bytes()).hexdigest()
            dest = target / output.name
            output.replace(dest)
            print(f"{digest}  {dest}")


if __name__ == "__main__":
    main()
