"""Check raw workflow artifacts and prepare a GitHub release without publishing it."""
import argparse
import hashlib
import os
from pathlib import Path

from sign_android import RELEASE_APK, fingerprint
from versioning import Version, build_version, git, nearest_tag, revision_version


def expected_files():
    files = {"AwALegado-windows-amd64.exe", "AwALegado-macos-arm64.dmg",
             "AwALegado-macos-arm64.app.tar", RELEASE_APK,
             "AwALegado-ios-arm64-unsigned.ipa"}
    for arch in ("amd64", "aarch64"):
        stem = f"AwALegado-linux-{arch}"
        files.add(f"{stem}-musl.AppImage")
        files.add(f"{stem}-glibc228.deb")
        for abi in ("glibc228", "glibc234", "glibc239"):
            files.update(f"{stem}-{abi}.{ext}" for ext in ("AppImage", "rpm"))
    return files


def checksums(folder, signed_apk_sha256):
    expected = expected_files()
    actual = {path.name for path in folder.iterdir()}
    if actual != expected:
        raise ValueError(f"Missing: {sorted(expected - actual)}, unexpected: {sorted(actual - expected)}")
    rows = []
    for name in sorted(expected):
        path = folder / name
        if path.is_symlink() or not path.is_file() or path.stat().st_size == 0:
            raise ValueError(f"Invalid release asset: {name}")
        digest = hashlib.sha256(path.read_bytes()).hexdigest()
        if name == RELEASE_APK and digest != signed_apk_sha256:
            raise ValueError("APK differs from the verified Android signing job output")
        rows.append(f"{digest}  {name}\n")
    return "".join(rows)


def changelog(repo_url, version, package_version=None):
    previous = nearest_tag(skip_head=True)
    revision = f"refs/tags/{previous}..HEAD" if previous else "HEAD"
    # Include side-branch commits and merge commits in the actual list.
    commits = git("log", "--reverse", "--topo-order", "--format=%H%x09%h%x09%s", revision).split("\n")
    commit = git("rev-parse", "HEAD^{commit}")
    # Stable, machine-readable identity in the ordinary REST release body.
    lines = [f"<!-- awalegado build={version.build} commit={commit} -->",
             f"版本 {version.name} · 构建号 {version.build} · 共 {len(commits)} 个提交"]
    if package_version and package_version != version.name:
        embedded = Version(package_version, version.build)
        lines.append(f"\n此发布沿用同一提交的构建产物，包内版本名为 `{embedded.name}`。")
    lines.append("")
    if previous:
        lines.append(f"[与 {previous} 比较]({repo_url}/compare/{previous}...v{version.name})")
    else:
        lines.append("首次发布，包含从仓库创建至本次标签的全部提交。")
    lines += ["", "## 更新日志", ""]
    for commit in commits:
        sha, short, title = commit.split("\t", 2)
        # Keep arbitrary subjects (including Markdown and mentions) literal.
        fence = "`"
        while fence in title:
            fence += "`"
        lines.append(f"- [{short}]({repo_url}/commit/{sha}) {fence} {title or '（无标题）'} {fence}")
    return "\n".join(lines) + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("assets", type=Path)
    parser.add_argument("notes", type=Path)
    args = parser.parse_args()
    version = revision_version(os.environ["GITHUB_REF_NAME"])
    if version != build_version():
        raise ValueError("Release tag or commit count differs from the build jobs")
    if os.environ["AWALEGADO_COMMIT"] != git("rev-parse", "HEAD^{commit}"):
        raise ValueError("Release commit differs from the build jobs")
    repo_url = f"{os.environ['GITHUB_SERVER_URL']}/{os.environ['GITHUB_REPOSITORY']}"
    notes = changelog(repo_url, version, os.getenv("AWALEGADO_PACKAGE_VERSION"))
    cert = fingerprint(os.environ.get("ANDROID_CERT_SHA256", ""))
    notes += f"\n## Android\n\nAPK 签名证书 SHA-256 为 `{cert}`。\n"
    manifest = checksums(args.assets, os.environ.get("ANDROID_APK_SHA256", ""))
    args.notes.write_text(notes, encoding="utf-8")
    (args.assets / "SHA256SUMS").write_text(manifest, encoding="utf-8")
    print(f"Verified {len(expected_files())} packages for v{version.name} (build {version.build})")


if __name__ == "__main__":
    main()
