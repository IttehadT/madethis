-- The claim, rather than its spelling, owns a private mailbox.
-- A replacement claim can never inherit the predecessor's messages.
-- Keep the permanent retirement fact even after a forwarding address is removed.
-- The composite key also stops accidental reassignment before cleanup.
-- Quotas count both folders and count bytes in the database's UTF-8 encoding.
-- Only safe text survives parsing. Neither raw mail nor attachments have a column.
-- Provider routing, inbound events and outbound charges have independent lifetimes.
ALTER TABLE platform.handles ADD COLUMN mail_used boolean NOT NULL DEFAULT false,
    ADD CONSTRAINT claim_owner UNIQUE (id,user_id);

CREATE TABLE platform.email_aliases (
    handle_id uuid PRIMARY KEY,
    owner_id uuid NOT NULL UNIQUE,
    FOREIGN KEY (handle_id,owner_id) REFERENCES platform.handles(id,user_id),
    revision bigint NOT NULL DEFAULT 1 CHECK (revision>0), -- Changes invalidate outstanding resolutions.
    state text NOT NULL DEFAULT 'VERIFYING' CHECK (state IN
        ('VERIFYING','READY','ACTIVATING','ACTIVE','DISABLING','DISABLED','FAILED')),
    destination varchar(254), -- Private external mailbox only.
    destination_id varchar(128), rule_id varchar(128) UNIQUE,
    verified_at timestamptz, -- Only a provider read can set this field.
    scope uuid NOT NULL, -- An installation change requires deliberate migration.
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 5),
    due timestamptz NOT NULL DEFAULT now(),
    lease uuid, lease_until timestamptz,
    operation text CHECK (operation IN ('VERIFY','ACTIVATE','REMOVE')),
    started_at timestamptz NOT NULL DEFAULT now(),
    pruned bigint NOT NULL DEFAULT 0,
    CHECK (state='DISABLED' OR destination IS NOT NULL),
    CHECK (state<>'ACTIVE' OR (verified_at IS NOT NULL AND rule_id IS NOT NULL AND destination_id IS NOT NULL))
);
-- One platform alias can claim a given external destination at a time.
CREATE UNIQUE INDEX unique_forwarding_destination ON platform.email_aliases(lower(destination)) WHERE destination IS NOT NULL;
CREATE INDEX route_work ON platform.email_aliases(due) WHERE operation IS NOT NULL;

CREATE TABLE platform.mail_messages (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    alias_id uuid NOT NULL REFERENCES platform.email_aliases(handle_id) ON DELETE CASCADE,
    folder text NOT NULL CHECK (folder IN ('inbox','sent')),
    peer varchar(254) NOT NULL, -- Envelope sender for incoming mail, recipient for outgoing.
    reply_to varchar(254), reference_id varchar(254),
    subject varchar(200) NOT NULL,
    body text NOT NULL CHECK (octet_length(body)<=65536),
    bytes integer GENERATED ALWAYS AS (octet_length(body)+octet_length(subject)+octet_length(peer)
        +coalesce(octet_length(reply_to),0)+coalesce(octet_length(reference_id),0)) STORED,
    omitted boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(), read_at timestamptz,
    delivery text NOT NULL CHECK (delivery IN ('RECEIVED','FORWARDING','FORWARDED','FORWARD_FAILED','UNCERTAIN',
        'QUEUED','SUBMITTING','ACCEPTED','REJECTED','CANCELLED','BOUNCED','COMPLAINT','DELIVERED'))
);
-- Sort ties deterministically and support expiry without scanning bodies.
CREATE INDEX mail_page ON platform.mail_messages(alias_id,folder,created_at DESC,id DESC);
CREATE INDEX mail_expiry ON platform.mail_messages(created_at);

-- Count verification attempts even if the destination is removed immediately.
CREATE TABLE platform.mail_verifications (
    owner_id uuid NOT NULL REFERENCES platform.users(id) ON DELETE CASCADE,
    requested_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX verification_expiry ON platform.mail_verifications(requested_at);
