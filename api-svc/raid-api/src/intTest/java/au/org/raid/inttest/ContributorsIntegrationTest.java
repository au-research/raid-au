package au.org.raid.inttest;

import au.org.raid.idl.raidv2.model.Contributor;
import au.org.raid.idl.raidv2.model.ContributorPosition;
import au.org.raid.idl.raidv2.model.ContributorRole;
import au.org.raid.idl.raidv2.model.ValidationFailure;
import au.org.raid.inttest.factory.RaidPatchRequestFactory;
import au.org.raid.inttest.factory.RaidUpdateRequestFactory;
import au.org.raid.inttest.service.Handle;
import au.org.raid.inttest.service.RaidApiValidationException;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import feign.Request;
import feign.Response;
import feign.okhttp.OkHttpClient;
import org.springframework.beans.factory.annotation.Value;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.List;

import au.org.raid.idl.raidv2.model.ContributorSchemaUriEnum;
import au.org.raid.idl.raidv2.model.ContributorPositionIdEnum;
import au.org.raid.idl.raidv2.model.ContributorPositionSchemaUriEnum;
import au.org.raid.idl.raidv2.model.ContributorRoleIdEnum;
import au.org.raid.idl.raidv2.model.ContributorRoleSchemaUriEnum;
import static au.org.raid.fixtures.TestConstants.*;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.fail;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;

// TODO: Test that pre-existing contributors have UNVERIFIED status

public class ContributorsIntegrationTest extends AbstractIntegrationTest {
    // Deliberately checksum-INVALID under ISO 27729 MOD 11-2 (the calculated check character for
    // these digits is "1", not "0"), used to exercise the RAID-791 local checksum rejection, which
    // must reject before ever calling the ISNI resolver. The intTest source set is a black-box HTTP
    // client and cannot see the api-svc main classes, so this mirrors
    // InMemoryStubTestData.MALFORMED_TEST_ISNI locally (same pattern as the ROR sentinels).
    private static final String MALFORMED_TEST_ISNI = "https://isni.org/isni/0000000000000000";

    @Value("${raid.test.api.url}")
    private String apiUrl;

    @Autowired
    private RaidUpdateRequestFactory raidUpdateRequestFactory;

    @Autowired
    private RaidPatchRequestFactory raidPatchRequestFactory;

    @Nested
    @DisplayName("Contributor create tests")
    class ContributorCreateTests {
        @Test
        @DisplayName("Should create a RAiD with a valid contributor")
        void happyPath() {
            final var createResponse = raidApi.mintRaid(createRequest);
            final var handle = new Handle(createResponse.getBody().getIdentifier().getId());
            final var readResponse = raidApi.findRaidByName(handle.getPrefix(), handle.getSuffix());
            final var raidDto = readResponse.getBody();

            assertThat(raidDto.getContributor().get(0).getId(), is(REAL_TEST_ORCID));
        }

        @Test
        @DisplayName("A contributor email sent on mint or update is accepted and not stored")
        void contributorEmailIgnored() throws IOException {
            final var mint = sendJson(Request.HttpMethod.POST, "/raid/",
                    withContributorEmail(objectMapper.valueToTree(createRequest)));
            assertThat(mint.status(), is(201));

            final var minted = objectMapper.readTree(readBody(mint));
            assertThat(minted.path("contributor").get(0).has("email"), is(false));

            final var handle = new Handle(minted.path("identifier").path("id").asText());
            final var path = "/raid/%s/%s".formatted(handle.getPrefix(), handle.getSuffix());
            assertThat(readContributor(path).has("email"), is(false));

            final var updateRequest = raidUpdateRequestFactory.create(
                    raidApi.findRaidByName(handle.getPrefix(), handle.getSuffix()).getBody());
            updateRequest.getTitle().get(0).setText("contributor-email-" + UUID.randomUUID());
            final var update = sendJson(Request.HttpMethod.PUT, path,
                    withContributorEmail(objectMapper.valueToTree(updateRequest)));
            assertThat(update.status(), is(200));

            assertThat(readContributor(path).has("email"), is(false));
        }

        @Test
        @DisplayName("Should create a RAiD with a contributor with an ISNI id")
        void raidWithIsniContributor() {

            createRequest.contributor(List.of(
                    isniContributor(REAL_TEST_ISNI, PRINCIPAL_INVESTIGATOR_POSITION, SOFTWARE_CONTRIBUTOR_ROLE, today, null)));

            try {
                final var createResponse = raidApi.mintRaid(createRequest);
                final var handle = new Handle(createResponse.getBody().getIdentifier().getId());
                final var readResponse = raidApi.findRaidByName(handle.getPrefix(), handle.getSuffix());
                final var raidDto = readResponse.getBody();

                assertThat(raidDto.getContributor().get(0).getId(), is(REAL_TEST_ISNI));
            } catch (RaidApiValidationException e) {
                fail(e.getMessage());
            }
        }

        @Test
        @DisplayName("RAID-791: Minting a RAiD with a checksum-invalid ISNI contributor fails")
        void raidWithMalformedIsniContributorFails() {
            createRequest.contributor(List.of(
                    isniContributor(MALFORMED_TEST_ISNI, PRINCIPAL_INVESTIGATOR_POSITION, SOFTWARE_CONTRIBUTOR_ROLE, today, null)));

            try {
                raidApi.mintRaid(createRequest);
                fail("No exception thrown with checksum-invalid ISNI contributor");
            } catch (RaidApiValidationException e) {
                final var failures = e.getFailures();
                assertThat(failures, hasItem(
                        new ValidationFailure()
                                .fieldId("contributor[0].id")
                                .errorType("invalidValue")
                                .message("has invalid/unsupported value")
                ));
            }
        }

        @Test
        @DisplayName("Minting a RAiD with no contributor fails")
        void noContributors() {
            createRequest.setContributor(null);

            try {
                raidApi.mintRaid(createRequest);
                fail("No exception thrown with no contributors");
            } catch (RaidApiValidationException e) {
                final var failures = e.getFailures();
                assertThat(failures, hasSize(1));
                assertThat(failures, contains(
                        new ValidationFailure()
                                .fieldId("contributor")
                                .errorType("notSet")
                                .message("field must be set")
                ));
            }
        }

        @Test
        @DisplayName("Minting a RAiD with empty contributor fails")
        void emptyContributors() {
            createRequest.setContributor(Collections.emptyList());

            try {
                raidApi.mintRaid(createRequest);
                fail("No exception thrown with empty contributor");
            } catch (RaidApiValidationException e) {
                final var failures = e.getFailures();
                assertThat(failures.size(), is(1));
                assertThat(failures, contains(
                        new ValidationFailure()
                                .fieldId("contributor")
                                .errorType("notSet")
                                .message("field must be set")
                ));
            }
        }

        @Test
        @DisplayName("Minting a RAiD with missing schemaUri fails")
        void missingIdentifierSchemeUri() {
            createRequest.setContributor(List.of(
                    new Contributor()
                            .id(REAL_TEST_ORCID)
                            .contact(true)
                            .leader(true)
                            .position(List.of(
                                    new ContributorPosition()
                                            .startDate(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE))
                                            .schemaUri(ContributorPositionSchemaUriEnum.fromValue(CONTRIBUTOR_POSITION_SCHEMA_URI))
                                            .id(ContributorPositionIdEnum.fromValue(PRINCIPAL_INVESTIGATOR_POSITION))
                            ))
                            .role(List.of(
                                    new ContributorRole()
                                            .schemaUri(ContributorRoleSchemaUriEnum.fromValue(CONTRIBUTOR_ROLE_SCHEMA_URI))
                                            .id(ContributorRoleIdEnum.fromValue(SOFTWARE_CONTRIBUTOR_ROLE))
                            ))
            ));

