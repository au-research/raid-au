package au.org.raid.orcidupdater.crypto;

import au.org.raid.orcidupdater.config.OrcidUpdaterProperties;
import org.springframework.stereotype.Component;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;

/**
 * Encrypts an invitation's email address while the email waits for the RAiD's landing page. The
 * address is deleted once the email is sent or the invitation expires, so it is never stored in
 * plain text and not kept once it is no longer needed.
 *
 * <p>Keyed from {@code link-encryption-key} under its own label, so it shares no key with the
 * link token. The invitation id is the associated data, so a value copied to another invitation
 * does not open.
 */
@Component
public class EmailCipher {
    private final AesGcm aesGcm;

    public EmailCipher(final OrcidUpdaterProperties properties) {
        this.aesGcm = new AesGcm(properties.getLinkEncryptionKey(), "orcid-updater invitation email v1",
                "orcid-updater.link-encryption-key");
    }

    public byte[] encrypt(final String email, final UUID invitationId) {
        return aesGcm.encrypt(email.getBytes(StandardCharsets.UTF_8), associatedData(invitationId));
    }

    /** Empty when the value was altered, truncated, or sealed for a different invitation. */
    public Optional<String> decrypt(final byte[] sealed, final UUID invitationId) {
        return aesGcm.decrypt(sealed, associatedData(invitationId))
                .map(plain -> new String(plain, StandardCharsets.UTF_8));
    }

    private static byte[] associatedData(final UUID invitationId) {
        return ByteBuffer.allocate(16)
                .putLong(invitationId.getMostSignificantBits())
                .putLong(invitationId.getLeastSignificantBits())
                .array();
    }
}
