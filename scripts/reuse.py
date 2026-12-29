"""Identify a complete successful master build before allocating package runners."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
from datetime import datetime, timezone

from release import expected_files
from sign_android import DEBUG_APK, RELEASE_APK
from versioning import Version, build_version, git


def receipt(commit, version, run_id):
    # archive:false uploads exactly these bytes. The tag can verify the receipt
    # against the artifact digest without downloading any packages or metadata.
    name = f"AwALegado-build-v{version.name}.json"
    data = {"schema": 1, "commit": commit, "build": int(version.build),
            "version": version.name, "run_id": run_id}
    return name, (json.dumps(data, sort_keys=True) + "\n").encode()


def api(path):
    response = subprocess.run(["gh", "api", path], capture_output=True, check=True, timeout=20)
    return json.loads(response.stdout)


def packages(run_id, commit, build, repo_id, listing):
    """Return only immutable artifact IDs, never mix files from different runs."""
    artifacts = listing["artifacts"]
    expected = (expected_files() - {RELEASE_APK}) | {DEBUG_APK}
    if listing["total_count"] != len(artifacts) or len(artifacts) != len(expected) + 1:
        return None
    now = datetime.now(timezone.utc)
    files = {}
    for item in artifacts:
        origin = item["workflow_run"]
        if (origin["id"] != run_id or origin["head_sha"] != commit or origin["head_branch"] != "master"
                or origin["head_repository_id"] != repo_id or origin["repository_id"] != repo_id):
            return None
        if (item["expired"] is not False or datetime.fromisoformat(item["expires_at"].replace("Z", "+00:00")) <= now
                or item["size_in_bytes"] <= 0 or not re.fullmatch(r"sha256:[0-9a-f]{64}", item["digest"])
                or type(item["id"]) is not int or item["id"] <= 0 or item["name"] in files):
            return None
        files[item["name"]] = item
    if len({item["id"] for item in artifacts}) != len(files) or not expected.issubset(files):
        return None

    marker, = files.keys() - expected
    if not marker.startswith("AwALegado-build-v") or not marker.endswith(".json"):
        return None
    # The package version is needed by aapt2. Promotion may change the display
    # tag, but the peeled commit and the build counter must be identical.
    embedded = Version(marker.removeprefix("AwALegado-build-v").removesuffix(".json"), build)
    _, data = receipt(commit, embedded, run_id)
    if files[marker]["digest"] != "sha256:" + hashlib.sha256(data).hexdigest():
        return None
    return {"source_run": str(run_id), "package_version": embedded.name,
            "apk_id": str(files[DEBUG_APK]["id"]),
            "package_ids": ",".join(str(files[name]["id"]) for name in sorted(expected - {DEBUG_APK}))}


def find_build(repo, repo_id, commit, build, get=api):
    base = f"repos/{repo}/actions"
    runs = get(f"{base}/workflows/native.yml/runs?event=push&branch=master&status=success&head_sha={commit}&per_page=10")
    for run in runs["workflow_runs"]:
        if (run["event"] != "push" or run["head_branch"] != "master" or run["head_sha"] != commit
                or run["status"] != "completed" or run["conclusion"] != "success"
                or run["repository"]["id"] != repo_id or run["head_repository"]["id"] != repo_id
                or run["path"] != ".github/workflows/native.yml"):
            continue
        run_id = run["id"]
        if type(run_id) is not int or run_id <= 0:
            continue
        listing = get(f"{base}/runs/{run_id}/artifacts?per_page=100")
        match = packages(run_id, commit, build, repo_id, listing)
        if match:
            return match
    return None


def main():
    commit = git("rev-parse", "HEAD^{commit}")
    version = build_version()
    if os.environ["GITHUB_REF"] == "refs/heads/master":
        name, data = receipt(commit, version, int(os.environ["GITHUB_RUN_ID"]))
        path = Path(os.environ["RUNNER_TEMP"]) / name
        path.write_bytes(data)
        outputs = {"receipt": str(path)}
    else:
        try:
            outputs = find_build(os.environ["GITHUB_REPOSITORY"], int(os.environ["GITHUB_REPOSITORY_ID"]),
                                 commit, version.build)
        except (OSError, subprocess.SubprocessError, ValueError, KeyError, TypeError, AttributeError):
            print("::warning::Cannot verify master artifacts. Building from the tag instead.")
            outputs = None
        if not outputs:
            print(f"No complete master build for {commit} (build {version.build}). Rebuilding all targets.")
            return
        print(f"Reusing master run {outputs['source_run']} for {commit} (build {version.build}, "
              f"package version {outputs['package_version']}, tag v{version.name}).")
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as result:
        for key, value in outputs.items():
            print(f"{key}={value}", file=result)


if __name__ == "__main__":
    main()
