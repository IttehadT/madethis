-- The private message is the only place where the text lives.
-- Each deliberate send has one receipt even if the HTTP response is lost.
-- A deleted message leaves a short-lived charge so deletion cannot reset limits.
-- Alias and owner UUIDs are pseudonymous accounting keys with a 31-day lifetime.
-- Keep provider attempts separate to bound even retries within the free budget.
-- One guard row serializes short reservations across different senders.
-- No row lock is held while the relay is contacted.
CREATE TABLE platform.mail_budget (singleton boolean PRIMARY KEY CHECK(singleton));
INSERT INTO platform.mail_budget VALUES (true);

CREATE TABLE platform.outbound_mail (
    id uuid PRIMARY KEY, -- Immutable receipt also used in the Message-ID header.
    owner_id uuid NOT NULL, alias_id uuid NOT NULL, revision bigint NOT NULL,
    message_id uuid UNIQUE REFERENCES platform.mail_messages(id) ON DELETE SET NULL,
    request_key uuid NOT NULL, payload_hash varchar(64) NOT NULL, recipient_hash varchar(64) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(), due timestamptz NOT NULL DEFAULT now(),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 3),
    state text NOT NULL DEFAULT 'QUEUED' CHECK (state IN ('QUEUED','SUBMITTING','ACCEPTED','REJECTED',
        'BOUNCED','COMPLAINT','CANCELLED','UNCERTAIN','DELIVERED')),
    UNIQUE(owner_id,request_key)
);
CREATE INDEX outbound_due ON platform.outbound_mail(state,due);
CREATE INDEX outbound_account ON platform.outbound_mail(owner_id,created_at);
CREATE INDEX outbound_expiry ON platform.outbound_mail(created_at);
CREATE TABLE platform.mail_attempts (
    receipt uuid NOT NULL REFERENCES platform.outbound_mail(id) ON DELETE CASCADE,
    attempted_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX recent_attempts ON platform.mail_attempts(attempted_at);
CREATE TABLE platform.mail_suppressions (
    recipient_hash varchar(64) PRIMARY KEY,
    reason text NOT NULL CHECK (reason IN ('BOUNCED','COMPLAINT','REJECTED')),
    expires_at timestamptz NOT NULL
);
