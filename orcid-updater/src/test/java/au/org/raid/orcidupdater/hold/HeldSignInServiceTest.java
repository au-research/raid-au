package au.org.raid.orcidupdater.hold;

import au.org.raid.orcidupdater.hold.HeldSignInService.HeldSignIn;
import au.org.raid.orcidupdater.invitation.InvitationRepository;
import au.org.raid.orcidupdater.raidapi.MinterNotPermittedException;
import au.org.raid.orcidupdater.raidapi.RaidApiClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("HeldSignInService")
class HeldSignInServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-08T01:00:00Z");
    private static final String HANDLE = "10.82841/86bf1b6c";
    private static final String TYPED = "https://orcid.org/0000-0002-1825-0097";
    private static final String SIGNED_IN = "https://orcid.org/0000-0001-5109-3700";

    private final RaidApiClient raidApiClient = mock(RaidApiClient.class);
    private final InvitationRepository invitationRepository = mock(InvitationRepository.class);
    private final HeldSignInService service = new HeldSignInService(raidApiClient, invitationRepository,
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    @DisplayName("A minter who can edit the RAiD sees its held sign-ins")
    void permitted() {
        final var expires = NOW.plus(Duration.ofDays(13));
        when(invitationRepository.findActiveHolds(HANDLE, NOW)).thenReturn(List.of(
                new InvitationRepository.HeldSignIn(TYPED, SIGNED_IN, NOW.minus(Duration.ofDays(1)), expires)));

        assertThat(service.find(HANDLE, "minter-token")).containsExactly(
                new HeldSignIn(TYPED, SIGNED_IN, NOW.minus(Duration.ofDays(1)), expires));
        verify(raidApiClient).requireEditable(HANDLE, "minter-token");
    }

    @Test
    @DisplayName("A minter who can't edit it is refused before anything is read")
    void notPermitted() {
        doThrow(new MinterNotPermittedException(HANDLE)).when(raidApiClient).requireEditable(HANDLE, "minter-token");

        assertThatThrownBy(() -> service.find(HANDLE, "minter-token")).isInstanceOf(MinterNotPermittedException.class);
        verify(invitationRepository, never()).findActiveHolds(any(), any());
    }
}
