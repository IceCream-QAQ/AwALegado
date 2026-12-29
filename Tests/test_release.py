"""Exercise the release tools with disposable repositories and local files."""
import hashlib
import os
from pathlib import Path
import ssl
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
import release
import sign_android
from versioning import Version, build_version, git, nearest_tag, revision_version


class HistoryTests(unittest.TestCase):
    def setUp(self):
        repo = tempfile.TemporaryDirectory()
        self.addCleanup(repo.cleanup)
        self.addCleanup(os.chdir, Path.cwd())
        os.chdir(repo.name)
        git("init", "-q", "-b", "master")
        git("config", "user.name", "Release Test")
        git("config", "user.email", "tests@example.invalid")
        git("config", "commit.gpgSign", "false")
        git("config", "tag.gpgSign", "false")
        self.commit("Initial")

    def commit(self, message):
        git("commit", "-q", "--allow-empty", "-m", message)
        return git("rev-parse", "HEAD")

    def test_first_tag_and_unrelated_branch(self):
        git("branch", "other")
        self.commit("First release")
        git("tag", "-a", "v0.6.0", "-m", "Release")
        git("switch", "-q", "other")
        self.commit("Not shipped")
        git("tag", "v1.0.0")
        git("switch", "-q", "--detach", "v0.6.0")
        version = revision_version("v0.6.0")
        self.assertEqual(version, Version("0.6.0", "2"))
        self.assertIsNone(nearest_tag(skip_head=True))
        notes = release.changelog("https://example.invalid/a/b", version)
        self.assertEqual(notes.count("/commit/"), 2)
        self.assertIn("Initial", notes)
        self.assertNotIn("Not shipped", notes)
        with self.assertRaises(ValueError):
            revision_version("v1.0.0")

    def test_previous_tag_follows_mainline_but_log_includes_merged_commits(self):
        git("tag", "-a", "v0.6.0", "-m", "Stable")
        git("switch", "-q", "-c", "topic")
        topic = self.commit("分支改动")
        git("tag", "v9.0.0")
        git("switch", "-q", "master")
        self.commit("Main change")
        git("tag", "v-not-a-release")
        git("merge", "-q", "--no-ff", "-m", "Merge topic", "topic")
        last = self.commit("准备发布")
        git("tag", "v0.7.0-beta.1")
        version = revision_version("v0.7.0-beta.1")
        self.assertEqual(version, Version("0.7.0-beta.1", "5"))
        self.assertEqual(nearest_tag(skip_head=True), "v0.6.0")
        notes = release.changelog("https://example.invalid/a/b", version)
        self.assertIn("/compare/v0.6.0...v0.7.0-beta.1", notes)
        self.assertNotIn("Initial", notes)
        self.assertEqual(notes.count("/commit/"), 4)
        self.assertIn("/commit/" + topic, notes)
        self.assertIn("/commit/" + last, notes)
        self.assertIn("Merge topic", notes)
        self.commit("Next build")
        self.assertEqual(revision_version(), Version("0.7.0-beta.1", "6"))
        self.assertEqual(nearest_tag(skip_head=True), "v0.7.0-beta.1")

    def test_bad_tags_and_incomplete_history(self):
        for tag in ("v1", "v1.0", "v01.2.3", "v1.2.3-rc", "v1.2.3-rc.1/other", "1.0.0"):
            with self.subTest(tag=tag), self.assertRaises(ValueError):
                revision_version(tag)
        Path(".git/shallow").write_text(git("rev-parse", "HEAD") + "\n")
        with self.assertRaisesRegex(ValueError, "Full history"):
            revision_version()


