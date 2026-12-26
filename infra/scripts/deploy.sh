#!/usr/bin/env bash
# Stage a reviewed release on a dedicated Linux ARM64 Docker host.
# No public listener, external routing change or live provider switch is available here.
# A private state directory survives each checkout. Lock it across checks and changes.
# An upgrade needs the previous revision's recently restored, independently recorded backup.
# A first installation requires an absent volume and an explicit empty-install decision.
# Never remove a database volume, downgrade the schema or automatically reopen traffic.
# The Node companion validates the exact configuration and coordinates Compose.
set -euo pipefail
umask 077
die() { echo "Release stopped: $1" >&2; exit 1; }
[[ $# == 1 && ( $1 == --check || $1 == --apply || $1 == --rollback ) ]] || die "use --check, --apply or --rollback"
cd "$(dirname "$0")/../.."
: "${PROJECT_CONFIG_FILE:?select public settings}" "${SECRETS_FILE:?select private settings}"
: "${RELEASE_STATE:?set the private state directory outside the checkout}"
[[ $RELEASE_STATE == /* && -d $RELEASE_STATE && ! -L $RELEASE_STATE ]] || die "invalid state path"
export RELEASE_STATE="$(cd "$RELEASE_STATE" && pwd -P)"
[[ $RELEASE_STATE != "$PWD" && $RELEASE_STATE != "$PWD/"* ]] || die "state inside checkout"
[[ $(stat -c '%a:%u' "$RELEASE_STATE") == "700:$(id -u)" ]] || die "state must be private"
exec 9<"$RELEASE_STATE"
flock -n 9 || die "release already in progress"
[[ $(uname -s) == Linux && $(uname -m) == aarch64 ]] || die "dedicated Linux ARM64 host required"
changes=$(git status --porcelain)
[[ -z $changes ]] || die "use a clean reviewed checkout"
release=$(git rev-parse --verify HEAD)
[[ $release == "${REVIEWED_REVISION:-}" ]] || die "review the exact candidate revision"
export RELEASE_ID="$release"
[[ ${FREE_ALLOWANCE_REVIEW:-} == "$(date -u +%F)" ]] || die "review storage, compute and provider allowances today"
[[ ${MAINTENANCE_CONFIRMED:-} == "$release" ]] || die "confirm closed ingress and paused writes"
# Require the default local engine. Checking a remote daemon's volume against local disk would be misleading.
unset DOCKER_CONTEXT DOCKER_HOST
export DOCKER_HOST=unix:///var/run/docker.sock
data_root=$(docker info --format '{{.DockerRootDir}}')
[[ -d $data_root ]] || die "local engine storage unavailable"
for path in "$data_root" "$RELEASE_STATE"; do
    free=$(df -Pk "$path" | tail -1 | awk '{print $4}')
    [[ $free =~ ^[0-9]+$ ]] && ((free>=10485760)) || die "reserve at least 10 GiB for staging and recovery"
done
volumes=$(docker volume ls --format '{{.Name}}')
if [[ ${INSTALL_MODE:-} == first ]]; then
    [[ $1 != --rollback ]] || die "no previous release"
    [[ ! -e $RELEASE_STATE/current.json && ${CONFIRM_EMPTY:-} == "$release" ]] || die "unknown prior state"
    if grep -Exq 'madethis-release-(data|photos)' <<<"$volumes"; then die "refuse an existing volume"; fi
    unset BACKUP_SHA256
elif [[ ${INSTALL_MODE:-} == upgrade ]]; then
    grep -Fxq madethis-release-photos <<<"$volumes" || die "missing private media volume"
    grep -Fxq madethis-release-data <<<"$volumes" || die "missing release volume"
    [[ -f $RELEASE_STATE/current.json ]] || die "missing previous release record"
    : "${BACKUP_BUNDLE:?select the current release backup}" "${BACKUP_SHA256:?trusted digest required}"
    [[ $BACKUP_BUNDLE == /* && -d $BACKUP_BUNDLE && ! -L $BACKUP_BUNDLE ]] || die "invalid bundle path"
    [[ ${BACKUP_BUNDLE##*/} =~ ^copy-([0-9]{10})-[A-Za-z0-9]{6}$ ]] || die "invalid backup reference"
    epoch=${BASH_REMATCH[1]}
    age=$(( $(date +%s)-epoch ))
    ((age>=0 && age<=3600)) || die "take and verify a backup in the maintenance window"
    [[ -f $BACKUP_BUNDLE/verified && ! -L $BACKUP_BUNDLE/verified ]] || die "missing restore proof"
    mapfile -t proof <"$BACKUP_BUNDLE/verified"
    [[ ${#proof[@]} == 4 && $BACKUP_SHA256 =~ ^[a-f0-9]{64}$ && ${proof[0]} == "$BACKUP_SHA256" ]] || die "restore proof required"
    [[ ${proof[2]} == "$epoch" ]] || die "wrong snapshot time"
    export RESTORED_REVISION="${proof[1]}" RESTORED_SCHEMA="${proof[3]}"
    actual=$(cd "$BACKUP_BUNDLE" && sha256sum database.gpg project.gpg ledger.gpg manifest.gpg | sha256sum | cut -d' ' -f1)
    [[ $actual == "$BACKUP_SHA256" ]] || die "archive changed"
else
    die "set INSTALL_MODE to first or upgrade"
fi
# Keep the directory lock for the lifetime of the orchestrator. No values are sourced as code.
export RELEASE_HOST_CHECKED="$release"
exec node infra/scripts/deploy.mjs "$1"
