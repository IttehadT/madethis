-- A pending signup does not own its email. Keep the submitted casing for delivery
-- and derive the comparison key here so every writer uses the same ASCII policy.
CREATE TABLE platform.users (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    email varchar(254) COLLATE "C" NOT NULL,
    email_normalized varchar(254) COLLATE "C" GENERATED ALWAYS AS (lower(email)) STORED,
    email_verified_at timestamptz,
    password_hash varchar(512),
    status varchar(16) NOT NULL DEFAULT 'PENDING',
    created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    updated_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),

    -- A bounded storage check. Signup validates mail syntax and proves ownership separately.
    CONSTRAINT users_email_shape CHECK (email ~ '^[!-~]+$' AND email ~ '^[^@]+@[^@]+$'),
    CONSTRAINT users_password_encoding CHECK (
        password_hash IS NULL OR password_hash LIKE '$argon2id$%'
    ),
    CONSTRAINT users_status CHECK (status IN ('PENDING', 'ACTIVE', 'SUSPENDED')),
    CONSTRAINT users_verification CHECK ((status = 'PENDING') = (email_verified_at IS NULL)),
    CONSTRAINT users_update_time CHECK (updated_at >= created_at)
);

-- Both an insert and a pending-to-active update compete here. A suspended account
-- retains ownership. No application-side lookup can decide a simultaneous race.
CREATE UNIQUE INDEX users_verified_email_uq ON platform.users (email_normalized)
    WHERE email_verified_at IS NOT NULL;

-- The issuer defines its own opaque subject namespace. Never merge on a display name.
CREATE TABLE platform.auth_identities (
    provider varchar(64) COLLATE "C" NOT NULL CHECK (provider ~ '^[a-z][a-z0-9_-]*$'),
    subject varchar(255) COLLATE "C" NOT NULL CHECK (subject !~ '[[:cntrl:]]' AND btrim(subject) <> ''),
    user_id uuid NOT NULL REFERENCES platform.users(id) ON DELETE CASCADE,
    created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    PRIMARY KEY (provider, subject)
);
CREATE INDEX auth_identities_owner_idx ON platform.auth_identities (user_id);

-- Ordinary access follows verified account status. Only the operator bootstrap
-- may add elevated grants. Do not give the production web role write access here.
CREATE TABLE platform.user_roles (
    user_id uuid NOT NULL REFERENCES platform.users(id) ON DELETE CASCADE,
    role varchar(16) NOT NULL CHECK (role = 'ADMIN'),
    granted_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    PRIMARY KEY (user_id, role)
);
REVOKE ALL ON platform.user_roles FROM PUBLIC;

-- Store only the SHA-256 digest of a random link secret. The hash is also the
-- lookup key. Time limits cap the damage of an accidentally overlong lifetime.
CREATE TABLE platform.auth_tokens (
    token_hash bytea PRIMARY KEY CHECK (octet_length(token_hash) = 32),
    user_id uuid NOT NULL REFERENCES platform.users(id) ON DELETE CASCADE,
    purpose varchar(24) NOT NULL CHECK (purpose IN ('VERIFY_EMAIL', 'RESET_PASSWORD')),
    created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    expires_at timestamptz NOT NULL,
    consumed_at timestamptz,
    CONSTRAINT auth_tokens_lifetime CHECK (
        expires_at > created_at AND expires_at <= created_at +
        CASE purpose
            WHEN 'VERIFY_EMAIL' THEN interval '24 hours'
            WHEN 'RESET_PASSWORD' THEN interval '30 minutes'
        END
    ),
    CONSTRAINT auth_tokens_consumption CHECK (
        consumed_at IS NULL OR (consumed_at >= created_at AND consumed_at < expires_at)
    )
);

-- Account deletion and link invalidation use the owner key. Expiry cleanup
-- must be able to select the oldest rows in bounded batches.
CREATE INDEX auth_tokens_owner_idx ON platform.auth_tokens (user_id, purpose);
CREATE INDEX auth_tokens_expiry_idx ON platform.auth_tokens (expires_at);
