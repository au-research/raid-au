package au.org.raid.orcidupdater.signin;

import au.org.raid.orcidupdater.signin.OrcidEmailReader.EmailReadException;
import au.org.raid.orcidupdater.support.TestProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@DisplayName("OrcidEmailReader")
class OrcidEmailReaderTest {
    private static final String ID = "https://sandbox.orcid.org/0000-0001-5109-3700";
    private static final String EMAIL_URL = "https://api.sandbox.orcid.org/v3.0/0000-0001-5109-3700/email";

    private MockRestServiceServer server;
    private OrcidEmailReader reader;

    @BeforeEach
    void setUp() {
        final var builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        reader = new OrcidEmailReader(builder, TestProperties.complete());
    }

    @Test
    @DisplayName("Reads the bare iD's emails with the researcher's token and keeps only verified addresses")
    void verifiedOnly() {
        // the shape the sandbox returned on 2026-12-08, trimmed
        server.expect(requestTo(EMAIL_URL))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer access-token"))
                .andRespond(withSuccess("""
                        {"email": [
                          {"email": "primary@example.org", "verified": true, "primary": true, "visibility": "limited"},
                          {"email": "unverified@example.org", "verified": false, "primary": false, "visibility": "public"},
                          {"email": "", "verified": true}
                        ]}""", MediaType.APPLICATION_JSON));

        assertThat(reader.verifiedEmails(ID, "access-token")).containsExactly("primary@example.org");
        server.verify();
    }

    @Test
    @DisplayName("Every address kept private: an empty list")
    void privateEmails() {
        server.expect(requestTo(EMAIL_URL)).andRespond(withSuccess("{\"email\": []}", MediaType.APPLICATION_JSON));

        assertThat(reader.verifiedEmails(ID, "access-token")).isEmpty();
    }

    @Test
    @DisplayName("An error status: EmailReadException with the status only")
    void errorStatus() {
        server.expect(requestTo(EMAIL_URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                .body("{\"error\":\"invalid_token\",\"token\":\"access-token\"}"));

        assertThatThrownBy(() -> reader.verifiedEmails(ID, "access-token"))
                .isInstanceOf(EmailReadException.class)
                .hasMessage("ORCID email read returned 401");
    }

    @Test
    @DisplayName("Unreachable: EmailReadException naming the cause")
    void unreachable() {
        server.expect(requestTo(EMAIL_URL)).andRespond(withException(new IOException("connection reset")));

        assertThatThrownBy(() -> reader.verifiedEmails(ID, "access-token"))
                .isInstanceOf(EmailReadException.class)
                .hasMessage("ORCID email read failed: IOException: connection reset");
    }

    @Test
    @DisplayName("A body that isn't JSON: EmailReadException, never an unexpected failure")
    void unreadable() {
        server.expect(requestTo(EMAIL_URL)).andRespond(withSuccess("<html>", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> reader.verifiedEmails(ID, "access-token"))
                .isInstanceOf(EmailReadException.class)
                .hasMessageStartingWith("ORCID email response could not be read");
    }
}
