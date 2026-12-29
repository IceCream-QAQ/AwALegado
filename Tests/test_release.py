"""Exercise the release tools with disposable repositories and local files."""
import hashlib
import os
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
import release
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
            self.assertNotIn("AwALegado-linux-amd64-musl.rpm", expected)
            for name in expected:
                (folder / name).write_bytes(name.encode())
            manifest = release.checksums(folder)
            self.assertEqual(manifest.splitlines(), [
                f"{hashlib.sha256(name.encode()).hexdigest()}  {name}" for name in sorted(expected)])
            apk = folder / "AwALegado-android-arm64-debug.apk"
            apk.write_bytes(b"")
            with self.assertRaisesRegex(ValueError, "Invalid release asset"):
                release.checksums(folder)
            apk.rename(folder / "wrong.apk")
            with self.assertRaisesRegex(ValueError, "Missing"):
                release.checksums(folder)


if __name__ == "__main__":
    unittest.main()
