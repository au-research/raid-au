package au.org.raid.inttest;

import au.org.raid.idl.raidv2.model.Subject;
import au.org.raid.idl.raidv2.model.SubjectSchemaURIEnum;
import au.org.raid.idl.raidv2.model.ValidationFailure;
import au.org.raid.inttest.service.Handle;
import au.org.raid.inttest.service.RaidApiValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

public class SubjectIntegrationTest extends AbstractIntegrationTest {

    @ParameterizedTest(name = "{0}")
    @DisplayName("Every subject schemaUri in the enum can be minted, read back unchanged and updated")
    @CsvSource({
            "https://linked.data.gov.au/def/anzsrc-for/2020, https://linked.data.gov.au/def/anzsrc-for/2020/3702",
            "https://vocabs.ardc.edu.au/viewById/316,        https://linked.data.gov.au/def/anzsrc-for/2020/3702",
            "https://linked.data.gov.au/def/anzsrc-seo/2020, https://linked.data.gov.au/def/anzsrc-seo/2020/2801",
            "https://vocabs.ardc.edu.au/viewById/317,        https://linked.data.gov.au/def/anzsrc-seo/2020/2801"
    })
    void mintReadAndUpdate(final String schemaUri, final String id) {
        createRequest.getSubject().get(0)
                .id(id)
                .schemaUri(SubjectSchemaURIEnum.fromValue(schemaUri));

        try {
            final var minted = raidApi.mintRaid(createRequest).getBody();
            assertThat(minted.getSubject()).extracting(Subject::getId, s -> s.getSchemaUri().getValue())
                    .containsExactly(org.assertj.core.groups.Tuple.tuple(id, schemaUri));

            final var handle = new Handle(minted.getIdentifier().getId());
            final var read = raidApi.findRaidByName(handle.getPrefix(), handle.getSuffix()).getBody();
            assertThat(read.getSubject().get(0).getSchemaUri().getValue()).isEqualTo(schemaUri);

            // Resending the subject unchanged must validate: a schema that read returns must be writable.
            read.getSubject().get(0).getKeyword().get(0).setText("updated");
            final var updated = raidApi.updateRaid(
                    handle.getPrefix(), handle.getSuffix(), raidUpdateRequestFactory.create(read)).getBody();
            assertThat(updated.getSubject().get(0).getSchemaUri().getValue()).isEqualTo(schemaUri);
            assertThat(updated.getSubject().get(0).getKeyword().get(0).getText()).isEqualTo("updated");
        } catch (Exception e) {
            failOnError(e);
        }
    }

    @Test
    @DisplayName("Minting with a FoR code under the SEO concept scheme fails on the id")
    void idFromOtherClassification() {
        createRequest.getSubject().get(0)
                .id("https://linked.data.gov.au/def/anzsrc-for/2020/3702")
                .schemaUri(SubjectSchemaURIEnum.HTTPS_LINKED_DATA_GOV_AU_DEF_ANZSRC_SEO_2020);

        try {
            raidApi.mintRaid(createRequest);
            fail("No exception thrown");
        } catch (RaidApiValidationException e) {
            assertThat(e.getFailures()).containsExactly(new ValidationFailure()
                    .fieldId("subject[0].id")
                    .errorType("invalidValue")
                    .message("https://linked.data.gov.au/def/anzsrc-for/2020/3702 is not a valid id for schema https://linked.data.gov.au/def/anzsrc-seo/2020"));
        } catch (Exception e) {
            fail("Expected RaidApiValidationException");
        }
    }

    @Test
    @DisplayName("FoR and SEO subjects in both forms can sit on one RAiD")
    void mixedForms() {
        final var subjects = new ArrayList<>(createRequest.getSubject());
        subjects.add(new Subject()
                .id("https://linked.data.gov.au/def/anzsrc-seo/2020/2801")
                .schemaUri(SubjectSchemaURIEnum.HTTPS_LINKED_DATA_GOV_AU_DEF_ANZSRC_SEO_2020)
                .keyword(List.of()));
        createRequest.setSubject(subjects);

        try {
            final var minted = raidApi.mintRaid(createRequest).getBody();
            assertThat(minted.getSubject()).extracting(s -> s.getSchemaUri().getValue())
                    .containsExactlyInAnyOrder(
                            "https://vocabs.ardc.edu.au/viewById/316",
                            "https://linked.data.gov.au/def/anzsrc-seo/2020");
        } catch (Exception e) {
            failOnError(e);
        }
    }
}
