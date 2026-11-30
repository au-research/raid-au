package au.org.raid.api.util;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * An If-Match request header compared with a RAiD's version, which is sent to clients as the strong
 * entity tag {@code "3"}. Follows RFC 9110, section 13.1.1: {@code *} matches any version, and only
 * strong entity tags are compared, so a weak tag ({@code W/"3"}) never matches.
 */
public final class IfMatch {
    private static final String ANY_TAG = "*";
    private static final IfMatch ABSENT = new IfMatch(false, false, Set.of());

    private final boolean present;
    private final boolean any;
    private final Set<String> tags;

    private IfMatch(final boolean present, final boolean any, final Set<String> tags) {
        this.present = present;
        this.any = any;
        this.tags = tags;
    }

    public static IfMatch absent() {
        return ABSENT;
    }

    public static IfMatch parse(final String header) {
        if (header == null || header.isBlank()) {
            return ABSENT;
        }

        final var values = Arrays.stream(header.split(","))
                .map(String::trim)
                .collect(Collectors.toSet());

        if (values.contains(ANY_TAG)) {
            return new IfMatch(true, true, Set.of());
        }

        final var strongTags = values.stream()
                .filter(value -> value.length() >= 2 && value.startsWith("\"") && value.endsWith("\""))
                .map(value -> value.substring(1, value.length() - 1))
                .collect(Collectors.toUnmodifiableSet());

        return new IfMatch(true, false, strongTags);
    }

    /** The entity tag for a RAiD version. */
    public static String entityTag(final int version) {
        return "\"%d\"".formatted(version);
    }

    /**
     * True when the header names one or more versions, so a save that loses a race with another
     * save of the same version is a failed precondition rather than a stale update.
     */
    public boolean namesVersion() {
        return present && !any;
    }

    public boolean matches(final Integer version) {
        if (!namesVersion()) {
            return true;
        }
        return version != null && tags.contains(String.valueOf(version));
    }
}
