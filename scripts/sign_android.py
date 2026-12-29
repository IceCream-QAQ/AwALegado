"""Sign an already tested Android Release build in a separate signing job."""
import argparse
import base64
import binascii
import hashlib
import os
from pathlib import Path
import re
import ssl
import subprocess
import tempfile

from versioning import build_version

DEBUG_APK = "AwALegado-android-arm64-debug.apk"
RELEASE_APK = "AwALegado-android-arm64-release.apk"
APP_ID = "io.github.icecream_qaq.awalegado"


def fingerprint(value):
    digest = value.strip().replace(":", "").lower()
    if not re.fullmatch(r"[0-9a-f]{64}", digest):
        raise ValueError("Expected the signing certificate SHA-256 in ANDROID_CERT_SHA256")
    return digest


def build_tools():
    sdk = os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT")
    if not sdk:
        raise ValueError("Set ANDROID_HOME to the Android SDK")
    versions = [p for p in (Path(sdk) / "build-tools").iterdir()
                if re.fullmatch(r"\d+\.\d+\.\d+", p.name) and int(p.name.split(".")[0]) >= 35]
    if not versions:
        raise ValueError("Android SDK Build Tools 35 or newer required")
    return max(versions, key=lambda p: tuple(map(int, p.name.split("."))))


def check_manifest(badging, version):
    package = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging, re.M)
    if not package or package.groups() != (APP_ID, version.build, version.name):
        raise ValueError("Unexpected Android package ID, versionCode or versionName")
    if "application-debuggable" in badging:
        raise ValueError("Refusing a debuggable APK")


def check_signer(report, expected):
    # Build Tools 37 changed "Signer #1" to "V3.0 Signer:". Pin the actual
    # verified certificate instead of parsing a version-specific digest label.
    certificates = re.findall(r"^-----BEGIN CERTIFICATE-----\n.*?^-----END CERTIFICATE-----$", report, re.M | re.S)
    if len(certificates) != 1 or "Number of signers: 1" not in report.splitlines():
        raise ValueError("Expected a single Android signer and certificate")
    der = ssl.PEM_cert_to_DER_cert(certificates[0])
    if "android debug" in report.lower() or hashlib.sha256(der).hexdigest() != expected:
        raise ValueError("Unexpected Android signing certificate")
    if not re.search(r"^Verified using v2 scheme .*: true$", report, re.M):
        raise ValueError("Missing APK v2 signature for Android 7")


def sign(source, destination, version):
    # Do not pass the keystore or its password to the inspection tools.
    encoded = os.environ.pop("ANDROID_KEYSTORE_BASE64", "")
    password = os.environ.pop("ANDROID_KEYSTORE_PASSWORD", "")
    if not encoded or not password:
        raise ValueError("Configure ANDROID_KEYSTORE_BASE64 and ANDROID_KEYSTORE_PASSWORD in android-release")
    expected = fingerprint(os.getenv("ANDROID_CERT_SHA256", ""))
    try:
        store = base64.b64decode(encoded.strip(), validate=True)
    except (ValueError, binascii.Error):
        raise ValueError("Invalid ANDROID_KEYSTORE_BASE64") from None
    tools = build_tools()
    signer = tools / "apksigner"
    if source.is_symlink() or not source.is_file() or destination.exists():
        raise ValueError("Expected a regular input APK and a new output path")
    check_manifest(subprocess.check_output([tools / "aapt2", "dump", "badging", source], text=True), version)
    subprocess.run([signer, "verify", source], check=True)

    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=destination.parent) as directory:
        key = Path(directory) / "signing.p12"
        apk = Path(directory) / RELEASE_APK
        key.touch(mode=0o600, exist_ok=False)
        key.write_bytes(store)
        # apksigner replaces prior signatures. The PKCS#12 contains one key
        # with the same password as its store. Never put passwords in argv.
        subprocess.run([signer, "sign", "--ks", key, "--ks-type", "PKCS12",
                        "--ks-pass", "env:ANDROID_KEYSTORE_PASSWORD",
                        "--key-pass", "env:ANDROID_KEYSTORE_PASSWORD",
                        "--v2-signing-enabled", "true", "--v3-signing-enabled", "true",
                        "--v4-signing-enabled", "false", "--out", apk, source],
                       env={**os.environ, "ANDROID_KEYSTORE_PASSWORD": password},
                       stdin=subprocess.DEVNULL, check=True)
        key.unlink()
        report = subprocess.check_output([signer, "verify", "--verbose", "--print-certs", "--print-certs-pem", apk],
                                         text=True)
        check_signer(report, expected)
        subprocess.run([tools / "zipalign", "-c", "-P", "16", "4", apk], check=True)
        apk.replace(destination)
    return expected


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input_dir", type=Path)
    parser.add_argument("output_dir", type=Path)
    args = parser.parse_args()
    apk = args.output_dir / RELEASE_APK
    cert = sign(args.input_dir / DEBUG_APK, apk, build_version())
    print(f"Verified {apk.name} signed by SHA-256 {cert}")
    if os.getenv("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as outputs:
            print(f"certificate={cert}", file=outputs)
            print(f"apk_sha256={hashlib.sha256(apk.read_bytes()).hexdigest()}", file=outputs)


if __name__ == "__main__":
    main()
