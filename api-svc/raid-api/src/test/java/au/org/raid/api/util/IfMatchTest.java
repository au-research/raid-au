package au.org.raid.api.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class IfMatchTest {

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  "})
    @DisplayName("No header matches any version and names none")
    void absent(final String header) {
        final var ifMatch = IfMatch.parse(header);

        assertThat(ifMatch.namesVersion()).isFalse();
        assertThat(ifMatch.matches(1)).isTrue();
        assertThat(ifMatch.matches(null)).isTrue();
    }

    @Test
    @DisplayName("* matches any version and names none")
    void any() {
        final var ifMatch = IfMatch.parse("*");

        assertThat(ifMatch.namesVersion()).isFalse();
        assertThat(ifMatch.matches(7)).isTrue();
    }

    @Test
    @DisplayName("A strong tag matches only its version")
    void strongTag() {
        final var ifMatch = IfMatch.parse("\"3\"");

        assertThat(ifMatch.namesVersion()).isTrue();
        assertThat(ifMatch.matches(3)).isTrue();
        assertThat(ifMatch.matches(4)).isFalse();
        assertThat(ifMatch.matches(null)).isFalse();
    }

    @Test
    @DisplayName("Any tag in a list can match")
    void list() {
        final var ifMatch = IfMatch.parse("\"2\", \"3\"");

        assertThat(ifMatch.matches(2)).isTrue();
        assertThat(ifMatch.matches(3)).isTrue();
        assertThat(ifMatch.matches(4)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"W/\"3\"", "3", "\"", "\"3"})
    @DisplayName("Weak or malformed tags never match, but still make the request conditional")
    void weakOrMalformed(final String header) {
        final var ifMatch = IfMatch.parse(header);

        assertThat(ifMatch.namesVersion()).isTrue();
        assertThat(ifMatch.matches(3)).isFalse();
    }

    @Test
    @DisplayName("The entity tag for a version is the version in quotes")
    void entityTag() {
        assertThat(IfMatch.entityTag(3)).isEqualTo("\"3\"");
        assertThat(IfMatch.parse(IfMatch.entityTag(3)).matches(3)).isTrue();
    }
}
