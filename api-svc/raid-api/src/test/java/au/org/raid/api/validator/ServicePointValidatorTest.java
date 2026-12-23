package au.org.raid.api.validator;

import au.org.raid.api.exception.ValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static au.org.raid.api.endpoint.message.ValidationMessage.INVALID_VALUE_TYPE;
import static au.org.raid.api.endpoint.message.ValidationMessage.NOT_SET_TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ServicePointValidatorTest {
    private final ServicePointValidator validator = new ServicePointValidator();

    @ParameterizedTest
    @ValueSource(strings = {"https://ror.org/038sjwq14", "https://ror.org/00rqy9422", "https://ror.org/02stey378"})
    @DisplayName("accepts a full ROR URL")
    void acceptsRorUrl(final String value) {
        assertThatCode(() -> validator.validateIdentifierOwner(value)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    @DisplayName("rejects a missing owner as not set")
    void rejectsMissingOwner(final String value) {
        final var exception = assertThrows(ValidationException.class, () -> validator.validateIdentifierOwner(value));

        assertThat(exception.getStatus()).isEqualTo(400);
        assertThat(exception.getFailures()).singleElement().satisfies(failure -> {
            assertThat(failure.getFieldId()).isEqualTo("identifierOwner");
            assertThat(failure.getErrorType()).isEqualTo(NOT_SET_TYPE);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "not-a-ror",
            "https://example.org/038sjwq14",
            "https://ror.org/",
            "038sjwq14",                     // bare ID: not accepted, matches the agency app form rule
            "http://ror.org/038sjwq14",      // http, not https
            "https://ror.org/038SJWQ14",     // upper case
            "https://ror.org/038sjwq1",      // 8 characters
            "https://ror.org/038sjwq144",    // 10 characters
            "https://ror.org/038sjwq14/",    // trailing slash
            " https://ror.org/038sjwq14",    // leading space
            "https://ror.org/038sjwq14\n",   // trailing newline
            "https://www.ror.org/038sjwq14", // wrong host
            "https://ror.org/038-jwq14"      // illegal character
    })
    @DisplayName("rejects a value that is not a full ROR URL")
    void rejectsNonRor(final String value) {
        final var exception = assertThrows(ValidationException.class, () -> validator.validateIdentifierOwner(value));

        assertThat(exception.getStatus()).isEqualTo(400);
        assertThat(exception.getFailures()).singleElement().satisfies(failure -> {
            assertThat(failure.getFieldId()).isEqualTo("identifierOwner");
            assertThat(failure.getErrorType()).isEqualTo(INVALID_VALUE_TYPE);
            assertThat(failure.getMessage()).contains("https://ror.org/038sjwq14");
        });
    }

}
