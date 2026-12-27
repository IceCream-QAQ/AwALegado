"""Package the usr tree extracted from the tested AppImage without relinking it."""
import filecmp
import hashlib
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]
FLOORS = {"8": "2.28", "9": "2.34", "10": "2.39"}


def require(ok, message):
    if not ok:
        raise SystemExit(message)


def command(*args):
    return subprocess.check_output(args, text=True).strip()


def check_tree(usr, installed):
    for src in usr.rglob("*"):
        if src.is_file():
            dst = installed / src.relative_to(usr)
            require(filecmp.cmp(src, dst, shallow=False), f"Payload mismatch: {dst}")


def rpm(usr, dest, temp, arch, el, version, release):
    require(command("rpm", "--eval", "%{_arch}") == arch, "Wrong RPM build architecture")
    macros = {"_topdir": temp, "app_usr": usr, "app_version": version, "app_release": release,
              "el_major": el, "glibc_floor": FLOORS[el]}
    args = [arg for key, value in macros.items() for arg in ("--define", f"{key} {value}")]
    subprocess.run(["rpmbuild", "-bb", *args, ROOT / "scripts/awalegado.spec"], check=True)
    package, = (temp / "RPMS").rglob("*.rpm")
    shutil.copyfile(package, dest)
    nevra = command("rpm", "-qp", "--qf", "%{NAME}-%{VERSION}-%{RELEASE}.%{ARCH}", dest)
    require(nevra == f"awalegado-{version}-{release}.el{el}.{arch}", f"Wrong RPM metadata: {nevra}")


def deb(usr, dest, temp, arch, el, version, release):
    require(el == "8" and arch in ("amd64", "arm64"), "DEB requires an EL8 payload")
    require(command("dpkg", "--print-architecture") == arch, "Wrong Debian build architecture")
    root = temp / "deb"
    shutil.copytree(usr, root / "usr")
    control = root / "DEBIAN"
    control.mkdir()
    (control / "control").write_text(
        f"Package: awalegado\nVersion: {version}-{release}\nArchitecture: {arch}\n"
        "Section: utils\nPriority: optional\n"
        "Maintainer: IceCream-QAQ <IceCream-QAQ@users.noreply.github.com>\n"
        "Homepage: https://github.com/IceCream-QAQ/AwALegado\n"
        f"Depends: libc6 (>= {FLOORS[el]}), ca-certificates, openssl, icu-devtools, libfontconfig1, libx11-6\n"
        "Recommends: fonts-noto-cjk, libsecret-1-0\n"
        "Suggests: libwebkit2gtk-4.1-0 | libwebkit2gtk-4.0-37\n"
        "Description: Native desktop reader for Legado Web\n", encoding="utf-8")
    subprocess.run(["dpkg-deb", "--root-owner-group", "-Zxz", "--build", root, dest], check=True)
    for field, expected in (("Package", "awalegado"), ("Version", f"{version}-{release}"), ("Architecture", arch)):
        require(command("dpkg-deb", "-f", dest, field) == expected, f"Wrong DEB {field}")
    subprocess.run(["dpkg-deb", "-x", dest, temp / "check"], check=True)
    check_tree(usr, temp / "check/usr")


def main():
    kind, arch, el, filename, *paths = sys.argv[1:]
    usr = Path(paths[0] if paths else "squashfs-root/usr").resolve()
    require((usr / "bin/AwALegado").is_file(), "Missing reader executable")
    dest = Path(filename).resolve()
    props = ElementTree.parse(ROOT / "Directory.Build.props")
    version = props.findtext(".//Version")
    release = props.findtext(".//ApplicationVersion")
    with tempfile.TemporaryDirectory() as folder:
        pack = {"rpm": rpm, "deb": deb}[kind]
        pack(usr, dest, Path(folder), arch, el, version, release)
    print(f"{hashlib.sha256(dest.read_bytes()).hexdigest()}  {dest}")


if __name__ == "__main__":
    main()
