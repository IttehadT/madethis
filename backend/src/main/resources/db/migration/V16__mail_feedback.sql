-- A trusted operator reconciles verified provider events by receipt UUID.
-- The browser cannot post email addresses or manufacture provider outcomes.
-- Keep evidence outside the app. No diagnostic or message text belongs here.
-- The primary key makes repeated imports of the same event harmless.
-- Removing old receipts also expires the pending event metadata.
-- Submission checks the pending feedback before starting the next job.
CREATE TABLE platform.mail_feedback (
    receipt uuid REFERENCES platform.outbound_mail(id) ON DELETE CASCADE,
    outcome text NOT NULL CHECK(outcome IN ('BOUNCED','COMPLAINT','DELIVERED')),
    PRIMARY KEY(receipt,outcome)
);
