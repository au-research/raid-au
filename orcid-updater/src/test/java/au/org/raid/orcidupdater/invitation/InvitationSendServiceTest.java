package au.org.raid.orcidupdater.invitation;

import au.org.raid.orcidupdater.config.OrcidUpdaterProperties;
import au.org.raid.orcidupdater.crypto.EmailCipher;
import au.org.raid.orcidupdater.crypto.InvitationMessageId;
import au.org.raid.orcidupdater.crypto.EmailHasher;
import au.org.raid.orcidupdater.crypto.InvitationLinkToken;
import au.org.raid.orcidupdater.crypto.LinkCipher;
import au.org.raid.orcidupdater.support.TestProperties;
import au.org.raid.orcidupdater.work.WorkQueue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Sending a waiting invitation once the landing page is live. */
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("InvitationSendService")
class InvitationSendServiceTest {
    private static final UUID ID = UUID.fromString("5b0c6a43-6d55-4a1e-9a0e-2f4b7f0e1c11");
    private static final String HANDLE = "10.82841/86bf1b6c";
    private static final String RAID_URL = "https://raid.org/" + HANDLE;
    private static final String EMAIL = "researcher@example.edu";
    private static final Instant CREATED = Instant.parse("2026-12-01T00:00:00Z");

    private final InvitationRepository invitationRepository = mock(InvitationRepository.class);
    private final LandingPageChecker landingPageChecker = mock(LandingPageChecker.class);
    private final InvitationEmailSender emailSender = mock(InvitationEmailSender.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final WorkQueue workQueue = mock(WorkQueue.class);
    private final SendHealthMonitor sendHealth = mock(SendHealthMonitor.class);
    private final OrcidUpdaterProperties properties = TestProperties.complete();
    private final EmailCipher emailCipher = new EmailCipher(properties);
    private final EmailHasher emailHasher = new EmailHasher(properties);
    private final LinkCipher linkCipher = new LinkCipher(properties);

    @BeforeEach
    void setUp() {
        when(landingPageChecker.allows(anyString()))
                .thenAnswer(call -> properties.getInvitation().getLandingPage().allows(call.getArgument(0)));
        when(invitationRepository.markSent(any(), any(), any(), any(), anyBoolean())).thenReturn(true);
        when(invitationRepository.markSendFailed(any(), any())).thenReturn(true);
    }

    private InvitationSendService serviceAt(final Instant now) {
        return new InvitationSendService(invitationRepository, landingPageChecker, emailSender, emailCipher,
                emailHasher, linkCipher, new InvitationMessageId(properties), workQueue, sendHealth, properties,
                new TransactionTemplate(transactionManager),
                Clock.fixed(now, ZoneOffset.UTC));
    }

    private void waiting(final String raidUrl, final boolean open, final Instant now) {
        when(invitationRepository.findWaiting(ID, now)).thenReturn(Optional.of(new InvitationRepository.Waiting(ID,
                "https://orcid.org/0000-0002-1825-0097", HANDLE, "Coral reef resilience", "Reef Research Institute",
                raidUrl, open, emailCipher.encrypt(EMAIL, ID), CREATED)));
    }

    private InvitationEmailSender.Content sentContent() {
        final var content = ArgumentCaptor.forClass(InvitationEmailSender.Content.class);
        verify(emailSender).send(eq(EMAIL), content.capture(), eq(new InvitationMessageId(properties).create(ID)));
        return content.getValue();
    }

    @Test
    @DisplayName("Landing page live: sends with the title linked, issues the token and starts the expiry at the send")
    void live() {
        final var now = CREATED.plus(Duration.ofMinutes(30));
        waiting(RAID_URL, true, now);
        when(landingPageChecker.isLive(RAID_URL, HANDLE)).thenReturn(true);

        assertThat(serviceAt(now).sendWhenReady(ID)).isEmpty();

        final var expiry = now.plus(Duration.ofDays(14));
        final var tokenHash = ArgumentCaptor.forClass(byte[].class);
        verify(invitationRepository).markSent(eq(ID), tokenHash.capture(), eq(now), eq(expiry), eq(true));

        final var content = sentContent();
        assertThat(content.landingPageUrl()).isEqualTo(RAID_URL);
        assertThat(content.expiresAt()).isEqualTo(expiry);
        assertThat(content.raidTitle()).isEqualTo("Coral reef resilience");
        assertThat(content.servicePointName()).isEqualTo("Reef Research Institute");
        assertThat(content.link()).startsWith("https://app.example.org/invitations/");

        // the stored hash is of the token in the link, and the link carries the email fingerprint
        final var token = InvitationLinkToken.parse(content.link().substring(content.link().lastIndexOf('/') + 1))
                .orElseThrow();
        assertThat(token.lookupHash()).isEqualTo(tokenHash.getValue());
        assertThat(linkCipher.decrypt(token.sealedEmailHash(), token.random())).contains(emailHasher.hash(EMAIL));
        verify(sendHealth).sent();
        verifyNoInteractions(workQueue);
    }

    @Test
    @DisplayName("Landing page not live yet: no email, checked again after the interval")
    void notLiveYet() {
        final var now = CREATED.plus(Duration.ofMinutes(30));
        waiting(RAID_URL, true, now);

        assertThat(serviceAt(now).sendWhenReady(ID)).contains(now.plus(Duration.ofMinutes(15)));

        verifyNoInteractions(emailSender, sendHealth);
        verify(invitationRepository, never()).markSent(any(), any(), any(), any(), anyBoolean());
    }

    @Test
    @DisplayName("Next check would fall after the wait limit: checked again at the limit instead")
    void lastCheckAtTheLimit() {
        final var now = CREATED.plus(Duration.ofHours(3)).minus(Duration.ofMinutes(5));
        waiting(RAID_URL, true, now);

        assertThat(serviceAt(now).sendWhenReady(ID)).contains(CREATED.plus(Duration.ofHours(3)));
        verifyNoInteractions(emailSender);
    }

    @Test
    @DisplayName("Landing page still not live at the wait limit: sent with the title as plain text and the sign-in link")
    void limitReached(final CapturedOutput output) {
        final var now = CREATED.plus(Duration.ofHours(3));
        waiting(RAID_URL, true, now);

        assertThat(serviceAt(now).sendWhenReady(ID)).isEmpty();

        verify(invitationRepository).markSent(eq(ID), any(), eq(now), eq(now.plus(Duration.ofDays(14))), eq(false));
        final var content = sentContent();
        assertThat(content.landingPageUrl()).isNull();
        assertThat(content.link()).startsWith("https://app.example.org/invitations/");
        assertThat(output.getAll()).contains("not live after PT3H");
        // sent, but the landing page wait limit is a service failure
        verify(sendHealth).sentAfterWaitLimit(contains("not live after PT3H"));
        verify(sendHealth, never()).sent();
    }

    @Test
    @DisplayName("Embargoed RAiD: sent at once with the title as plain text; the landing page is not requested")
    void embargoed() {
        final var now = CREATED;
        waiting(RAID_URL, false, now);

        assertThat(serviceAt(now).sendWhenReady(ID)).isEmpty();

        verify(landingPageChecker, never()).isLive(anyString(), anyString());
        assertThat(sentContent().landingPageUrl()).isNull();
        verify(sendHealth).sent();
    }

    @Test
    @DisplayName("RAiD URL outside the configured base: never requested; sent with the title as plain text")
    void outsideBase() {
        final var now = CREATED;
        waiting("https://evil.example.org/" + HANDLE, true, now);

        assertThat(serviceAt(now).sendWhenReady(ID)).isEmpty();

        verify(landingPageChecker, never()).isLive(anyString(), anyString());
        assertThat(sentContent().landingPageUrl()).isNull();
    }

    @Test
    @DisplayName("Nothing waiting (already sent, used or expired): done, nothing sent")
    void nothingWaiting() {
        when(invitationRepository.findWaiting(ID, CREATED)).thenReturn(Optional.empty());

        assertThat(serviceAt(CREATED).sendWhenReady(ID)).isEmpty();
        verifyNoInteractions(emailSender, landingPageChecker);
    }

    @Test
    @DisplayName("Stored address can't be decrypted: failed for good, status queued, a service failure; the error names no address")
    void cannotDecrypt(final CapturedOutput output) {
        when(invitationRepository.findWaiting(ID, CREATED)).thenReturn(Optional.of(new InvitationRepository.Waiting(ID,
                "https://orcid.org/0000-0002-1825-0097", HANDLE, "Coral reef resilience", "Reef Research Institute",
                RAID_URL, true, emailCipher.encrypt(EMAIL, UUID.randomUUID()), CREATED)));

        assertThat(serviceAt(CREATED).sendWhenReady(ID)).isEmpty();

        verifyNoInteractions(emailSender);
        assertThat(output.getAll()).contains("could not be decrypted").doesNotContain(EMAIL);
        verify(invitationRepository).markSendFailed(ID, CREATED);
        verify(workQueue).requestStatus("https://orcid.org/0000-0002-1825-0097");
        verify(sendHealth).serviceFailure(contains("could not be decrypted"));
    }

    @Test
    @DisplayName("Another worker sent it first: no second email")
    void alreadySent() {
        waiting(RAID_URL, false, CREATED);
        when(invitationRepository.markSent(any(), any(), any(), any(), anyBoolean())).thenReturn(false);

        assertThat(serviceAt(CREATED).sendWhenReady(ID)).isEmpty();
        verifyNoInteractions(emailSender, sendHealth);
    }

    @Test
    @DisplayName("Mail server can't take it: the send is rolled back, tried again after the retry interval, a service failure")
    void mailFails() {
        waiting(RAID_URL, false, CREATED);
        doThrow(new EmailDeliveryException("Invitation email for " + HANDLE + " was not sent: the mail server "
                + "could not be reached or failed (ConnectException)", null)).when(emailSender).send(any(), any(), any());

        assertThat(serviceAt(CREATED).sendWhenReady(ID)).contains(CREATED.plus(Duration.ofMinutes(15)));

        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
        verify(sendHealth).serviceFailure(contains("could not be reached"));
        verify(invitationRepository, never()).markSendFailed(any(), any());
        verifyNoInteractions(workQueue);
    }

    @Test
    @DisplayName("Address rejected: the send is rolled back, the invitation failed for good, status queued; not a service failure")
    void addressRejected(final CapturedOutput output) {
        waiting(RAID_URL, false, CREATED);
        doThrow(new EmailAddressRejectedException("Invitation email for " + HANDLE + " was not sent: the mail "
                + "server rejected the address (550 5.1.1)")).when(emailSender).send(any(), any(), any());

        assertThat(serviceAt(CREATED).sendWhenReady(ID)).isEmpty();

        verify(transactionManager).rollback(any());
        verify(invitationRepository).markSendFailed(ID, CREATED);
        verify(workQueue).requestStatus("https://orcid.org/0000-0002-1825-0097");
        verify(sendHealth).addressRejected();
        verify(sendHealth, never()).serviceFailure(anyString());
        assertThat(output.getAll()).contains("550 5.1.1").doesNotContain(EMAIL);
    }

    @Test
    @DisplayName("Address rejected after another worker already gave up on it: no second status request")
    void addressRejectedTwice() {
        waiting(RAID_URL, false, CREATED);
        doThrow(new EmailAddressRejectedException("rejected")).when(emailSender).send(any(), any(), any());
        when(invitationRepository.markSendFailed(any(), any())).thenReturn(false);

        serviceAt(CREATED).sendWhenReady(ID);

        verifyNoInteractions(workQueue);
    }

    @Test
    @DisplayName("The address never appears in the logs")
    void doesNotLogAddress(final CapturedOutput output) {
        final var now = CREATED.plus(Duration.ofMinutes(30));
        waiting(RAID_URL, true, now);
        when(landingPageChecker.isLive(RAID_URL, HANDLE)).thenReturn(true);

        serviceAt(now).sendWhenReady(ID);

        assertThat(output.getAll()).contains("sent on " + HANDLE).doesNotContain(EMAIL);
    }
}
