package au.org.raid.api.validator;

import au.org.raid.api.repository.SubjectTypeRepository;
import au.org.raid.api.repository.SubjectTypeSchemaRepository;
import au.org.raid.api.util.SchemaValues;
import au.org.raid.db.jooq.tables.records.SubjectTypeRecord;
import au.org.raid.db.jooq.tables.records.SubjectTypeSchemaRecord;
import au.org.raid.idl.raidv2.model.Subject;
import au.org.raid.idl.raidv2.model.SubjectKeyword;
import au.org.raid.idl.raidv2.model.SubjectSchemaURIEnum;
import au.org.raid.idl.raidv2.model.ValidationFailure;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SubjectValidatorTest {
    @Mock
    private SubjectTypeRepository subjectTypeRepository;

    @Mock
    private SubjectTypeSchemaRepository subjectTypeSchemaRepository;

    @Mock
    private SubjectKeywordValidator keywordValidator;

    @InjectMocks
    private SubjectValidator validationService;

    @Test
    void noFailuresWithValidCode() {
        final var idStartsWith = "https://linked.data.gov.au/def/anzsrc-for/2020/";
        final var subjectId = "222222";
        final var id = idStartsWith.concat(subjectId);
        final var keyword = new SubjectKeyword();
        final var schemaId = 1;

        final var subject = new Subject()
                .id(id)
                .schemaUri(SubjectSchemaURIEnum.HTTPS_VOCABS_ARDC_EDU_AU_VIEW_BY_ID_316)
                .keyword(List.of(new SubjectKeyword()));

        final var subjectTypeSchemaRecord = new SubjectTypeSchemaRecord();
        subjectTypeSchemaRecord.setId(schemaId);
        subjectTypeSchemaRecord.setUri(SchemaValues.SUBJECT_SCHEMA_URI.getUri());
        subjectTypeSchemaRecord.setIdStartsWith(idStartsWith);

        when(keywordValidator.validate(keyword,0,0)).thenReturn(Collections.emptyList());
        when(subjectTypeRepository.findByIdAndSchemaId(subjectId, schemaId)).thenReturn(Optional.of(new SubjectTypeRecord()));
        when(subjectTypeSchemaRepository.findAllActive()).thenReturn(List.of(subjectTypeSchemaRecord));

        final List<ValidationFailure> validationFailures = validationService.validate(Collections.singletonList(subject));

        assertThat(validationFailures, empty());
    }

    @Test
    @DisplayName("ANZSRC FoR concept scheme URI is accepted alongside viewById/316")
    void noFailuresWithFieldsOfResearchConceptSchemeUri() {
        final var forPrefix = "https://linked.data.gov.au/def/anzsrc-for/2020/";
        final var subject = new Subject()
                .id(forPrefix + "430106")
                .schemaUri(SubjectSchemaURIEnum.HTTPS_LINKED_DATA_GOV_AU_DEF_ANZSRC_FOR_2020)
                .keyword(List.of());

        when(subjectTypeSchemaRepository.findAllActive()).thenReturn(List.of(
                schema(1, "https://linked.data.gov.au/def/anzsrc-for/2020", forPrefix),
                schema(3, "https://vocabs.ardc.edu.au/viewById/316", forPrefix)));
        when(subjectTypeRepository.findByIdAndSchemaId("430106", 1)).thenReturn(Optional.of(new SubjectTypeRecord()));

        assertThat(validationService.validate(List.of(subject)), empty());
    }

    @Test
    @DisplayName("ANZSRC SEO concept scheme URI is accepted")
    void noFailuresWithSocioEconomicObjectivesConceptSchemeUri() {
        final var seoPrefix = "https://linked.data.gov.au/def/anzsrc-seo/2020/";
        final var subject = new Subject()
                .id(seoPrefix + "280123")
                .schemaUri(SubjectSchemaURIEnum.HTTPS_LINKED_DATA_GOV_AU_DEF_ANZSRC_SEO_2020)
                .keyword(List.of());

        when(subjectTypeSchemaRepository.findAllActive()).thenReturn(List.of(
                schema(5, "https://linked.data.gov.au/def/anzsrc-seo/2020", seoPrefix)));
        when(subjectTypeRepository.findByIdAndSchemaId("280123", 5)).thenReturn(Optional.of(new SubjectTypeRecord()));

        assertThat(validationService.validate(List.of(subject)), empty());
    }

    @Test
    @DisplayName("An active schema with no id prefix fails the id rather than throwing")
    void returnsIdFailureWhenActiveSchemaHasNoIdPrefix() {
        final var subject = new Subject()
                .id("https://linked.data.gov.au/def/anzsrc-for/2020/430106")
                .schemaUri(SubjectSchemaURIEnum.HTTPS_LINKED_DATA_GOV_AU_DEF_ANZSRC_FOR_2020)
                .keyword(List.of());

        when(subjectTypeSchemaRepository.findAllActive()).thenReturn(List.of(
                schema(1, "https://linked.data.gov.au/def/anzsrc-for/2020", null)));

        assertThat(validationService.validate(List.of(subject)), is(List.of(
                new ValidationFailure()
                        .fieldId("subject[0].id")
                        .errorType("invalidValue")
                        .message("https://linked.data.gov.au/def/anzsrc-for/2020/430106 is not a valid id for schema https://linked.data.gov.au/def/anzsrc-for/2020")
        )));
        verifyNoInteractions(subjectTypeRepository);
    }

    private static SubjectTypeSchemaRecord schema(final int id, final String uri, final String idStartsWith) {
        final var record = new SubjectTypeSchemaRecord();
        record.setId(id);
        record.setUri(uri);
        record.setIdStartsWith(idStartsWith);
        return record;
    }

    @Test
    void noFailuresIfSubjectBlockIsNull() {
        final List<ValidationFailure> validationFailures = validationService.validate(null);
        assertThat(validationFailures, empty());
    }

    @Test
    void returnsFailureWithInvalidUrlPrefix() {
        final var idStartsWith = "https://linked.data.gov.au/def/anzsrc-for/2020/";
        final var subjectId = "222222";
        final var id = "https://data.gov.au/def/anzsrc-for/2020/".concat(subjectId);
        final var schemaId = 1;
        final var keyword = new SubjectKeyword();

        final var subject = new Subject()
                .id(id)
                .schemaUri(SubjectSchemaURIEnum.HTTPS_VOCABS_ARDC_EDU_AU_VIEW_BY_ID_316)
                .keyword(List.of(new SubjectKeyword()));

        final var subjectTypeSchemaRecord = new SubjectTypeSchemaRecord();
        subjectTypeSchemaRecord.setId(schemaId);
        subjectTypeSchemaRecord.setUri(SchemaValues.SUBJECT_SCHEMA_URI.getUri());
        subjectTypeSchemaRecord.setIdStartsWith(idStartsWith);

        when(keywordValidator.validate(keyword,0,0)).thenReturn(Collections.emptyList());
        when(subjectTypeSchemaRepository.findAllActive()).thenReturn(List.of(subjectTypeSchemaRecord));

        final List<ValidationFailure> validationFailures = validationService.validate(Collections.singletonList(subject));

        assertThat(validationFailures, is(List.of(
                new ValidationFailure()
                        .fieldId("subject[0].id")
                        .errorType("invalidValue")
                        .message("https://data.gov.au/def/anzsrc-for/2020/222222 is not a valid id for schema https://vocabs.ardc.edu.au/viewById/316")
        )));
    }

    @Test
    void returnsFailureIfCodeNotFound() {
        final var idStartsWith = "https://linked.data.gov.au/def/anzsrc-for/2020/";
        final var subjectId = "222222";
        final var id = idStartsWith.concat(subjectId);
        final var keyword = new SubjectKeyword();
        final var schemaId = 1;

        final var subject = new Subject()
                .id(id)
                .schemaUri(SubjectSchemaURIEnum.HTTPS_VOCABS_ARDC_EDU_AU_VIEW_BY_ID_316)
                .keyword(List.of(new SubjectKeyword()));

        final var subjectTypeSchemaRecord = new SubjectTypeSchemaRecord();
        subjectTypeSchemaRecord.setId(schemaId);
        subjectTypeSchemaRecord.setUri(SchemaValues.SUBJECT_SCHEMA_URI.getUri());
        subjectTypeSchemaRecord.setIdStartsWith(idStartsWith);

        when(keywordValidator.validate(keyword,0,0)).thenReturn(Collections.emptyList());
        when(subjectTypeRepository.findByIdAndSchemaId(subjectId, schemaId)).thenReturn(Optional.empty());
        when(subjectTypeSchemaRepository.findAllActive()).thenReturn(List.of(subjectTypeSchemaRecord));

        final List<ValidationFailure> failures = validationService.validate(Collections.singletonList(subject));

        assertThat(failures, is(List.of(
                new ValidationFailure()
                        .fieldId("subject[0].id")
                        .errorType("invalidValue")
                        .message("https://linked.data.gov.au/def/anzsrc-for/2020/222222 is not a valid id for schema https://vocabs.ardc.edu.au/viewById/316")
        )));
    }

    @Test
    void addsFailureWithInvalidMissingSubjectSchemeUri() {
        final var idStartsWith = "https://linked.data.gov.au/def/anzsrc-for/2020/";
        final var subjectId = "222222";
        final var id = idStartsWith.concat(subjectId);
        final var keyword = new SubjectKeyword();
        final var schemaId = 1;

        final var subject = new Subject()
                .id(id)
                .keyword(List.of(new SubjectKeyword()));

        final var subjectTypeSchemaRecord = new SubjectTypeSchemaRecord();
        subjectTypeSchemaRecord.setId(schemaId);
        subjectTypeSchemaRecord.setUri(SchemaValues.SUBJECT_SCHEMA_URI.getUri());
        subjectTypeSchemaRecord.setIdStartsWith(idStartsWith);

        when(keywordValidator.validate(keyword,0,0)).thenReturn(Collections.emptyList());
        when(subjectTypeSchemaRepository.findAllActive()).thenReturn(List.of(subjectTypeSchemaRecord));

        final List<ValidationFailure> failures = validationService.validate(Collections.singletonList(subject));

        assertThat(failures, is(List.of(
                new ValidationFailure()
                        .fieldId("subject[0].schemaUri")
                        .errorType("notSet")
                        .message("field must be set")
        )));
    }

    @Test
    void addsFailureWithInvalidInvalidSubjectSchemeUri() {
        final var idStartsWith = "https://linked.data.gov.au/def/anzsrc-for/2020/";
        final var subjectId = "222222";
        final var id = idStartsWith.concat(subjectId);
        final var keyword = new SubjectKeyword();

        final var subject = new Subject()
                .id(id)
                .schemaUri(SubjectSchemaURIEnum.HTTPS_VOCABS_ARDC_EDU_AU_VIEW_BY_ID_316)
                .keyword(List.of(new SubjectKeyword()));

        when(keywordValidator.validate(keyword,0,0)).thenReturn(Collections.emptyList());
        // /316 is not among the active schemas, triggering "invalidValue"
        when(subjectTypeSchemaRepository.findAllActive()).thenReturn(List.of(
                schema(5, "https://linked.data.gov.au/def/anzsrc-seo/2020", "https://linked.data.gov.au/def/anzsrc-seo/2020/"),
                schema(1, "https://linked.data.gov.au/def/anzsrc-for/2020", "https://linked.data.gov.au/def/anzsrc-for/2020/")));

        final List<ValidationFailure> validationFailures = validationService.validate(Collections.singletonList(subject));

        assertThat(validationFailures.size(), is(1));
        assertThat(validationFailures.get(0).getMessage(), is(
                "must be one of https://linked.data.gov.au/def/anzsrc-for/2020, https://linked.data.gov.au/def/anzsrc-seo/2020."));
        assertThat(validationFailures.get(0).getErrorType(), is("invalidValue"));
        assertThat(validationFailures.get(0).getFieldId(), is("subject[0].schemaUri"));
    }

    @Test
    @DisplayName("Keyword validation failures are returned")
    void addsKeywordFailures() {
        final var idStartsWith = "https://linked.data.gov.au/def/anzsrc-for/2020/";
        final var subjectId = "222222";
        final var id = idStartsWith.concat(subjectId);
        final var keyword = new SubjectKeyword();
        final var schemaId = 1;

        final var subject = new Subject()
                .id(id)
                .schemaUri(SubjectSchemaURIEnum.HTTPS_VOCABS_ARDC_EDU_AU_VIEW_BY_ID_316)
                .keyword(List.of(new SubjectKeyword()));

        final var subjectTypeSchemaRecord = new SubjectTypeSchemaRecord();
        subjectTypeSchemaRecord.setId(schemaId);
        subjectTypeSchemaRecord.setUri(SchemaValues.SUBJECT_SCHEMA_URI.getUri());
        subjectTypeSchemaRecord.setIdStartsWith(idStartsWith);

        final var failure = new ValidationFailure();

        when(keywordValidator.validate(keyword,0,0)).thenReturn(List.of(failure));
        when(subjectTypeRepository.findByIdAndSchemaId(subjectId, schemaId)).thenReturn(Optional.of(new SubjectTypeRecord()));
        when(subjectTypeSchemaRepository.findAllActive()).thenReturn(List.of(subjectTypeSchemaRecord));

        final List<ValidationFailure> validationFailures = validationService.validate(Collections.singletonList(subject));

        assertThat(validationFailures, is(List.of(failure)));
    }
}