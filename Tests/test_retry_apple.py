"""Replay hosted runner scheduling failures without contacting GitHub."""
from pathlib import Path
import sys
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
import retry_apple


class AppleRetryTests(unittest.TestCase):
    def setUp(self):
        self.run = dict(id=40, head_sha="a" * 40, head_branch="master", event="push",
                        path=".github/workflows/native.yml", head_repository={"id": 7},
                        run_attempt=1, status="completed", conclusion="failure")
        self.job = dict(id=81, run_id=40, run_attempt=1, head_sha=self.run["head_sha"],
                        name="osx-arm64 + ios-arm64", labels=["macos-15"], runner_id=0,
                        runner_name="", steps=[], status="completed", conclusion="cancelled",
                        check_run_url="https://api.github.com/repos/example/app/check-runs/91")
        self.notes = [
            {"annotation_level": "failure", "message":
                "The job was not acquired by Runner of type hosted even after multiple attempts"},
            {"annotation_level": "notice", "message":
                "Due to capacity constraints, jobs targeting macOS arm64 runners may experience longer queue times."},
        ]
        self.jobs = [self.job, {"name": "linux", "conclusion": "success"},
                     {"name": "release", "conclusion": "skipped"}]
        self.tip = dict(type="commit", sha=self.run["head_sha"])
        self.current = self.run.copy()
        self.calls = []
        self.posts = []

    def get(self, path):
        self.calls.append(path)
        root = "repos/example/app/"
        run = root + "actions/runs/40"
        return {
            run: self.current,
            f"{run}/attempts/{self.run['run_attempt']}/jobs?per_page=100":
                {"total_count": len(self.jobs), "jobs": self.jobs},
            root + "check-runs/91/annotations?per_page=100": self.notes,
            root + "git/ref/heads/master": {"object": self.tip},
            root + "git/ref/tags/v0.8.0": {"object": {"type": "tag", "sha": "b" * 40}},
            root + "git/tags/" + "b" * 40: {"object": self.tip}
        }[path]

    def check_retry(self, expected=False):
        self.posts.clear()
        retry_apple.retry(self.run, "example/app", 7, self.get, self.posts.append)
        self.assertEqual(self.posts, ["repos/example/app/actions/jobs/81/rerun"] if expected else [])

    def test_only_target_job_and_current_attempt(self):
        for n in range(1, 7):
            self.job["run_attempt"] = self.run["run_attempt"] = self.current["run_attempt"] = n
            with self.subTest(attempt=n):
                self.check_retry(n <= 4)

    def test_annotated_tag_and_moved_ref(self):
        self.run["head_branch"] = "v0.8.0"
        self.check_retry(True)
        self.assertIn("repos/example/app/git/tags/" + "b" * 40, self.calls)
        self.tip["sha"] = "c" * 40
        self.check_retry()
        self.run["head_branch"] = "master"
        self.check_retry()

    def test_user_cancellation_and_untrusted_runs(self):
        for field, value in (("conclusion", "cancelled"), ("conclusion", "success"),
                             ("head_repository", {"id": 2}), ("event", "pull_request"),
                             ("path", ".github/workflows/unrelated.yml"), ("head_branch", "other"),
                             ("status", "in_progress")):
            with self.subTest(field=field, value=value), patch.dict(self.run, {field: value}):
                self.check_retry()
        self.assertFalse(self.calls)

    def test_no_retry_for_compilation_or_other_failures(self):
        for field, value in (("steps", ["Set up job"]), ("runner_id", 123), ("runner_name", "runner"),
                             ("conclusion", "failure"), ("conclusion", "skipped"),
                             ("name", "win-x64"), ("labels", ["self-hosted"]),
                             ("run_attempt", 2), ("head_sha", "c" * 40), ("run_id", 42)):
            with self.subTest(field=field, value=value), patch.dict(self.job, {field: value}):
                self.check_retry()
        self.jobs[1]["conclusion"] = "failure"
        self.check_retry()

    def test_notice_alone_or_other_cancellation_is_not_enough(self):
        self.notes[0]["message"] = "The operation was canceled."
        self.check_retry()
        self.notes.pop(0)
        self.check_retry()
        self.notes.clear()
        self.check_retry()

    def test_do_not_repeat_a_manual_or_stale_rerun(self):
        for field, value in (("status", "queued"), ("status", "in_progress"),
                             ("run_attempt", 2), ("conclusion", "success")):
            with self.subTest(field=field, value=value), patch.dict(self.current, {field: value}):
                self.check_retry()

    def test_dry_run_by_default(self):
        self.assertIn("Dry run", retry_apple.retry(self.run, "example/app", 7, self.get))


if __name__ == "__main__":
    unittest.main()
