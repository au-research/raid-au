package au.org.raid.inttest;

import au.org.raid.idl.raidv2.model.RaidDto;
import au.org.raid.idl.raidv2.model.Title;
import feign.FeignException;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

public class DataciteErrorIntegrationTest extends AbstractIntegrationTest {

    private static final String MOCKSERVER_HOST = "localhost";
    private static final int MOCKSERVER_PORT = 1080;
    private static final int MOCKSERVER_CONNECT_TIMEOUT_MILLIS = 2000;

    // Sentinel matched by the static 429 expectation in docker-compose/mockserver/expectations.json
    private static final String DATACITE_ERROR_TITLE_SENTINEL = "RAID-731-DATACITE-ERROR";

    @BeforeEach
    void checkMockServerIsReachable() {
        Assumptions.assumeTrue(isMockServerReachable(), "mockserver not reachable - skipping DataCite error test");
    }

    private static boolean isMockServerReachable() {
        try (var socket = new Socket()) {
            socket.connect(new InetSocketAddress(MOCKSERVER_HOST, MOCKSERVER_PORT), MOCKSERVER_CONNECT_TIMEOUT_MILLIS);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    @Test
    @DisplayName("A failed DataCite mint leaves no RAiD behind")
    void dataciteErrorRollsBackMint() {
        final var title = DATACITE_ERROR_TITLE_SENTINEL + " " + UUID.randomUUID();
        createRequest.getTitle().get(0).setText(title);

        try {
            raidApi.mintRaid(createRequest);
            fail("Expected mint to fail when DataCite returns 429");
        } catch (FeignException e) {
            assertThat(e.status()).isEqualTo(502);
        }

        // DataCite is the last step of a mint, so the RAiD was saved before DataCite failed: the save
        // must have been rolled back.
        final var raids = raidApi.findAllRaids(null, null, null).getBody();
        assertThat(raids).isNotNull();
        assertThat(raids)
                .flatExtracting(RaidDto::getTitle)
                .extracting(Title::getText)
                .doesNotContain(title);
    }

    @Test
    @DisplayName("Mint fails when DataCite returns an error")
    void mintFailsOnDataciteError() {
        createRequest.getTitle().get(0).setText(DATACITE_ERROR_TITLE_SENTINEL + " " + UUID.randomUUID());

        try {
            raidApi.mintRaid(createRequest);
            fail("Expected mint to fail when DataCite returns 429");
        } catch (FeignException e) {
            // A DataCite error during mint is an upstream-dependency failure. RaidExceptionHandler's
            // RestClientException handler now surfaces it as a structured 502 (previously an opaque,
            // empty-body 500 from the catch-all handler). See RAID-803.
            assertThat(e.status()).isEqualTo(502);
            assertThat(e.contentUTF8())
                    .contains("UpstreamServiceException")
                    .contains("Upstream service unavailable");
        }
    }
}
