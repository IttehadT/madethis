#!/usr/bin/env bash
# Restore only into a new, explicitly named database on the local recovery host.
# Authenticate both encrypted bundles against separately recorded trusted digests.
# Check source counts and schema before replaying a newer deletion record.
# The protected restore key is supplied through the operator's GnuPG keyring.
# No live application, provider operation or database replacement runs here.
# Keep a failed target offline for investigation and always retry with a fresh name.
# Mark a snapshot verified only after the restored database passes all checks.
set -euo pipefail
umask 077
here=$(cd "$(dirname "$0")" && pwd -P)
die() { echo "Restore stopped: $1" >&2; exit 1; }
[[ $# == 5 ]] || die "expected target, snapshot, digest, latest bundle, latest digest"
target=$1
source_dir=$2
latest=$4
[[ $target =~ ^restore_[a-z0-9_]{4,45}$ && ${PGHOST:-} == 127.0.0.1 && $target != "${PGDATABASE:-}" ]] || die "isolated loopback target required"
verify() {
    [[ $1 == /* && -d $1 && ! -L $1 && $2 =~ ^[a-f0-9]{64}$ ]] || die "invalid reference"
    for name in database project ledger manifest; do
        [[ -f $1/$name.gpg && ! -L $1/$name.gpg ]] || die "bundle incomplete"
    done
    local actual
    actual=$(cd "$1" && sha256sum database.gpg project.gpg ledger.gpg manifest.gpg | sha256sum | cut -d' ' -f1)
    [[ $actual == "$2" ]] || die "checksum mismatch"
}
verify "$source_dir" "$3"
verify "$latest" "$5"
work=$(mktemp -d "${RESTORE_TMP:-/tmp}/recovery-XXXXXX")
trap 'rm -f -- "$work"/{manifest,newer,dump,ledger,project,archive,hashes,names}; rmdir "$work"' EXIT
decrypt() {
    gpg --no-options --quiet --batch --no-auto-key-retrieve --output "$work/$2" --decrypt "$1"
}
decrypt "$source_dir/manifest.gpg" manifest
decrypt "$latest/manifest.gpg" newer
mapfile -t info <"$work/manifest"
now=$(date +%s)
recent=$(sed -n '2p' "$work/newer")
[[ ${info[1]} =~ ^[0-9]{10}$ && $recent =~ ^[0-9]{10}$ ]] || die "bad timestamps"
(( ${info[1]}<=recent && recent<=now && now-${info[1]}<=2592000 && now-recent<=86400 )) || die "missing recent recovery record"
[[ ${info[2]} =~ ^[a-f0-9]{7,64}$ ]] || die "missing release reference"
decrypt "$source_dir/project.gpg" project
grep -q '^BASE_DOMAIN=' "$work/project" || die "missing project configuration"
decrypt "$latest/ledger.gpg" ledger
# Older bundles contain only pg_dump bytes. New ones include a whitelist of immutable JPEGs.
if [[ ${info[3]:-} == media-v1 ]]; then
    decrypt "$source_dir/database.gpg" archive
    tar -xOf "$work/archive" database.dump >"$work/dump"
else
    decrypt "$source_dir/database.gpg" dump
fi
pg_restore --list "$work/dump" >/dev/null
# createdb refuses an existing database. There is deliberately no drop or clean option.
createdb --maintenance-db=postgres --template=template0 "$target"
export PGDATABASE=$target
sql=(psql -XqAt -v ON_ERROR_STOP=1)
pg_restore --exit-on-error --single-transaction --no-owner --no-privileges -d "$target" "$work/dump"
counts=$("${sql[@]}" -c "SELECT concat_ws('|',(SELECT max(version::int) FROM flyway_schema_history WHERE success),(SELECT count(*) FROM platform.users),(SELECT count(*) FROM platform.handles),(SELECT count(*) FROM platform.mail_messages))" | tr -d '\r')
[[ $counts == "${info[0]}" ]] || die "schema or row counts changed"
# The temp table and the replay share one transaction. No half-applied replay can be served.
{
    echo "BEGIN;"
    echo "CREATE TEMP TABLE recovery(kind text NOT NULL CHECK(kind IN ('DELETE','RETIRED','MAIL','SUSPENDED','CLEANUP','HELD','PHOTO','PUBLISHED')),identity uuid NOT NULL,label text) ON COMMIT DROP;"
    echo "COPY recovery FROM STDIN;"
    tr -d '\r' <"$work/ledger"
    echo '\.'
    cat "$here/replay.sql"
    # V25 introduced publication IDs. An older ledger contains no positive consent.
    # Keeping only exact matches also rejects a withdrawn photo before media cleanup.
    if (( ${info[0]%%|*} >= 25 )); then
        echo "DELETE FROM platform.publications p WHERE NOT EXISTS (
                SELECT 1 FROM recovery r WHERE r.kind='PUBLISHED' AND r.identity=p.id);
              UPDATE platform.handles SET publication_key=gen_random_uuid();"
    fi
    if [[ ${info[3]:-} == media-v1 ]]; then
        # Reapply photo removals before extracting anything into the new volume.
        echo "DELETE FROM platform.media m WHERE NOT EXISTS(SELECT 1 FROM recovery r WHERE r.kind='PHOTO' AND r.identity=m.id);
          UPDATE platform.cvs c SET draft=jsonb_set(draft,'{personal,photoId}','null'::jsonb)
          WHERE draft#>>'{personal,photoId}' IS NOT NULL AND NOT EXISTS(
            SELECT 1 FROM platform.media m WHERE m.id::text=c.draft#>>'{personal,photoId}' AND m.user_id=c.user_id);"
    fi
    echo "UPDATE platform.controls SET hold_signup=true,hold_alias=true,hold_external=true,hold_mcp=true,hold_send=true;"
    echo "COMMIT;"
} | "${sql[@]}"
safe=$("${sql[@]}" -c "SELECT NOT EXISTS(SELECT 1 FROM platform.access_grants)
    AND NOT EXISTS(SELECT 1 FROM platform.deletions d JOIN platform.users u ON u.id=d.owner_id)
    AND NOT EXISTS(SELECT 1 FROM platform.email_aliases WHERE state='ACTIVE')
    AND NOT EXISTS(SELECT 1 FROM platform.outbound_mail WHERE state IN ('QUEUED','SUBMITTING'))
    AND (SELECT hold_signup AND hold_alias AND hold_external AND hold_send AND hold_mcp FROM platform.controls)" | tr -d '\r')
[[ $safe == t ]] || die "isolation check failed"
if [[ ${info[3]:-} == media-v1 ]]; then
    recovered="${RESTORE_TMP:-/tmp}/$target-photos"
    mkdir "$recovered" || die "new media directory required"
    "${sql[@]}" -c "SELECT digest||'  '||id::text||'.jpg' FROM platform.media ORDER BY id" | tr -d '\r' >"$work/hashes"
    cut -c67- "$work/hashes" >"$work/names"
    if [[ -s $work/names ]]; then
        tar -xf "$work/archive" --no-same-owner -C "$recovered" --verbatim-files-from -T "$work/names"
        (cd "$recovered" && sha256sum --quiet -c "$work/hashes") || die "restored media mismatch"
    fi
fi
if [[ ! -e $source_dir/verified ]]; then
    # Keep the digest first for retention. Bind an upgrade to the restored revision, time and schema.
    (set -o noclobber; printf '%s\n' "$3" "${info[2]}" "${info[1]}" "${info[0]%%|*}" >"$source_dir/verified")
fi
printf 'Verified isolated restore %s at release %s. Keep offline until reconciliation.\n' "$target" "${info[2]}"
