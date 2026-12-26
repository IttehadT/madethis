#!/usr/bin/env bash
# Use the disposable migration test database only as a schema source.
# Create new loopback databases for this run. No existing database is replaced.
# Seed one erased, one suspended and one surviving website plus a former mail name.
# Capture an older dump and a newer recovery record with independent fingerprints.
# A lost key and damaged archive must fail before creating a target.
# Check both counts and privacy after recovery and exercise retention.
# Leave the synthetic databases isolated for inspection. No public services run.
set -euo pipefail
umask 077
[[ $PGHOST == 127.0.0.1 && $PGDATABASE == madethis_test && $PGPORT == 55438 ]] || exit 2
here=$(cd "$(dirname "$0")" && pwd -P)
root=$(cd "$here/../.." && pwd -P)
mkdir -p "$root/.local"
run=$(mktemp -d "$root/.local/recovery-lab-XXXXXX")
export BACKUP_DIR="$run/backups" RESTORE_TMP="$run" PROJECT_CONFIG_FILE="$root/config/project.env"
export GNUPGHOME="$run/keys"
mkdir "$GNUPGHOME" "$run/empty-keys"
# Only this disposable test key is unprotected. A real private key belongs offline.
gpg --batch --pinentry-mode loopback --passphrase '' --quick-generate-key 'Recovery lab <restore@example.test>' default default 1d 2>"$run/keygen.log"
BACKUP_RECIPIENT=$(gpg --batch --with-colons --list-secret-keys 2>/dev/null | awk -F: '/^fpr:/{print $10;exit}')
export BACKUP_RECIPIENT
id="$(date +%s)_$RANDOM"
source_db="lab_$id"
target="restore_$id"
createdb --maintenance-db=postgres --template=template0 "$source_db"
# Only schema and the reviewed migration history cross into the rehearsal source.
pg_dump --schema-only --no-owner --no-privileges | psql -Xq -d "$source_db" -v ON_ERROR_STOP=1
pg_dump --data-only --no-owner -t public.flyway_schema_history | psql -Xq -d "$source_db" -v ON_ERROR_STOP=1
export PGDATABASE="$source_db"
sql=(psql -XqAt -v ON_ERROR_STOP=1)
"${sql[@]}" <<'SQL'
INSERT INTO platform.controls DEFAULT VALUES;
INSERT INTO platform.users(email,email_verified_at,status)
SELECT label||'@example.test',now(),'ACTIVE' FROM unnest(ARRAY['erased','suspended','survivor','past-mail','withdrawn','replaced']) label;
INSERT INTO platform.handles(user_id,handle) SELECT id,split_part(email,'@',1) FROM platform.users;
INSERT INTO platform.access_grants(user_id,kind,method) SELECT id,'BROWSER','password' FROM platform.users;
INSERT INTO platform.email_aliases(handle_id,owner_id,scope,state,destination)
    SELECT id,user_id,gen_random_uuid(),'READY','lab@example.test' FROM platform.handles WHERE handle='survivor';
INSERT INTO platform.mail_messages(alias_id,folder,peer,subject,body,delivery)
    SELECT handle_id,'inbox','lab@example.test','Sample','Synthetic mail','RECEIVED' FROM platform.email_aliases;
SQL

# Use different synthetic bytes so restoring another owner's file fails the comparison.
export CV_MEDIA_DIR="$run/photos"
mkdir "$CV_MEDIA_DIR"
for owner in survivor erased suspended; do
    photo=$("${sql[@]}" -c "SELECT user_id FROM platform.handles WHERE handle='$owner'" | tr -d '\r')
    file="$CV_MEDIA_DIR/$photo.jpg"
    printf 'synthetic bytes for %s' "$owner" >"$file"
    digest=$(sha256sum "$file" | cut -d' ' -f1)
    "${sql[@]}" -c "INSERT INTO platform.media VALUES ('$photo','$photo',$(stat -c%s "$file"),1,1,'$digest',now());
        INSERT INTO platform.cvs(user_id,schema_version,draft,draft_revision)
        VALUES ('$photo',1,jsonb_build_object('schemaVersion',1,'personal',jsonb_build_object('photoId','$photo'::text)),1);"
    if [[ $owner == survivor ]]; then keep="$photo.jpg"; fi
done
# Older public copies include a photo reference and two independent changes on active accounts.
"${sql[@]}" -c "INSERT INTO platform.publications(handle_id,user_id,revision,snapshot,photo_id)
    SELECT h.id,h.user_id,1,'{}',m.id FROM platform.handles h LEFT JOIN platform.media m ON m.user_id=h.user_id
    WHERE h.handle<>'past-mail';"
