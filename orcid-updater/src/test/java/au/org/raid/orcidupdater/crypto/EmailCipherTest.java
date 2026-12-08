package au.org.raid.orcidupdater.crypto;

import au.org.raid.orcidupdater.support.TestProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("EmailCipher")
class EmailCipherTest {
    private static final String EMAIL = "researcher@example.edu";
    private static final UUID ID = UUID.randomUUID();

    private final EmailCipher cipher = new EmailCipher(TestProperties.complete());

    @Test
    @DisplayName("Round trip for the same invitation; the stored value does not contain the address")
    void roundTrip() {
        final var sealed = cipher.encrypt(EMAIL, ID);

        assertThat(new String(sealed, StandardCharsets.ISO_8859_1)).doesNotContain(EMAIL);
        assertThat(cipher.decrypt(sealed, ID)).contains(EMAIL);
    }

    @Test
    @DisplayName("A value copied to another invitation does not open")
    void boundToInvitation() {
        assertThat(cipher.decrypt(cipher.encrypt(EMAIL, ID), UUID.randomUUID())).isEmpty();
    }

    @Test
    @DisplayName("Altered or truncated values do not open")
    void tampered() {
        final var sealed = cipher.encrypt(EMAIL, ID);
        sealed[sealed.length - 1] ^= 1;
        assertThat(cipher.decrypt(sealed, ID)).isEmpty();
        assertThat(cipher.decrypt(new byte[5], ID)).isEmpty();
    }

    @Test
    @DisplayName("Uses a different key from the link token, though both come from link-encryption-key")
    void separateFromLinkKey() {
        final var properties = TestProperties.complete();
        final var linkCipher = new LinkCipher(properties);
        final var aad = java.nio.ByteBuffer.allocate(16)
                .putLong(ID.getMostSignificantBits()).putLong(ID.getLeastSignificantBits()).array();

        assertThat(linkCipher.decrypt(cipher.encrypt(EMAIL, ID), aad)).isEmpty();
    }
}
