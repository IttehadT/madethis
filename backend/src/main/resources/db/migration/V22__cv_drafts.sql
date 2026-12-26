-- Each account may keep one private draft, even without a claimed handle.
-- A missing row means revision zero. Only the first successful save creates it.
-- JSONB stores the form as one editable document with an explicit format version.
-- A revision belongs to this particular owner. It advances on every successful write.
-- The rolling save budget travels with the row so a restart cannot reset it.
-- Deleting the account also deletes this private document.
-- Published copies will have their own approval path and lifetime.
CREATE TABLE platform.cvs (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL UNIQUE REFERENCES platform.users(id) ON DELETE CASCADE,
    schema_version integer NOT NULL CHECK (schema_version = 1),
    draft jsonb NOT NULL CHECK (jsonb_typeof(draft) = 'object'),
    draft_revision bigint NOT NULL CHECK (draft_revision BETWEEN 1 AND 9007199254740991),
    saved_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    saves timestamptz[] NOT NULL DEFAULT '{}' CHECK (cardinality(saves) <= 30),
    CHECK (draft ? 'schemaVersion' AND draft->'schemaVersion' = to_jsonb(schema_version)),
    -- Also bound PostgreSQL's canonical representation, which adds whitespace.
    CHECK (octet_length(draft::text) <= 256000)
);
