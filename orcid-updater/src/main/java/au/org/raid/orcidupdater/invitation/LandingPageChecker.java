package au.org.raid.orcidupdater.invitation;

import au.org.raid.orcidupdater.config.OrcidUpdaterProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

/**
 * Whether a RAiD's landing page is live. A page is live when its URL, after redirects, returns
 * HTTP 200 and the page contains the RAiD's handle.
 *
 * <p>Status alone is not enough. raid.org redirects as soon as the identifier is registered, and
 * the page host can answer 200 with an empty error page before the page is built (seen on
 * ARDC's landing page host, 2026-12-01). Looking for the handle works for any agency's pages.
 *
 * <p>Only URLs under the configured base are requested. Redirects are followed, except from
 * HTTPS to HTTP.
 */
@Slf4j
@Component
public class LandingPageChecker {
    /** A landing page is around 100 KB; the handle appears near the top, well within this. */
    static final int MAX_BYTES_READ = 2 * 1024 * 1024;

    private final HttpClient httpClient;
    private final OrcidUpdaterProperties.LandingPage settings;

    public LandingPageChecker(final OrcidUpdaterProperties properties) {
        this.settings = properties.getInvitation().getLandingPage();
        this.httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(settings.getRequestTimeout())
                .build();
    }

    /** Whether the URL may be requested at all: under the configured base. */
    public boolean allows(final String raidUrl) {
        return settings.allows(raidUrl);
    }

    /** False for a URL outside the configured base, which is never requested. */
    public boolean isLive(final String raidUrl, final String handle) {
        if (!allows(raidUrl)) {
            return false;
        }
        final var request = HttpRequest.newBuilder(URI.create(raidUrl))
                .timeout(settings.getRequestTimeout())
                .header("Accept", "text/html")
                .GET()
                .build();
        try {
            final var response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var body = response.body()) {
                if (response.statusCode() != 200) {
                    log.info("Landing page for {} not live: HTTP {}", handle, response.statusCode());
                    return false;
                }
                final var live = contains(body, handle);
                if (!live) {
                    log.info("Landing page for {} not live: page does not name the RAiD", handle);
                }
                return live;
            }
        } catch (final IOException e) {
            log.info("Landing page for {} not reachable: {}", handle, e.getClass().getSimpleName());
            return false;
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static boolean contains(final InputStream body, final String handle) throws IOException {
        final var page = new String(body.readNBytes(MAX_BYTES_READ), StandardCharsets.UTF_8);
        return page.contains(handle);
    }
}
