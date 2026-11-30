#!/usr/bin/env bash
# This VM-side entry point is the only command available to the runner's SSH key.
set -euo pipefail
set +x
umask 077

fail() { printf '%s\n' "$1" >&2; exit 1; }
request=${SSH_ORIGINAL_COMMAND:-}
[[ $request =~ ^release-8088\ ([0-9a-f]{40})\ ([1-9][0-9]{0,19})\ ([1-9][0-9]{0,8})$ ]] ||
  fail 'Expected release-8088, a full commit SHA, a run ID and a run attempt'
sha=${BASH_REMATCH[1]}
run_id=${BASH_REMATCH[2]}
run_attempt=${BASH_REMATCH[3]}
python3 - "$sha" "$run_id" "$run_attempt" <<'VERIFY' >/dev/null 2>&1 || fail 'GitHub Actions did not verify the requested 8088 release'
import json
import os
import sys
import urllib.request

revision, run_id, attempt = sys.argv[1:]
api = os.environ.get("PORTAL_ACTIONS_API_URL", "https://api.github.com")
base = f"{api}/repos/dosent/partners/actions/runs/{run_id}"

def fetch(url):
    request = urllib.request.Request(url, headers={
        "Accept": "application/vnd.github+json",
        "X-GitHub-Api-Version": "2022-11-28",
        "User-Agent": "partner-portal-8088-release",
    })
    with urllib.request.urlopen(request, timeout=15) as response:
        return json.load(response)

run = fetch(base)
if (run.get("head_sha") != revision or run.get("head_branch") != "master"
        or run.get("path", "").split("@", 1)[0] != ".github/workflows/deploy-staging.yml"
        or str(run.get("run_attempt")) != attempt or run.get("event") not in {"push", "workflow_dispatch"}):
    sys.exit(1)
jobs = fetch(f"{base}/attempts/{attempt}/jobs")["jobs"]
if not any(job["name"] == "verify" and job["conclusion"] == "success" for job in jobs):
    sys.exit(1)
VERIFY

runtime="$HOME/.config/partner-portal/runner-8088"
mkdir -p -- "$runtime"
lock="$runtime/.request-lock"
mkdir -- "$lock" 2>/dev/null || fail 'Another release request is running or left a lock'
package=''
cleanup() {
  [[ -z $package ]] || rm -rf -- "$package"
  rmdir -- "$lock"
}
trap cleanup EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM

repo="$runtime/source.git"
[[ -f $repo/HEAD ]] || git init --quiet --bare "$repo"
export GIT_TERMINAL_PROMPT=0
export GIT_SSH_COMMAND='ssh -o BatchMode=yes -o StrictHostKeyChecking=yes -o ConnectTimeout=15'
remote=${PORTAL_RELEASE_REPOSITORY:-git@github.com:dosent/partners.git}
git -C "$repo" fetch --quiet --no-tags "$remote" refs/heads/master ||
  fail 'Cannot fetch master from GitHub on the VM'
[[ $(git -C "$repo" rev-parse FETCH_HEAD) == "$sha" ]] ||
  fail 'Requested release is not the current master tip'

package=$(mktemp -d "$runtime/.package-XXXXXXXX")
git -C "$repo" archive --format=tar "$sha:partner-portal" > "$package/source.tar"
python3 - "$package" <<'PY'
import pathlib
import sys
import tarfile

root = pathlib.Path(sys.argv[1])
excluded = {'.git', 'node_modules', 'dist', 'test-results', 'playwright-report',
            'coverage', '.gradle', 'build', '__pycache__', '.pytest_cache'}
with tarfile.open(root / 'source.tar') as source, tarfile.open(root / 'release.tar.gz', 'w:gz') as output:
    for member in source:
        path = pathlib.PurePosixPath(member.name)
        if any(part in excluded or (part.startswith('.env') and not part.endswith('.example'))
               for part in path.parts):
            continue
        if not (member.isfile() or member.isdir()):
            raise ValueError('Release source contains unsupported links or special files')
        output.addfile(member, source.extractfile(member) if member.isfile() else None)
PY
git -C "$repo" show "$sha:partner-portal/deploy/staging/deploy.sh" > "$package/deploy.sh"
bash "$package/deploy.sh" "$sha" "$package/release.tar.gz"
