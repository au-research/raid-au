-- A researcher who signs in as a different iD from the one the minter typed replaces the typed iD
-- only when the invited email address is a verified address on their ORCID record. The callback
-- needs the invited address's fingerprint to check that.
--
-- Numbered 10 so it sorts after the invitation email migrations (7 to 9) built alongside it.

-- The invited email fingerprint for every sign-in in progress, opened from the link when the
-- researcher clicks "Authenticate with ORCID". email_hash keeps its meaning: set only with
-- "Remember me". A separate column, so an instance still running the previous version never
-- mistakes this fingerprint for consent during a rolling deploy.
ALTER TABLE oauth_state
    ADD COLUMN invited_email_hash bytea;
