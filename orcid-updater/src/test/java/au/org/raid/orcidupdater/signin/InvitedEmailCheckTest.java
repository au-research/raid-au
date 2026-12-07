package au.org.raid.orcidupdater.signin;

import au.org.raid.orcidupdater.crypto.EmailHasher;
import au.org.raid.orcidupdater.signin.InvitedEmailCheck.Outcome;
import au.org.raid.orcidupdater.signin.OrcidEmailReader.EmailReadException;
import au.org.raid.orcidupdater.support.TestProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("InvitedEmailCheck")
@ExtendWith(OutputCaptureExtension.class)
class InvitedEmailCheckTest {
    private static final String ID = "https://orcid.org/0000-0001-5109-3700";
    private static final String TOKEN = "access-token";

    private final OrcidEmailReader reader = mock(OrcidEmailReader.class);
    private final EmailHasher hasher = new EmailHasher(TestProperties.complete());
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final InvitedEmailCheck check = new InvitedEmailCheck(reader, hasher, meters);
    private final byte[] invited = hasher.hash("researcher@example.edu");

    private double count(final Outcome outcome) {
        return meters.counter(InvitedEmailCheck.METRIC, "outcome", outcome.name()).count();
    }

    @Test
    @DisplayName("Every outcome is registered at zero before the first check")
    void registeredAtZero() {
        for (final var outcome : Outcome.values()) {
            assertThat(meters.find(InvitedEmailCheck.METRIC).tag("outcome", outcome.name()).counter())
                    .as(outcome.name()).isNotNull();
        }
    }

    @Test
    @DisplayName("A verified address matches the invited one, whatever its case or spacing: MATCHED")
    void matched() {
        when(reader.verifiedEmails(ID, TOKEN)).thenReturn(List.of("other@example.org", " Researcher@Example.EDU "));

        assertThat(check.check(invited, ID, TOKEN)).isEqualTo(Outcome.MATCHED);
        assertThat(count(Outcome.MATCHED)).isEqualTo(1);
        assertThat(Outcome.MATCHED.confirmed()).isTrue();
    }

    @Test
    @DisplayName("Verified addresses, none the invited one: NOT_MATCHED")
    void notMatched() {
        when(reader.verifiedEmails(ID, TOKEN)).thenReturn(List.of("other@example.org"));

        assertThat(check.check(invited, ID, TOKEN)).isEqualTo(Outcome.NOT_MATCHED);
        assertThat(Outcome.NOT_MATCHED.confirmed()).isFalse();
    }

    @Test
    @DisplayName("No visible verified address: NO_VISIBLE_EMAIL")
    void noVisibleEmail() {
        when(reader.verifiedEmails(ID, TOKEN)).thenReturn(List.of());

        assertThat(check.check(invited, ID, TOKEN)).isEqualTo(Outcome.NO_VISIBLE_EMAIL);
        assertThat(Outcome.NO_VISIBLE_EMAIL.confirmed()).isFalse();
    }

    @Test
    @DisplayName("No invited fingerprint: NO_INVITED_EMAIL, and ORCID isn't asked")
    void noInvitedEmail() {
        assertThat(check.check(null, ID, TOKEN)).isEqualTo(Outcome.NO_INVITED_EMAIL);
        verifyNoInteractions(reader);
    }

    @Test
    @DisplayName("ORCID can't be asked: READ_FAILED, logged without the iD or any address")
    void readFailed(final CapturedOutput output) {
        when(reader.verifiedEmails(ID, TOKEN)).thenThrow(new EmailReadException("ORCID email read returned 503"));

        assertThat(check.check(invited, ID, TOKEN)).isEqualTo(Outcome.READ_FAILED);
        assertThat(Outcome.READ_FAILED.confirmed()).isFalse();
        assertThat(count(Outcome.READ_FAILED)).isEqualTo(1);
        assertThat(output.getAll()).contains("ORCID email read returned 503")
                .doesNotContain("0000-0001-5109-3700", "researcher@example.edu");
    }
}
