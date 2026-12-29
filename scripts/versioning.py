"""Resolve the CI version once, then share it with all native build hosts."""
import os
from dataclasses import dataclass
from pathlib import Path
import re
import subprocess
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]
PART = r"(?:0|[1-9][0-9]*)"
TAG = re.compile(rf"v{PART}\.{PART}\.{PART}(?:-(?:beta|rc)\.{PART})?")


@dataclass(frozen=True)
class Version:
    name: str
    build: str

    def __post_init__(self):
        if not TAG.fullmatch("v" + self.name) or not re.fullmatch(r"[1-9][0-9]*", self.build):
            raise ValueError(f"Invalid version {self.name!r} or build {self.build!r}")
        if any(int(part) > 65534 for part in self.numeric.split(".")) or int(self.build) > 65535:
            raise ValueError("Version exceeds the .NET assembly or Windows file version range")

    @property
    def numeric(self):
        return self.name.partition("-")[0]

    @property
    def precedence(self):
        channel, _, serial = self.name.partition("-")[2].partition(".")
        return (*map(int, self.numeric.split(".")), {"beta": 0, "rc": 1, "": 2}[channel], int(serial or 0))

    @property
    def linux(self):
        # Both RPM and dpkg sort '~rc.1' before the corresponding final version.
        return self.name.replace("-", "~")

    def properties(self, rid):
        display = self.numeric if rid in ("ios-arm64", "osx-arm64") else self.name
        return [f"-p:Version={self.name}", f"-p:ApplicationDisplayVersion={display}",
                f"-p:ApplicationVersion={self.build}", f"-p:FileVersion={self.numeric}.{self.build}"]


def local_version():
    props = ElementTree.parse(ROOT / "Directory.Build.props")
    return Version(props.findtext(".//Version"), props.findtext(".//ApplicationVersion"))


def build_version():
    # A Linux container receives git archive, so it cannot inspect Git history.
    name = os.environ.get("AWALEGADO_VERSION")
    build = os.environ.get("AWALEGADO_BUILD")
    if name is None and build is None:
        return local_version()
    if not name or not build:
        raise ValueError("Set AWALEGADO_VERSION and AWALEGADO_BUILD together")
    return Version(name, build)


def git(*args):
    return subprocess.check_output(["git", *args], encoding="utf-8").rstrip("\n")


def nearest_tag(skip_head):
    # Follow the release line when picking a baseline, including lightweight
    # and annotated tags. The changelog itself traverses *all* parents.
    tags = {}
    for row in git("for-each-ref", "--sort=version:refname",
                   "--format=%(objectname) %(*objectname) %(refname:strip=2)", "refs/tags/v*").splitlines():
        oid, peeled, name = row.split(" ")
        if TAG.fullmatch(name):
            tags[peeled or oid] = name
    history = git("rev-list", "--first-parent", "HEAD").splitlines()
    return next((tags[oid] for oid in history[1 if skip_head else 0:] if oid in tags), None)


def revision_version(tag=None, *, planned=None):
    if git("rev-parse", "--is-shallow-repository") != "false":
        raise ValueError("Full history required for versioning (fetch-depth: 0)")
    if tag is not None:
        if not TAG.fullmatch(tag):
            raise ValueError("Expected vX.Y.Z, vX.Y.Z-beta.N or vX.Y.Z-rc.N")
        if git("rev-parse", "--verify", f"refs/tags/{tag}^{{commit}}") != git("rev-parse", "HEAD"):
            raise ValueError("Release tag does not point at the checked-out commit")
    else:
        tag = nearest_tag(skip_head=False)
        if planned and (not tag or planned.precedence > Version(tag[1:], "1").precedence):
            tag = "v" + planned.name
    return Version(tag[1:] if tag else local_version().name, git("rev-list", "--count", "HEAD"))


if __name__ == "__main__":
    tag = os.environ["GITHUB_REF_NAME"] if os.getenv("GITHUB_REF_TYPE") == "tag" else None
    planned = local_version() if os.getenv("GITHUB_REF") == "refs/heads/master" else None
    version = revision_version(tag, planned=planned)
    print(f"version={version.name}")
    print(f"build={version.build}")
    print(f"commit={git('rev-parse', 'HEAD^{commit}')}")
