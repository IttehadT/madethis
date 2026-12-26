-- Run through a private database operator session after checking the account.
-- Provide the immutable account ID and an explicit action in transaction-local settings.
-- The application role must have SELECT only on user_roles.
-- A typo, unverified user, missing confirmation or repeat operation fails closed.
-- Lock the account before changing its privileges.
-- End all old sessions and OAuth connections so an old cookie cannot gain power.
-- Run this inside BEGIN and COMMIT as shown in the build guide.
DO $admin$
DECLARE
    target uuid := current_setting('madethis.admin_id')::uuid;
    decision text := current_setting('madethis.admin_action');
BEGIN
    PERFORM 1 FROM platform.users WHERE id=target AND email_verified_at IS NOT NULL
        AND status='ACTIVE' FOR UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Verified active account required'; END IF;
    IF decision='GRANT ADMIN' THEN
        INSERT INTO platform.user_roles(user_id,role) VALUES (target,'ADMIN');
    ELSIF decision='REVOKE ADMIN' THEN
        DELETE FROM platform.user_roles WHERE user_id=target AND role='ADMIN';
        IF NOT FOUND THEN RAISE EXCEPTION 'No administrator grant'; END IF;
    ELSE
        RAISE EXCEPTION 'Explicit role decision required';
    END IF;
    DELETE FROM platform.access_grants WHERE user_id=target;
END
$admin$;
