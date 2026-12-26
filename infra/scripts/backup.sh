#!/usr/bin/env bash
# Take a private PostgreSQL custom dump and a separate recovery record.
# One exported snapshot supplies both the dump and the manifest counts.
# A second, newer recovery record can protect an older snapshot from stale data.
# The backup host needs only a pinned public fingerprint, never a decryption key.
# Stage on private encrypted storage, then publish a complete bundle by rename.
# Reserve space before starting. Never delete the last known good copy to make room.
# Only explicit prune mode removes bundles, after a verified recovery.
set -euo pipefail
umask 077
here=$(cd "$(dirname "$0")" && pwd -P)
die() { echo "Backup stopped: $1" >&2; exit 1; }
: "${BACKUP_DIR:?Set the private backup directory}"
[[ $BACKUP_DIR == /* && $BACKUP_DIR != / && ! -L $BACKUP_DIR ]] || die "absolute private directory required"
mkdir -p "$BACKUP_DIR"
dir=$(cd "$BACKUP_DIR" && pwd -P)
[[ $dir != / ]] || die "unsafe backup directory"
mkdir "$dir/.lock" || die "another backup or prune owns the lock"
trap 'rmdir "$dir/.lock"' EXIT

# Accept only our own completed names. Older copies stay untouched if verification is missing.
if [[ ${1:-} == --prune ]]; then
    shopt -s nullglob
    copies=("$dir"/copy-*)
    good=0
    for ((i=${#copies[@]}-1; i>=0; i--)); do
        entry=${copies[i]}
        [[ -d $entry && ! -L $entry && ${entry##*/} =~ ^copy-[0-9]{10}-[a-zA-Z0-9]{6}$ ]] || die "unknown bundle"
        [[ -f $entry/verified && ! -L $entry/verified ]] || continue
        hash=$(cd "$entry" && sha256sum database.gpg project.gpg ledger.gpg manifest.gpg | sha256sum | cut -d' ' -f1)
        [[ $hash == "$(head -n 1 "$entry/verified")" ]] || die "verified bundle changed"
        good=$((good+1))
        if (( good>2 )); then
            # Only fixed filenames in a checked, direct child of the selected directory.
            rm -- "$entry"/{database.gpg,project.gpg,ledger.gpg,manifest.gpg,verified}
            rmdir "$entry"
        fi
    done
    # Missing verification or an overdue last copy requires operator attention, never silent deletion.
    [[ -z $(find "$dir" -mindepth 1 -maxdepth 1 -type d -name 'copy-*' -mtime +29 -print -quit) ]] || die "retention review required"
    exit 0
fi

