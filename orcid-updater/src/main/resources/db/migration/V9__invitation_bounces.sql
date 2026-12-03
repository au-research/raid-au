-- An invitation email can bounce after the mail server accepted it: the recipient's mail server
-- reports the failure later, to the bounce mailbox. A bounced invitation was sent, so it has a
-- link token and sent_at, and send_failed_at records the bounce. Its expires_at is moved to the
-- bounce, so the link stops working and the existing "pending" queries leave it out.
--
-- Only the address must still be gone, as it is for every sent or failed invitation.
ALTER TABLE invitation
    DROP CONSTRAINT invitation_failed_is_unsent,
    ADD CONSTRAINT invitation_failed_forgets_email CHECK (send_failed_at IS NULL OR email_encrypted IS NULL);
