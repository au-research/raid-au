package au.org.raid.inttest;

import au.org.raid.inttest.service.Handle;
import au.org.raid.idl.raidv2.model.RaidDto;
import au.org.raid.idl.raidv2.model.Title;
import com.fasterxml.jackson.databind.JsonNode;
import feign.FeignException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestTemplate;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

public class DataciteErrorIntegrationTest extends AbstractIntegrationTest {

    private static final String MOCKSERVER_HOST = "localhost";
    private static final int MOCKSERVER_PORT = 1080;
    private static final int MOCKSERVER_CONNECT_TIMEOUT_MILLIS = 2000;
    private static final String MOCKSERVER_URL = "http://" + MOCKSERVER_HOST + ":" + MOCKSERVER_PORT;
    // Above the static /dois expectations in docker-compose/mockserver/expectations.json, which have none
    private static final int HANDLE_TAKEN_PRIORITY = 10;
    // The API tries a mint once, then retries twice with a new handle
    private static final int MINT_ATTEMPTS = 3;

    // Sentinel matched by the static 429 expectation in docker-compose/mockserver/expectations.json
    private static final String DATACITE_ERROR_TITLE_SENTINEL = "RAID-731-DATACITE-ERROR";

    @Autowired
    private RestTemplate restTemplate;

    private String expectationId;

    @BeforeEach
    void checkMockServerIsReachable() {
        Assumptions.assumeTrue(isMockServerReachable(), "mockserver not reachable - skipping DataCite error test");
    }

    @AfterEach
    void clearHandleTakenExpectation() {
        if (expectationId != null) {
            final var body = objectMapper.createObjectNode().put("id", expectationId);
            mockserver("/mockserver/clear?type=EXPECTATIONS", body.toString());
            expectationId = null;
        }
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

    @Test
    @DisplayName("When DataCite already has the handle, mint retries with a new handle and saves the RAiD once")
    void retriesMintWithNewHandleWhenDataciteHasHandle() {
        final var title = "HANDLE-TAKEN " + UUID.randomUUID();
        createRequest.getTitle().get(0).setText(title);
        answerHandleTaken(title, 1);

        final var minted = raidApi.mintRaid(createRequest).getBody();

        assertThat(minted).isNotNull();
        final var handle = new Handle(minted.getIdentifier().getId()).toString();

        final var dataciteRequests = recordedDoiPosts(title);
        assertThat(dataciteRequests).hasSize(2);
        assertThat(dataciteRequests.get(0)).doesNotContain(handle);
        assertThat(dataciteRequests.get(1)).contains(handle);

        // the first attempt was rolled back, so only the RAiD with the second handle is stored
        final var raids = raidApi.findAllRaids(null, null, null).getBody();
        assertThat(raids).isNotNull();
        final var saved = raids.stream()
                .filter(raid -> raid.getTitle().stream().anyMatch(t -> title.equals(t.getText())))
                .toList();
        assertThat(saved).hasSize(1);
        assertThat(new Handle(saved.get(0).getIdentifier().getId()).toString()).isEqualTo(handle);
    }

    @Test
    @DisplayName("When DataCite has every handle tried, mint gives up after its retries and saves nothing")
    void givesUpMintWhenDataciteHasEveryHandle() {
        final var title = "HANDLE-TAKEN " + UUID.randomUUID();
        createRequest.getTitle().get(0).setText(title);
        answerHandleTaken(title, null);

        try {
            raidApi.mintRaid(createRequest);
            fail("Expected mint to fail when DataCite answers 422 to every attempt");
        } catch (FeignException e) {
            assertThat(e.status()).isEqualTo(502);
        }

        assertThat(recordedDoiPosts(title)).hasSize(MINT_ATTEMPTS);

        final var raids = raidApi.findAllRaids(null, null, null).getBody();
        assertThat(raids).isNotNull();
        assertThat(raids)
                .flatExtracting(RaidDto::getTitle)
                .extracting(Title::getText)
                .doesNotContain(title);
    }

    /**
     * Makes MockServer answer 422 (the DOI already exists) to a DataCite mint whose body holds the
     * title: the given number of times, or every time when times is null.
     */
    private void answerHandleTaken(final String title, final Integer times) {
        expectationId = UUID.randomUUID().toString();

        final var expectation = objectMapper.createObjectNode();
        expectation.put("id", expectationId);
        expectation.put("priority", HANDLE_TAKEN_PRIORITY);

        final var request = expectation.putObject("httpRequest");
        request.put("method", "POST");
        request.put("path", "/dois");
        request.set("body", doiBodyContaining(title));

        final var response = expectation.putObject("httpResponse");
        response.put("statusCode", 422);
        response.putObject("headers").putArray("Content-Type").add("application/json");
        response.put("body", "{\"errors\":[{\"source\":\"doi\",\"title\":\"This DOI has already been taken\"}]}");

        final var remaining = expectation.putObject("times");
        if (times == null) {
            remaining.put("unlimited", true);
        } else {
            remaining.put("remainingTimes", times);
            remaining.put("unlimited", false);
        }

        mockserver("/mockserver/expectation", expectation.toString());
    }

    /** The bodies of the DataCite mint requests MockServer recorded for the title, oldest first. */
    private List<String> recordedDoiPosts(final String title) {
        final var matcher = objectMapper.createObjectNode();
        matcher.put("method", "POST");
        matcher.put("path", "/dois");
        matcher.set("body", doiBodyContaining(title));

        final JsonNode recorded = mockserver("/mockserver/retrieve?type=REQUESTS", matcher.toString());

        final var bodies = new ArrayList<String>();
        if (recorded != null && recorded.isArray()) {
            recorded.forEach(request -> {
                final var body = request.path("body");
                bodies.add(body.has("json") ? body.get("json").toString() : body.path("string").asText());
            });
        }
        return bodies;
    }

    private JsonNode doiBodyContaining(final String text) {
        return objectMapper.createObjectNode()
                .put("type", "STRING")
                .put("string", text)
                .put("subString", true);
    }

    private JsonNode mockserver(final String path, final String body) {
        final var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return restTemplate.exchange(MOCKSERVER_URL + path, HttpMethod.PUT,
                new HttpEntity<>(body, headers), JsonNode.class).getBody();
    }
}
