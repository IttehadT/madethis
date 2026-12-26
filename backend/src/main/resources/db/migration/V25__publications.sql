-- A website has one current public copy, independent of the editable draft.
-- Bump the approval key on every change to prevent replay of an earlier consent.
-- An external switch, release or suspension deletes the public copy immediately.
-- Triggers run inside the transaction that changed the website. Rollback restores both.
-- Composite references bind the approved photo and the website to the same owner.
-- The private photo key lives outside the filtered JSON returned to visitors.
-- A backup restore must recheck the latest list of approved publication IDs.
ALTER TABLE platform.handles ADD COLUMN publication_key uuid NOT NULL DEFAULT gen_random_uuid();
ALTER TABLE platform.handles ADD UNIQUE (id,user_id);
ALTER TABLE platform.media ADD UNIQUE (id,user_id);
CREATE TABLE platform.publications (
    handle_id uuid PRIMARY KEY,
    user_id uuid NOT NULL UNIQUE,
    id uuid NOT NULL UNIQUE DEFAULT gen_random_uuid(),
    revision bigint NOT NULL CHECK (revision>0),
    snapshot jsonb NOT NULL CHECK (jsonb_typeof(snapshot)='object' AND octet_length(snapshot::text)<=256000),
    photo_id uuid,
    published_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    FOREIGN KEY (handle_id,user_id) REFERENCES platform.handles(id,user_id) ON DELETE CASCADE,
    FOREIGN KEY (photo_id,user_id) REFERENCES platform.media(id,user_id)
);
CREATE FUNCTION platform.withdraw_publication() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.status <> 'ACTIVE' OR NEW.desired_mode <> 'HOSTED' OR NEW.applied_mode <> 'HOSTED'
        OR NEW.user_id IS DISTINCT FROM OLD.user_id OR NEW.handle <> OLD.handle THEN
        DELETE FROM platform.publications WHERE handle_id=OLD.id;
        NEW.publication_key := gen_random_uuid();
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER withdraw_on_change BEFORE UPDATE OF status,desired_mode,applied_mode,user_id,handle
    ON platform.handles FOR EACH ROW EXECUTE FUNCTION platform.withdraw_publication();
