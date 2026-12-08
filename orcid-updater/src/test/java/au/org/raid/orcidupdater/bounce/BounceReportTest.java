package au.org.raid.orcidupdater.bounce;

import au.org.raid.orcidupdater.crypto.InvitationMessageId;
import au.org.raid.orcidupdater.support.Bounces;
import au.org.raid.orcidupdater.support.TestProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("BounceReport")
class BounceReportTest {
    private static final UUID ID = UUID.fromString("0b0e6b55-1f5b-4b0e-9a57-4a3e2a0b9c11");
    private static final UUID OTHER = UUID.fromString("5d4c3b2a-1f5b-4b0e-9a57-4a3e2a0b9c11");

    private final InvitationMessageId messageIds = new InvitationMessageId(TestProperties.complete());

    private BounceReport read(final String raw) throws Exception {
        return BounceReport.read(Bounces.parse(raw), messageIds);
    }

    @ParameterizedTest
    @CsvSource({"5.1.1, false", "5.1.10, false", "5.2.2, false", "5.7.1, true", "5.7.26, true"})
    @DisplayName("Permanent failure of an invitation email: the invitation and status, flagged when on policy grounds")
    void permanent(final String status, final boolean policy) throws Exception {
        final var report = read(Bounces.postfix("failed", status, messageIds.create(ID)));

        assertThat(report.kind()).isEqualTo(BounceReport.Kind.PERMANENT);
        assertThat(report.invitationId()).isEqualTo(ID);
        assertThat(report.status()).isEqualTo(status);
        assertThat(report.isPolicy()).isEqualTo(policy);
    }

    @Test
    @DisplayName("The whole original returned, base64-encoded: its Message-ID is still found")
    void originalMessage() throws Exception {
        final var report = read(Bounces.withOriginalMessage("5.1.1", messageIds.create(ID)));

        assertThat(report.kind()).isEqualTo(BounceReport.Kind.PERMANENT);
        assertThat(report.invitationId()).isEqualTo(ID);
    }

    @ParameterizedTest
    @CsvSource({"delayed, 4.4.7", "failed, 4.4.7", "delivered, 2.0.0", "relayed, 2.0.0"})
    @DisplayName("Delayed, temporary or delivered: not a permanent failure")
    void notPermanent(final String action, final String status) throws Exception {
        assertThat(read(Bounces.postfix(action, status, messageIds.create(ID))).kind())
                .isEqualTo(BounceReport.Kind.NOT_PERMANENT);
    }

    @Test
    @DisplayName("An auto-reply quoting the Message-ID: not a report")
    void autoReply() throws Exception {
        assertThat(read(Bounces.autoReply(messageIds.create(ID))).kind()).isEqualTo(BounceReport.Kind.NOT_A_REPORT);
    }

    @Test
    @DisplayName("A forged Message-ID: no invitation")
    void forged() throws Exception {
        final var forged = "<invitation." + ID + ".AAAAAAAAAAAAAAAAAAAAAA@example.org>";

        assertThat(read(Bounces.postfix("failed", "5.1.1", forged)).kind()).isEqualTo(BounceReport.Kind.NO_INVITATION);
    }

    @Test
    @DisplayName("Another sender's bounce: no invitation")
    void otherMail() throws Exception {
        assertThat(read(Bounces.postfix("failed", "5.1.1", "<abc123@mail.example.org>")).kind())
                .isEqualTo(BounceReport.Kind.NO_INVITATION);
    }

    @Test
    @DisplayName("Two invitations quoted: ambiguous, so no invitation")
    void ambiguous() throws Exception {
        final var raw = Bounces.postfix("failed", "5.1.1", messageIds.create(ID))
                .replace("Subject: Confirm", "References: " + messageIds.create(OTHER) + "\r\nSubject: Confirm");

        assertThat(read(raw).kind()).isEqualTo(BounceReport.Kind.NO_INVITATION);
    }

    @Test
    @DisplayName("Fields are read case-insensitively, across folded lines, from any recipient's block")
    void fields() {
        assertThat(BounceReport.permanentFailure("""
                Reporting-MTA: dns; mx.example.edu

                Final-Recipient: rfc822; first@example.edu
                Action: delayed
                Status: 4.4.7

                Final-Recipient: rfc822; second@example.edu
                ACTION: Failed
                status:
                  5.1.1 (no such user)
                """)).isEqualTo("5.1.1");
        assertThat(BounceReport.permanentFailure("Action: failed\nStatus: 55.1.1\n")).isNull();
    }

    @Test
    @DisplayName("Never holds the recipient's address")
    void noAddress() throws Exception {
        assertThat(read(Bounces.postfix("failed", "5.1.1", messageIds.create(ID))).toString())
                .doesNotContain("researcher@example.edu");
    }
}
