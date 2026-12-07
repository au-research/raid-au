-- A researcher who signs in as a different iD from the one the minter typed replaces the typed iD
-- only when the invited email address is a verified address on their ORCID record. Otherwise the
-- sign-in is held: the RAiD keeps the typed iD and the minter decides.
--
-- Numbered 10 so it sorts after the invitation email migrations (7 to 9) built alongside it.

-- The invited email fingerprint for every sign-in in progress, opened from the link when the
-- researcher clicks "Authenticate with ORCID". email_hash keeps its meaning: set only with
-- "Remember me". A separate column, so an instance still running the previous version never
-- mistakes this fingerprint for consent during a rolling deploy.
ALTER TABLE oauth_state
    ADD COLUMN invited_email_hash bytea;

ALTER TABLE invitation
    -- set when the sign-in is held for the minter: the hold lapses at this time
    ADD COLUMN hold_expires_at timestamptz,
    -- set when the hold ends: the minter put the signed-in iD on the RAiD, or the hold lapsed
    ADD COLUMN hold_ended_at   timestamptz,
    ADD CONSTRAINT invitation_hold_needs_sign_in CHECK (hold_expires_at IS NULL OR authenticated_orcid_id IS NOT NULL),
    ADD CONSTRAINT invitation_hold_end_needs_hold CHECK (hold_ended_at IS NULL OR hold_expires_at IS NOT NULL);

-- the background sweep of lapsed holds runs on every poll
CREATE INDEX invitation_active_hold ON invitation (hold_expires_at) WHERE hold_expires_at IS NOT NULL AND hold_ended_at IS NULL;
