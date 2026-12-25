/*
 * One row charges one account notification to the installation's free allowance.
 * Insert the reservation and the token digest together before contacting a provider.
 * If the process stops after sending, the RESERVED row still counts against the cap.
 * A separate update records the outcome without storing any part of the message.
 * There is deliberately no account foreign key. Deleting a user cannot refund a send.
 * The application removes attempts older than the rolling window on the next request.
 * A provider cooldown survives a restart because retry_at lives in PostgreSQL.
 */
CREATE TABLE platform.account_mail_attempts ( -- Only the account mail service writes here.
    request_id uuid PRIMARY KEY, -- Also the opaque idempotency key sent to the provider.
    purpose varchar(24) NOT NULL CHECK (purpose IN ('VERIFY_EMAIL', 'RESET_PASSWORD')),
    attempted_at timestamptz NOT NULL DEFAULT statement_timestamp(), -- Database clock at reservation.
    status varchar(16) NOT NULL DEFAULT 'RESERVED', -- Delivery may still be in progress.
    retry_at timestamptz, -- A null value means this attempt imposes no pause.
    CONSTRAINT account_mail_status CHECK ( -- Only store known, non-personal outcomes.
        status IN ('RESERVED', 'CAPTURED', 'ACCEPTED', 'REJECTED', 'THROTTLED', 'UNKNOWN')
    ),
    CONSTRAINT account_mail_pause CHECK ( -- Only a provider throttle can suspend further sends.
        (status = 'THROTTLED') = (retry_at IS NOT NULL)
    )
);

-- The index helps remove expired rows. Counting the live window examines at most 2,700 rows.
CREATE INDEX account_mail_age_idx ON platform.account_mail_attempts (attempted_at);
