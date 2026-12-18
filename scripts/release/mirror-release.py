#!/usr/bin/env python3
"""Mirror a built Omnity release to the public releases repo.

The source repos are private, so the app cannot check them for updates.
Every release is therefore also published to darkian-studio/releases
(public), tagged omnity-v<version> beside other apps' tags, and the
repo's releases.json (which UpdateLock reads without an API rate limit)
is brought up to date.

Usage (gh must be authenticated for the mirror repo; in CI its token
comes from the RELEASES_MIRROR_TOKEN secret):

    python3 scripts/release/mirror-release.py --tag v1.7.0 \
        --notes-file docs/releases/1.7.0.md dist/*

Re-running for a tag that is already mirrored uploads the assets again
(--clobber) and rewrites its releases.json entry, so a backfill after
the fact is safe.
"""

import argparse
import base64
import json
import os
import subprocess
import sys
import tempfile
from datetime import datetime, timezone
from pathlib import Path

MIRROR_REPO = "darkian-studio/releases"
SOURCE_REPO = "darkian-studio/Omnity"


def gh(*args, env=None, check=True, capture=True):
    full_env = dict(os.environ)
    if env:
        full_env.update(env)
    result = subprocess.run(
        ["gh", *args], capture_output=capture, text=True, env=full_env,
    )
    if check and result.returncode != 0:
        sys.exit(f"gh {' '.join(args)} failed:\n{result.stderr.strip()}")
    return result


def source_body(tag, source_repo):
    """The source release's notes, when a notes file isn't at hand."""
    token = os.environ.get("SOURCE_GH_TOKEN")
    if not token:
        return ""
    env = {"GH_TOKEN": token}
    out = gh("release", "view", tag, "--repo", source_repo, "--json", "body",
             env=env, check=False)
    if out.returncode != 0:
        return ""
    return json.loads(out.stdout).get("body") or ""


def highlights_of(notes):
    return [line[2:].strip() for line in notes.splitlines()
            if line.startswith(("• ", "- ", "* "))] or None


def version_key(tag_name):
    core = tag_name.removeprefix("omnity-v").removeprefix("v").split("-")[0]
    return tuple(int(p) if p.isdigit() else 0 for p in core.split("."))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tag", required=True, help="Source release tag, e.g. v1.7.0")
    parser.add_argument("--mirror-repo", default=MIRROR_REPO)
    parser.add_argument("--source-repo", default=SOURCE_REPO)
    parser.add_argument("--notes-file", help="Release notes markdown, when written")
    parser.add_argument("assets", nargs="+", help="Release files to mirror")
    args = parser.parse_args()

    version = args.tag.removeprefix("v")
    mirror_tag = f"omnity-v{version}"
    page = f"https://github.com/{args.mirror_repo}/releases/tag/{mirror_tag}"

    notes = ""
    if args.notes_file and Path(args.notes_file).is_file():
        notes = Path(args.notes_file).read_text(encoding="utf-8").strip()
    if not notes:
        notes = source_body(args.tag, args.source_repo) or f"Omnity {args.tag}"

    exists = gh("release", "view", mirror_tag, "--repo", args.mirror_repo,
                check=False).returncode == 0
    if exists:
        gh("release", "upload", mirror_tag, *args.assets,
           "--repo", args.mirror_repo, "--clobber")
    else:
        with tempfile.NamedTemporaryFile(
                "w", suffix=".md", delete=False, encoding="utf-8") as fh:
            fh.write(notes)
            notes_path = fh.name
        try:
            gh("release", "create", mirror_tag, *args.assets,
               "--repo", args.mirror_repo, "--title", f"Omnity {args.tag}",
               "--notes-file", notes_path)
        finally:
            os.unlink(notes_path)

    # releases.json on the mirror's main branch: the same shape the
    # GitHub API list has, which UpdateLock reads rate-limit-free.
    current, sha = [], None
    out = gh("api", f"repos/{args.mirror_repo}/contents/releases.json", check=False)
    if out.returncode == 0:
        payload = json.loads(out.stdout)
        sha = payload.get("sha")
        current = json.loads(base64.b64decode(payload["content"]))

    entry = {
        "tag_name": mirror_tag,
        "name": f"Omnity {args.tag}",
        "html_url": page,
        "body": notes,
        "highlights": highlights_of(notes),
        "draft": False,
        "prerelease": False,
        "published_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "assets": [{
            "name": Path(a).name,
            "browser_download_url": (
                f"https://github.com/{args.mirror_repo}/releases/download/"
                f"{mirror_tag}/{Path(a).name}"),
            "size": Path(a).stat().st_size,
        } for a in args.assets],
    }
    current = [e for e in current if e.get("tag_name") != mirror_tag] + [entry]
    current.sort(key=lambda e: version_key(e.get("tag_name", "")), reverse=True)

    body = {
        "message": f"releases.json: omnity {args.tag}",
        "content": base64.b64encode(
            json.dumps(current, ensure_ascii=False, indent=1).encode()).decode(),
        "branch": "main",
    }
    if sha:
        body["sha"] = sha
    with tempfile.NamedTemporaryFile(
            "w", suffix=".json", delete=False, encoding="utf-8") as fh:
        json.dump(body, fh)
        payload_path = fh.name
    try:
        gh("api", "-X", "PUT", f"repos/{args.mirror_repo}/contents/releases.json",
           "--input", payload_path)
    finally:
        os.unlink(payload_path)

    print(f"Mirrored {args.tag} to {page}")


if __name__ == "__main__":
    main()
