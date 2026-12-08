-- The invitation email waits until the RAiD's landing page is live, so an invitation is stored
-- before its email is sent.
--
-- While it waits, the invitation holds the address encrypted (orcid-updater.link-encryption-key,
-- invitation id as associated data) and has no link token. When the email is sent, the token is
-- issued, the encrypted address is deleted and the expiry is reset to run from the send. While it
-- waits, expires_at is a provisional upper bound (wait limit plus expiry), so the existing
-- "pending" and expiry queries treat a waiting invitation as pending.

ALTER TABLE invitation
    ALTER COLUMN token_hash DROP NOT NULL,
    ADD COLUMN raid_url        text,
    ADD COLUMN raid_open       boolean,
    ADD COLUMN email_encrypted bytea,
    -- the default covers an instance still running the previous version during a rolling
    -- deploy: it sends as it inserts. This version always sets sent_at itself.
    ADD COLUMN sent_at         timestamptz DEFAULT now(),
    ADD COLUMN title_linked    boolean;

-- every invitation stored before this change was sent when it was created
UPDATE invitation SET sent_at = created_at;

ALTER TABLE invitation
    ADD CONSTRAINT invitation_sent_has_token CHECK ((sent_at IS NULL) = (token_hash IS NULL)),
    ADD CONSTRAINT invitation_sent_forgets_email CHECK (sent_at IS NULL OR email_encrypted IS NULL);

ALTER TABLE work_item DROP CONSTRAINT work_item_kind;
ALTER TABLE work_item ADD CONSTRAINT work_item_kind
    CHECK (kind IN ('STATUS', 'RAID_SYNC', 'ID_REPLACEMENT', 'INVITATION_SEND'));
