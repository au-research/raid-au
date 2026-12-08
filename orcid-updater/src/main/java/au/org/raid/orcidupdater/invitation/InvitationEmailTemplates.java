package au.org.raid.orcidupdater.invitation;

import au.org.raid.orcidupdater.config.OrcidUpdaterProperties;
import au.org.raid.orcidupdater.web.DisplayDates;
import com.samskivert.mustache.Mustache;
import com.samskivert.mustache.MustacheException;
import com.samskivert.mustache.Template;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The invitation email's HTML and plain-text versions, from Mustache templates: the built-in ones,
 * or the RA's own from {@code invitation.email.template-dir}. Every value is HTML-escaped in the
 * HTML version, so RAiD content can't add markup. Templates are checked at startup: an unknown
 * placeholder, or a missing address, link, agency name or contact, stops the updater starting.
 */
@Component
public class InvitationEmailTemplates {
    static final String HTML = "invitation.html.mustache";
    static final String TEXT = "invitation.txt.mustache";
    static final String RAID_INFO_URL = "https://www.raid.org";
    /** Placeholders every template must use, so no RA wording can leave them out. */
    static final List<String> REQUIRED = List.of("recipientEmail", "link", "agencyName", "contactEmail");
    /** WCAG AA for normal text: white on the main colour must reach this. */
    static final double MIN_CONTRAST = 4.5;

    private final OrcidUpdaterProperties properties;
    private final Template html;
    private final Template text;

    public record Rendered(String html, String text) {
    }

    public InvitationEmailTemplates(final OrcidUpdaterProperties properties) {
        this.properties = properties;
        final var email = properties.getInvitation().getEmail();
        checkContrast(email.getMainColour());
        html = compile(email.getTemplateDir(), HTML, true);
        text = compile(email.getTemplateDir(), TEXT, false);
        check(html, HTML);
        check(text, TEXT);
    }

    public Rendered render(final String to, final InvitationEmailSender.Content content) {
        final var model = model(to, content);
        return new Rendered(html.execute(model), text.execute(model));
    }

    /**
     * Every placeholder a template may use. All keys are always present, so a misspelt one fails
     * the startup check instead of rendering as nothing.
     */
    Map<String, Object> model(final String to, final InvitationEmailSender.Content content) {
        final var email = properties.getInvitation().getEmail();
        final var agencyName = properties.getRegistrationAgencyName();
        final var model = new HashMap<String, Object>();
        model.put("recipientEmail", to);
        model.put("raidTitle", content.raidTitle());
        model.put("raidHandle", content.raidHandle());
        model.put("landingPageUrl", content.landingPageUrl());
        // a service point the RAiD API couldn't name: the agency sends on its own behalf
        model.put("servicePointName", content.servicePointName() == null || content.servicePointName().isBlank()
                ? agencyName : content.servicePointName());
        model.put("clientName", properties.getOrcid().getClientName());
        model.put("link", content.link());
        model.put("expiryDate", DisplayDates.format(content.expiresAt()));
        model.put("agencyName", agencyName);
        model.put("contactEmail", properties.getContactEmail());
        model.put("raidInfoUrl", RAID_INFO_URL);
        model.put("logoUrl", blankToNull(email.getLogoUrl()));
        model.put("mainColour", email.getMainColour());
        model.put("footer", blankToNull(email.getFooter()));
        return model;
    }

    private static Template compile(final String templateDir, final String name, final boolean escapeHtml) {
        final var source = templateDir == null || templateDir.isBlank()
                ? builtIn(name)
                : fromDir(Path.of(templateDir), name);
        try {
            return Mustache.compiler().escapeHTML(escapeHtml).nullValue("").compile(source);
        } catch (final MustacheException e) {
            throw new IllegalStateException("Invitation email template %s can't be read: %s"
                    .formatted(name, e.getMessage()), e);
        }
    }

    private static String builtIn(final String name) {
        try (InputStream in = InvitationEmailTemplates.class.getResourceAsStream("/email/" + name)) {
            if (in == null) {
                throw new IllegalStateException("Built-in invitation email template " + name + " is missing");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String fromDir(final Path dir, final String name) {
        final var file = dir.resolve(name);
        if (!Files.isRegularFile(file)) {
            throw new IllegalStateException("orcid-updater.invitation.email.template-dir: %s not found in %s"
                    .formatted(name, dir));
        }
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (final IOException e) {
            throw new IllegalStateException("orcid-updater.invitation.email.template-dir: %s can't be read: %s"
                    .formatted(name, e.getMessage()), e);
        }
    }

    /**
     * Renders the template with and without every optional value, so placeholders in each
     * section are checked, and looks for each required value in the output.
     */
    private void check(final Template template, final String name) {
        for (final var optionalSet : List.of(true, false)) {
            final var model = new HashMap<String, Object>();
            model.putAll(model("recipient@check.invalid", new InvitationEmailSender.Content("10.0/check", "Title",
                    "Service point", optionalSet ? "https://raid.org/10.0/check" : null,
                    "https://app.check.invalid/invitations/check", Instant.EPOCH)));
            model.put("recipientEmail", "requiredRecipientEmail");
            model.put("link", "requiredLink");
            model.put("agencyName", "requiredAgencyName");
            model.put("contactEmail", "requiredContactEmail");
            model.put("logoUrl", optionalSet ? "https://logo.check.invalid/logo.png" : null);
            model.put("footer", optionalSet ? "Footer" : null);
            final String output;
            try {
                output = template.execute(model);
            } catch (final MustacheException e) {
                throw new IllegalStateException("Invitation email template %s: %s".formatted(name, e.getMessage()), e);
            }
            final var missing = REQUIRED.stream()
                    .filter(required -> !output.contains("required" + Character.toUpperCase(required.charAt(0))
                            + required.substring(1)))
                    .toList();
            if (!missing.isEmpty()) {
                throw new IllegalStateException("Invitation email template %s must contain {{%s}}"
                        .formatted(name, String.join("}}, {{", missing)));
            }
        }
    }

    /** White text on the button and header, and links in the main colour on white, must be readable. */
    static void checkContrast(final String colour) {
        final var contrast = 1.05 / (luminance(colour) + 0.05);
        if (contrast < MIN_CONTRAST) {
            throw new IllegalStateException(("orcid-updater.invitation.email.main-colour %s is too light: white text "
                    + "on it has contrast %.1f:1, and at least %.1f:1 is needed").formatted(colour, contrast,
                    MIN_CONTRAST));
        }
    }

    /** WCAG 2 relative luminance of #RRGGBB. */
    static double luminance(final String colour) {
        final var rgb = Integer.parseInt(colour.substring(1), 16);
        return 0.2126 * channel(rgb >> 16) + 0.7152 * channel(rgb >> 8) + 0.0722 * channel(rgb);
    }

    private static double channel(final int value) {
        final var c = (value & 0xFF) / 255.0;
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    private static String blankToNull(final String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
