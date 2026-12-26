-- Store metadata in PostgreSQL. Keep processed JPEGs on the private file volume.
-- A random identifier is both a storage key and the only allowed draft reference.
-- Ten files at most per account bound staging as well as the 10 MiB byte quota.
-- Removing a row immediately removes read access, even during provider cleanup.
-- A durable deletion queue survives a crash between the commit and filesystem work.
-- This table contains no file supplied by a user and no original filename.
CREATE TABLE platform.media (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES platform.users(id) ON DELETE CASCADE,
    bytes integer NOT NULL CHECK(bytes BETWEEN 1 AND 1048576),
    width integer NOT NULL CHECK(width BETWEEN 1 AND 1024),
    height integer NOT NULL CHECK(height BETWEEN 1 AND 1024),
    digest text NOT NULL CHECK(digest ~ '^[a-f0-9]{64}$'),
    created_at timestamptz NOT NULL DEFAULT statement_timestamp()
);
CREATE INDEX media_owner ON platform.media(user_id);
CREATE INDEX media_age ON platform.media(created_at);
CREATE TABLE platform.media_removals (id uuid PRIMARY KEY);
CREATE FUNCTION platform.queue_media_removal() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO platform.media_removals(id) VALUES (OLD.id) ON CONFLICT DO NOTHING;
    RETURN OLD;
END;
$$;
CREATE TRIGGER remove_private_file AFTER DELETE ON platform.media
FOR EACH ROW EXECUTE FUNCTION platform.queue_media_removal();
