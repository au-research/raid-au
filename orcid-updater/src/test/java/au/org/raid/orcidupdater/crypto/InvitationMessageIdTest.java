package au.org.raid.orcidupdater.crypto;

import au.org.raid.orcidupdater.support.TestProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("InvitationMessageId")
class InvitationMessageIdTest {
    private static final UUID ID = UUID.fromString("0b0e6b55-1f5b-4b0e-9a57-4a3e2a0b9c11");
    private static final UUID OTHER = UUID.fromString("5d4c3b2a-1f5b-4b0e-9a57-4a3e2a0b9c11");

    private final InvitationMessageId messageIds = new InvitationMessageId(TestProperties.complete());

    @Test
    @DisplayName("Names the invitation, with a tag, on the sender's domain")
    void format() {
        assertThat(messageIds.create(ID))
                .matches("<invitation\\.0b0e6b55-1f5b-4b0e-9a57-4a3e2a0b9c11\\.[A-Za-z0-9_-]{22}@example\\.org>");
        assertThat(messageIds.create(ID)).isEqualTo(messageIds.create(ID)).isNotEqualTo(messageIds.create(OTHER));
    }

    @Test
    @DisplayName("Found again in a bounce's text")
    void found() {
        assertThat(messageIds.findIn("Message-ID: " + messageIds.create(ID) + "\r\nFrom: x")).containsExactly(ID);
    }

    @Test
    @DisplayName("A forged tag, or another invitation's tag, matches nothing")
    void forged() {
        final var real = messageIds.create(ID);
        final var otherTag = messageIds.create(OTHER).replace(OTHER.toString(), ID.toString());
        final var flipped = real.substring(0, real.indexOf('@') - 1)
                + (real.charAt(real.indexOf('@') - 1) == 'A' ? 'B' : 'A') + real.substring(real.indexOf('@'));

        assertThat(messageIds.findIn(otherTag)).isEmpty();
        assertThat(messageIds.findIn(flipped)).isEmpty();
    }

    @Test
    @DisplayName("Another key's Message-ID matches nothing, so changing link-encryption-key orphans old bounces")
    void otherKey() {
        final var properties = TestProperties.complete();
        properties.setLinkEncryptionKey("another-link-key-value-at-least-32-characters");

        assertThat(messageIds.findIn(new InvitationMessageId(properties).create(ID))).isEmpty();
    }

    @Test
    @DisplayName("The domain is taken from a sender with a display name")
    void displayName() {
        assertThat(InvitationMessageId.domain("RAiD Australia <orcid-updater@raid.org.au>")).isEqualTo("raid.org.au");
    }

    @Test
    @DisplayName("A sender with no domain: startup fails, naming the setting")
    void noDomain() {
        assertThatThrownBy(() -> InvitationMessageId.domain("orcid-updater"))
                .hasMessageContaining("orcid-updater.mail.from");
    }
}
