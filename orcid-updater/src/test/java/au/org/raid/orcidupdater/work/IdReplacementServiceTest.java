package au.org.raid.orcidupdater.work;

import au.org.raid.orcidupdater.invitation.InvitationRepository;
import au.org.raid.orcidupdater.invitation.InvitationRepository.IdReplacement;
import au.org.raid.orcidupdater.raidapi.RaidApiUnavailableException;
import au.org.raid.orcidupdater.raidapi.RaidServiceClient;
import au.org.raid.orcidupdater.raidapi.RaidServiceClient.PatchOutcome;
import au.org.raid.orcidupdater.raidapi.RaidServiceClient.VersionedRaid;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("IdReplacementService")
@ExtendWith(OutputCaptureExtension.class)
class IdReplacementServiceTest {
    private static final UUID INVITATION = UUID.fromString("3f1c2d4e-5a6b-4c7d-8e9f-0a1b2c3d4e5f");
    private static final String HANDLE = "10.82841/86bf1b6c";
    private static final String TYPED_BARE = "0000-0002-1825-0097";
    private static final String SIGNED_IN_BARE = "0000-0001-5109-3700";
    private static final String TYPED = "https://orcid.org/" + TYPED_BARE;
    private static final String SIGNED_IN = "https://orcid.org/" + SIGNED_IN_BARE;
    private static final String OTHER = "https://orcid.org/0000-0002-9079-593X";

    private final InvitationRepository invitationRepository = mock(InvitationRepository.class);
    private final RaidServiceClient raidServiceClient = mock(RaidServiceClient.class);
    private final WorkQueue workQueue = mock(WorkQueue.class);
    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private final IdReplacementService service =
            new IdReplacementService(invitationRepository, raidServiceClient, workQueue, meterRegistry);

    @BeforeEach
    void setUp() {
        when(invitationRepository.findIdReplacement(INVITATION))
                .thenReturn(Optional.of(new IdReplacement(TYPED, SIGNED_IN, HANDLE)));
    }

    private static VersionedRaid raid(final int version, final String... contributorIds) throws Exception {
        final var contributors = new StringBuilder();
        for (final var id : contributorIds) {
            if (!contributors.isEmpty()) {
                contributors.append(',');
            }
            contributors.append("""
                    {"id": "%s", "schemaUri": "https://orcid.org/", "status": "AWAITING_AUTHENTICATION",
                     "position": [{"id": "https://vocabulary.raid.org/contributor.position.schema/308", "startDate": "2025-03-01"}],
                     "role": []}""".formatted(id));
        }
        return new VersionedRaid(new ObjectMapper().readTree("""
                {"identifier": {"id": "https://raid.org/%s", "version": %d}, "contributor": [%s]}
                """.formatted(HANDLE, version, contributors)), "\"%d\"".formatted(version));
    }

    private JsonNode patched(final String eTag) {
        final var contributors = ArgumentCaptor.forClass(JsonNode.class);
        verify(raidServiceClient).patchContributors(eq(HANDLE), contributors.capture(), eq(eTag));
        return contributors.getValue();
    }

