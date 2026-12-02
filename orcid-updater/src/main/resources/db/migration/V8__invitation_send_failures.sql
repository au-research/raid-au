-- An invitation whose email could not be sent: the mail server rejected the address, the stored
-- address could not be decrypted, or the invitation expired before the email could be sent.
-- The contributor's status is then AUTHENTICATION_FAILED. The address is deleted, like a sent one's.
ALTER TABLE invitation
    ADD COLUMN send_failed_at timestamptz,
    ADD CONSTRAINT invitation_failed_is_unsent
        CHECK (send_failed_at IS NULL OR (sent_at IS NULL AND email_encrypted IS NULL));

-- How invitation sending is going, across every instance: the run of service failures since the
-- last email the mail server accepted. Operators are alerted when the run reaches the configured
-- threshold. One row only.
CREATE TABLE invitation_send_health
(
    id                   boolean PRIMARY KEY DEFAULT true CHECK (id),
    consecutive_failures integer     NOT NULL DEFAULT 0,
    last_failure         text,
    last_failure_at      timestamptz,
    last_success_at      timestamptz
);

INSERT INTO invitation_send_health DEFAULT VALUES;
