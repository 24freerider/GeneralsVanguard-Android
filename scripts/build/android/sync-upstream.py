#!/usr/bin/env python3
"""Move the Android port to a new upstream Generals Vanguard release.

  sync-upstream.py --latest          print the newest upstream release tag
  sync-upstream.py --next            print it only when newer than the tracked tag
  sync-upstream.py --record TAG      after merging TAG, rewrite android/upstream.txt for it

--record computes the tag's tree source id and takes the id of the published desktop binaries
from the tag's SOURCE.md when it names one ("published ... | `0x...` | `0x...` |"); otherwise
the binaries were built from the published tree and the two ids are the same.
"""

import argparse
import importlib.util
import os
import re
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("simid_pin", os.path.join(HERE, "simid-pin.py"))
pin = importlib.util.module_from_spec(spec)
spec.loader.exec_module(pin)

TAG_RE = re.compile(r"^v(\d+)\.(\d+)\.(\d+)$")


def latest(repo):
    out = subprocess.run(["git", "ls-remote", "--tags", f"https://github.com/{repo}"],
                         check=True, text=True, stdout=subprocess.PIPE).stdout
    tags = set()
    for line in out.splitlines():
        ref = line.split("\t")[1].removeprefix("refs/tags/").removesuffix("^{}")
        if TAG_RE.match(ref):
            tags.add(ref)
    if not tags:
        sys.exit("sync-upstream: no release tags upstream")
    return max(tags, key=lambda t: tuple(int(x) for x in TAG_RE.match(t).groups()))


def published_ids(commit):
    text = pin.git("show", f"{commit}:SOURCE.md", check=False)
    m = re.search(r"^\|\s*published[^|]*\|\s*`0x([0-9A-Fa-f]{8})`\s*\|\s*`0x([0-9A-Fa-f]{8})`", text, re.M)
    return (m.group(1).upper(), m.group(2).upper()) if m else None


def main():
    ap = argparse.ArgumentParser()
    mode = ap.add_mutually_exclusive_group(required=True)
    mode.add_argument("--latest", action="store_true")
    mode.add_argument("--next", action="store_true")
    mode.add_argument("--record", metavar="TAG")
    args = ap.parse_args()
    cfg, lines = pin.read_config()

    if args.latest or args.next:
        tag = latest(cfg["upstream_repo"])
        current = TAG_RE.fullmatch(cfg["upstream_tag"])
        if args.next and current is None:
            ap.error("android/upstream.txt must record a stable Vanguard tag")
        if args.latest or tuple(map(int, TAG_RE.fullmatch(tag).groups())) > tuple(map(int, current.groups())):
            print(tag)
        return 0

    commit = pin.git("rev-parse", f"refs/tags/{args.record}^{{commit}}").strip()
    zh, g = pin.tree_digest(commit)
    release = published_ids(commit) or (zh, g)
    pin.write_config(lines, {
        "upstream_tag": args.record, "upstream_commit": commit,
        "tree_simid_zh": zh, "tree_simid_g": g,
        "release_simid_zh": release[0], "release_simid_g": release[1],
    })
    print(f"{args.record} {commit[:12]} tree ZH={zh} G={g} release ZH={release[0]} G={release[1]}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
