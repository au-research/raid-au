package au.org.raid.api.validator;

import au.org.raid.api.client.ror.RorClient;
import au.org.raid.api.exception.ResolverUnavailableException;
import au.org.raid.api.exception.ValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

import static au.org.raid.api.endpoint.message.ValidationMessage.INVALID_VALUE_TYPE;
import static au.org.raid.api.endpoint.message.ValidationMessage.NOT_FOUND_TYPE;
import static au.org.raid.api.endpoint.message.ValidationMessage.NOT_SET_TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ServicePointValidatorTest {
    private static final String ROR = "https://ror.org/038sjwq14";

    @Mock
    private RorClient rorClient;
    @InjectMocks
    private ServicePointValidator validator;

    @ParameterizedTest
    @ValueSource(strings = {"https://ror.org/038sjwq14", "https://ror.org/00rqy9422", "https://ror.org/02stey378"})
    @DisplayName("accepts a full ROR URL that exists")
    void acceptsExistingRor(final String value) {
        when(rorClient.exists(value)).thenReturn(true);

        assertThatCode(() -> validator.validateIdentifierOwner(value)).doesNotThrowAnyException();

        verify(rorClient).exists(value);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    @DisplayName("rejects a missing owner as not set, without calling ror.org")
    void rejectsMissingOwner(final String value) {
        final var exception = assertThrows(ValidationException.class, () -> validator.validateIdentifierOwner(value));

        assertThat(exception.getStatus()).isEqualTo(400);
        assertThat(exception.getFailures()).singleElement().satisfies(failure -> {
            assertThat(failure.getFieldId()).isEqualTo("identifierOwner");
            assertThat(failure.getErrorType()).isEqualTo(NOT_SET_TYPE);
        });
        verifyNoInteractions(rorClient);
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
    @DisplayName("rejects a value that is not a full ROR URL, without calling ror.org")
    void rejectsNonRor(final String value) {
        final var exception = assertThrows(ValidationException.class, () -> validator.validateIdentifierOwner(value));

        assertThat(exception.getStatus()).isEqualTo(400);
        assertThat(exception.getFailures()).singleElement().satisfies(failure -> {
            assertThat(failure.getFieldId()).isEqualTo("identifierOwner");
            assertThat(failure.getErrorType()).isEqualTo(INVALID_VALUE_TYPE);
            assertThat(failure.getMessage()).contains("https://ror.org/038sjwq14");
        });
        verifyNoInteractions(rorClient);
    }

    @Test
    @DisplayName("rejects a well-formed ROR that does not exist as not found")
    void rejectsNonexistentRor() {
        when(rorClient.exists(ROR)).thenReturn(false);

        final var exception = assertThrows(ValidationException.class, () -> validator.validateIdentifierOwner(ROR));

        assertThat(exception.getStatus()).isEqualTo(400);
        assertThat(exception.getFailures()).singleElement().satisfies(failure -> {
            assertThat(failure.getFieldId()).isEqualTo("identifierOwner");
            assertThat(failure.getErrorType()).isEqualTo(NOT_FOUND_TYPE);
        });
    }

    @Test
    @DisplayName("answers 503 when ror.org cannot be reached")
    void unreachableRorIsUnavailable() {
        when(rorClient.exists(ROR)).thenThrow(new ResourceAccessException("Read timed out"));

        final var exception = assertThrows(ResolverUnavailableException.class,
                () -> validator.validateIdentifierOwner(ROR));

        assertThat(exception.getStatus()).isEqualTo(503);
        assertThat(exception.getUnavailableResolvers()).singleElement().satisfies(resolver -> {
            assertThat(resolver.getField()).isEqualTo("identifierOwner");
            assertThat(resolver.getValue()).isEqualTo(ROR);
            assertThat(resolver.getResolver()).isEqualTo("ROR");
            assertThat(resolver.getDownstreamStatus()).isNull();
        });
    }

    @Test
    @DisplayName("answers 503 when ror.org returns a server error")
    void rorServerErrorIsUnavailable() {
        when(rorClient.exists(ROR)).thenThrow(new HttpServerErrorException(HttpStatus.BAD_GATEWAY));

        final var exception = assertThrows(ResolverUnavailableException.class,
                () -> validator.validateIdentifierOwner(ROR));

        assertThat(exception.getStatus()).isEqualTo(503);
        assertThat(exception.getUnavailableResolvers()).singleElement()
                .satisfies(resolver -> assertThat(resolver.getDownstreamStatus()).isEqualTo(502));
    }
}
