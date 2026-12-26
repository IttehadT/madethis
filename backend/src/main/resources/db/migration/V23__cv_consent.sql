-- Older clients received profile:read for website status only.
-- Existing grants and pending approvals must never inherit private draft access.
-- PostgreSQL fills the new column with false on every pre-existing row.
-- The second statement changes the default only for future authorization rows.
-- New consent text explicitly describes the private CV and separate write scope.
-- An older connection can keep using its original tools or reconnect to review.
ALTER TABLE public.oauth2_authorization ADD COLUMN cv_consent boolean NOT NULL DEFAULT false;
ALTER TABLE public.oauth2_authorization ALTER COLUMN cv_consent SET DEFAULT true;
