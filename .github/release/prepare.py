"""Resolve a stable release tag to its immutable source and version pins."""
import argparse
import csv
import hashlib
import io
import os
from pathlib import Path
import re
import subprocess
import sys

from publish import Failure, REPO, artifact, get_release, parse_tag, require


def git(*args):
    return subprocess.check_output(["git", *args])


def step_outputs(values):
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as out:
        for key, value in values.items():
            value = str(value)
            require("\n" not in value and "\r" not in value, "Invalid step output")
            print(f"{key}={value}", file=out)


def select(tag):
    version, game = parse_tag(tag)
    require(os.environ.get("GITHUB_REPOSITORY") == REPO, "Unexpected repository")
    sha = git("rev-parse", "--verify", f"refs/tags/{tag}^{{commit}}").decode().strip()
    require(re.fullmatch(r"[a-f0-9]{40}", sha), "Invalid tag commit")
    subprocess.run(["git", "merge-base", "--is-ancestor", sha, "HEAD"], check=True)
    if os.environ.get("GITHUB_EVENT_NAME") == "release":
        require(sha == os.environ.get("GITHUB_SHA"), "Published tag was moved")
    get_release(tag, os.environ.get("GH_TOKEN"))
    rows = list(csv.DictReader(io.StringIO(git("show", f"{sha}:versions.csv").decode())))
    matches = [row for row in rows if row["minecraft"] == game]
    require(len(matches) == 1 and re.fullmatch(r"[1-9][0-9]", matches[0]["jdk"]),
            "Tag must support the exact game and Java version")
    props = dict(line.split("=", 1) for line in git("show", f"{sha}:gradle.properties").decode().splitlines()
                 if "=" in line and not line.startswith(("#", "!")))
    require(props.get("mod_version") == version.split("+")[0] and props.get("minecraft_version") == game,
            "Tag must match the source mod and Minecraft version")
    loader = props.get("loader_version", "")
    require(re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", loader), "Invalid pinned loader")
    step_outputs({"source": sha, "tools": git("rev-parse", "HEAD").decode().strip(), "game": game,
                  "jdk": matches[0]["jdk"], "loader": loader, "filename": f"sponge-planner-{version}.jar"})


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sp = parser.add_subparsers(dest="action", required=True)
    stage = sp.add_parser("select")
    stage.add_argument("tag")
    check = sp.add_parser("check")
    check.add_argument("tag")
    check.add_argument("jar", type=Path)
    args = parser.parse_args()
    if args.action == "select":
        select(args.tag)
    else:
        item = artifact(args.jar, args.tag)
        step_outputs({"sha256": item["sha256"]})
        print(f"Validated {item['name']} sha256:{item['sha256']}")


if __name__ == "__main__":
    try:
        main()
    except (Failure, OSError, subprocess.CalledProcessError, ValueError):
        sys.exit("Release validation stopped: invalid release input or tagged source")
