package au.org.raid.orcidupdater.signin;

import au.org.raid.orcidupdater.config.OrcidUpdaterProperties;
import au.org.raid.orcidupdater.net.ConnectionFailure;
import au.org.raid.orcidupdater.orcid.OrcidMemberClient;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads the email addresses on a researcher's ORCID record with the token they just granted.
 * The /read-limited scope returns only addresses the researcher shares with trusted parties or
 * everyone; an address they keep to themselves is not returned (checked against the ORCID
 * sandbox, 2026-12-08). Addresses are never logged.
 */
@Component
public class OrcidEmailReader {
    private final RestClient restClient;

    public OrcidEmailReader(final RestClient.Builder builder, final OrcidUpdaterProperties properties) {
        this.restClient = builder.baseUrl(properties.getOrcid().getApiUrl()).build();
    }

    /**
     * @return the verified addresses the token can see, possibly none
     * @throws EmailReadException ORCID refused, failed or couldn't be reached
     */
    public List<String> verifiedEmails(final String orcidId, final String accessToken) {
        final JsonNode body;
        try {
            body = restClient.get()
                    .uri("/{id}/email", OrcidMemberClient.bareId(orcidId))
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (final HttpStatusCodeException e) {
            // the body is not kept: it can echo the request
            throw new EmailReadException("ORCID email read returned " + e.getStatusCode().value());
        } catch (final ResourceAccessException e) {
            throw new EmailReadException("ORCID email read failed: " + ConnectionFailure.describe(e));
        } catch (final RestClientException e) {
            throw new EmailReadException("ORCID email response could not be read: " + e.getClass().getSimpleName());
        }

        final var emails = new ArrayList<String>();
        if (body != null) {
            for (final var email : body.path("email")) {
                final var address = email.path("email").asText("");
                if (email.path("verified").asBoolean(false) && !address.isBlank()) {
                    emails.add(address);
                }
            }
        }
        return emails;
    }

    public static class EmailReadException extends RuntimeException {
        public EmailReadException(final String message) {
            super(message);
        }
    }
}
