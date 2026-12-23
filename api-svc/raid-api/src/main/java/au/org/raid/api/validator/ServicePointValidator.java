package au.org.raid.api.validator;

import au.org.raid.api.exception.ValidationException;
import au.org.raid.idl.raidv2.model.ValidationFailure;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.regex.Pattern;

import static au.org.raid.api.endpoint.message.ValidationMessage.INVALID_VALUE_MESSAGE;
import static au.org.raid.api.endpoint.message.ValidationMessage.INVALID_VALUE_TYPE;
import static au.org.raid.api.endpoint.message.ValidationMessage.NOT_SET_MESSAGE;
import static au.org.raid.api.endpoint.message.ValidationMessage.NOT_SET_TYPE;
import static au.org.raid.api.util.StringUtil.isBlank;

/**
 * Validates the fields of a service point create or update request.
 * <p>
 * The owner must be a full ROR URL. The pattern matches the agency app's form rule and
 * {@link OrganisationValidator}, so the UI and the API accept the same values. It is a format
 * check only: no request is made to ror.org, so a write never depends on ROR being reachable.
 */
@Component
public class ServicePointValidator {
    static final String IDENTIFIER_OWNER_FIELD = "identifierOwner";
    // see https://ror.readme.io/docs/ror-identifier-pattern
    static final Pattern ROR_URL = Pattern.compile("^https://ror\\.org/[0-9a-z]{9}$");

    /**
     * @throws ValidationException (HTTP 400) if the identifier owner is missing or not a ROR URL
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
    }
}