if CV_MEDIA_DIR="$run/empty-keys" bash "$here/backup.sh" 2>"$run/missing.log"; then exit 7; fi
grep -q 'missing photo' "$run/missing.log"
# Keep the trusted digests separately from their corresponding bundles in this lab.
capture() {
    local record
    record=$(bash "$here/backup.sh")
    path=${record% *}
    hash=${record##* }
}
capture
old=$path
old_hash=$hash
"${sql[@]}" <<'SQL'
INSERT INTO platform.deletions(owner_id) SELECT user_id FROM platform.handles WHERE handle='erased';
UPDATE platform.handles SET status='SUSPENDED' WHERE handle='suspended';
DELETE FROM platform.media WHERE user_id=(SELECT user_id FROM platform.handles WHERE handle='suspended');
DELETE FROM platform.publications WHERE user_id=(SELECT user_id FROM platform.handles WHERE handle='withdrawn');
UPDATE platform.publications SET id=gen_random_uuid(),revision=2
    WHERE user_id=(SELECT user_id FROM platform.handles WHERE handle='replaced');
UPDATE platform.handles SET status='RETIRED',mail_used=true,user_id=NULL WHERE handle='past-mail';
SQL
sleep 1
capture
new=$path
new_hash=$hash
if BACKUP_LIMIT_BYTES=1 bash "$here/backup.sh" 2>"$run/space.log"; then exit 3; fi
grep -q 'insufficient capacity' "$run/space.log"
if GNUPGHOME="$run/empty-keys" bash "$here/restore.sh" "$target" "$old" "$old_hash" "$new" "$new_hash" 2>"$run/key.log"; then exit 4; fi
grep -Eiq 'secret key|decryption failed' "$run/key.log"
mkdir "$run/damaged"
cp "$old"/*.gpg "$run/damaged/"
printf 'damage' >>"$run/damaged/database.gpg"
if bash "$here/restore.sh" "$target" "$run/damaged" "$old_hash" "$new" "$new_hash" 2>"$run/damage.log"; then exit 5; fi
grep -q 'checksum mismatch' "$run/damage.log"
echo 'Capacity, missing key and checksum guards passed.'
bash "$here/restore.sh" "$target" "$old" "$old_hash" "$new" "$new_hash"
result=$(psql -XqAt -d "$target" -v ON_ERROR_STOP=1 -c "SELECT
    NOT EXISTS(SELECT 1 FROM platform.users WHERE email='erased@example.test')
    AND EXISTS(SELECT 1 FROM platform.handles WHERE handle='suspended' AND status='SUSPENDED')
    AND EXISTS(SELECT 1 FROM platform.handles WHERE handle='past-mail' AND status='RETIRED')
    AND EXISTS(SELECT 1 FROM platform.handles WHERE handle='survivor' AND status='ACTIVE')
    AND (SELECT count(*) FROM platform.publications)=1
    AND EXISTS(SELECT 1 FROM platform.publications p JOIN platform.handles h ON p.handle_id=h.id
               WHERE h.handle='survivor' AND p.photo_id IS NOT NULL)
    AND (SELECT count(*) FROM platform.cvs)=2
    AND (SELECT count(*) FROM platform.media)=1
    AND (SELECT count(*) FROM platform.cvs WHERE draft#>>'{personal,photoId}' IS NOT NULL)=1
    AND (SELECT count(*) FROM platform.mail_messages)=1
    AND (SELECT count(*) FROM platform.access_grants)=0" | tr -d '\r')
[[ $result == t ]]
cmp "$CV_MEDIA_DIR/$keep" "$run/$target-photos/$keep"
[[ $(find "$run/$target-photos" -name '*.jpg' | wc -l) == 1 ]]
echo 'Verified only current consent survives withdrawal, replacement, suspension and account erasure.'
if bash "$here/restore.sh" "$target" "$old" "$old_hash" "$new" "$new_hash" 2>"$run/existing.log"; then exit 6; fi
grep -qi 'already exists' "$run/existing.log"
# Verify two newer bundles before pruning the oldest synthetic backup.
bash "$here/restore.sh" "${target}_next" "$new" "$new_hash" "$new" "$new_hash"
capture
bash "$here/restore.sh" "${target}_last" "$path" "$hash" "$path" "$hash"
# Upgrade preflight also needs a release, archive timestamp and schema taken from the decrypted manifest.
mapfile -t proof <"$path/verified"
[[ ${proof[0]} == "$hash" && ${proof[1]} == "$(git -C "$root" rev-parse HEAD)" ]]
[[ ${path##*/} == "copy-${proof[2]}-"* && ${proof[3]} == "$("${sql[@]}" -c 'SELECT max(version::int) FROM flyway_schema_history WHERE success' | tr -d '\r')" ]]
bash "$here/backup.sh" --prune
[[ ! -e $old && -f $new/verified && -f $path/verified ]]
echo 'Stale snapshot, account deletion, suspension, retirement, mailbox, session, target and retention checks passed.'
