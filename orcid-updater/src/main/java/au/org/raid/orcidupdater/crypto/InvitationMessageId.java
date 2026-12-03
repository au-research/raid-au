package au.org.raid.orcidupdater.crypto;

import au.org.raid.orcidupdater.config.OrcidUpdaterProperties;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The Message-ID of an invitation email, which a bounce quotes. It names the invitation, because
 * the address is deleted once the email is sent, and carries a keyed tag, so a forged bounce
 * can't end someone else's invitation: only the recipient sees a real one.
 * <p>
 * {@code <invitation.<id>.<tag>@<sender's domain>>}, tag = HMAC-SHA-256 of the id, keyed from
 * {@code link-encryption-key}, truncated to 128 bits. Changing that key means bounces for emails
 * sent before the change no longer match.
 */
@Component
public class InvitationMessageId {
    private static final String ALGORITHM = "HmacSHA256";
    private static final String LABEL = "invitation-message-id";
    private static final int TAG_BYTES = 16;
    private static final Pattern QUOTED = Pattern.compile(
            "invitation\\.([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\\.([A-Za-z0-9_-]{22})@",
            Pattern.CASE_INSENSITIVE);

    private final SecretKeySpec key;
    private final String domain;

    public InvitationMessageId(final OrcidUpdaterProperties properties) {
        this.key = new SecretKeySpec(hmac(new SecretKeySpec(
                properties.getLinkEncryptionKey().getBytes(StandardCharsets.UTF_8), ALGORITHM), LABEL), ALGORITHM);
        this.domain = domain(properties.getMail().getFrom());
    }

    public String create(final UUID invitationId) {
        return "<invitation.%s.%s@%s>".formatted(invitationId, tag(invitationId), domain);
    }

    /**
     * Invitations whose Message-ID appears in the text with a valid tag. Text that only looks like
     * one is ignored.
     */
    public Set<UUID> findIn(final CharSequence text) {
        final var found = new LinkedHashSet<UUID>();
        final var matcher = QUOTED.matcher(text);
        while (matcher.find()) {
            final UUID id;
            try {
                id = UUID.fromString(matcher.group(1).toLowerCase());
            } catch (final IllegalArgumentException e) {
                continue;
            }
            if (MessageDigest.isEqual(tag(id).getBytes(StandardCharsets.US_ASCII),
                    matcher.group(2).getBytes(StandardCharsets.US_ASCII))) {
                found.add(id);
            }
        }
        return found;
    }

    private String tag(final UUID invitationId) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(Arrays.copyOf(hmac(key, invitationId.toString()), TAG_BYTES));
    }

    private static byte[] hmac(final SecretKeySpec key, final String value) {
        try {
            final var mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (final GeneralSecurityException e) {
            // HmacSHA256 is mandatory in every Java runtime, so this means a broken JVM
            throw new IllegalStateException("HMAC-SHA-256 unavailable", e);
        }
    }

    /** The sender's domain, so the Message-ID is unique to the RA. */
    static String domain(final String from) {
        final String address;
        try {
            address = new InternetAddress(from, false).getAddress();
        } catch (final AddressException e) {
            throw new IllegalStateException("orcid-updater.mail.from is not an email address", e);
        }
        return Optional.ofNullable(address).filter(a -> a.indexOf('@') > 0)
                .map(a -> a.substring(a.lastIndexOf('@') + 1))
                .orElseThrow(() -> new IllegalStateException("orcid-updater.mail.from has no domain"));
    }
}
