package au.org.raid.orcidupdater.net;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.ResourceAccessException;

import java.io.IOException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

import static org.assertj.core.api.Assertions.assertThat;

class ConnectionFailureTest {

    @Test
    @DisplayName("Names the deepest cause's type and message, not the wrapper's")
    void deepestCause() {
        final var failure = new ResourceAccessException("I/O error on POST request for \"https://sandbox.orcid.org/oauth/token\"",
                new IOException("wrapped", new SocketException("Connection reset")));

        assertThat(ConnectionFailure.describe(failure)).isEqualTo("SocketException: Connection reset");
    }

    @Test
    @DisplayName("Timeouts and unknown hosts are told apart")
    void kinds() {
        assertThat(ConnectionFailure.describe(new ResourceAccessException("x", new SocketTimeoutException("Read timed out"))))
                .isEqualTo("SocketTimeoutException: Read timed out");
        assertThat(ConnectionFailure.describe(new ResourceAccessException("x", new UnknownHostException("sandbox.orcid.org"))))
                .isEqualTo("UnknownHostException: sandbox.orcid.org");
    }

    @Test
    @DisplayName("A cause with no message gives its type alone")
    void noMessage() {
        assertThat(ConnectionFailure.describe(new ResourceAccessException("x", new SocketTimeoutException())))
                .isEqualTo("SocketTimeoutException");
        assertThat(ConnectionFailure.describe(new ResourceAccessException("x", new SocketException(" "))))
                .isEqualTo("SocketException");
    }

    @Test
    @DisplayName("With no cause, the failure itself is described")
    void noCause() {
        assertThat(ConnectionFailure.describe(new ResourceAccessException("I/O error")))
                .isEqualTo("ResourceAccessException: I/O error");
    }

    @Test
    @DisplayName("ORCID iDs in the message are redacted")
    void redactsOrcidIds() {
        final var failure = new ResourceAccessException("x",
                new SocketException("reset on https://api.sandbox.orcid.org/v3.0/0009-0002-3966-4421/membership"));

        assertThat(ConnectionFailure.describe(failure))
                .doesNotContain("0009-0002-3966-4421")
                .contains("[ORCID iD]");
    }

    @Test
    @DisplayName("A long message is cut short")
    void longMessage() {
        final var failure = new ResourceAccessException("x", new SocketException("a".repeat(1000)));

        assertThat(ConnectionFailure.describe(failure))
                .hasSize("SocketException: ".length() + ConnectionFailure.MAX_MESSAGE_LENGTH + "...".length())
                .endsWith("...");
    }
}