class SigningTests(unittest.TestCase):
    def test_only_the_expected_release_certificate_is_accepted(self):
        self.assertEqual(sign_android.fingerprint(":".join(["AB"] * 32)), "ab" * 32)
        cert = ssl.DER_cert_to_PEM_cert(b"fixture certificate")
        expected = hashlib.sha256(b"fixture certificate").hexdigest()
        for prefix in ("Signer #1", "V3.0 Signer:"):
            report = ("Verified using v2 scheme (APK Signature Scheme v2): true\n"
                      "Number of signers: 1\n"
                      f"{prefix} certificate DN: CN=AwALegado\n"
                      f"{prefix} certificate SHA-256 digest: {expected}\n{cert}")
            sign_android.check_signer(report, expected)
            for invalid in (report.replace("true", "false"), report.replace("AwALegado", "Android Debug"),
                            report.replace(cert, ssl.DER_cert_to_PEM_cert(b"wrong certificate")),
                            report.replace("signers: 1", "signers: 2"), report.replace(cert, ""), report + cert):
                with self.subTest(report=invalid), self.assertRaises(ValueError):
                    sign_android.check_signer(invalid, expected)

    def test_apk_matches_the_build(self):
        version = Version("0.7.0-rc.1", "29")
        manifest = "package: name='io.github.icecream_qaq.awalegado' versionCode='29' versionName='0.7.0-rc.1'"
        sign_android.check_manifest(manifest, version)
        for invalid in (manifest.replace("29", "28"), manifest.replace("0.7.0-rc.1", "0.7.0"),
                        manifest.replace("awalegado", "different"), manifest + "\napplication-debuggable"):
            with self.subTest(manifest=invalid), self.assertRaises(ValueError):
                sign_android.check_manifest(invalid, version)

    def test_missing_signing_settings_stop_before_running_tools(self):
        settings = dict(ANDROID_KEYSTORE_BASE64="YWJj", ANDROID_KEYSTORE_PASSWORD="fixture",
                        ANDROID_CERT_SHA256="ab" * 32)
        for missing in settings:
            env = {name: value for name, value in settings.items() if name != missing}
            with self.subTest(missing=missing), patch.dict(os.environ, env, clear=True):
                with self.assertRaisesRegex(ValueError, missing):
                    sign_android.sign(Path("input"), Path("output"), Version("0.6.0", "28"))


class PackageTests(unittest.TestCase):
    def test_platform_versions(self):
        with patch.dict(os.environ, AWALEGADO_VERSION="0.7.0-rc.2", AWALEGADO_BUILD="103"):
            version = build_version()
        self.assertEqual(version.linux, "0.7.0~rc.2")
        self.assertEqual(Version("0.7.0", "104").linux, "0.7.0")
        for rid in ("ios-arm64", "osx-arm64"):
            self.assertIn("-p:ApplicationDisplayVersion=0.7.0", version.properties(rid))
            self.assertIn("-p:ApplicationVersion=103", version.properties(rid))
        self.assertIn("-p:FileVersion=0.7.0.103", version.properties("win-x64"))
        self.assertIn("-p:ApplicationDisplayVersion=0.7.0-rc.2", version.properties("android-arm64"))
        self.assertIn("-p:Version=0.7.0-rc.2", version.properties("linux-musl-x64"))

    def test_only_complete_package_set_can_ship(self):
        with tempfile.TemporaryDirectory() as directory:
            folder = Path(directory)
            expected = release.expected_files()
            self.assertEqual(len(expected), 21)
            self.assertNotIn("AwALegado-android-arm64-debug.apk", expected)
            self.assertIn("AwALegado-android-arm64-release.apk", expected)
            self.assertNotIn("AwALegado-linux-amd64-musl.rpm", expected)
            for name in expected:
                (folder / name).write_bytes(name.encode())
            apk = folder / "AwALegado-android-arm64-release.apk"
            signed_hash = hashlib.sha256(apk.read_bytes()).hexdigest()
            manifest = release.checksums(folder, signed_hash)
            self.assertEqual(manifest.splitlines(), [
                f"{hashlib.sha256(name.encode()).hexdigest()}  {name}" for name in sorted(expected)])
            with self.assertRaisesRegex(ValueError, "signing job"):
                release.checksums(folder, "0" * 64)
            apk.write_bytes(b"")
            with self.assertRaisesRegex(ValueError, "Invalid release asset"):
                release.checksums(folder, signed_hash)
            apk.rename(folder / "AwALegado-android-arm64-debug.apk")
            with self.assertRaisesRegex(ValueError, "Missing"):
                release.checksums(folder, signed_hash)


if __name__ == "__main__":
    unittest.main()
