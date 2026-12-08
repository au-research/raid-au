package au.org.raid.orcidupdater.invitation;

import au.org.raid.orcidupdater.config.OrcidUpdaterProperties;
import au.org.raid.orcidupdater.support.TestProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** Whether a RAiD's landing page is live, against a stubbed page host. */
@DisplayName("LandingPageChecker")
class LandingPageCheckerTest {
    private static final String HANDLE = "10.82841/86bf1b6c";
    /** What ARDC's page host returns, with HTTP 200, for a page not built yet (2026-12-01). */
    private static final String ERROR_PAGE = "<!DOCTYPE html><html><head><title>main</title></head><body></body></html>";
    private static final String LANDING_PAGE = "<!DOCTYPE html><html><head><title>Coral reef resilience — RAiD "
            + HANDLE + "</title></head><body></body></html>";

    private HttpServer server;
    private String base;
    private final AtomicInteger requests = new AtomicInteger();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private LandingPageChecker checker() {
        final var properties = TestProperties.complete();
        properties.getInvitation().getLandingPage().setBaseUrl(base);
        properties.getInvitation().getLandingPage().setRequestTimeout(Duration.ofSeconds(2));
        return new LandingPageChecker(properties);
    }

    private void serve(final String path, final int status, final String body) {
        server.createContext(path, exchange -> respond(exchange, status, body));
    }

    private void respond(final HttpExchange exchange, final int status, final String body) throws IOException {
        requests.incrementAndGet();
        final var bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        try (var out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    @Test
    @DisplayName("HTTP 200 and the page names the RAiD: live")
    void live() {
        serve("/" + HANDLE, 200, LANDING_PAGE);
        assertThat(checker().isLive(base + HANDLE, HANDLE)).isTrue();
    }

    @Test
    @DisplayName("HTTP 200 with an empty error page that does not name the RAiD: not live")
    void errorPageWith200() {
        serve("/" + HANDLE, 200, ERROR_PAGE);
        assertThat(checker().isLive(base + HANDLE, HANDLE)).isFalse();
    }

    @Test
    @DisplayName("HTTP 404 (identifier not registered yet): not live")
    void notFound() {
        serve("/" + HANDLE, 404, "Not found " + HANDLE);
        assertThat(checker().isLive(base + HANDLE, HANDLE)).isFalse();
    }

    @Test
    @DisplayName("Redirect to the page host, as raid.org does: followed, and live when the page names the RAiD")
    void followsRedirect() {
        server.createContext("/" + HANDLE, exchange -> {
            exchange.getResponseHeaders().add("Location", base + "raids/" + HANDLE + "/");
            exchange.sendResponseHeaders(301, -1);
            exchange.close();
        });
        serve("/raids/" + HANDLE + "/", 200, LANDING_PAGE);

        assertThat(checker().isLive(base + HANDLE, HANDLE)).isTrue();
    }

    @Test
    @DisplayName("URL outside the configured base: never requested")
    void outsideBase() {
        serve("/", 200, LANDING_PAGE);
        final var other = "http://localhost:" + server.getAddress().getPort() + "/" + HANDLE;

        assertThat(checker().isLive(other, HANDLE)).isFalse();
        assertThat(requests).hasValue(0);
    }

    @Test
    @DisplayName("Page host unreachable: not live, no exception")
    void unreachable() {
        server.stop(0);
        assertThat(checker().isLive(base + HANDLE, HANDLE)).isFalse();
    }

    @Test
    @DisplayName("Page host too slow: not live after the request timeout")
    void timeout() {
        server.createContext("/" + HANDLE, exchange -> {
            try {
                Thread.sleep(4_000);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        assertThat(checker().isLive(base + HANDLE, HANDLE)).isFalse();
    }

    @Nested
    @DisplayName("Configured base")
    class Base {
        private final OrcidUpdaterProperties.LandingPage settings = new OrcidUpdaterProperties.LandingPage();

        @ParameterizedTest
        @ValueSource(strings = {
                "https://raid.org/10.82841/86bf1b6c",
                "https://RAID.org/10.82841/86bf1b6c",
                "https://raid.org/10.82841/a/../86bf1b6c"})
        @DisplayName("URLs under https://raid.org/ are allowed")
        void allowed(final String url) {
            assertThat(settings.allows(url)).isTrue();
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "http://raid.org/10.82841/86bf1b6c",
                "https://raid.org.evil.example/10.82841/86bf1b6c",
                "https://raid.org@evil.example/10.82841/86bf1b6c",
                "https://user@raid.org/10.82841/86bf1b6c",
                "https://raid.org:8443/10.82841/86bf1b6c",
                "https://evil.example/https://raid.org/",
                "raid.org/10.82841/86bf1b6c",
                "https://raid.org/10.82841/86bf 1b6c",
                ""})
        @DisplayName("Anything else is refused")
        void refused(final String url) {
            assertThat(settings.allows(url)).isFalse();
        }

        @Test
        @DisplayName("No URL at all is refused")
        void nullUrl() {
            assertThat(settings.allows(null)).isFalse();
        }

        @Test
        @DisplayName("A base with a path only allows URLs under that path, with or without its trailing slash")
        void pathBase() {
            settings.setBaseUrl("https://pages.example.org/raids");
            assertThat(settings.allows("https://pages.example.org/raids/10.1/x")).isTrue();
            assertThat(settings.allows("https://pages.example.org/raidsx/10.1/x")).isFalse();
            assertThat(settings.allows("https://pages.example.org/raids/../admin")).isFalse();
        }
    }
}
