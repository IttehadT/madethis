-- Keep application tables in a dedicated namespace. Flyway records this version
-- in its history table and takes the database lock when two instances start.
-- Account, handle and CV tables arrive with their respective business constraints.
CREATE SCHEMA platform;
