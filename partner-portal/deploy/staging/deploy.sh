#!/usr/bin/env bash
# Change only the application images of the live 8088 Compose project.
set -euo pipefail
set +x
umask 077

fail() { printf '%s\n' "$1" >&2; exit 1; }
[[ $# == 2 ]] || fail 'Usage: deploy.sh <40-character SHA> <archive>'
sha=$1
archive=$2
[[ $sha =~ ^[0-9a-f]{40}$ ]] || fail 'Invalid SHA'
[[ -f $archive && -r $archive ]] || fail 'Release archive is missing or unreadable'

runtime="$HOME/.config/partner-portal/runtime-8088"
project=par-1-diagnostic
[[ -d $runtime/configs && -d $runtime/releases ]] || fail 'Missing runtime configuration for 8088'
lock="$runtime/.deploy-lock"
mkdir -- "$lock" 2>/dev/null || fail 'Another 8088 deployment is running or left a lock'
staging=''
activation_pending=0
activate=(up --no-build --no-deps --detach --wait --wait-timeout 120)
cleanup() {
  local result=$?
  trap - EXIT
  trap '' HUP INT TERM
  if (( activation_pending )); then
    if activate_release "$frontend_target" "${old_compose[@]}"; then
      printf '%s\n' 'Previous 8088 application release restored' >&2
    else
      printf '%s\n' 'Previous 8088 application release could not be verified' >&2
    fi
  fi
  [[ -z $staging ]] || rm -rf -- "$staging"
  rmdir -- "$lock"
  exit "$result"
}
trap cleanup EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM

labels=$(docker inspect --format '{{index .Config.Labels "com.docker.compose.project.config_files"}}{{println}}{{index .Config.Labels "com.docker.compose.project.working_dir"}}' "$project-frontend-1" 2>/dev/null) ||
  fail 'Cannot identify the active 8088 release'
previous_config=${labels%%$'\n'*}
previous_release=${labels#*$'\n'}
[[ $previous_config == "$runtime/configs/"*.json && -d $previous_release && $previous_release == "$runtime/releases/"* ]] ||
  fail 'Unexpected path in the active 8088 release labels'

release="$runtime/releases/$sha"
config="$runtime/configs/$sha.json"
smoke() {
  local target=$1 base=http://127.0.0.1:8088 response
  local options=(--silent --show-error --output /dev/null --write-out '%{http_code}'
                 --connect-timeout 5 --max-time 15 --retry 3 --retry-delay 2
                 --retry-connrefused --retry-max-time 30)
  if [[ $target == 443 ]]; then
    local host=vm-neshin-test.simbirsoft
    base="https://$host:8088"
    options+=(--noproxy "$host" --resolve "$host:8088:127.0.0.1"
              --cacert "$runtime/tls/ca.crt")
  fi
  response=$(curl "${options[@]}" "$base/") && [[ $response == 200 ]] &&
    response=$(curl "${options[@]}" "$base/api/v1/auth/staff/session") &&
    [[ $response == 401 ]]
}

activate_release() {
  local target=$1
  shift
  # The frontend resolves the backend's Docker address when Nginx starts.
  "$@" "${activate[@]}" backend >/dev/null 2>&1 ||
    { printf '%s\n' '8088 backend did not become healthy' >&2; return 1; }
  "$@" "${activate[@]}" frontend mcp >/dev/null 2>&1 ||
    { printf '%s\n' '8088 frontend or MCP did not become healthy' >&2; return 1; }
  smoke "$target" || { printf '%s\n' '8088 smoke checks failed' >&2; return 1; }
}

staging=$(mktemp -d "$runtime/releases/.extract-XXXXXXXX")
frontend_target=$(python3 - "$archive" "$staging" "$previous_config" "$sha" "$project" <<'PY' 2>/dev/null
import json
import os
from pathlib import Path, PurePosixPath
import stat
import sys
import tarfile

archive, staging, config, revision, project = sys.argv[1:]
staging = Path(staging)
config = Path(config)
mode = config.lstat()
if mode.st_uid != os.getuid() or not stat.S_ISREG(mode.st_mode) or stat.S_IMODE(mode.st_mode) != 0o600:
    raise ValueError("runtime config must be a regular file owned by the deployment user with mode 0600")

document = json.loads(config.read_text())
services = document["services"]
if document.get("name") != project or set(services) != {"frontend", "backend", "mcp"}:
    raise ValueError("unexpected Compose project or application services")
if not document.get("networks") or any(not network.get("external") for network in document["networks"].values()):
    raise ValueError("the 8088 application must use the existing external network")
targets = [
    str(port.get("target"))
    for port in services["frontend"]["ports"]
    if str(port.get("published")) == "8088" and port.get("protocol", "tcp") == "tcp"
]
if len(targets) != 1 or targets[0] not in ("80", "443"):
    raise ValueError("expected one HTTP or HTTPS binding for the 8088 frontend")
for name, service in services.items():
    if "build" in service:
        raise ValueError("unexpected build configuration in active runtime")
    service["image"] = f"partner-portal-8088-{name}:{revision}"

source = staging / "source"
source.mkdir()
with tarfile.open(archive) as payload:
    members = payload.getmembers()
    for member in members:
        path = PurePosixPath(member.name)
        if path.is_absolute() or ".." in path.parts or not (member.isfile() or member.isdir()):
            raise ValueError("unsafe archive member")
        if any(part.startswith(".env") and not part.endswith(".example") for part in path.parts):
            raise ValueError("runtime env in archive")
    payload.extractall(source, members=members)
for dockerfile in ("Dockerfile", "backend/Dockerfile", "mcp-server/Dockerfile"):
    if not (source / dockerfile).is_file():
        raise ValueError("missing Dockerfile")
(staging / "config.json").write_text(json.dumps(document) + "\n")
print(targets[0])
PY
) || fail 'Invalid release archive or 8088 runtime configuration'

old_compose=(docker compose --project-name "$project" --project-directory "$previous_release" --file "$previous_config")
if [[ $previous_config == "$config" && $previous_release == "$release" ]]; then
  activate_release "$frontend_target" "${old_compose[@]}" ||
    fail 'The selected 8088 release failed readiness checks'
  printf '8088 already runs %s\n' "$sha"
  exit 0
fi

docker build --tag "partner-portal-8088-frontend:$sha" "$staging/source" >/dev/null 2>&1 ||
  fail '8088 frontend image build failed'
docker build --tag "partner-portal-8088-backend:$sha" "$staging/source/backend" >/dev/null 2>&1 ||
  fail '8088 backend image build failed'
docker build --tag "partner-portal-8088-mcp:$sha" --file "$staging/source/mcp-server/Dockerfile" "$staging/source" >/dev/null 2>&1 ||
  fail '8088 MCP image build failed'

[[ ! -L $release ]] || fail 'Unsafe 8088 release directory'
[[ -d $release ]] || mv -- "$staging/source" "$release"
mv -f -- "$staging/config.json" "$config"
compose=(docker compose --project-name "$project" --project-directory "$release" --file "$config")
"${compose[@]}" config --quiet >/dev/null 2>&1 || fail 'Invalid 8088 Compose configuration'
activation_pending=1
if ! activate_release "$frontend_target" "${compose[@]}"; then
  fail '8088 deployment failed'
fi
activation_pending=0
printf '8088 release %s is ready\n' "$sha"
