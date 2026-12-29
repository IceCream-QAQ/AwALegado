"""Retry a hosted Apple runner allocation failure after the parent run settles."""
import argparse
import json
import os
from pathlib import Path
import subprocess

from versioning import TAG

APPLE_JOB = "osx-arm64 + ios-arm64"
MAX_ATTEMPTS = 5  # Initial attempt plus up to four retries, including manual reruns.
NOT_ACQUIRED = "the job was not acquired by runner of type hosted"


def api(path):
    return json.loads(subprocess.check_output(["gh", "api", path], timeout=30))


def rerun(path):
    subprocess.run(["gh", "api", "--method", "POST", "--silent", path], check=True, timeout=30)


def retry(run, repo, repo_id, get=api, submit=None):
    """Return a log message. No POST unless an explicit submit callback is supplied."""
    if (run["path"] != ".github/workflows/native.yml" or run["event"] not in ("push", "workflow_dispatch")
            or (run.get("head_repository") or {}).get("id") != repo_id
            or run["status"] != "completed" or run["conclusion"] != "failure"):
        return "Skip: not a failed native build in this repository."
    branch = run["head_branch"]
    if branch == "master":
        ref = "heads/master"
    elif branch and TAG.fullmatch(branch):
        ref = f"tags/{branch}"
    else:
        return "Skip: unrelated ref."

    run_id = int(run["id"])
    attempt = int(run["run_attempt"])
    if not 1 <= attempt < MAX_ATTEMPTS:
        return f"Skip: reached the limit of {MAX_ATTEMPTS} attempts."

    root = f"repos/{repo}"
    path = f"{root}/actions/runs/{run_id}"
    listing = get(f"{path}/attempts/{attempt}/jobs?per_page=100")
    jobs = listing["jobs"]
    if len(jobs) != listing["total_count"]:
        return "Skip: incomplete job list."
    failures = [job for job in jobs if job["conclusion"] not in ("success", "skipped")]
    if len(failures) != 1 or failures[0]["name"] != APPLE_JOB:
        return "Skip: Apple is not the only unsuccessful job."
    job = failures[0]
    if (job["run_id"] != run_id or job["run_attempt"] != attempt or job["head_sha"] != run["head_sha"]
            or job["status"] != "completed" or job["conclusion"] not in ("cancelled", "timed_out")
            or job["labels"] != ["macos-15"] or job["runner_id"] or job["runner_name"] or job["steps"] != []):
        return "Skip: job ran, was cancelled for another reason, or belongs to another attempt."

    # A capacity notice is also present on successful jobs. Require the specific
    # scheduler error from the job's check run, never a substring of build logs.
    check_id = int(job["check_run_url"].rsplit("/", 1)[-1])
    notes = get(f"{root}/check-runs/{check_id}/annotations?per_page=100")
    if not any(note["annotation_level"] == "failure" and NOT_ACQUIRED in note["message"].lower()
               for note in notes):
        return "Skip: no confirmed hosted runner allocation failure."

    # Never revive a superseded build or race an already started manual rerun.
    target = get(f"{root}/git/ref/{ref}")["object"]
    if target["type"] == "tag":
        # An annotated tag has its own SHA, distinct from the tagged commit.
        target = get(f"{root}/git/tags/{target['sha']}")["object"]
    if target["type"] != "commit" or target["sha"] != run["head_sha"]:
        return "Skip: ref has moved."
    latest = get(path)
    if (latest["status"] != "completed" or latest["conclusion"] != "failure"
            or latest["run_attempt"] != attempt or latest["head_sha"] != run["head_sha"]):
        return "Skip: the workflow has already changed state."

    job_id = int(job["id"])
    if submit is None:
        return f"Dry run: would retry Apple job {job_id}."
    submit(f"{root}/actions/jobs/{job_id}/rerun")
    return f"Requested Apple job {job_id} again for run {run_id}, attempt {attempt + 1}/{MAX_ATTEMPTS}."


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true", help="Submit a rerun to GitHub Actions")
    args = parser.parse_args()
    event = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text())
    print(retry(event["workflow_run"], os.environ["GITHUB_REPOSITORY"], int(os.environ["GITHUB_REPOSITORY_ID"]),
                submit=rerun if args.apply else None))
