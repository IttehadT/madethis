-- Run as the database owner after Flyway has finished, with psql ON_ERROR_STOP.
-- The runtime role can use tables but cannot change the schema or migration log.
-- Give the web process no way to grant ADMIN or override operator holds.
-- Local simulations never run on a real release, so their storage stays private.
-- Reapplying these grants after each migration covers only reviewed tables.
-- The whole change commits together. A missing table rolls back every grant.
-- Registration and provider admissions remain closed until the release review.
BEGIN;
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA platform TO :"runtime";
GRANT SELECT ON platform.user_roles, platform.controls, platform.capacity TO :"runtime";
GRANT SELECT, INSERT, UPDATE, DELETE ON
    platform.users, platform.auth_identities, platform.auth_tokens, platform.access_grants,
    platform.pending_email_changes, platform.account_mail_attempts, platform.handles,
    platform.dns_inventory, platform.dns_jobs, platform.handle_suspensions,
    platform.email_aliases, platform.mail_messages, platform.mail_verifications,
    platform.routing_capacity, platform.mail_events, platform.mail_budget,
    platform.outbound_mail, platform.mail_attempts, platform.mail_suppressions,
    platform.mail_feedback, platform.mcp_dns_requests, platform.mcp_publish_requests, public.oauth2_authorization,
    platform.publications, platform.media, platform.media_removals, platform.reports, platform.deletions, platform.cvs TO :"runtime";
GRANT USAGE ON ALL SEQUENCES IN SCHEMA platform TO :"runtime";
UPDATE platform.controls SET hold_signup=true, hold_alias=true, hold_external=true,
    hold_send=true, hold_mcp=true;
COMMIT;
