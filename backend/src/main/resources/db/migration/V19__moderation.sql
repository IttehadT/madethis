-- A report refers to a specific claim, never to the next owner of its spelling.
-- Collect a category only. There is no place to enter addresses or private mail.
-- Repeated submissions of a category share one row so the queue stays bounded.
-- Decisions contain opaque identifiers and expire with the suspension audit.
-- The maintenance role bootstraps administrators through a private SQL command.
-- No HTTP endpoint can grant the administrator role.
CREATE TABLE platform.reports (
    handle_id uuid NOT NULL REFERENCES platform.handles(id) ON DELETE CASCADE,
    reason text NOT NULL CHECK (reason IN ('ABUSE','PHISHING','SPAM')),
    reported_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(handle_id,reason)
);
CREATE INDEX report_expiry ON platform.reports(reported_at);
ALTER TABLE platform.handle_suspensions
    DROP CONSTRAINT handle_suspensions_reason_check,
    ADD CONSTRAINT moderation_reason CHECK (reason IN ('ABUSE','PHISHING','SPAM','RESTORE','DISMISS'));
CREATE INDEX decision_handle ON platform.handle_suspensions(handle_id,decided_at DESC);
