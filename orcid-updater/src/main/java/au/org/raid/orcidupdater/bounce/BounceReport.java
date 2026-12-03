package au.org.raid.orcidupdater.bounce;

import au.org.raid.orcidupdater.crypto.InvitationMessageId;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeUtility;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * What one message in the bounce mailbox says about an invitation email. Only a delivery status
 * notification (RFC 3464: multipart/report with a message/delivery-status part) is read, and only
 * a permanent failure ({@code Action: failed}, {@code Status: 5.x.x}) of a message with an
 * invitation's Message-ID counts. Everything else, including temporary failures, delays and
 * auto-replies, is left alone.
 * <p>
 * Never holds the recipient's address: only the invitation and the status code are kept.
 */
public record BounceReport(Kind kind, UUID invitationId, String status) {
    /** Bytes read from any one part; reports are small, and a mailbox can hold anything. */
    static final int PART_LIMIT = 256 * 1024;
    private static final int MAX_PARTS = 20;
    private static final int MAX_DEPTH = 3;
    private static final Pattern STATUS = Pattern.compile("^([245])\\.(\\d{1,3})\\.(\\d{1,3})\\b");

    public enum Kind {
        /** Not a delivery status notification. */
        NOT_A_REPORT,
        /** A report, but no recipient failed permanently (delayed, delivered, or a 4.x.x status). */
        NOT_PERMANENT,
        /** A permanent failure, but of no invitation email (or of several, which is ambiguous). */
        NO_INVITATION,
        /** A permanent failure of an invitation email. */
        PERMANENT
    }

    /**
     * A permanent failure for security or policy reasons (5.7.x), such as SPF, DKIM or DMARC
     * failing or a blocklist: the RA's mail setup, not the address.
     */
    public boolean isPolicy() {
        return status != null && status.startsWith("5.7.");
    }

    @Override
    public String toString() {
        return "BounceReport[%s, invitation=%s, status=%s]".formatted(kind, invitationId, status);
    }

    public static BounceReport read(final Part message, final InvitationMessageId messageIds)
            throws MessagingException, IOException {
        if (!message.isMimeType("multipart/report")) {
            return new BounceReport(Kind.NOT_A_REPORT, null, null);
        }
        final var parts = new ArrayList<Part>();
        collect(message, parts, 0);
        final var statuses = parts.stream().filter(BounceReport::isDeliveryStatus).toList();
        if (statuses.isEmpty()) {
            return new BounceReport(Kind.NOT_A_REPORT, null, null);
        }

        String permanent = null;
        for (final var part : statuses) {
            permanent = permanentFailure(text(part));
            if (permanent != null) {
                break;
            }
        }
        if (permanent == null) {
            return new BounceReport(Kind.NOT_PERMANENT, null, null);
        }

        // the original's Message-ID, from the quoted headers or message, or the report's own references
        final Set<UUID> invitations = new LinkedHashSet<>();
        invitations.addAll(messageIds.findIn(String.join(" ", headers(message, "In-Reply-To"),
                headers(message, "References"))));
        for (final var part : parts) {
            if (!isDeliveryStatus(part)) {
                invitations.addAll(messageIds.findIn(text(part)));
            }
        }
        if (invitations.size() != 1) {
            return new BounceReport(Kind.NO_INVITATION, null, permanent);
        }
        return new BounceReport(Kind.PERMANENT, invitations.iterator().next(), permanent);
    }

    /**
     * The first recipient's permanent failure status (e.g. "5.1.1"), or null. The body is the
     * per-message fields, then a block of fields per recipient, separated by blank lines.
     */
    static String permanentFailure(final String deliveryStatus) {
        for (final var fields : blocks(deliveryStatus)) {
            final var action = fields.getOrDefault("action", "").trim();
            final var status = STATUS.matcher(fields.getOrDefault("status", "").trim());
            if (action.equalsIgnoreCase("failed") && status.find() && status.group(1).equals("5")) {
                return status.group(0);
            }
        }
        return null;
    }

    private static List<Map<String, String>> blocks(final String body) {
        final var blocks = new ArrayList<Map<String, String>>();
        var fields = new HashMap<String, String>();
        String last = null;
        for (final var line : body.split("\r?\n", -1)) {
            if (line.isBlank()) {
                if (!fields.isEmpty()) {
                    blocks.add(fields);
                    fields = new HashMap<>();
                }
                last = null;
            } else if (Character.isWhitespace(line.charAt(0)) && last != null) {
                fields.merge(last, " " + line.trim(), String::concat);
            } else {
                final var colon = line.indexOf(':');
                if (colon > 0) {
                    last = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                    fields.put(last, line.substring(colon + 1).trim());
                }
            }
        }
        if (!fields.isEmpty()) {
            blocks.add(fields);
        }
        return blocks;
    }

    private static boolean isDeliveryStatus(final Part part) {
        try {
            return part.isMimeType("message/delivery-status") || part.isMimeType("message/global-delivery-status");
        } catch (final MessagingException e) {
            return false;
        }
    }

    /** Every leaf part, and nested messages as one part each (their text holds their headers). */
    private static void collect(final Part part, final List<Part> parts, final int depth)
            throws MessagingException, IOException {
        if (parts.size() >= MAX_PARTS) {
            return;
        }
        if (part.isMimeType("multipart/*") && depth < MAX_DEPTH) {
            final var multipart = (Multipart) part.getContent();
            for (int i = 0; i < multipart.getCount() && parts.size() < MAX_PARTS; i++) {
                collect(multipart.getBodyPart(i), parts, depth + 1);
            }
        } else if (depth > 0) {
            parts.add(part);
        }
    }

    /**
     * The part's body, transfer-decoded, up to {@link #PART_LIMIT} bytes. Jakarta Mail ignores a
     * transfer encoding on message/* parts, which the RFCs forbid but some servers use for the
     * returned original, so those are decoded here.
     */
    private static String text(final Part part) throws MessagingException, IOException {
        final var encoding = part instanceof MimeBodyPart mime ? mime.getEncoding() : null;
        final var forced = part.isMimeType("message/*") && encoding != null
                && (encoding.equalsIgnoreCase("base64") || encoding.equalsIgnoreCase("quoted-printable"));
        try (InputStream in = forced
                ? MimeUtility.decode(((MimeBodyPart) part).getRawInputStream(), encoding)
                : part.getInputStream()) {
            return new String(in.readNBytes(PART_LIMIT), StandardCharsets.ISO_8859_1);
        }
    }

    private static String headers(final Part part, final String name) throws MessagingException {
        final var values = part.getHeader(name);
        return values == null ? "" : String.join(" ", values);
    }
}
