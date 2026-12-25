-- The account restriction survives removal of the handle's user_id.
-- A released name stays in platform.handles until its own hold expires.
-- A person cannot evade the delay by picking a different spelling.
-- Conversely a different account must wait for that particular name.
-- A null deadline means the user has never completed a release.
-- Expired timestamps can stay in place because every check uses database time.
-- This column contains no previously owned name or external routing details.
ALTER TABLE platform.users ADD COLUMN claim_after timestamptz; -- One independent deadline per account.
