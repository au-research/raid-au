package au.org.raid.orcidupdater.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.net.URI;
import java.time.Duration;

/**
 * Settings every registration agency must supply (RAID-975). Validation runs at startup, so a
 * partly configured updater fails to start and Spring's failure report names every missing
 * setting at once.
 *
 * <p>No {@code @Data} or {@code @ToString}: several fields are secrets and must never be logged.
 * Only presence is validated on secrets, because a failed format check would echo the value.
 */
@Getter
@Setter
@Validated
@ConfigurationProperties(prefix = "orcid-updater")
public class OrcidUpdaterProperties {

    @Valid
    @NotNull
    private Orcid orcid = new Orcid();

    @Valid
    @NotNull
    private RaidApi raidApi = new RaidApi();

    @Valid
    @NotNull
    private Keycloak keycloak = new Keycloak();

    @Valid
    @NotNull
    private Mail mail = new Mail();

    @Valid
    @NotNull
    private Invitation invitation = new Invitation();

    @Valid
    @NotNull
    private OrcidWrite orcidWrite = new OrcidWrite();

    @Valid
    @NotNull
    private Ror ror = new Ror();

    @Valid
    @NotNull
    private Work work = new Work();

    @Valid
    @NotNull
    private Bounce bounce = new Bounce();

    /** HMAC-SHA-256 key for the email fingerprint kept when a researcher ticks "Remember me". */
    @NotBlank
    private String emailHashSecret;

    /** Key for encrypting researchers' ORCID tokens at rest. Length is checked by TokenCipher. */
    @NotBlank
    private String tokenEncryptionKey;

    /**
     * Key for encrypting the email fingerprint carried in an invitation link, so the fingerprint
     * is stored only if the researcher consents (RAID-1002). Length is checked by LinkCipher,
     * which can report it without echoing the value.
     */
    @NotBlank
    private String linkEncryptionKey;

    /** Shared secret the RAiD API presents in the X-Api-Key header. */
    @NotBlank
    private String apiKey;

    /**
     * The RAiD app that shows researchers their pages, e.g. https://app.example.org (RAID-977).
     * Invitation links and the ORCID redirect URI point into it, and it is the only origin
     * allowed to call the updater from a browser.
     */
    @NotBlank
    private String appBaseUrl;

    /**
     * The RA's own contact, never a service point's: named in the invitation email so a recipient
     * can check it is genuine, and returned with the invitation for the app's landing page, where
     * researchers also ask for their stored data to be deleted.
     */
    @NotBlank
    private String contactEmail;

    /**
     * The registration agency's name as researchers know it, e.g. "ARDC". The invitation email
     * is sent by it on behalf of the service point, and the landing page names it.
     */
    @NotBlank
    private String registrationAgencyName;

    /** A URL in the RAiD app; a trailing slash on the base URL is ignored. */
    public String appUrl(final String path) {
        return appBaseUrl.replaceAll("/+$", "") + path;
    }

    @Getter
    @Setter
    public static class Orcid {
        @NotBlank
        private String clientId;
        @NotBlank
        private String clientSecret;
        /** Shown to researchers on the landing page and in the email, e.g. "ARDC RAiD Service". */
        @NotBlank
        private String clientName;
        /** https://orcid.org or https://sandbox.orcid.org: sign-in and iD URLs. */
        @NotBlank
        private String baseUrl;
        /** https://api.orcid.org/v3.0 or https://api.sandbox.orcid.org/v3.0: member API. */
        @NotBlank
        private String apiUrl;
    }

    @Getter
    @Setter
    public static class RaidApi {
        @NotBlank
        private String baseUrl;
        /**
         * The updater's own Keycloak client, which holds contributor-writer. It authenticates with
         * private_key_jwt, so there is no secret to configure (RAID-1011 provisions it).
         */
        @NotBlank
        private String clientId = "orcid-updater";
    }

    @Getter
    @Setter
    public static class Keycloak {
        /** Issuer of minter and administrator tokens, e.g. https://iam.example.org/realms/raid. */
        @NotBlank
        private String issuerUri;
    }

    @Getter
    @Setter
    public static class Mail {
        @NotBlank
        private String host;
        private int port = 587;
        /** Optional: some RA relays accept mail without authentication. */
        private String username;
        private String password;
        private boolean startTls = true;
        /** Sender on the RA's own domain. */
        @NotBlank
        private String from;
        /**
         * Optional envelope sender (Return-Path), where mail servers send bounces. Unset: they go
         * to {@link #from}. Set it to the mailbox the updater reads bounces from.
         */
        private String bounceAddress;
    }

    /**
     * The mailbox bounces arrive in, read over IMAP. Optional: with no host, bounces are not read
     * and an email that bounces after the mail server accepted it goes unnoticed.
     */
    @Getter
    @Setter
    public static class Bounce {
        private String imapHost;
        @Min(1)
        private int imapPort = 993;
        private String imapUsername;
        private String imapPassword;
        /** IMAP over TLS (imaps); false only for a local test server. */
        private boolean imapSsl = true;
        @NotBlank
        private String folder = "INBOX";
        @NotNull
        private Duration pollInterval = Duration.ofMinutes(5);
        /** Messages read per poll. */
        @Min(1)
        private int batchSize = 50;

        public boolean isEnabled() {
            return imapHost != null && !imapHost.isBlank();
        }

        /** With a host, the login is required; named so the startup failure says which. */
        @AssertTrue(message = "imap-username and imap-password are required when bounce.imap-host is set")
        public boolean isImapLoginSet() {
            return !isEnabled() || (imapUsername != null && !imapUsername.isBlank()
                    && imapPassword != null && !imapPassword.isBlank());
        }
    }

