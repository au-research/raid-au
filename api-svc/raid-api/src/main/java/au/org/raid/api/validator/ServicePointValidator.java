package au.org.raid.api.validator;

import au.org.raid.api.client.ror.RorClient;
import au.org.raid.api.exception.ResolverUnavailableException;
import au.org.raid.api.exception.ValidationException;
import au.org.raid.idl.raidv2.model.ValidationFailure;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

import java.util.List;
import java.util.regex.Pattern;

import static au.org.raid.api.endpoint.message.ValidationMessage.INVALID_VALUE_MESSAGE;
import static au.org.raid.api.endpoint.message.ValidationMessage.INVALID_VALUE_TYPE;
import static au.org.raid.api.endpoint.message.ValidationMessage.NOT_FOUND_TYPE;
import static au.org.raid.api.endpoint.message.ValidationMessage.NOT_SET_MESSAGE;
import static au.org.raid.api.endpoint.message.ValidationMessage.NOT_SET_TYPE;
import static au.org.raid.api.exception.ResolverUnavailableException.toUnavailableResolver;
import static au.org.raid.api.util.StringUtil.isBlank;

/**
 * Validates the fields of a service point create or update request.
 * <p>
 * The owner must be a full ROR URL that exists. The pattern matches the agency app's form rule
 * and {@link OrganisationValidator}, so the UI and the API accept the same values.
 * <p>
 * Existence is checked here because every RAiD minted for the service point takes this value as
 * its owner, and publishing to DataCite looks up the owner's name on ror.org. A ROR that does
 * not exist would otherwise be accepted now and fail every later mint for the service point.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ServicePointValidator {
    static final String IDENTIFIER_OWNER_FIELD = "identifierOwner";
    // see https://ror.readme.io/docs/ror-identifier-pattern
    static final Pattern ROR_URL = Pattern.compile("^https://ror\\.org/[0-9a-z]{9}$");

    private final RorClient rorClient;

    /**
     * @throws ValidationException (HTTP 400) if the identifier owner is missing, is not a ROR URL,
     *                             or is a ROR that does not exist
     * @throws ResolverUnavailableException (HTTP 503) if ror.org could not be reached or did not
     *                                      answer with a clean 200 or 404
     */
    public void validateIdentifierOwner(final String identifierOwner) {
        if (isBlank(identifierOwner)) {
            throw new ValidationException(List.of(new ValidationFailure()
                    .fieldId(IDENTIFIER_OWNER_FIELD)
                    .errorType(NOT_SET_TYPE)
                    .message(NOT_SET_MESSAGE)));
        }

        if (!ROR_URL.matcher(identifierOwner).matches()) {
            throw new ValidationException(List.of(new ValidationFailure()
                    .fieldId(IDENTIFIER_OWNER_FIELD)
                    .errorType(INVALID_VALUE_TYPE)
                    .message(INVALID_VALUE_MESSAGE + " - should be a ROR URL like https://ror.org/038sjwq14")));
        }

        final boolean exists;
        try {
            exists = rorClient.exists(identifierOwner);
        } catch (RestClientException e) {
            // Timeouts, DNS or connection failures and non-404 responses: ror.org is at fault,
            // not the caller's input, so answer 503 and let the caller retry.
            log.error("External resolver check failed during ROR validation of {}", identifierOwner, e);
            throw new ResolverUnavailableException(List.of(
                    toUnavailableResolver(IDENTIFIER_OWNER_FIELD, identifierOwner, "ROR", e)));
        }

        if (!exists) {
            throw new ValidationException(List.of(new ValidationFailure()
                    .fieldId(IDENTIFIER_OWNER_FIELD)
                    .errorType(NOT_FOUND_TYPE)
                    .message("This ROR does not exist")));
        }
    }
}
