package au.org.raid.orcidupdater.bounce;

import au.org.raid.orcidupdater.invitation.InvitationRepository;
import au.org.raid.orcidupdater.invitation.SendHealthMonitor;
import au.org.raid.orcidupdater.work.WorkQueue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("BounceService")
class BounceServiceTest {
    private static final UUID ID = UUID.fromString("0b0e6b55-1f5b-4b0e-9a57-4a3e2a0b9c11");
    private static final String ORCID_ID = "https://orcid.org/0000-0002-1825-0097";
    private static final Instant NOW = Instant.parse("2026-12-03T01:00:00Z");

    private final InvitationRepository invitationRepository = mock(InvitationRepository.class);
    private final WorkQueue workQueue = mock(WorkQueue.class);
    private final SendHealthMonitor sendHealth = mock(SendHealthMonitor.class);
    private final BounceService service = new BounceService(invitationRepository, workQueue, sendHealth,
            new TransactionTemplate(mock(PlatformTransactionManager.class)), Clock.fixed(NOW, ZoneOffset.UTC));

    private static BounceReport report(final String status) {
        return new BounceReport(BounceReport.Kind.PERMANENT, ID, status);
    }

    @Test
    @DisplayName("Address bounced: the invitation fails, its status is set again, and it is not a service failure")
    void bounced() {
        when(invitationRepository.markBounced(ID, NOW)).thenReturn(Optional.of(ORCID_ID));

        service.handle(report("5.1.1"));

        verify(workQueue).requestStatus(ORCID_ID);
        verify(sendHealth).bounced();
        verify(sendHealth, never()).bouncedOnPolicy(anyString());
    }

    @Test
    @DisplayName("Bounced on policy grounds (5.7.x): the invitation fails too, and it counts as a service failure")
    void policy() {
        when(invitationRepository.markBounced(ID, NOW)).thenReturn(Optional.of(ORCID_ID));

        service.handle(report("5.7.26"));

        verify(workQueue).requestStatus(ORCID_ID);
        verify(sendHealth).bouncedOnPolicy(contains("5.7.26"));
        verify(sendHealth, never()).bounced();
    }

    @Test
    @DisplayName("Invitation already used, ended or deleted: nothing changes and nothing is counted")
    void ended() {
        when(invitationRepository.markBounced(ID, NOW)).thenReturn(Optional.empty());

        service.handle(report("5.1.1"));

        verifyNoInteractions(workQueue, sendHealth);
    }
}
