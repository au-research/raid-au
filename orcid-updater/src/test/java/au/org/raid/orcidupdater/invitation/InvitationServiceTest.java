package au.org.raid.orcidupdater.invitation;

import au.org.raid.orcidupdater.config.OrcidUpdaterProperties;
import au.org.raid.orcidupdater.crypto.EmailCipher;
import au.org.raid.orcidupdater.crypto.EmailHasher;
import au.org.raid.orcidupdater.orcid.OrcidMemberClient;
import au.org.raid.orcidupdater.raidapi.MinterNotPermittedException;
import au.org.raid.orcidupdater.raidapi.RaidApiClient;
import au.org.raid.orcidupdater.raidapi.RaidSummary;
import au.org.raid.orcidupdater.researcher.ResearcherRepository;
import au.org.raid.orcidupdater.status.ContributorStatus;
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

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Registering an invitation: stored and queued; the email is sent later. */
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("InvitationService")
class InvitationServiceTest {
    private static final String HANDLE = "10.82841/86bf1b6c";
    private static final String TYPED_ID = "https://orcid.org/0000-0002-1825-0097";
    private static final String OTHER_ID = "https://orcid.org/0000-0001-5109-3700";
    private static final String EMAIL = "Researcher@Example.edu";
    private static final String NORMALISED_EMAIL = "researcher@example.edu";
    private static final String MINTER_TOKEN = "minter-token";
    private static final Instant NOW = Instant.parse("2026-10-26T01:00:00Z");
    private static final RaidSummary RAID = new RaidSummary(HANDLE, "Coral reef resilience",
            "Reef Research Institute", List.of(TYPED_ID), "https://raid.org/" + HANDLE, true);