    private double count(final IdReplacementService.Outcome outcome) {
        final var counter = meterRegistry.find(IdReplacementService.METRIC).tag("outcome", outcome.name()).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    @DisplayName("Every outcome is published at zero before the first replacement, so alert rules have a series")
    void outcomesRegisteredAtZero() {
        for (final var outcome : IdReplacementService.Outcome.values()) {
            final var counter = meterRegistry.find(IdReplacementService.METRIC)
                    .tag("outcome", outcome.name()).counter();
            assertThat(counter).as(outcome.name()).isNotNull();
            assertThat(counter.count()).isZero();
        }
    }

    @Test
    @DisplayName("Replaces only the typed iD, keeps the rest of each contributor, and sends the version read")
    void replaces() throws Exception {
        when(raidServiceClient.findRaidForUpdate(HANDLE)).thenReturn(Optional.of(raid(3, OTHER, TYPED)));
        when(raidServiceClient.patchContributors(any(), any(), any())).thenReturn(PatchOutcome.SAVED);

        service.replace(INVITATION);

        final var sent = patched("\"3\"");
        assertThat(sent).hasSize(2);
        assertThat(sent.get(0).path("id").asText()).isEqualTo(OTHER);
        assertThat(sent.get(1).path("id").asText()).isEqualTo(SIGNED_IN);
        assertThat(sent.get(1).path("position").get(0).path("startDate").asText()).isEqualTo("2025-03-01");
        assertThat(count(IdReplacementService.Outcome.REPLACED)).isEqualTo(1);
    }

    @Test
    @DisplayName("Then the signed-in iD's status is pushed and the RAiD synced to ORCID")
    void queuesStatusAndSync() throws Exception {
        when(raidServiceClient.findRaidForUpdate(HANDLE)).thenReturn(Optional.of(raid(3, TYPED)));
        when(raidServiceClient.patchContributors(any(), any(), any())).thenReturn(PatchOutcome.SAVED);

        service.replace(INVITATION);

        verify(workQueue).requestStatus(SIGNED_IN);
        verify(workQueue).requestRaidSync(HANDLE);
    }

    @Test
    @DisplayName("The RAiD changed meanwhile: read again and the change reapplied to the new version")
    void stale() throws Exception {
        when(raidServiceClient.findRaidForUpdate(HANDLE))
                .thenReturn(Optional.of(raid(3, TYPED)), Optional.of(raid(4, TYPED, OTHER)));
        when(raidServiceClient.patchContributors(eq(HANDLE), any(), eq("\"3\""))).thenReturn(PatchOutcome.STALE);
        when(raidServiceClient.patchContributors(eq(HANDLE), any(), eq("\"4\""))).thenReturn(PatchOutcome.SAVED);

        service.replace(INVITATION);

        final var sent = patched("\"4\"");
        assertThat(sent).extracting(c -> c.path("id").asText()).containsExactly(SIGNED_IN, OTHER);
        assertThat(count(IdReplacementService.Outcome.REPLACED)).isEqualTo(1);
    }

    @Test
    @DisplayName("Changed on every attempt: given back to the queue to try later, nothing else queued")
    void staleEveryTime() throws Exception {
        when(raidServiceClient.findRaidForUpdate(HANDLE)).thenReturn(Optional.of(raid(3, TYPED)));
        when(raidServiceClient.patchContributors(any(), any(), any())).thenReturn(PatchOutcome.STALE);

        assertThatThrownBy(() -> service.replace(INVITATION)).isInstanceOf(RaidApiUnavailableException.class)
                .hasMessage("RAiD " + HANDLE + " changed on each of 3 attempts to replace an iD");

        verify(raidServiceClient, times(IdReplacementService.MAX_STALE_RETRIES)).patchContributors(any(), any(), any());
        verifyNoInteractions(workQueue);
    }

    @Test
    @DisplayName("Refused (for example, the RAiD already lists the signed-in iD): not retried, counted, "
            + "status and sync still queued, logged with the handle only")
    void rejected(final CapturedOutput output) throws Exception {
        when(raidServiceClient.findRaidForUpdate(HANDLE)).thenReturn(Optional.of(raid(3, TYPED, SIGNED_IN)));
        when(raidServiceClient.patchContributors(any(), any(), any())).thenReturn(PatchOutcome.REJECTED);

        service.replace(INVITATION);

        verify(raidServiceClient, times(1)).patchContributors(any(), any(), any());
        assertThat(count(IdReplacementService.Outcome.REJECTED)).isEqualTo(1);
        verify(workQueue).requestStatus(SIGNED_IN);
        verify(workQueue).requestRaidSync(HANDLE);
        assertThat(output.getAll()).contains("WARN").contains("RAiD API refused to replace the typed iD on RAiD " + HANDLE)
                .doesNotContain(TYPED_BARE).doesNotContain(SIGNED_IN_BARE);
    }

    @Test
    @DisplayName("The typed iD is no longer on the RAiD: nothing sent, status and sync still queued")
    void typedIdGone() throws Exception {
        when(raidServiceClient.findRaidForUpdate(HANDLE)).thenReturn(Optional.of(raid(5, OTHER)));

        service.replace(INVITATION);

        verify(raidServiceClient, never()).patchContributors(any(), any(), any());
        assertThat(count(IdReplacementService.Outcome.TYPED_ID_GONE)).isEqualTo(1);
        verify(workQueue).requestStatus(SIGNED_IN);
        verify(workQueue).requestRaidSync(HANDLE);
    }

    @Test
    @DisplayName("RAiD not found: nothing sent, counted")
    void raidNotFound() {
        when(raidServiceClient.findRaidForUpdate(HANDLE)).thenReturn(Optional.empty());

        service.replace(INVITATION);

        verify(raidServiceClient, never()).patchContributors(any(), any(), any());
        assertThat(count(IdReplacementService.Outcome.RAID_NOT_FOUND)).isEqualTo(1);
    }

    @Test
    @DisplayName("Invitation deleted meanwhile (researcher data deletion): nothing read, sent or queued")
    void invitationGone() {
        when(invitationRepository.findIdReplacement(INVITATION)).thenReturn(Optional.empty());

        service.replace(INVITATION);

        verifyNoInteractions(raidServiceClient, workQueue);
    }

    @Test
    @DisplayName("The API failing is left to the queue's backoff")
    void apiDown() {
        when(raidServiceClient.findRaidForUpdate(HANDLE)).thenThrow(new RaidApiUnavailableException("down"));

        assertThatThrownBy(() -> service.replace(INVITATION)).isInstanceOf(RaidApiUnavailableException.class);
        verifyNoInteractions(workQueue);
    }

    @Test
    @DisplayName("Logs name the invitation and RAiD, never an iD")
    void logging(final CapturedOutput output) throws Exception {
        when(raidServiceClient.findRaidForUpdate(HANDLE)).thenReturn(Optional.of(raid(3, TYPED)));
        when(raidServiceClient.patchContributors(any(), any(), any())).thenReturn(PatchOutcome.STALE, PatchOutcome.SAVED);

        service.replace(INVITATION);

        assertThat(output.getAll()).contains("Invitation " + INVITATION + ": typed iD replaced on RAiD " + HANDLE)
                .contains("RAiD " + HANDLE + " changed while replacing an iD")
                .doesNotContain(TYPED_BARE).doesNotContain(SIGNED_IN_BARE);
    }

    @Test
    @DisplayName("Matches the bare iD and keeps the RAiD's own ORCID URL prefix")
    void keepsPrefix() throws Exception {
        final var contributors = (ArrayNode) new ObjectMapper().readTree(
                "[{\"id\": \"https://sandbox.orcid.org/" + TYPED_BARE + "\"}, {\"name\": \"no id\"}]");

        assertThat(IdReplacementService.replaceId(contributors, TYPED, SIGNED_IN)).isTrue();

        assertThat(contributors.get(0).path("id").asText()).isEqualTo("https://sandbox.orcid.org/" + SIGNED_IN_BARE);
        assertThat(contributors.get(1).has("id")).isFalse();
    }

    @Test
    @DisplayName("A RAiD without the typed iD is left unchanged")
    void noMatch() throws Exception {
        final var contributors = (ArrayNode) new ObjectMapper().readTree("[{\"id\": \"" + OTHER + "\"}]");

        assertThat(IdReplacementService.replaceId(contributors, TYPED, SIGNED_IN)).isFalse();
        assertThat(contributors.get(0).path("id").asText()).isEqualTo(OTHER);
    }
}