[[ $# == 0 ]] || die "unknown arguments"
: "${PGDATABASE:?Specify the source database}" "${PGHOST:?Specify the database host}"
: "${PROJECT_CONFIG_FILE:?Select public metadata}" "${BACKUP_RECIPIENT:?Set the verified public fingerprint}"
[[ $BACKUP_RECIPIENT =~ ^[A-Fa-f0-9]{40}$ ]] || die "expected a full fingerprint"
[[ -f $PROJECT_CONFIG_FILE && ! -L $PROJECT_CONFIG_FILE ]] || die "missing public configuration"
# A mistaken path to the secrets file must fail before any archive is written.
if grep -Ev '^(#.*|[[:space:]]*|(BASE_DOMAIN|BRAND_NAME|BRAND_LOGO|COLOR_MODE|GLASS_MODE|AUTHOR_NAME|AUTHOR_HANDLE|REPOSITORY_NAME)=.*)$' "$PROJECT_CONFIG_FILE" >/dev/null; then
    die "unexpected configuration key"
fi
grep -q '^BASE_DOMAIN=' "$PROJECT_CONFIG_FILE" || die "missing domain"
limit=${BACKUP_LIMIT_BYTES:-19327352832}
[[ $limit =~ ^[1-9][0-9]{0,10}$ ]] && ((limit<=19327352832)) || die "invalid retention budget"
sql=(psql -XqAt -v ON_ERROR_STOP=1)
size=$("${sql[@]}" -c "SELECT pg_database_size(current_database())+coalesce(sum(bytes),0) FROM platform.media" | tr -d '\r')
used=$(du -sk "$dir" | cut -f1)
free=$(df -Pk "$dir" | tail -1 | awk '{print $4}')
[[ $size =~ ^[0-9]+$ ]] && ((used*1024+size<limit && free*1024>size*3)) || die "insufficient capacity"

# All temporary plaintext stays in a private staging folder and is removed on exit.
work=$(mktemp -d "$dir/.work-XXXXXX")
trap 'rm -f -- "$work"/{database.dump,ledger,manifest,*.gpg,archive,hashes,names}; rmdir "$work" "$dir/.lock"' EXIT
encrypt() {
    gpg --no-options --batch --no-auto-key-retrieve --trust-model always --recipient "$BACKUP_RECIPIENT" \
        --output "$work/$2.gpg" --encrypt "$1"
}
# Keep this read-only transaction open until pg_dump has imported its snapshot.
coproc SNAPSHOT { "${sql[@]}"; }
reader=${SNAPSHOT[0]}
writer=${SNAPSHOT[1]}
printf '%s\n' 'BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;' 'SELECT pg_export_snapshot();' \
    "SELECT concat_ws('|',(SELECT max(version::int) FROM flyway_schema_history WHERE success),(SELECT count(*) FROM platform.users),(SELECT count(*) FROM platform.handles),(SELECT count(*) FROM platform.mail_messages));" >&"$writer"
IFS= read -rt 15 snapshot <&"$reader" || die "snapshot unavailable"
IFS= read -rt 15 counts <&"$reader" || die "manifest unavailable"
snapshot=${snapshot%$'\r'}
counts=${counts%$'\r'}
[[ $counts =~ ^[0-9]+\|[0-9]+\|[0-9]+\|[0-9]+$ ]] || die "invalid counts"
# The immutable filenames and checksum list use exactly the dump's snapshot.
[[ $snapshot =~ ^[0-9A-Fa-f-]+$ ]] || die "invalid snapshot token"
"${sql[@]}" -c "BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY; SET TRANSACTION SNAPSHOT '$snapshot';
    SELECT digest||'  '||id::text||'.jpg' FROM platform.media ORDER BY id; COMMIT;" | tr -d '\r' >"$work/hashes"
cut -c67- "$work/hashes" >"$work/names"
if [[ -s $work/names ]]; then
    [[ ${CV_MEDIA_DIR:-} == /* && -d $CV_MEDIA_DIR && ! -L $CV_MEDIA_DIR ]] || die "private media volume required"
    while IFS= read -r name; do
        [[ $name =~ ^[a-f0-9-]{36}\.jpg$ && -f $CV_MEDIA_DIR/$name && ! -L $CV_MEDIA_DIR/$name ]] || die "missing photo"
    done <"$work/names"
    (cd "$CV_MEDIA_DIR" && sha256sum --quiet -c "$work/hashes") || die "photo checksum mismatch"
fi
pg_dump --snapshot="$snapshot" -Fc --no-owner --no-privileges --lock-wait-timeout=5s \
    --exclude-table-data=platform.access_grants --exclude-table-data=platform.auth_tokens \
    --exclude-table-data=platform.pending_email_changes --exclude-table-data=public.oauth2_authorization \
    --exclude-table-data=platform.mcp_publish_requests --exclude-table-data=platform.mcp_dns_requests --exclude-table-data=platform.user_roles \
    --file="$work/database.dump"
printf 'COMMIT;\n\\q\n' >&"$writer"
pg_restore --list "$work/database.dump" >/dev/null
"${sql[@]}" -f "$here/ledger.sql" >"$work/ledger"
epoch=$(date +%s)
release=${RELEASE_ID:-$(git -C "$here" rev-parse HEAD)}
[[ $release =~ ^[a-f0-9]{7,64}$ ]] || die "invalid release reference"
# Keep the four encrypted bundle names stable. Only files referenced by the dump enter the tar.
printf '%s\n' "$counts" "$epoch" "$release" "media-v1" >"$work/manifest"
tar -cf "$work/archive" -C "$work" database.dump
if [[ -s $work/names ]]; then
    tar -rf "$work/archive" -C "$CV_MEDIA_DIR" --no-recursion --verbatim-files-from -T "$work/names"
fi
encrypt "$work/archive" database
encrypt "$PROJECT_CONFIG_FILE" project
encrypt "$work/ledger" ledger
encrypt "$work/manifest" manifest
(( $(du -sk "$dir" | cut -f1)*1024<=limit )) || die "staging budget exceeded"
bundle="$dir/copy-$epoch-${work##*-}"
mkdir "$bundle"
mv "$work"/*.gpg "$bundle/"
digest=$(cd "$bundle" && sha256sum database.gpg project.gpg ledger.gpg manifest.gpg | sha256sum | cut -d' ' -f1)
# Store this path and digest in separate trusted operator records. No secret values appear.
printf '%s %s\n' "$bundle" "$digest"
