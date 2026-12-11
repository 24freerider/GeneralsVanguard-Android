#!/usr/bin/env python3
"""Describe a signed APK and optionally update the launcher's GitHub feed."""

import argparse
import base64
import hashlib
import json
import os
import re
import subprocess
from pathlib import Path
from urllib.parse import urlsplit
from zipfile import ZipFile

REPOSITORY = "24freerider/GeneralsVanguard-Android"
BRANCH = "android-updates"
MAX_APK_BYTES = 512 * 1024 * 1024


def describe(apk, url, tools):
    download = urlsplit(url)
    if not (download.scheme == "https" and download.path.endswith(".apk") and (
        download.netloc == "github.com" and download.path.startswith(f"/{REPOSITORY}/releases/download/")
        or download.netloc == "raw.githubusercontent.com" and download.path.startswith(f"/{REPOSITORY}/refs/tags/")
    )):
        raise ValueError("Provide a release asset or immutable tag URL from the Android port repository.")
    size = apk.stat().st_size
    if not 0 < size <= MAX_APK_BYTES:
        raise ValueError("APK exceeds the launcher's download limit.")
    badging = subprocess.check_output([tools / "aapt", "dump", "badging", apk], text=True)
    package = re.search(
        r"^package: name='org\.generalsvanguard\.android' versionCode='([0-9]+)' versionName='([^']{1,80})'",
        badging, re.MULTILINE,
    )
    if not package or int(package[1]) < 1:
        raise ValueError("Unexpected Vanguard application ID or version.")
    signature = subprocess.check_output([tools / "apksigner", "verify", "--print-certs", apk], text=True)
    signers = re.findall(r"^Signer #[0-9]+ certificate SHA-256 digest: ([0-9a-f]{64})$", signature, re.MULTILINE)
    if len(signers) != 1:
        raise ValueError("Expected one APK signing certificate.")
    with ZipFile(apk) as archive:
        edition = "openworld" if "lib/arm64-v8a/libopenworld.so" in archive.namelist() else "standard"
    with apk.open("rb") as source:
        digest = hashlib.file_digest(source, "sha256").hexdigest()
    return f"{edition}-{signers[0]}.json", {
        "versionCode": int(package[1]),
        "versionName": package[2],
        "size": size,
        "sha256": digest,
        "url": url,
    }


def api(path, method="GET", body=None, allow_missing=False):
    result = subprocess.run(
        ["gh", "api", "--method", method, f"repos/{REPOSITORY}/{path}".rstrip("/"),
         *(["--input", "-"] if body is not None else [])],
        input=json.dumps(body) if body is not None else None, capture_output=True, text=True,
    )
    if result.returncode:
        if allow_missing and "(HTTP 404)" in result.stderr:
            return None
        raise RuntimeError(result.stderr.strip())
    return json.loads(result.stdout)


def publish(filename, update):
    with subprocess.Popen(["curl", "--fail", "--silent", "--show-error", "--location",
                           "--proto", "=https", "--proto-redir", "=https", "--max-time", "120",
                           update["url"]], stdout=subprocess.PIPE) as download:
        digest = hashlib.file_digest(download.stdout, "sha256").hexdigest()
        if download.wait() or digest != update["sha256"]:
            raise ValueError("The published APK could not be downloaded or does not match the local APK.")

    # Each signer and edition has a separate file. Updating it with a blob SHA
    # prevents two publishing jobs from silently overwriting one another.
    path = f"contents/{filename}"
    if api(f"git/ref/heads/{BRANCH}", allow_missing=True) is None:
        default = api("")["default_branch"]
        base = api(f"git/ref/heads/{default}")["object"]["sha"]
        api("git/refs", "POST", {"ref": f"refs/heads/{BRANCH}", "sha": base})
    current = api(f"{path}?ref={BRANCH}", allow_missing=True)
    payload = {
        "branch": BRANCH,
        "message": f"Publish Android update {update['versionName']}",
        "content": base64.b64encode((json.dumps(update, indent=2) + "\n").encode()).decode(),
    }
    if current is not None:
        previous = json.loads(base64.b64decode(current["content"]))
        if previous == update:
            return
        if update["versionCode"] <= previous["versionCode"]:
            raise ValueError("The Android update versionCode must increase for this channel.")
        payload["sha"] = current["sha"]
    api(path, "PUT", payload)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("url")
    parser.add_argument("--publish", action="store_true", help=f"write the public feed in {REPOSITORY}")
    args = parser.parse_args()
    sdk = os.environ.get("ANDROID_HOME")
    if not sdk:
        parser.error("Set ANDROID_HOME to the Android SDK.")
    try:
        filename, update = describe(args.apk, args.url, Path(sdk) / "build-tools/35.0.0")
        if args.publish:
            publish(filename, update)
        print(filename)
        print(json.dumps(update, indent=2))
    except (ValueError, RuntimeError, subprocess.CalledProcessError) as error:
        parser.exit(1, f"{error}\n")


if __name__ == "__main__":
    main()
