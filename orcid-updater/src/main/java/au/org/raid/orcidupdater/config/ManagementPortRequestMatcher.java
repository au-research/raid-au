package au.org.raid.orcidupdater.config;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.web.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * Matches requests that arrived on the separate management port, when there is one
 * ({@code management.server.port}). The port is taken from the management server once it has
 * started, so a random port (0) works too. With no separate port, nothing matches: the actuator
 * then shares the public port and the public chains decide.
 */
public class ManagementPortRequestMatcher implements RequestMatcher, ApplicationListener<WebServerInitializedEvent> {
    static final String MANAGEMENT_NAMESPACE = "management";

    private volatile int port = -1;

    @Override
    public void onApplicationEvent(final WebServerInitializedEvent event) {
        if (MANAGEMENT_NAMESPACE.equals(event.getApplicationContext().getServerNamespace())) {
            port = event.getWebServer().getPort();
        }
    }

    @Override
    public boolean matches(final HttpServletRequest request) {
        return port > 0 && request.getLocalPort() == port;
    }
}
