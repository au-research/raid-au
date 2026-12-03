package au.org.raid.orcidupdater.invitation;

import au.org.raid.orcidupdater.config.OrcidUpdaterProperties;
import au.org.raid.orcidupdater.support.TestProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/** The invitation email's wording and branding, built in and from an RA's own templates. */
@DisplayName("InvitationEmailTemplates")
class InvitationEmailTemplatesTest {
    private static final String TO = "researcher@example.edu";
    private static final String LINK = "https://app.example.org/invitations/abc.def";
    private static final String LANDING_PAGE = "https://raid.org/10.82841/86bf1b6c";
    private static final Instant EXPIRES = Instant.parse("2026-11-09T03:00:00Z");
    private static final InvitationEmailSender.Content LINKED = new InvitationEmailSender.Content("10.82841/86bf1b6c",
            "Coral reef resilience", "Reef Research Institute", LANDING_PAGE, LINK, EXPIRES);
    private static final InvitationEmailSender.Content PLAIN = new InvitationEmailSender.Content("10.82841/86bf1b6c",
            "Coral reef resilience", "Reef Research Institute", null, LINK, EXPIRES);

    private static InvitationEmailTemplates.Rendered render(final OrcidUpdaterProperties properties,
                                                           final InvitationEmailSender.Content content) {
        return new InvitationEmailTemplates(properties).render(TO, content);
    }

    private static InvitationEmailTemplates.Rendered render(final InvitationEmailSender.Content content) {
        return render(TestProperties.complete(), content);
    }

