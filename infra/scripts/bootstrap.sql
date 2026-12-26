-- Use only on an empty installation and never during an upgrade.
-- The cluster administrator creates separate migration and web logins.
-- psql quotes identifiers with double quotes and passwords as SQL literals.
-- The deployer supplies these variables privately through standard input.
-- No CREATE ROLE permission reaches either application process.
-- The schema owner can run migrations. The web login gets data privileges later.
-- On any error ON_ERROR_STOP aborts and the transaction rolls back.
BEGIN;
SET LOCAL password_encryption = 'scram-sha-256';
CREATE ROLE :"owner" LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'migration_password';
CREATE ROLE :"runtime" LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'app_password';
ALTER DATABASE :"database" OWNER TO :"owner";
REVOKE ALL ON DATABASE :"database" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"database" TO :"runtime";
COMMIT;