            try {
                raidApi.mintRaid(createRequest);
                fail("No exception thrown with missing schemaUri");
            } catch (RaidApiValidationException e) {
                final var failures = e.getFailures();
                assertThat(failures.size(), is(1));
                assertThat(failures, contains(
                        new ValidationFailure()
                                .fieldId("contributor[0].schemaUri")
                                .errorType("notSet")
                                .message("field must be set")
                ));
            }
        }

        @Test
        @DisplayName("Minting a RAiD with empty schemaUri fails")
        void emptyIdentifierSchemeUri() {
            final var contributor = new Contributor()
                    .contact(true)
                    .leader(true)
                    .id(REAL_TEST_ORCID)
                    .position(List.of(
                            new ContributorPosition()
                                    .startDate(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE))
                                    .schemaUri(ContributorPositionSchemaUriEnum.fromValue(CONTRIBUTOR_POSITION_SCHEMA_URI))
                                    .id(ContributorPositionIdEnum.fromValue(PRINCIPAL_INVESTIGATOR_POSITION))
                    ))
                    .role(List.of(
                            new ContributorRole()
                                    .schemaUri(ContributorRoleSchemaUriEnum.fromValue(CONTRIBUTOR_ROLE_SCHEMA_URI))
                                    .id(ContributorRoleIdEnum.fromValue(SOFTWARE_CONTRIBUTOR_ROLE))
                    ));
            contributor.setSchemaUri(null);
            createRequest.setContributor(List.of(contributor));

