-- Recovery only. The caller must open a transaction in an isolated restore database.
-- Load the verified latest record into a TEMP table named recovery(kind,identity,label).
-- Never run live provider workers until a human reconciles ownership and inventory.
-- Every restored grant, link and unverified client permission must be invalidated.
-- Keep stale destinations offline and stop pending submissions from being resent.
-- A missing, reused or retired label remains quarantined for operator review.
-- Replaying twice cannot give back access or duplicate an account or handle.
DELETE FROM platform.access_grants;
DELETE FROM oauth2_authorization;
DELETE FROM platform.auth_tokens;
DELETE FROM platform.user_roles;
DELETE FROM platform.mcp_dns_requests;
UPDATE platform.outbound_mail SET state='CANCELLED' WHERE state='QUEUED';
UPDATE platform.outbound_mail SET state='UNCERTAIN' WHERE state='SUBMITTING';
UPDATE platform.mail_messages SET delivery='CANCELLED' WHERE delivery='QUEUED';
UPDATE platform.mail_messages SET delivery='UNCERTAIN' WHERE delivery='SUBMITTING';
DELETE FROM platform.dns_inventory;
DELETE FROM platform.routing_capacity;
-- All old work requires reconciliation. No restored credential can silently restart a transfer.
UPDATE platform.dns_jobs SET state='FAILED',error='RESTORE_REVIEW',lease=NULL,lease_until=NULL;
UPDATE platform.email_aliases SET state='FAILED',operation=NULL,lease=NULL,lease_until=NULL
    WHERE state<>'DISABLED';
DELETE FROM platform.mail_events;

INSERT INTO platform.deletions(owner_id)
    SELECT identity FROM recovery WHERE kind='DELETE' ON CONFLICT DO NOTHING;
-- Hold every affected spelling. The encrypted source snapshot preserves the old operational inventory.
CREATE TEMP TABLE quarantine ON COMMIT DROP AS
    SELECT h.id FROM platform.handles h LEFT JOIN recovery r ON r.label=h.handle
    WHERE h.user_id IN (SELECT owner_id FROM platform.deletions)
       OR (r.label IS NOT NULL AND (r.kind IN ('HELD','RETIRED','CLEANUP') OR h.id<>r.identity));
DELETE FROM platform.email_aliases WHERE handle_id IN (SELECT id FROM quarantine);
DELETE FROM platform.dns_jobs WHERE handle_id IN (SELECT id FROM quarantine);
UPDATE platform.handles SET status='RETIRED',blocked=true,user_id=NULL,hold_until=NULL,
    desired_mode='HOSTED',applied_mode='HOSTED'
    WHERE id IN (SELECT id FROM quarantine);
DROP TABLE quarantine;
DELETE FROM platform.users WHERE id IN (SELECT owner_id FROM platform.deletions);
-- Preserve the original owner of an existing suspension for a later reviewed restoration.
UPDATE platform.handles h SET status='SUSPENDED' FROM recovery r
    WHERE r.kind='SUSPENDED' AND r.identity=h.id AND h.user_id IS NOT NULL;
UPDATE platform.handles h SET mail_used=true FROM recovery r
    WHERE r.kind='MAIL' AND r.identity=h.id;
INSERT INTO platform.handles(handle,status,blocked)
    SELECT label,'RETIRED',true FROM recovery WHERE label IS NOT NULL
    ON CONFLICT(handle) DO NOTHING;
