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
import reuse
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

    def test_planned_master_version_and_annotated_promotion(self):
        commit = git("rev-parse", "HEAD")
        git("tag", "-a", "v1.0.0-rc.2", "-m", "Candidate")
        self.assertNotEqual(git("rev-parse", "v1.0.0-rc.2"), commit)
        self.assertEqual(revision_version(planned=Version("0.9.9", "9")), Version("1.0.0-rc.2", "1"))
        self.assertEqual(revision_version(planned=Version("1.0.0-rc.10", "9")), Version("1.0.0-rc.10", "1"))
        self.assertEqual(revision_version(planned=Version("1.0.0", "9")), Version("1.0.0", "1"))
        git("tag", "v1.0.0")
        version = revision_version("v1.0.0", planned=Version("1.1.0", "9"))
        self.assertEqual(version, Version("1.0.0", "1"))
        notes = release.changelog("https://example.invalid/test", version, "0.9.9")
        self.assertEqual(notes.splitlines()[0], f"<!-- awalegado build=1 commit={commit} -->")
        self.assertIn("版本 1.0.0 · 构建号 1", notes)
        self.assertIn("0.9.9", notes)

    def test_release_uses_peeled_commit_and_only_distributable_packages(self):
        sha = git("rev-parse", "HEAD")
        git("tag", "-a", "v1.0.0", "-m", "Stable")
        packages = Path("packages")
        packages.mkdir()
        for name in release.expected_files():
            (packages / name).write_bytes(name.encode())
        digest = hashlib.sha256((packages / sign_android.RELEASE_APK).read_bytes()).hexdigest()
        with patch.object(sys, "argv", ["release.py", "packages", "notes.md"]), \
                patch.dict(os.environ, GITHUB_REF_NAME="v1.0.0", GITHUB_SERVER_URL="https://github.com",
                           GITHUB_REPOSITORY="owner/repo", AWALEGADO_VERSION="1.0.0", AWALEGADO_BUILD="1",
                           AWALEGADO_COMMIT=sha, AWALEGADO_PACKAGE_VERSION="0.9.9",
                           ANDROID_CERT_SHA256="ab" * 32, ANDROID_APK_SHA256=digest):
            with patch.dict(os.environ, AWALEGADO_COMMIT=git("rev-parse", "v1.0.0")), self.assertRaisesRegex(ValueError, "commit"):
                release.main()
            release.main()
        notes = Path("notes.md").read_text()
        self.assertTrue(notes.startswith(f"<!-- awalegado build=1 commit={sha} -->\n"))
        self.assertIn("0.9.9", notes)
        published = {line.split("  ", 1)[1] for line in (packages / "SHA256SUMS").read_text().splitlines()}
        self.assertEqual(published, release.expected_files())
        self.assertNotIn(sign_android.DEBUG_APK, published)


class ReuseTests(unittest.TestCase):
    commit = "a" * 40
    repo_id = 123

    def setUp(self):
        self.run = dict(id=42, event="push", head_branch="master", head_sha=self.commit,
                        status="completed", conclusion="success", path=".github/workflows/native.yml",
                        repository={"id": self.repo_id}, head_repository={"id": self.repo_id})
        origin = dict(id=42, head_sha=self.commit, head_branch="master",
                      repository_id=self.repo_id, head_repository_id=self.repo_id)
        names = sorted(release.expected_files() - {sign_android.RELEASE_APK})
        marker, data = reuse.receipt(self.commit, Version("0.7.0-rc.1", "49"), 42)
        self.files = []
        for i, name in enumerate([sign_android.DEBUG_APK, *names, marker], 1):
            contents = data if name == marker else name.encode()
            self.files.append(dict(name=name, id=i, workflow_run=origin.copy(), size_in_bytes=len(contents),
                                   expired=False, expires_at="2099-01-01T00:00:00Z",
                                   digest="sha256:" + hashlib.sha256(contents).hexdigest()))

    def lookup(self, build="49"):
        def get(path):
            if "/workflows/" in path:
                self.assertIn("head_sha=" + self.commit, path)
                self.assertIn("branch=master", path)
                self.assertIn("event=push", path)
                return {"workflow_runs": [self.run]}
            self.assertIn("/runs/42/artifacts?", path)
            return {"total_count": len(self.files), "artifacts": self.files}
        return reuse.find_build("owner/repo", self.repo_id, self.commit, build, get)

    def test_reuse_by_commit_and_build_not_release_name(self):
        result = self.lookup()
        self.assertEqual(result["source_run"], "42")
        self.assertEqual(result["apk_id"], "1")
        self.assertEqual(result["package_ids"].split(","), [str(i) for i in range(2, 22)])
        self.assertEqual(result["package_version"], "0.7.0-rc.1")
        self.assertIsNone(self.lookup("50"))

    def test_wrong_repository_workflow_commit_or_event(self):
        for key, bad in [("event", "pull_request"), ("event", "workflow_dispatch"), ("head_branch", "other"),
                         ("head_sha", "b" * 40), ("status", "in_progress"), ("conclusion", "failure"),
                         ("head_repository", {"id": 555}), ("repository", {"id": 555}),
                         ("path", ".github/workflows/other.yml")]:
            with self.subTest(key=key), patch.dict(self.run, {key: bad}):
                self.assertIsNone(self.lookup())

    def test_incomplete_expired_or_mixed_artifacts(self):
        for key, bad in [("name", sign_android.RELEASE_APK), ("name", self.files[1]["name"]),
                         ("expired", True), ("expires_at", "2020-01-01T00:00:00Z"), ("size_in_bytes", 0),
                         ("id", 2), ("digest", "unverified")]:
            with self.subTest(key=key), patch.dict(self.files[0], {key: bad}):
                self.assertIsNone(self.lookup())
        for key, bad in [("head_sha", "b" * 40), ("id", 43), ("head_repository_id", 999)]:
            with self.subTest(key=key), patch.dict(self.files[0]["workflow_run"], {key: bad}):
                self.assertIsNone(self.lookup())
        with patch.dict(self.files[-1], {"digest": "sha256:" + "0" * 64}):
            self.assertIsNone(self.lookup())
        for i in (0, 12, -1):
            with self.subTest(missing=i), patch.object(self, "files", self.files.copy()):
                self.files.pop(i)
                self.assertIsNone(self.lookup())

    def test_lookup_error_rebuilds_instead_of_blocking_the_tag(self):
        with tempfile.TemporaryDirectory() as tmp:
            output = Path(tmp) / "outputs"
            with patch.dict(os.environ, GITHUB_REF="refs/tags/v1.0.0", GITHUB_REPOSITORY="owner/repo",
                            GITHUB_REPOSITORY_ID="123", GITHUB_OUTPUT=str(output),
                            AWALEGADO_VERSION="1.0.0", AWALEGADO_BUILD="49"), \
                    patch.object(reuse, "git", return_value=self.commit), \
                    patch.object(reuse, "find_build", side_effect=OSError), patch("builtins.print"):
                reuse.main()
            self.assertFalse(output.exists())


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