    @Getter
    @Setter
    public static class Invitation {
        /** How long the link works, counted from when the email is sent. */
        @NotNull
        private Duration expiry = Duration.ofDays(14);
        @Valid
        @NotNull
        private LandingPage landingPage = new LandingPage();
        /**
         * Wait before trying an email again after a service failure (mail server unreachable,
         * refusing the updater's credentials, or failing temporarily). Tried until the invitation
         * expires.
         */
        @NotNull
        private Duration sendRetryInterval = Duration.ofMinutes(15);
        /**
         * Operators are alerted (health DOWN and an error log line) after this many service
         * failures in a row. A rejected address is not a service failure.
         */
        @Min(1)
        private int alertThreshold = 5;
        @Valid
        @NotNull
        private Email email = new Email();
    }

    /**
     * How the invitation email looks. With nothing set it has a neutral appearance and no ARDC
     * branding.
     */
    @Getter
    @Setter
    public static class Email {
        /** The neutral default: dark slate, which white text on the button reads well against. */
        public static final String DEFAULT_MAIN_COLOUR = "#1F2937";

        /**
         * A folder holding the RA's own invitation.html.mustache and invitation.txt.mustache,
         * used instead of the built-in wording. Both must be there, and each must contain the
         * recipient's address, the link, and the agency's name and contact, or startup fails.
         */
        private String templateDir;
        /** An https address of the agency's logo, shown at the top of the HTML email. */
        @Pattern(regexp = "https://\\S+", message = "must be an https URL")
        private String logoUrl;
        /** The header and button colour as #RRGGBB. White text must be readable on it. */
        @NotBlank
        @Pattern(regexp = "#[0-9A-Fa-f]{6}", message = "must be a colour as #RRGGBB")
        private String mainColour = DEFAULT_MAIN_COLOUR;
        /** A line at the foot of the email, e.g. the agency's postal address. */
        private String footer;
    }

    /**
     * The invitation email waits until the RAiD's landing page is live, so the title can link to
     * it. Landing pages may be built some time after the RAiD is saved.
     */
    @Getter
    @Setter
    public static class LandingPage {
        /**
         * Only RAiD URLs under this base are fetched. Any other URL is never requested, and the
         * email is sent with the title as plain text.
         */
        @NotBlank
        private String baseUrl = "https://raid.org/";
        /** Wait between checks of a landing page that is not live yet. */
        @NotNull
        private Duration checkInterval = Duration.ofMinutes(15);
        /** After this long, counted from the invitation request, the email is sent anyway. */
        @NotNull
        private Duration waitLimit = Duration.ofHours(3);
        /** For each check, covering connecting, redirects and reading the page. */
        @NotNull
        private Duration requestTimeout = Duration.ofSeconds(10);

        /** Whether {@code url} is under {@link #baseUrl}, compared as parsed URLs, not text. */
        public boolean allows(final String url) {
            if (url == null) {
                return false;
            }
            final URI base;
            final URI candidate;
            try {
                base = URI.create(baseUrl.endsWith("/") ? baseUrl : baseUrl + "/");
                candidate = URI.create(url).normalize();
            } catch (final IllegalArgumentException e) {
                return false;
            }
            return base.getHost() != null && candidate.getHost() != null
                    && candidate.getRawUserInfo() == null
                    && base.getScheme().equalsIgnoreCase(candidate.getScheme())
                    && base.getHost().equalsIgnoreCase(candidate.getHost())
                    && base.getPort() == candidate.getPort()
                    && candidate.getRawPath() != null
                    && candidate.getRawPath().startsWith(base.getRawPath());
        }
    }

    /**
     * Retries for a write ORCID couldn't take (5xx, 429, no response). After the last attempt the
     * failure is recorded and the next save of the RAiD tries again (Decision 2026-10-23, Q6).
     */
    @Getter
    @Setter
    public static class OrcidWrite {
        @Min(1)
        private int maxAttempts = 3;
        /** Wait before the second attempt, doubled before each later one. */
        @NotNull
        private Duration initialBackoff = Duration.ofSeconds(2);
    }

    @Getter
    @Setter
    public static class Ror {
        /** ROR's API, for the RAiD owner's organisation named on every ORCID entry. */
        @NotBlank
        private String apiUrl = "https://api.ror.org/v2";
    }

    /**
     * The background worker that pushes status changes and syncs RAiDs (RAID-1005). Only reaching
     * the RAiD API is retried here; ORCID write failures are recorded per entry (OrcidWrite).
     */
    @Getter
    @Setter
    public static class Work {
        /** Off only in tests that drive the worker themselves. */
        private boolean enabled = true;
        @NotNull
        private Duration pollInterval = Duration.ofSeconds(5);
        @Min(1)
        private int batchSize = 20;
        /** Attempts to reach the RAiD API for one item before it is recorded as failed. */
        @Min(1)
        private int maxAttempts = 5;
        /** Wait before the second attempt, doubled before each later one. */
        @NotNull
        private Duration initialBackoff = Duration.ofSeconds(30);
        /** How long an instance may hold an item before another may take it over. */
        @NotNull
        private Duration claimTimeout = Duration.ofMinutes(5);
        /**
         * How long past due an unclaimed item must be to count as overdue in the
         * {@code orcid.updater.work.overdue} gauge: the worker has stopped or can't keep up.
         */
        @NotNull
        private Duration overdueAfter = Duration.ofMinutes(10);
    }
}