            try {
                raidApi.mintRaid(createRequest);
                fail("No exception thrown with empty schemaUri");
            } catch (RaidApiValidationException e) {
                final var failures = e.getFailures();
                assertThat(failures, hasSize(1));
                assertThat(failures, contains(
                        new ValidationFailure()
                                .fieldId("contributor[0].schemaUri")
                                .errorType("notSet")
                                .message("field must be set")
                ));
            }
        }

        @Test
        @DisplayName("Minting a RAiD with missing contributor id fails")
        void missingId() {
            createRequest.setContributor(List.of(
                    new Contributor()
                            .schemaUri(ContributorSchemaUriEnum.fromValue(ORCID_SCHEMA_URI))
                            .contact(true)
                            .leader(true)
                            .position(List.of(
                                    new ContributorPosition()
                                            .startDate(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE))
                                            .schemaUri(ContributorPositionSchemaUriEnum.fromValue(CONTRIBUTOR_POSITION_SCHEMA_URI))
                                            .id(ContributorPositionIdEnum.fromValue(PRINCIPAL_INVESTIGATOR_POSITION))
                            ))
                            .role(List.of(
                                    new ContributorRole()
                                            .schemaUri(ContributorRoleSchemaUriEnum.fromValue(CONTRIBUTOR_ROLE_SCHEMA_URI))
                                            .id(ContributorRoleIdEnum.fromValue(SOFTWARE_CONTRIBUTOR_ROLE))
                            ))
            ));

            try {
                raidApi.mintRaid(createRequest);
                fail("No exception thrown with missing contributor id");
            } catch (RaidApiValidationException e) {
                final var failures = e.getFailures();
                assertThat(failures, hasSize(1));
                assertThat(failures, contains(
                        new ValidationFailure()
                                .fieldId("contributor[0].id")
                                .errorType("notSet")
                                .message("field must be set")
                ));
            }
        }

        @Test
        @DisplayName("Minting a RAiD with empty contributor id fails")
        void emptyId() {
            createRequest.setContributor(List.of(
                    new Contributor()
                            .id(REAL_TEST_ORCID)
                            .schemaUri(ContributorSchemaUriEnum.fromValue(ORCID_SCHEMA_URI))
                            .contact(true)
                            .leader(true)
                            .id("")
                            .position(List.of(
                                    new ContributorPosition()
                                            .startDate(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE))
                                            .schemaUri(ContributorPositionSchemaUriEnum.fromValue(CONTRIBUTOR_POSITION_SCHEMA_URI))
                                            .id(ContributorPositionIdEnum.fromValue(PRINCIPAL_INVESTIGATOR_POSITION))
                            ))
                            .role(List.of(
                                    new ContributorRole()
                                            .schemaUri(ContributorRoleSchemaUriEnum.fromValue(CONTRIBUTOR_ROLE_SCHEMA_URI))
                                            .id(ContributorRoleIdEnum.fromValue(SOFTWARE_CONTRIBUTOR_ROLE))
                            ))
            ));

            try {
                raidApi.mintRaid(createRequest);
                fail("No exception thrown with empty contributor id");
            } catch (RaidApiValidationException e) {
                final var failures = e.getFailures();
                assertThat(failures, hasSize(1));
                assertThat(failures, contains(
                        new ValidationFailure()
                                .fieldId("contributor[0].id")
                                .errorType("notSet")
                                .message("field must be set")
                ));
            }
        }

        @Test
        @DisplayName("Minting a RAiD with null position fails")
        void nullPositions() {
            createRequest.setContributor(List.of(
                    new Contributor()
                            .id(REAL_TEST_ORCID)
                            .schemaUri(ContributorSchemaUriEnum.fromValue(ORCID_SCHEMA_URI))
                            .contact(true)
                            .leader(true)
                            .role(List.of(
                                    new ContributorRole()
                                            .schemaUri(ContributorRoleSchemaUriEnum.fromValue(CONTRIBUTOR_ROLE_SCHEMA_URI))
                                            .id(ContributorRoleIdEnum.fromValue(SOFTWARE_CONTRIBUTOR_ROLE))
                            ))
            ));

            try {
                raidApi.mintRaid(createRequest);
                fail("No exception thrown with null position");
            } catch (RaidApiValidationException e) {
                final var failures = e.getFailures();
                assertThat(failures, hasSize(1));
                assertThat(failures, contains(
                        new ValidationFailure()
                                .fieldId("contributor[0]")
                                .errorType("notSet")
                                .message("A contributor must have a position")
                ));
            }
        }

        @Test
        @DisplayName("Minting a RAiD with empty position fails")
        void emptyPositions() {
            createRequest.setContributor(List.of(
                    new Contributor()
                            .id(REAL_TEST_ORCID)
                            .schemaUri(ContributorSchemaUriEnum.fromValue(ORCID_SCHEMA_URI))
                            .contact(true)
                            .leader(true)
                            .position(Collections.emptyList())
                            .role(List.of(
                                    new ContributorRole()
                                            .schemaUri(ContributorRoleSchemaUriEnum.fromValue(CONTRIBUTOR_ROLE_SCHEMA_URI))
                                            .id(ContributorRoleIdEnum.fromValue(SOFTWARE_CONTRIBUTOR_ROLE))
                            ))
            ));

            try {
                raidApi.mintRaid(createRequest);
                fail("No exception thrown with empty position");
            } catch (RaidApiValidationException e) {
                final var failures = e.getFailures();
                assertThat(failures, hasSize(1));
                assertThat(failures, contains(
                        new ValidationFailure()
                                .fieldId("contributor[0]")
                                .errorType("notSet")
                                .message("A contributor must have a position")
                ));
            }
        }

        @Test
        @DisplayName("Minting a RAiD with missing contact fails")
        void missingContact() {
            createRequest.setContributor(List.of(
                    new Contributor()
                            .id(REAL_TEST_ORCID)
                            .schemaUri(ContributorSchemaUriEnum.fromValue(ORCID_SCHEMA_URI))
                            .leader(true)
                            .position(List.of(
                                    new ContributorPosition()
                                            .startDate(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE))
                                            .schemaUri(ContributorPositionSchemaUriEnum.fromValue(CONTRIBUTOR_POSITION_SCHEMA_URI))
                                            .id(ContributorPositionIdEnum.fromValue(OTHER_PARTICIPANT_POSITION))
                            )).role(List.of(
                                    new ContributorRole()
                                            .schemaUri(ContributorRoleSchemaUriEnum.fromValue(CONTRIBUTOR_ROLE_SCHEMA_URI))
                                            .id(ContributorRoleIdEnum.fromValue(SOFTWARE_CONTRIBUTOR_ROLE))
                            ))
            ));

            try {
                raidApi.mintRaid(createRequest);
                fail("No exception thrown with missing leader position");
            } catch (RaidApiValidationException e) {
                final var failures = e.getFailures();
                assertThat(failures, hasSize(1));
                assertThat(failures, contains(
                        new ValidationFailure()
                                .fieldId("contributor")
                                .errorType("notSet")
                                .message("At least one contributor must be flagged as a project contact")
                ));
            }
        }

        @Test
        @DisplayName("Minting a RAiD with missing leader fails")
        void missingLeader() {
            createRequest.setContributor(List.of(
                    new Contributor()
                            .id(REAL_TEST_ORCID)
                            .schemaUri(ContributorSchemaUriEnum.fromValue(ORCID_SCHEMA_URI))
                            .contact(true)
                            .position(List.of(
                                    new ContributorPosition()
                                            .startDate(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE))
                                            .schemaUri(ContributorPositionSchemaUriEnum.fromValue(CONTRIBUTOR_POSITION_SCHEMA_URI))
                                            .id(ContributorPositionIdEnum.fromValue(OTHER_PARTICIPANT_POSITION))
                            )).role(List.of(
                                    new ContributorRole()
                                            .schemaUri(ContributorRoleSchemaUriEnum.fromValue(CONTRIBUTOR_ROLE_SCHEMA_URI))
                                            .id(ContributorRoleIdEnum.fromValue(SOFTWARE_CONTRIBUTOR_ROLE))
                            ))
            ));

            try {
                raidApi.mintRaid(createRequest);
                fail("No exception thrown with missing leader");
            } catch (RaidApiValidationException e) {
                final var failures = e.getFailures();
                assertThat(failures, hasSize(1));
                assertThat(failures, contains(
                        new ValidationFailure()
                                .fieldId("contributor")
                                .errorType("notSet")
                                .message("At least one contributor must be flagged as a project leader")
                ));
            }
        }

        @Test
        @DisplayName("Minting a RAiD with duplicate contributors fails")
        void duplicateContributors() {
            createRequest.setContributor(List.of(
                    new Contributor()
                            .id(REAL_TEST_ORCID)
                            .schemaUri(ContributorSchemaUriEnum.fromValue(ORCID_SCHEMA_URI))
                            .contact(true)
                            .leader(true)
                            .position(List.of(
                                    new ContributorPosition()
                                            .startDate(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE))
                                            .schemaUri(ContributorPositionSchemaUriEnum.fromValue(CONTRIBUTOR_POSITION_SCHEMA_URI))
                                            .id(ContributorPositionIdEnum.fromValue(OTHER_PARTICIPANT_POSITION))
                            )).role(List.of(
                                    new ContributorRole()
                                            .schemaUri(ContributorRoleSchemaUriEnum.fromValue(CONTRIBUTOR_ROLE_SCHEMA_URI))
                                            .id(ContributorRoleIdEnum.fromValue(SOFTWARE_CONTRIBUTOR_ROLE))
                            )),
            new Contributor()
                    .id(REAL_TEST_ORCID)
                    .schemaUri(ContributorSchemaUriEnum.fromValue(ORCID_SCHEMA_URI))
                    .contact(true)
                    .leader(true)
                    .position(List.of(
                            new ContributorPosition()
                                    .startDate(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE))
                                    .schemaUri(ContributorPositionSchemaUriEnum.fromValue(CONTRIBUTOR_POSITION_SCHEMA_URI))
                                    .id(ContributorPositionIdEnum.fromValue(OTHER_PARTICIPANT_POSITION))
                    )).role(List.of(
                            new ContributorRole()
                                    .schemaUri(ContributorRoleSchemaUriEnum.fromValue(CONTRIBUTOR_ROLE_SCHEMA_URI))
                                    .id(ContributorRoleIdEnum.fromValue(SOFTWARE_CONTRIBUTOR_ROLE))
                    ))
            ));

            try {
                raidApi.mintRaid(createRequest);
                fail("No exception thrown with duplicate contributors");
            } catch (RaidApiValidationException e) {
                final var failures = e.getFailures();
                assertThat(failures, hasSize(1));
                assertThat(failures, contains(
                        new ValidationFailure()
                                .fieldId("contributor[1].id")
                                .errorType("duplicateValue")
                                .message("A contributor can appear only once. There are 2 occurrences of https://sandbox.orcid.org/0009-0002-5128-5184")
                ));
            }
        }

        @Test
        @DisplayName("Removing a contributor passes")
        void removeContributor() {
            createRequest.setContributor(List.of(
                    new Contributor()
                            .id(REAL_TEST_ORCID)
                            .schemaUri(ContributorSchemaUriEnum.fromValue(ORCID_SCHEMA_URI))
                            .contact(true)
                            .leader(true)
                            .position(List.of(
                                    new ContributorPosition()
                                            .startDate(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE))
                                            .schemaUri(ContributorPositionSchemaUriEnum.fromValue(CONTRIBUTOR_POSITION_SCHEMA_URI))
                                            .id(ContributorPositionIdEnum.fromValue(PRINCIPAL_INVESTIGATOR_POSITION))
                            )).role(List.of(
                                    new ContributorRole()
                                            .schemaUri(ContributorRoleSchemaUriEnum.fromValue(CONTRIBUTOR_ROLE_SCHEMA_URI))
                                            .id(ContributorRoleIdEnum.fromValue(SOFTWARE_CONTRIBUTOR_ROLE))
                            )),
                    new Contributor()
                            .id("https://sandbox.orcid.org/0009-0005-9091-4416")
                            .schemaUri(ContributorSchemaUriEnum.fromValue(ORCID_SCHEMA_URI))
                            .position(List.of(
                                    new ContributorPosition()
                                            .startDate(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE))
                                            .schemaUri(ContributorPositionSchemaUriEnum.fromValue(CONTRIBUTOR_POSITION_SCHEMA_URI))
                                            .id(ContributorPositionIdEnum.fromValue(OTHER_PARTICIPANT_POSITION))
                            )).role(List.of(
                                    new ContributorRole()
                                            .schemaUri(ContributorRoleSchemaUriEnum.fromValue(CONTRIBUTOR_ROLE_SCHEMA_URI))
                                            .id(ContributorRoleIdEnum.fromValue(SOFTWARE_CONTRIBUTOR_ROLE))
                            ))
            ));

            final var response = raidApi.mintRaid(createRequest);

            final var updateRequest = response.getBody();

            updateRequest.setContributor(List.of(
                    new Contributor()
                            .id(REAL_TEST_ORCID)
                            .schemaUri(ContributorSchemaUriEnum.fromValue(ORCID_SCHEMA_URI))
                            .contact(true)
                            .leader(true)
                            .position(List.of(
                                    new ContributorPosition()
                                            .startDate(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE))
                                            .schemaUri(ContributorPositionSchemaUriEnum.fromValue(CONTRIBUTOR_POSITION_SCHEMA_URI))
                                            .id(ContributorPositionIdEnum.fromValue(PRINCIPAL_INVESTIGATOR_POSITION))
                            )).role(List.of(
                                    new ContributorRole()
                                            .schemaUri(ContributorRoleSchemaUriEnum.fromValue(CONTRIBUTOR_ROLE_SCHEMA_URI))
                                            .id(ContributorRoleIdEnum.fromValue(SOFTWARE_CONTRIBUTOR_ROLE))
                            ))
            ));

            try {
                raidApi.mintRaid(createRequest);
            } catch (Exception e) {
                fail(e);
            }
        }

        @Nested
        @DisplayName("Position tests...")
        class ContributorPositionTests {
            @Test
            @DisplayName("Minting a RAiD with missing position schemaUri fails")
            void missingPositionSchemeUri() {
                createRequest.setContributor(List.of(
                        new Contributor()
                                .id(REAL_TEST_ORCID)
                                .contact(true)
                                .leader(true)
                                .schemaUri(ContributorSchemaUriEnum.fromValue(ORCID_SCHEMA_URI))
                                .position(List.of(
                                        new ContributorPosition()
                                                .startDate(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE))
                                                .id(ContributorPositionIdEnum.fromValue(PRINCIPAL_INVESTIGATOR_POSITION))
                                )).role(List.of(
                                        new ContributorRole()
                                                .schemaUri(ContributorRoleSchemaUriEnum.fromValue(CONTRIBUTOR_ROLE_SCHEMA_URI))
                                                .id(ContributorRoleIdEnum.fromValue(SOFTWARE_CONTRIBUTOR_ROLE))
                                ))
                ));

                try {
                    raidApi.mintRaid(createRequest);
                    fail("No exception thrown with missing contributor schemaUri");
                } catch (RaidApiValidationException e) {
                    final var failures = e.getFailures();
                    assertThat(failures, hasSize(1));
                    assertThat(failures, contains(
                            new ValidationFailure()
                                    .fieldId("contributor[0].position[0].schemaUri")
                                    .errorType("notSet")
                                    .message("field must be set")
                    ));
                }
            }

            @Test
            @DisplayName("Minting a RAiD with missing position type fails")
            void missingPositionType() {
                createRequest.setContributor(List.of(
                        new Contributor()
                                .id(REAL_TEST_ORCID)
                                .schemaUri(ContributorSchemaUriEnum.fromValue(ORCID_SCHEMA_URI))
                                .contact(true)
                                .leader(true)
                                .position(List.of(
                                        new ContributorPosition()
                                                .startDate(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE))
                                                .schemaUri(ContributorPositionSchemaUriEnum.fromValue(CONTRIBUTOR_POSITION_SCHEMA_URI))
                                ))
                                .role(List.of(
                                        new ContributorRole()
                                                .schemaUri(ContributorRoleSchemaUriEnum.fromValue(CONTRIBUTOR_ROLE_SCHEMA_URI))
                                                .id(ContributorRoleIdEnum.fromValue(SOFTWARE_CONTRIBUTOR_ROLE))
                                ))
                ));

                try {
                    raidApi.mintRaid(createRequest);
                    fail("No exception thrown with missing contributor schemaUri");
                } catch (RaidApiValidationException e) {
                    final var failures = e.getFailures();
                    assertThat(failures, hasSize(1));
                    assertThat(failures, contains(
                            new ValidationFailure()
                                    .fieldId("contributor[0].position[0].id")
                                    .errorType("notSet")
                                    .message("field must be set")
                    ));
                }
            }

            @Disabled("TODO:RL Cannot test invalid position schemaUri — ContributorPositionSchemaUriEnum rejects arbitrary strings")
            @Test
            @DisplayName("Minting a RAiD with invalid position schemaUri fails")
            void invalidPositionSchemeUri() {
                final var position = new ContributorPosition()
                        .startDate(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE))
                        .id(ContributorPositionIdEnum.fromValue(OTHER_PARTICIPANT_POSITION));
                position.setSchemaUri(null);
                createRequest.setContributor(List.of(
                        new Contributor()
                                .id(REAL_TEST_ORCID)
                                .schemaUri(ContributorSchemaUriEnum.fromValue(ORCID_SCHEMA_URI))
                                .contact(true)
                                .leader(true)
                                .position(List.of(position))
                                .role(List.of(
                                        new ContributorRole()
                                                .schemaUri(ContributorRoleSchemaUriEnum.fromValue(CONTRIBUTOR_ROLE_SCHEMA_URI))
                                                .id(ContributorRoleIdEnum.fromValue(SOFTWARE_CONTRIBUTOR_ROLE))
                                ))
                ));

                try {
                    raidApi.mintRaid(createRequest);
                    fail("No exception thrown with missing contributor schemaUri");
                } catch (RaidApiValidationException e) {
                    final var failures = e.getFailures();
                    assertThat(failures, hasSize(1));
                    assertThat(failures, contains(
                            new ValidationFailure()
                                    .fieldId("contributor[0].position[0].schemaUri")
                                    .errorType("invalidValue")
                                    .message("schema is unknown/unsupported")
                    ));
                }
            }

            @Disabled("TODO:RL Cannot test invalid position type — ContributorPositionIdEnum rejects arbitrary strings")
            @Test
            @DisplayName("Minting a RAiD with invalid position type for schema fails")
            void invalidPositionTypeForScheme() {
                final var position = new ContributorPosition()
                        .startDate(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE))
                        .schemaUri(ContributorPositionSchemaUriEnum.fromValue(CONTRIBUTOR_POSITION_SCHEMA_URI));
                position.setId(null);
                createRequest.setContributor(List.of(
                        new Contributor()
                                .id(REAL_TEST_ORCID)
                                .contact(true)
                                .leader(true)
                                .schemaUri(ContributorSchemaUriEnum.fromValue(ORCID_SCHEMA_URI))
                                .position(List.of(position))
                                .role(List.of(
                                        new ContributorRole()
                                                .schemaUri(ContributorRoleSchemaUriEnum.fromValue(CONTRIBUTOR_ROLE_SCHEMA_URI))
                                                .id(ContributorRoleIdEnum.fromValue(SOFTWARE_CONTRIBUTOR_ROLE))
                                ))
                ));

                try {
                    raidApi.mintRaid(createRequest);
                    fail("No exception thrown with missing contributor schemaUri");
                } catch (RaidApiValidationException e) {
                    final var failures = e.getFailures();
                    assertThat(failures, hasSize(1));
                    assertThat(failures, contains(
                            new ValidationFailure()
                                    .fieldId("contributor[0].position[0].id")
                                    .errorType("invalidValue")
                                    .message("id does not exist within the given schema")
                    ));
                }
            }

            @Test
            @DisplayName("Minting a RAiD with a contributor with overlapping positions fails")
            void overlappingPositions() {
                createRequest.setContributor(List.of(
                        new Contributor()
                                .id(REAL_TEST_ORCID)
                                .contact(true)
                                .leader(true)
                                .schemaUri(ContributorSchemaUriEnum.fromValue(ORCID_SCHEMA_URI))
                                .position(List.of(
                                        new ContributorPosition()
                                                .id(ContributorPositionIdEnum.fromValue(PRINCIPAL_INVESTIGATOR_POSITION))
                                                .schemaUri(ContributorPositionSchemaUriEnum.fromValue(CONTRIBUTOR_POSITION_SCHEMA_URI))
                                                .startDate(LocalDate.now().minusYears(2).format(DateTimeFormatter.ISO_LOCAL_DATE)),
                                        new ContributorPosition()
                                                .id(ContributorPositionIdEnum.fromValue("https://vocabulary.raid.org/contributor.position.schema/308"))
                                                .schemaUri(ContributorPositionSchemaUriEnum.fromValue(CONTRIBUTOR_POSITION_SCHEMA_URI))
                                                .startDate(LocalDate.now().minusYears(1).format(DateTimeFormatter.ISO_LOCAL_DATE))
                                ))
                                .role(List.of(
                                        new ContributorRole()
                                                .schemaUri(ContributorRoleSchemaUriEnum.fromValue(CONTRIBUTOR_ROLE_SCHEMA_URI))
                                                .id(ContributorRoleIdEnum.fromValue(SOFTWARE_CONTRIBUTOR_ROLE))
                                ))
                ));

                try {
                    raidApi.mintRaid(createRequest);
                    fail("No exception thrown with missing contributor schemaUri");
                } catch (RaidApiValidationException e) {
                    final var failures = e.getFailures();
                    assertThat(failures, hasSize(1));
                    assertThat(failures, contains(
                            new ValidationFailure()
                                    .fieldId("contributor[0].position[1].startDate")
                                    .errorType("invalidValue")
                                    .message("Contributors can only hold one position at any given time. This position conflicts with contributor[0].position[0]")
                    ));
                }
            }
        }

        @Nested
        @DisplayName("Role tests...")
        class ContributorRoleTests {
            @Test
            @DisplayName("Minting a RAiD with missing role schemaUri fails")
            void missingRoleSchemeUri() {
                createRequest.setContributor(List.of(
                        new Contributor()
                                .id(REAL_TEST_ORCID)
                                .schemaUri(ContributorSchemaUriEnum.fromValue(ORCID_SCHEMA_URI))
                                .contact(true)
                                .leader(true)
                                .position(List.of(
                                        new ContributorPosition()
                                                .schemaUri(ContributorPositionSchemaUriEnum.fromValue(CONTRIBUTOR_POSITION_SCHEMA_URI))
                                                .startDate(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE))
                                                .id(ContributorPositionIdEnum.fromValue(PRINCIPAL_INVESTIGATOR_POSITION))
                                ))
                                .role(List.of(
                                        new ContributorRole()
//              .schemaUri(CONTRIBUTOR_ROLE_SCHEMA_URI)
                                                .id(ContributorRoleIdEnum.fromValue(SOFTWARE_CONTRIBUTOR_ROLE))
                                ))
                ));

                try {
                    raidApi.mintRaid(createRequest);
                    fail("No exception thrown with missing role schemaUri");
                } catch (RaidApiValidationException e) {
                    final var failures = e.getFailures();
                    assertThat(failures, hasSize(1));
                    assertThat(failures, contains(
                            new ValidationFailure()
                                    .fieldId("contributor[0].role[0].schemaUri")
                                    .errorType("notSet")
                                    .message("field must be set")
                    ));
                }
            }

            @Test
            @DisplayName("Minting a RAiD with missing role type fails")
            void missingPositionType() {
                createRequest.setContributor(List.of(
                        new Contributor()
                                .id(REAL_TEST_ORCID)
                                .schemaUri(ContributorSchemaUriEnum.fromValue(ORCID_SCHEMA_URI))
                                .contact(true)
                                .leader(true)
                                .position(List.of(
                                        new ContributorPosition()
                                                .startDate(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE))
                                                .schemaUri(ContributorPositionSchemaUriEnum.fromValue(CONTRIBUTOR_POSITION_SCHEMA_URI))
                                                .id(ContributorPositionIdEnum.fromValue(OTHER_PARTICIPANT_POSITION))
                                ))
                                .role(List.of(
                                        new ContributorRole()
                                                .schemaUri(ContributorRoleSchemaUriEnum.fromValue(CONTRIBUTOR_ROLE_SCHEMA_URI))
                                ))
                ));

                try {
                    raidApi.mintRaid(createRequest);
                    fail("No exception thrown with missing role type");
                } catch (RaidApiValidationException e) {
                    final var failures = e.getFailures();
                    assertThat(failures, hasSize(1));
                    assertThat(failures, contains(
                            new ValidationFailure()
                                    .fieldId("contributor[0].role[0].id")
                                    .errorType("notSet")
                                    .message("field must be set")
                    ));
                }
            }

            @Disabled("TODO:RL Cannot test invalid role schemaUri — ContributorRoleSchemaUriEnum rejects arbitrary strings; " +
                    "passing 'unknown' is not possible via the typed enum API")
            @Test
            @DisplayName("Minting a RAiD with invalid role schemaUri fails")
            void invalidPositionSchemeUri() {
                final var role = new ContributorRole()
                        .id(ContributorRoleIdEnum.fromValue(SOFTWARE_CONTRIBUTOR_ROLE));
                role.setSchemaUri(null);
                createRequest.setContributor(List.of(
                        new Contributor()
                                .id(REAL_TEST_ORCID)
                                .schemaUri(ContributorSchemaUriEnum.fromValue(ORCID_SCHEMA_URI))
                                .contact(true)
                                .leader(true)
                                .position(List.of(
                                        new ContributorPosition()
                                                .startDate(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE))
                                                .schemaUri(ContributorPositionSchemaUriEnum.fromValue(CONTRIBUTOR_POSITION_SCHEMA_URI))
                                                .id(ContributorPositionIdEnum.fromValue(OTHER_PARTICIPANT_POSITION))
                                ))
                                .role(List.of(role))
                ));

                try {
                    raidApi.mintRaid(createRequest);
                    fail("No exception thrown with invalid role schemaUri");
                } catch (RaidApiValidationException e) {
                    final var failures = e.getFailures();
                    assertThat(failures, hasSize(1));
                    assertThat(failures, contains(
                            new ValidationFailure()
                                    .fieldId("contributor[0].role[0].schemaUri")
                                    .errorType("invalidValue")
                                    .message("schema is unknown/unsupported")
                    ));
                }
            }

            @Disabled("TODO:RL Cannot test invalid role id — ContributorRoleIdEnum rejects arbitrary strings; " +
                    "passing 'unknown' is not possible via the typed enum API")
            @Test
            @DisplayName("Minting a RAiD with invalid type for role schema fails")
            void invalidPositionTypeForScheme() {
                final var role = new ContributorRole()
                        .schemaUri(ContributorRoleSchemaUriEnum.fromValue(CONTRIBUTOR_ROLE_SCHEMA_URI));
                role.setId(null);
                createRequest.setContributor(List.of(
                        new Contributor()
                                .id(REAL_TEST_ORCID)
                                .contact(true)
                                .leader(true)
                                .schemaUri(ContributorSchemaUriEnum.fromValue(ORCID_SCHEMA_URI))
                                .position(List.of(
                                        new ContributorPosition()
                                                .startDate(LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE))
                                                .schemaUri(ContributorPositionSchemaUriEnum.fromValue(CONTRIBUTOR_POSITION_SCHEMA_URI))
                                                .id(ContributorPositionIdEnum.fromValue(OTHER_PARTICIPANT_POSITION))
                                ))
                                .role(List.of(role))
                ));

                try {
                    raidApi.mintRaid(createRequest);
                    fail("No exception thrown with invalid type for role schema");
                } catch (RaidApiValidationException e) {
                    final var failures = e.getFailures();
                    assertThat(failures, hasSize(1));
                    assertThat(failures, contains(
                            new ValidationFailure()
                                    .fieldId("contributor[0].role[0].id")
                                    .errorType("invalidValue")
                                    .message("id does not exist within the given schema")
                    ));
                }
            }
        }
    }

    @Nested
    @DisplayName("Contributor update tests")
    class ContributorUpdateTests {

        @Test
        @DisplayName("Should not be able to update id of contributor with PUT request")
        void updateId() {
            final var createResponse = raidApi.mintRaid(createRequest);
            final var raidDto = createResponse.getBody();
            final var handle = new Handle(raidDto.getIdentifier().getId());

            final var uuid = raidDto.getContributor().get(0).getUuid();

            raidDto.getContributor().get(0).setId(REAL_TEST_ORCID);

            try {
                raidApi.updateRaid(handle.getPrefix(), handle.getSuffix(), raidUpdateRequestFactory.create(raidDto));
            } catch (RaidApiValidationException e) {
                final var failures = e.getFailures();
                assertThat(failures, hasSize(1));
                assertThat(failures, contains(
                        new ValidationFailure()
                                .fieldId("contributor[0]")
                                .errorType("notFound")
                                .message("Contributor not found with PID (%s) and UUID (%s)".formatted(REAL_TEST_ORCID, uuid))
                ));
            }
        }

        @Test
        @DisplayName("Updating a RAiD with no contributors fails")
        void noContributors() {
            final var createResponse = raidApi.mintRaid(createRequest);
            final var raidDto = createResponse.getBody();
            final var handle = new Handle(raidDto.getIdentifier().getId());

            raidDto.contributor(null);

            try {
                raidApi.updateRaid(handle.getPrefix(), handle.getSuffix(), raidUpdateRequestFactory.create(raidDto));
                fail("No exception thrown with no contributors");
            } catch (RaidApiValidationException e) {
                final var failures = e.getFailures();
                assertThat(failures, hasSize(1));
                assertThat(failures, contains(
                        new ValidationFailure()
                                .fieldId("contributor")
                                .errorType("notSet")
                                .message("field must be set")
                ));
            }
        }

        @Test
        @DisplayName("Updating a RAiD with missing contact fails")
        void missingContact() {
            final var createResponse = raidApi.mintRaid(createRequest);

            final var raidDto = createResponse.getBody();

            raidDto.getContributor().get(0).contact(false);

            final var handle = new Handle(raidDto.getIdentifier().getId());

            try {
                raidApi.updateRaid(handle.getPrefix(), handle.getSuffix(), raidUpdateRequestFactory.create(raidDto));
                fail("No exception thrown with missing leader position");
            } catch (RaidApiValidationException e) {
                final var failures = e.getFailures();
                assertThat(failures, hasSize(1));
                assertThat(failures, contains(
                        new ValidationFailure()
                                .fieldId("contributor")
                                .errorType("notSet")
                                .message("At least one contributor must be flagged as a project contact")
                ));
            }
        }

        @Test
        @DisplayName("Updating a RAiD with missing leader fails")
        void missingLeader() {
            final var createResponse = raidApi.mintRaid(createRequest);

            final var raidDto = createResponse.getBody();

            raidDto.getContributor().get(0).leader(false);

            final var handle = new Handle(raidDto.getIdentifier().getId());

            try {
                raidApi.updateRaid(handle.getPrefix(), handle.getSuffix(), raidUpdateRequestFactory.create(raidDto));
                fail("No exception thrown with missing leader position");
            } catch (RaidApiValidationException e) {
                final var failures = e.getFailures();
                assertThat(failures, hasSize(1));
                assertThat(failures, contains(
                        new ValidationFailure()
                                .fieldId("contributor")
                                .errorType("notSet")
                                .message("At least one contributor must be flagged as a project leader")
                ));
            }
        }

        @Test
        @DisplayName("Updating a RAiD with empty position fails")
        void emptyPositions() {
            final var createResponse = raidApi.mintRaid(createRequest);

            final var raidDto = createResponse.getBody();

            raidDto.getContributor().get(0).position(List.of());

            final var handle = new Handle(raidDto.getIdentifier().getId());

            try {
                raidApi.updateRaid(handle.getPrefix(), handle.getSuffix(), raidUpdateRequestFactory.create(raidDto));
                fail("No exception thrown with empty position");
            } catch (RaidApiValidationException e) {
                final var failures = e.getFailures();
                assertThat(failures, hasSize(1));
                assertThat(failures, contains(
                        new ValidationFailure()
                                .fieldId("contributor[0]")
                                .errorType("notSet")
                                .message("A contributor must have a position")
                ));
            }
        }

        @Test
        @DisplayName("Updating a RAiD with null positions fails")
        void nullPositions() {
            final var createResponse = raidApi.mintRaid(createRequest);

            final var raidDto = createResponse.getBody();

            raidDto.getContributor().get(0).position(null);

            final var handle = new Handle(raidDto.getIdentifier().getId());

            try {
                raidApi.updateRaid(handle.getPrefix(), handle.getSuffix(), raidUpdateRequestFactory.create(raidDto));
                fail("No exception thrown with empty position");
            } catch (RaidApiValidationException e) {
                final var failures = e.getFailures();
                assertThat(failures, hasSize(1));
                assertThat(failures, contains(
                        new ValidationFailure()
                                .fieldId("contributor[0].position")
                                .errorType("notSet")
                                .message("field must be set")
                ));
            }
        }

        @Nested
        @DisplayName("Position tests...")
        class ContributorPositionTests {
            @Test
            @DisplayName("Updating a RAiD with missing position schemaUri fails")
            void missingPositionSchemeUri() {
                final var createResponse = raidApi.mintRaid(createRequest);
                final var raidDto = createResponse.getBody();
                final var handle = new Handle(raidDto.getIdentifier().getId());

                raidDto.getContributor().get(0).getPosition().get(0).schemaUri(null);

                try {
                    raidApi.updateRaid(handle.getPrefix(), handle.getSuffix(), raidUpdateRequestFactory.create(raidDto));
                    fail("No exception thrown with missing contributor schemaUri");
                } catch (RaidApiValidationException e) {
                    final var failures = e.getFailures();
                    assertThat(failures, hasSize(1));
                    assertThat(failures, contains(
                            new ValidationFailure()
                                    .fieldId("contributor[0].position[0].schemaUri")
                                    .errorType("notSet")
                                    .message("field must be set")
                    ));
                }
            }

            @Test
            @DisplayName("Updating a RAiD with missing position id fails")
            void missingPositionId() {
                final var createResponse = raidApi.mintRaid(createRequest);
                final var raidDto = createResponse.getBody();
                final var handle = new Handle(raidDto.getIdentifier().getId());

                raidDto.getContributor().get(0).getPosition().get(0).id(null);

                try {
                    raidApi.updateRaid(handle.getPrefix(), handle.getSuffix(), raidUpdateRequestFactory.create(raidDto));
                    fail("No exception thrown with missing contributor schemaUri");
                } catch (RaidApiValidationException e) {
                    final var failures = e.getFailures();
                    assertThat(failures, hasSize(1));
                    assertThat(failures, contains(
                            new ValidationFailure()
                                    .fieldId("contributor[0].position[0].id")
                                    .errorType("notSet")
                                    .message("field must be set")
                    ));
                }
            }

            @Test
            @DisplayName("Updating a RAiD with empty position id fails")
            void emptyPositionId() {
                final var createResponse = raidApi.mintRaid(createRequest);
                final var raidDto = createResponse.getBody();
                final var handle = new Handle(raidDto.getIdentifier().getId());

                raidDto.getContributor().get(0).getPosition().get(0).setId(null);

                try {
                    raidApi.updateRaid(handle.getPrefix(), handle.getSuffix(), raidUpdateRequestFactory.create(raidDto));
                    fail("No exception thrown with missing contributor schemaUri");
                } catch (RaidApiValidationException e) {
                    final var failures = e.getFailures();
                    assertThat(failures, hasSize(1));
                    assertThat(failures, contains(
                            new ValidationFailure()
                                    .fieldId("contributor[0].position[0].id")
                                    .errorType("notSet")
                                    .message("field must be set")
                    ));
                }
            }

            @Disabled("TODO:RL Cannot test invalid position schemaUri — ContributorPositionSchemaUriEnum rejects arbitrary strings; " +
                    "passing an arbitrary invalid string is not possible via the typed enum API")
            @Test
            @DisplayName("Updating a RAiD with invalid position schemaUri fails")
            void invalidPositionSchemeUri() {
                final var createResponse = raidApi.mintRaid(createRequest);
                final var raidDto = createResponse.getBody();
                final var handle = new Handle(raidDto.getIdentifier().getId());

                raidDto.getContributor().get(0).getPosition().get(0).setSchemaUri(null);

                try {
                    raidApi.updateRaid(handle.getPrefix(), handle.getSuffix(), raidUpdateRequestFactory.create(raidDto));
                    fail("No exception thrown with missing contributor schemaUri");
                } catch (RaidApiValidationException e) {
                    final var failures = e.getFailures();
                    assertThat(failures, hasSize(1));
                    assertThat(failures, contains(
                            new ValidationFailure()
                                    .fieldId("contributor[0].position[0].schemaUri")
                                    .errorType("invalidValue")
                                    .message("schema is unknown/unsupported")
                    ));
                }
            }

            @Disabled("TODO:RL Cannot test invalid position type — ContributorPositionIdEnum rejects arbitrary strings; " +
                    "passing an arbitrary invalid string is not possible via the typed enum API")
            @Test
            @DisplayName("Updating a RAiD with invalid position type for schema fails")
            void invalidPositionTypeForScheme() {
                final var createResponse = raidApi.mintRaid(createRequest);
                final var raidDto = createResponse.getBody();
                final var handle = new Handle(raidDto.getIdentifier().getId());

                raidDto.getContributor().get(0).getPosition().get(0).setId(null);

                try {
                    raidApi.updateRaid(handle.getPrefix(), handle.getSuffix(), raidUpdateRequestFactory.create(raidDto));
                    fail("No exception thrown with missing contributor schemaUri");
                } catch (RaidApiValidationException e) {
                    final var failures = e.getFailures();
                    assertThat(failures, hasSize(1));
                    assertThat(failures, contains(
                            new ValidationFailure()
                                    .fieldId("contributor[0].position[0].id")
                                    .errorType("invalidValue")
                                    .message("id does not exist within the given schema")
                    ));
                }
            }

            @Test
            @DisplayName("Updating a RAiD with a contributor with overlapping positions fails")
            void overlappingPositions() {
                final var createResponse = raidApi.mintRaid(createRequest);
                final var raidDto = createResponse.getBody();
                final var handle = new Handle(raidDto.getIdentifier().getId());

                raidDto.getContributor().get(0).position(List.of(
                        new ContributorPosition()
                                .id(ContributorPositionIdEnum.fromValue(PRINCIPAL_INVESTIGATOR_POSITION))
                                .schemaUri(ContributorPositionSchemaUriEnum.fromValue(CONTRIBUTOR_POSITION_SCHEMA_URI))
                                .startDate(LocalDate.now().minusYears(2).format(DateTimeFormatter.ISO_LOCAL_DATE)),
                        new ContributorPosition()
                                .id(ContributorPositionIdEnum.fromValue("https://vocabulary.raid.org/contributor.position.schema/308"))
                                .schemaUri(ContributorPositionSchemaUriEnum.fromValue(CONTRIBUTOR_POSITION_SCHEMA_URI))
                                .startDate(LocalDate.now().minusYears(1).format(DateTimeFormatter.ISO_LOCAL_DATE))
                ));

                try {
                    raidApi.updateRaid(handle.getPrefix(), handle.getSuffix(), raidUpdateRequestFactory.create(raidDto));
                    fail("No exception thrown with missing contributor schemaUri");
                } catch (RaidApiValidationException e) {
                    final var failures = e.getFailures();
                    assertThat(failures, hasSize(1));
                    assertThat(failures, contains(
                            new ValidationFailure()
                                    .fieldId("contributor[0].position[1].startDate")
                                    .errorType("invalidValue")
                                    .message("Contributors can only hold one position at any given time. This position conflicts with contributor[0].position[0]")
                    ));
                }
            }
        }

        @Nested
        @DisplayName("Role tests...")
        class ContributorRoleTests {
            @Test
            @DisplayName("Updating a RAiD with missing role schemaUri fails")
            void missingRoleSchemeUri() {
                final var createResponse = raidApi.mintRaid(createRequest);
                final var raidDto = createResponse.getBody();
                final var handle = new Handle(raidDto.getIdentifier().getId());

                raidDto.getContributor().get(0).getRole().get(0).schemaUri(null);

                try {
                    raidApi.updateRaid(handle.getPrefix(), handle.getSuffix(), raidUpdateRequestFactory.create(raidDto));
                    fail("No exception thrown with missing role schemaUri");
                } catch (RaidApiValidationException e) {
                    final var failures = e.getFailures();
                    assertThat(failures, hasSize(1));
                    assertThat(failures, contains(
                            new ValidationFailure()
                                    .fieldId("contributor[0].role[0].schemaUri")
                                    .errorType("notSet")
                                    .message("field must be set")
                    ));
                }
            }

            @Test
            @DisplayName("Updating a RAiD with empty role schemaUri fails")
            void emptyRoleSchemeUri() {
                final var createResponse = raidApi.mintRaid(createRequest);
                final var raidDto = createResponse.getBody();
                final var handle = new Handle(raidDto.getIdentifier().getId());

                raidDto.getContributor().get(0).getRole().get(0).setSchemaUri(null);

                try {
                    raidApi.updateRaid(handle.getPrefix(), handle.getSuffix(), raidUpdateRequestFactory.create(raidDto));
                    fail("No exception thrown with missing role schemaUri");
                } catch (RaidApiValidationException e) {
                    final var failures = e.getFailures();
                    assertThat(failures, hasSize(1));
                    assertThat(failures, contains(
                            new ValidationFailure()
                                    .fieldId("contributor[0].role[0].schemaUri")
                                    .errorType("notSet")
                                    .message("field must be set")
                    ));
                }
            }

            @Test
            @DisplayName("Updating a RAiD with missing role id fails")
            void missingPositionId() {
                final var createResponse = raidApi.mintRaid(createRequest);
                final var raidDto = createResponse.getBody();
                final var handle = new Handle(raidDto.getIdentifier().getId());

                raidDto.getContributor().get(0).getRole().get(0).id(null);

                try {
                    raidApi.updateRaid(handle.getPrefix(), handle.getSuffix(), raidUpdateRequestFactory.create(raidDto));
                    fail("No exception thrown with missing role type");
                } catch (RaidApiValidationException e) {
                    final var failures = e.getFailures();
                    assertThat(failures, hasSize(1));
                    assertThat(failures, contains(
                            new ValidationFailure()
                                    .fieldId("contributor[0].role[0].id")
                                    .errorType("notSet")
                                    .message("field must be set")
                    ));
                }
            }

            @Test
            @DisplayName("Updating a RAiD with empty role id fails")
            void emptyRoleId() {
                final var createResponse = raidApi.mintRaid(createRequest);
                final var raidDto = createResponse.getBody();
                final var handle = new Handle(raidDto.getIdentifier().getId());

                raidDto.getContributor().get(0).getRole().get(0).setId(null);

                try {
                    raidApi.updateRaid(handle.getPrefix(), handle.getSuffix(), raidUpdateRequestFactory.create(raidDto));
                    fail("No exception thrown with missing role type");
                } catch (RaidApiValidationException e) {
                    final var failures = e.getFailures();
                    assertThat(failures, hasSize(1));
                    assertThat(failures, contains(
                            new ValidationFailure()
                                    .fieldId("contributor[0].role[0].id")
                                    .errorType("notSet")
                                    .message("field must be set")
                    ));
                }
            }

            @Disabled("TODO:RL Cannot test invalid role id — ContributorRoleIdEnum rejects arbitrary strings; " +
                    "passing an arbitrary invalid string is not possible via the typed enum API")
            @Test
            @DisplayName("Updating a RAiD with invalid role id fails")
            void invalidRoleId() {
                final var createResponse = raidApi.mintRaid(createRequest);
                final var raidDto = createResponse.getBody();
                final var handle = new Handle(raidDto.getIdentifier().getId());

                raidDto.getContributor().get(0).getRole().get(0).setId(null);

                try {
                    raidApi.updateRaid(handle.getPrefix(), handle.getSuffix(), raidUpdateRequestFactory.create(raidDto));
                    fail("No exception thrown with missing role type");
                } catch (RaidApiValidationException e) {
                    final var failures = e.getFailures();
                    assertThat(failures, hasSize(1));
                    assertThat(failures, contains(
                            new ValidationFailure()
                                    .fieldId("contributor[0].role[0].id")
                                    .errorType("invalidValue")
                                    .message("id does not exist within the given schema")
                    ));
                }
            }

            @Disabled("TODO:RL Cannot test invalid role schemaUri — ContributorRoleSchemaUriEnum rejects arbitrary strings; " +
                    "passing an arbitrary invalid string is not possible via the typed enum API")
            @Test
            @DisplayName("Updating a RAiD with invalid role schemaUri fails")
            void invalidPositionSchemeUri() {
                final var createResponse = raidApi.mintRaid(createRequest);
                final var raidDto = createResponse.getBody();
                final var handle = new Handle(raidDto.getIdentifier().getId());

                raidDto.getContributor().get(0).getRole().get(0).setSchemaUri(null);

                try {
                    raidApi.updateRaid(handle.getPrefix(), handle.getSuffix(), raidUpdateRequestFactory.create(raidDto));
                    fail("No exception thrown with invalid role schemaUri");
                } catch (RaidApiValidationException e) {
                    final var failures = e.getFailures();
                    assertThat(failures, hasSize(1));
                    assertThat(failures, contains(
                            new ValidationFailure()
                                    .fieldId("contributor[0].role[0].schemaUri")
                                    .errorType("invalidValue")
                                    .message("schema is unknown/unsupported")
                    ));
                }
            }
        }
    }

    @Nested
    @DisplayName("Contributor patch tests")
    class ContributorPatchTests {

        @Disabled("Flakey test fails in test environment")
        @Test
        @DisplayName("Should patch a RAiD with a contributor with an ISNI")
        void patchRaidWithIsniContributor() {

            final var createResponse = raidApi.mintRaid(createRequest);
            final var raidDto = createResponse.getBody();
            final var handle = new Handle(raidDto.getIdentifier().getId());

            raidDto.getContributor().add(
                    isniContributor(REAL_TEST_ISNI, PRINCIPAL_INVESTIGATOR_POSITION, SOFTWARE_CONTRIBUTOR_ROLE, today, "AUTHENTICATED")
            );

            final var patchResponse = raidApi.patchRaid(handle.getPrefix(), handle.getSuffix(), raidPatchRequestFactory.create(raidDto), null);
            final var updateRequest = raidUpdateRequestFactory.create(patchResponse.getBody());
            raidApi.updateRaid(handle.getPrefix(), handle.getSuffix(), updateRequest);
        }

        @Test
        @DisplayName("Should be able to successfully patch a contributor")
        void happyPath() {
            final var createResponse = raidApi.mintRaid(createRequest);
            final var raidDto = createResponse.getBody();
            final var handle = new Handle(raidDto.getIdentifier().getId());

            raidDto.getContributor().get(0).setId(REAL_TEST_ORCID);
            raidDto.getContributor().get(0).setStatus("AUTHENTICATED");

            final var patchResponse = raidApi.patchRaid(handle.getPrefix(), handle.getSuffix(), raidPatchRequestFactory.create(raidDto), null);
            final var updateRequest = raidUpdateRequestFactory.create(patchResponse.getBody());
            raidApi.updateRaid(handle.getPrefix(), handle.getSuffix(), updateRequest);

        }

        @Test
        @DisplayName("Should fail with invalid status")
        void invalidStatus() {
            final var createResponse = raidApi.mintRaid(createRequest);
            final var raidDto = createResponse.getBody();
            final var handle = new Handle(raidDto.getIdentifier().getId());

            raidDto.getContributor().get(0).setId(REAL_TEST_ORCID);
            raidDto.getContributor().get(0).setStatus("invalid");

            try {
                raidApi.patchRaid(handle.getPrefix(), handle.getSuffix(), raidPatchRequestFactory.create(raidDto), null);
                fail("Patch should fail with invalid status");
            } catch (RaidApiValidationException e) {
                final var failures = e.getFailures();
                assertThat(failures, hasSize(1));
                assertThat(failures, contains(
                        new ValidationFailure()
                                .fieldId("contributor[0].status")
                                .errorType("invalidValue")
                                .message("Contributor status should be one of AUTHENTICATED, UNAUTHENTICATED, AWAITING_AUTHENTICATION, AUTHENTICATION_FAILED, AUTHENTICATION_REVOKED")
                ));
            }
        }
    }

    private JsonNode withContributorEmail(final JsonNode body) {
        ((ObjectNode) body.path("contributor").get(0)).put("email", "researcher@example.org");
        return body;
    }

    private JsonNode readContributor(final String path) throws IOException {
        final var response = sendJson(Request.HttpMethod.GET, path, null);
        assertThat(response.status(), is(200));
        return objectMapper.readTree(readBody(response)).path("contributor").get(0);
    }

    private Response sendJson(final Request.HttpMethod method, final String path, final JsonNode body)
            throws IOException {
        final Map<String, Collection<String>> headers = new HashMap<>();
        headers.put("Content-Type", List.of("application/json"));
        headers.put("Accept", List.of("application/json"));
        headers.put(AUTHORIZATION, List.of("Bearer " + userContext.getToken()));

        final var request = Request.create(method, apiUrl + path, headers,
                body == null ? null : objectMapper.writeValueAsBytes(body), StandardCharsets.UTF_8, null);

        return new OkHttpClient().execute(request, new Request.Options(10, TimeUnit.SECONDS, 30, TimeUnit.SECONDS, false));
    }

    private String readBody(final Response response) throws IOException {
        return new String(response.body().asInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
}