    private final RaidApiClient raidApiClient = mock(RaidApiClient.class);
    private final InvitationRepository invitationRepository = mock(InvitationRepository.class);
    private final ResearcherRepository researcherRepository = mock(ResearcherRepository.class);
    private final WorkQueue workQueue = mock(WorkQueue.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final OrcidUpdaterProperties properties = TestProperties.complete();
    private final EmailHasher emailHasher = new EmailHasher(properties);
    private final EmailCipher emailCipher = new EmailCipher(properties);

    private InvitationService service;

    @BeforeEach
    void setUp() {
        service = new InvitationService(raidApiClient, invitationRepository, researcherRepository, emailHasher,
                emailCipher, properties, workQueue, new TransactionTemplate(transactionManager),
                Clock.fixed(NOW, ZoneOffset.UTC));
        when(raidApiClient.findEditableRaid(HANDLE, MINTER_TOKEN)).thenReturn(RAID);
        when(researcherRepository.findOrcidIdByConsentedEmailHash(any())).thenReturn(Optional.empty());
        when(invitationRepository.findPending(anyString(), any())).thenReturn(Optional.empty());
    }

    private InvitationResponse register(final String contributorId) {
        return service.register(new InvitationRequest(HANDLE, contributorId, EMAIL), MINTER_TOKEN);
    }

    @Test
    @DisplayName("New invitation: stored waiting, address encrypted, send and status queued, no expiry yet")
    void newInvitation() {
        final var response = register(TYPED_ID);

        assertThat(response).isEqualTo(new InvitationResponse(TYPED_ID, ContributorStatus.AWAITING_AUTHENTICATION,
                true, null));

        final var id = ArgumentCaptor.forClass(UUID.class);
        final var encrypted = ArgumentCaptor.forClass(byte[].class);
        // provisional expiry: the wait limit plus the link's lifetime, reset when the email is sent
        verify(invitationRepository).insertWaiting(id.capture(), eq(TYPED_ID), eq(RAID), encrypted.capture(),
                eq(NOW), eq(NOW.plus(Duration.ofHours(3)).plus(Duration.ofDays(14))));
        verify(workQueue).requestInvitationSend(id.getValue());
        // the worker pushes AWAITING_AUTHENTICATION to the RAiD API
        verify(workQueue).requestStatus(TYPED_ID);

        // the address is stored only encrypted, and opens only for this invitation
        assertThat(new String(encrypted.getValue(), StandardCharsets.ISO_8859_1)).doesNotContainIgnoringCase(EMAIL);
        assertThat(emailCipher.decrypt(encrypted.getValue(), id.getValue())).contains(EMAIL);
        assertThat(emailCipher.decrypt(encrypted.getValue(), UUID.randomUUID())).isEmpty();
    }

    @Test
    @DisplayName("The lock is taken before anything is checked or written")
    void locksFirst() {
        register(TYPED_ID);

        final var order = inOrder(invitationRepository, researcherRepository);
        order.verify(invitationRepository).lockOrcidId(TYPED_ID);
        order.verify(researcherRepository).findOrcidIdByConsentedEmailHash(any());
        order.verify(invitationRepository).insertWaiting(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Consented match: returns the authenticated iD, queues no email, records nothing")
    void consentedMatch() {
        when(researcherRepository.findOrcidIdByConsentedEmailHash(emailHasher.hash(NORMALISED_EMAIL)))
                .thenReturn(Optional.of(OTHER_ID));

        final var response = register(TYPED_ID);

        assertThat(response).isEqualTo(new InvitationResponse(OTHER_ID, ContributorStatus.AUTHENTICATED, false, null));
        // already authenticated, so the RAiD is written without waiting for a sign-in
        verify(workQueue).requestRaidSync(HANDLE);
        verify(workQueue, never()).requestInvitationSend(any());
        verify(invitationRepository, never()).insertWaiting(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Invitation already sent to this person: no second email, existing expiry returned")
    void alreadySent() {
        final var existing = NOW.plus(Duration.ofDays(3));
        when(invitationRepository.findPending(TYPED_ID, NOW))
                .thenReturn(Optional.of(new InvitationRepository.Pending(existing, true)));

        final var response = register(TYPED_ID);

        assertThat(response).isEqualTo(new InvitationResponse(TYPED_ID, ContributorStatus.AWAITING_AUTHENTICATION,
                false, existing));
        verifyNoInteractions(workQueue);
        verify(invitationRepository, never()).insertWaiting(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Invitation still waiting to be sent: no second email, and no expiry yet")
    void alreadyWaiting() {
        when(invitationRepository.findPending(TYPED_ID, NOW))
                .thenReturn(Optional.of(new InvitationRepository.Pending(NOW.plus(Duration.ofDays(14)), false)));

        final var response = register(TYPED_ID);

        assertThat(response).isEqualTo(new InvitationResponse(TYPED_ID, ContributorStatus.AWAITING_AUTHENTICATION,
                false, null));
        verifyNoInteractions(workQueue);
    }

    @Test
    @DisplayName("iD not on the saved RAiD: refused before any lock or write")
    void notAContributor() {
        assertThatThrownBy(() -> register(OTHER_ID)).isInstanceOf(ContributorNotOnRaidException.class);

        verifyNoInteractions(invitationRepository, workQueue, transactionManager);
    }

    @Test
    @DisplayName("Minter can't edit the RAiD: refused before any lock or write")
    void notPermitted() {
        when(raidApiClient.findEditableRaid(HANDLE, MINTER_TOKEN)).thenThrow(new MinterNotPermittedException(HANDLE));

        assertThatThrownBy(() -> register(TYPED_ID)).isInstanceOf(MinterNotPermittedException.class);

        verifyNoInteractions(invitationRepository, workQueue, transactionManager);
    }

    @Test
    @DisplayName("Neither the email address nor the ORCID iD appears in the logs")
    void doesNotLogEmailOrId(final CapturedOutput output) {
        register(TYPED_ID);

        assertThat(output.getAll()).contains("queued on " + HANDLE)
                .doesNotContain(OrcidMemberClient.bareId(TYPED_ID)).doesNotContainIgnoringCase(NORMALISED_EMAIL);
    }
}