    @Nested
    @DisplayName("Built-in wording, in both versions")
    class Wording {
        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        @DisplayName("Names the recipient's address, asks them not to forward it, and tells anyone else not to use the link")
        void namesRecipient(final boolean html) {
            final var body = version(render(LINKED), html);

            assertThat(body).contains("This email was sent to", TO, "only. Please do not forward it or share its link",
                    "If you are not " + TO + ", please do not use the link");
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        @DisplayName("Explains what a RAiD is, pointing to www.raid.org")
        void explainsRaid(final boolean html) {
            assertThat(version(render(LINKED), html)).contains("What is a RAiD?",
                    "A RAiD (Research Activity Identifier) is a permanent identifier for a research project",
                    "https://www.raid.org");
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        @DisplayName("Gives the service point, RAiD title, sign-in link, ORCID client and expiry date")
        void details(final boolean html) {
            assertThat(version(render(LINKED), html)).contains("Reef Research Institute", "Coral reef resilience",
                    LINK, "ARDC RAiD Service", "9 November 2026");
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        @DisplayName("Names the registration agency and its contact, and is sent by it on behalf of the service point")
        void agency(final boolean html) {
            assertThat(version(render(LINKED), html)).contains("Contact the Example RA team at",
                    "privacy@example.org", "Sent by Example RA on behalf of Reef Research Institute");
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        @DisplayName("Says how to withdraw permission at ORCID, and that every RAiD naming the iD is written")
        void permission(final boolean html) {
            assertThat(version(render(LINKED), html)).contains("Trusted parties",
                    "any other project registered with Example RA that names your ORCID iD",
                    "never sees your ORCID password");
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        @DisplayName("No ARDC branding by default")
        void neutral(final boolean html) {
            final var properties = TestProperties.complete();
            properties.getOrcid().setClientName("Example RAiD Service");

            assertThat(version(render(properties, LINKED), html)).doesNotContainIgnoringCase("ARDC");
        }

        @Test
        @DisplayName("No service point name from the RAiD API: the agency stands in for it")
        void noServicePoint() {
            final var rendered = render(new InvitationEmailSender.Content("10.82841/86bf1b6c", "Coral reef resilience",
                    " ", null, LINK, EXPIRES));

            assertThat(rendered.text()).contains("Example RA has named you",
                    "Sent by Example RA on behalf of Example RA");
        }
    }

    @Nested
    @DisplayName("Landing page")
    class LandingPage {
        @Test
        @DisplayName("Live: the HTML title links to it and the text gives it")
        void linked() {
            final var rendered = render(LINKED);

            assertThat(rendered.html()).contains("<a href=\"" + LANDING_PAGE + "\"").contains(">Coral reef resilience</a>");
            assertThat(rendered.text()).contains("About the project: " + LANDING_PAGE);
        }

        @Test
        @DisplayName("Not live: the title is plain, and the sign-in link is still there")
        void plain() {
            final var rendered = render(PLAIN);

            assertThat(rendered.html()).contains("<strong>Coral reef resilience</strong>").doesNotContain("raid.org/10.")
                    .contains(LINK);
            assertThat(rendered.text()).doesNotContain("About the project").contains(LINK);
        }
    }

    @Nested
    @DisplayName("HTML version")
    class Html {
        @Test
        @DisplayName("RAiD content is escaped, so it can't add markup")
        void escapes() {
            final var rendered = render(new InvitationEmailSender.Content("10.1/x",
                    "<img src=x onerror=alert(1)> & \"quoted\"", "<b>SP</b>", null, LINK, EXPIRES));

            assertThat(rendered.html()).doesNotContain("<img src=x", "<b>SP</b>")
                    .contains("&lt;img src&#x3D;x onerror&#x3D;alert(1)&gt; &amp; &quot;quoted&quot;");
        }

        @Test
        @DisplayName("No logo: the agency's name in the header, in the neutral default colour")
        void neutralHeader() {
            final var html = render(LINKED).html();

            assertThat(html).doesNotContain("<img").contains("background-color:#1F2937")
                    .containsPattern(">\\s*Example RA\\s*</td>");
        }

        @Test
        @DisplayName("Logo, colour and footer set: shown, with the agency's name as the logo's alt text for blocked images")
        void branded() {
            final var properties = TestProperties.complete();
            final var email = properties.getInvitation().getEmail();
            email.setLogoUrl("https://ra.example.org/logo.png");
            email.setMainColour("#004B87");
            email.setFooter("Example RA, 1 Example Street, Canberra ACT 2600");

            final var rendered = render(properties, LINKED);

            assertThat(rendered.html()).contains("<img src=\"https://ra.example.org/logo.png\" alt=\"Example RA\"")
                    .contains("background-color:#004B87").doesNotContain("#1F2937")
                    .contains("Example RA, 1 Example Street, Canberra ACT 2600");
            assertThat(rendered.text()).contains("Example RA, 1 Example Street, Canberra ACT 2600")
                    .doesNotContain("logo.png", "#004B87");
        }

        @Test
        @DisplayName("A document with a language, and layout tables marked as presentation")
        void accessible() {
            final var html = render(LINKED).html();

            assertThat(html).startsWith("<!DOCTYPE html>").contains("<html lang=\"en\">")
                    .contains("role=\"presentation\"").doesNotContain("<table width");
        }
    }

    @Test
    @DisplayName("Plain-text version: no markup")
    void plainText() {
        assertThat(render(LINKED).text()).doesNotContain("<", "&amp;", "{{");
    }

    @Nested
    @DisplayName("Main colour")
    class Colour {
        @Test
        @DisplayName("The neutral default is readable with white text")
        void defaultReadable() {
            final var contrast = 1.05 / (InvitationEmailTemplates.luminance("#1F2937") + 0.05);
            assertThat(contrast).isGreaterThan(InvitationEmailTemplates.MIN_CONTRAST);
        }

        @Test
        @DisplayName("Luminance matches WCAG: white is 1, black is 0")
        void luminance() {
            assertThat(InvitationEmailTemplates.luminance("#FFFFFF")).isCloseTo(1.0, within(1e-9));
            assertThat(InvitationEmailTemplates.luminance("#000000")).isCloseTo(0.0, within(1e-9));
        }

        @Test
        @DisplayName("Too light for white text: startup fails, naming the setting and the contrast")
        void tooLight() {
            final var properties = TestProperties.complete();
            properties.getInvitation().getEmail().setMainColour("#FFD700");

            assertThatThrownBy(() -> new InvitationEmailTemplates(properties))
                    .hasMessageContaining("main-colour #FFD700 is too light").hasMessageContaining("4.5:1");
        }
    }

    @Nested
    @DisplayName("RA's own templates")
    class OwnTemplates {
        @TempDir
        Path dir;

        private OrcidUpdaterProperties withDir() {
            final var properties = TestProperties.complete();
            properties.getInvitation().getEmail().setTemplateDir(dir.toString());
            return properties;
        }

        private void write(final String name, final String template) throws IOException {
            Files.writeString(dir.resolve(name), template);
        }

        private static final String VALID = "To {{recipientEmail}} about {{raidTitle}}: {{link}}. "
                + "{{agencyName}}, {{contactEmail}}{{#footer}} {{footer}}{{/footer}}";

        @Test
        @DisplayName("Used instead of the built-in wording")
        void used() throws IOException {
            write(InvitationEmailTemplates.HTML, "<p>" + VALID + "</p>");
            write(InvitationEmailTemplates.TEXT, VALID);

            final var rendered = render(withDir(), LINKED);

            assertThat(rendered.html()).isEqualTo("<p>To " + TO + " about Coral reef resilience: " + LINK
                    + ". Example RA, privacy@example.org</p>");
            assertThat(rendered.text()).startsWith("To " + TO + " about Coral reef resilience");
        }

        @Test
        @DisplayName("A template that leaves out the link or the contact: startup fails, naming them")
        void missingRequired() throws IOException {
            write(InvitationEmailTemplates.HTML, "<p>{{recipientEmail}} {{agencyName}}</p>");
            write(InvitationEmailTemplates.TEXT, VALID);

            assertThatThrownBy(() -> new InvitationEmailTemplates(withDir()))
                    .hasMessageContaining(InvitationEmailTemplates.HTML)
                    .hasMessageContaining("{{link}}, {{contactEmail}}");
        }

        @Test
        @DisplayName("A misspelt placeholder: startup fails")
        void unknownPlaceholder() throws IOException {
            write(InvitationEmailTemplates.HTML, "<p>" + VALID + "</p>");
            write(InvitationEmailTemplates.TEXT, VALID + " {{raidTitel}}");

            assertThatThrownBy(() -> new InvitationEmailTemplates(withDir()))
                    .hasMessageContaining(InvitationEmailTemplates.TEXT).hasMessageContaining("raidTitel");
        }

        @Test
        @DisplayName("A misspelt placeholder inside an optional section: startup fails too")
        void unknownPlaceholderInSection() throws IOException {
            write(InvitationEmailTemplates.HTML, "<p>" + VALID + "{{#landingPageUrl}}{{landingPageURL}}{{/landingPageUrl}}</p>");
            write(InvitationEmailTemplates.TEXT, VALID);

            assertThatThrownBy(() -> new InvitationEmailTemplates(withDir()))
                    .hasMessageContaining("landingPageURL");
        }

        @Test
        @DisplayName("Only one of the two files: startup fails, naming the missing one")
        void missingFile() throws IOException {
            write(InvitationEmailTemplates.HTML, "<p>" + VALID + "</p>");

            assertThatThrownBy(() -> new InvitationEmailTemplates(withDir()))
                    .hasMessageContaining("template-dir").hasMessageContaining(InvitationEmailTemplates.TEXT + " not found");
        }

        @Test
        @DisplayName("Broken template syntax: startup fails, naming the file")
        void brokenSyntax() throws IOException {
            write(InvitationEmailTemplates.HTML, "<p>" + VALID + "{{#footer}}</p>");
            write(InvitationEmailTemplates.TEXT, VALID);

            assertThatThrownBy(() -> new InvitationEmailTemplates(withDir()))
                    .hasMessageContaining(InvitationEmailTemplates.HTML);
        }
    }

    private static String version(final InvitationEmailTemplates.Rendered rendered, final boolean html) {
        return html ? rendered.html().replace("&ldquo;", "\"").replace("&rdquo;", "\"") : rendered.text();
    }
}
