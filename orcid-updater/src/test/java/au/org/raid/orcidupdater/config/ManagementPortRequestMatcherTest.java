package au.org.raid.orcidupdater.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.boot.web.context.WebServerInitializedEvent;
import org.springframework.boot.web.server.WebServer;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Which requests count as arriving on the separate management port. */
@DisplayName("ManagementPortRequestMatcher")
class ManagementPortRequestMatcherTest {
    private final ManagementPortRequestMatcher matcher = new ManagementPortRequestMatcher();

    private static WebServerInitializedEvent started(final String namespace, final int port) {
        final var server = mock(WebServer.class);
        when(server.getPort()).thenReturn(port);
        final var context = mock(WebServerApplicationContext.class);
        when(context.getServerNamespace()).thenReturn(namespace);
        return new WebServerInitializedEvent(server) {
            @Override
            public WebServerApplicationContext getApplicationContext() {
                return context;
            }
        };
    }

    private static MockHttpServletRequest on(final int port) {
        final var request = new MockHttpServletRequest("GET", "/actuator/prometheus");
        request.setLocalPort(port);
        return request;
    }

    @Test
    @DisplayName("No separate management port: nothing matches")
    void noManagementPort() {
        matcher.onApplicationEvent(started(null, 8090));

        assertThat(matcher.matches(on(8090))).isFalse();
        assertThat(matcher.matches(on(-1))).isFalse();
    }

    @Test
    @DisplayName("Separate management port: only requests that arrived on it match")
    void managementPort() {
        matcher.onApplicationEvent(started(null, 8090));
        matcher.onApplicationEvent(started(ManagementPortRequestMatcher.MANAGEMENT_NAMESPACE, 8091));

        assertThat(matcher.matches(on(8091))).isTrue();
        assertThat(matcher.matches(on(8090))).isFalse();
    }
}
