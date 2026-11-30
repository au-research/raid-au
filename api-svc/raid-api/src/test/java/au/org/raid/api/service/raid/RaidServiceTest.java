package au.org.raid.api.service.raid;

import au.org.raid.api.client.ror.RorClient;
import au.org.raid.api.dto.legacy.RaidDtoFactory;
import au.org.raid.api.exception.InvalidVersionException;
import au.org.raid.api.exception.PreconditionFailedException;
import au.org.raid.api.exception.ResourceNotFoundException;
import au.org.raid.api.exception.ServicePointNotFoundException;
import au.org.raid.api.exception.ValidationFailureException;
import au.org.raid.api.factory.HandleFactory;
import au.org.raid.api.factory.IdFactory;
import au.org.raid.api.factory.RaidRecordFactory;
import au.org.raid.api.repository.DataciteResyncRepository;
import au.org.raid.api.repository.RaidRepository;
import au.org.raid.api.repository.ServicePointRepository;
import au.org.raid.api.service.*;
import au.org.raid.api.service.datacite.DataciteService;
import au.org.raid.api.service.keycloak.KeycloakService;
import au.org.raid.api.service.keycloak.dto.RaidPermissionsResponse;
import au.org.raid.api.service.raid.id.IdentifierParser;
import au.org.raid.api.util.FileUtil;
import au.org.raid.api.util.IfMatch;
import au.org.raid.api.util.TokenUtil;
import au.org.raid.db.jooq.tables.records.RaidRecord;
import au.org.raid.db.jooq.tables.records.ServicePointRecord;
import au.org.raid.idl.raidv2.model.*;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.hamcrest.Matchers;
import org.jooq.JSONB;
import org.jooq.Record4;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatusCode;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.client.HttpClientErrorException;

import java.io.IOException;
import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RaidServiceTest {
    private static final String USER_ID = "user-id";

    private final ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .setDateFormat(new SimpleDateFormat("yyyy-MM-dd"))
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);
    @Mock
    private RaidRepository raidRepository;
    @Mock
    private ServicePointRepository servicePointRepository;
    @Mock
    private RaidRecordFactory raidRecordFactory;
    @Mock
    private ObjectMapper mapper;
    @Mock
    private IdFactory idFactory;
    @Mock
    private RaidChecksumService checksumService;
    @Mock
    private RaidHistoryService raidHistoryService;
    @Mock
    private RaidIngestService raidIngestService;
    @Mock
    private DataciteService dataciteService;
    @Mock
    private OrcidIntegrationService orcidIntegrationService;
    @Mock
    private HandleFactory handleFactory;
    @Mock
    private ContributorService contributorService;
    @Mock
    private KeycloakService keycloakService;
    @Mock
    private RorClient rorClient;
    @Mock
    private RaidDtoFactory raidDtoFactory;
    @Mock
    private RaidDtoReadService raidDtoReadService;
    @Mock
    private DataciteResyncRepository dataciteResyncRepository;
    @InjectMocks
    private RaidService raidService;

    @Test
    @DisplayName("Mint a raid")
    void mintRaid() throws IOException {
        final long servicePointId = 123;
        final var prefix = "_prefix";
        final var suffix = "_suffix";
        final var handle = new Handle(prefix, suffix);
        final var createRaidRequest = createRaidRequest();
        final var repositoryId = "repository-id";
        final var password = "_password";
        final var userId = "user-id";

        final var servicePointRecord = new ServicePointRecord()
                .setPrefix(prefix)
                .setRepositoryId(repositoryId)
                .setPassword(password);

        final var raidDto = new RaidDto().identifier(new Id().id(handle.toString()));

        final var id = new Id().id(handle.toString());

        when(servicePointRepository.findById(servicePointId)).thenReturn(Optional.of(servicePointRecord));
        when(handleFactory.createWithPrefix(prefix)).thenReturn(handle);

        when(idFactory.create(handle.toString(), servicePointRecord)).thenReturn(id);
        when(raidHistoryService.save(createRaidRequest)).thenReturn(raidDto);
        when(mapper.writeValueAsString(raidDto)).thenReturn("{\"identifier\":{\"id\":\"" + handle + "\"}}");

        try (MockedStatic<TokenUtil> tokenUtil = Mockito.mockStatic(TokenUtil.class)) {
            tokenUtil.when(TokenUtil::getUserId).thenReturn(userId);

            raidService.mint(createRaidRequest, servicePointId);
            verify(raidIngestService).create(raidDto);
            verify(raidRepository).updateMetadata(eq(handle.toString()), anyString());
            verify(orcidIntegrationService).notifyRaidChanged(raidDto);

            // the stored status is applied before anything is saved or sent
            final var inOrder = inOrder(contributorService, dataciteService);
            inOrder.verify(contributorService).setStatus(createRaidRequest.getContributor());
            inOrder.verify(dataciteService).mint(createRaidRequest, handle.toString(), repositoryId, password);
        }
    }

    @Test
    @DisplayName("Read a raid")
    void readRaid() throws IOException {
        final var raidJson = raidJson();
        final String handle = "test-handle";
        final Long servicePointId = 999L;
        final RaidRecord raidRecord = new RaidRecord();
        final ServicePointRecord servicePointRecord = new ServicePointRecord();
        servicePointRecord.setId(servicePointId);

        raidRecord.setMetadata(JSONB.valueOf(raidJson));

        final var expected = objectMapper.readValue(raidJson(), RaidDto.class);
        when(raidHistoryService.findByHandle(handle)).thenReturn(Optional.of(expected));

        final var result = raidService.findByHandle(handle);
        assertThat(result.get(), Matchers.is(expected));
    }


    @Test
    @DisplayName("Patching contributors saves changes and returns updated raid")
    void patchContributors() throws JsonProcessingException {

        final var prefix = "10378.1";
        final var suffix = "1696639";
        final var handle = "%s/%s".formatted(prefix, suffix);
        final var raidJson = raidJson();
        final var servicePointId = 10_000_000L;
        final var repositoryId = "repository-id";
        final var password = "_password";
        final var servicePointGroupId = "service-point-group-id";

        final var servicePointRecord = new ServicePointRecord()
                .setRepositoryId(repositoryId)
                .setPassword(password);

        final var contributor = new Contributor()
                .id("https://orcid.org/0009-0002-5128-5184")
                .schemaUri(ContributorSchemaUriEnum.HTTPS_ORCID_ORG_)
                .contact(true)
                .leader(true);

        final var raidDto = objectMapper.readValue(raidJson, RaidDto.class);
        final var expected = objectMapper.readValue(raidJson, RaidDto.class);

        expected.contributor(List.of(contributor));

        when(raidHistoryService.findByHandle(handle)).thenReturn(Optional.of(expected));

        when(raidHistoryService.save(expected)).thenReturn(expected);
        when(raidIngestService.update(expected)).thenReturn(expected);
        when(mapper.writeValueAsString(expected)).thenReturn(raidJson);

        when(servicePointRepository.findById(servicePointId)).thenReturn(Optional.of(servicePointRecord));

        final var result = raidService.patchContributors(prefix, suffix, List.of(contributor), IfMatch.absent());
        assertThat(result, Matchers.is(expected));

        verify(dataciteService).update(expected, handle, repositoryId, password);
        verify(raidRepository).updateMetadata(eq(handle), eq(raidJson));
        verify(contributorService).setStatus(expected.getContributor());
        verify(orcidIntegrationService).notifyRaidChanged(expected);
    }

    @Nested
    @DisplayName("Patching contributors with If-Match")
    class PatchContributorsIfMatch {
        private static final String PREFIX = "10378.1";
        private static final String SUFFIX = "1696639";
        private static final String HANDLE = PREFIX + "/" + SUFFIX;
        private static final long SERVICE_POINT_ID = 10_000_000L;

        private final Contributor contributor = new Contributor()
                .id("https://orcid.org/0009-0002-5128-5184")
                .schemaUri(ContributorSchemaUriEnum.HTTPS_ORCID_ORG_)
                .contact(true)
                .leader(true);

        /** The fixture RAiD, at version 1. */
        private RaidDto storedRaid() throws IOException {
            final var raid = objectMapper.readValue(raidJson(), RaidDto.class);
            when(raidHistoryService.findByHandle(HANDLE)).thenReturn(Optional.of(raid));
            return raid;
        }

        private void stubSave(final RaidDto raid) throws JsonProcessingException {
            when(servicePointRepository.findById(SERVICE_POINT_ID)).thenReturn(Optional.of(new ServicePointRecord()));
            when(raidIngestService.update(raid)).thenReturn(raid);
            when(mapper.writeValueAsString(raid)).thenReturn("{}");
        }

        @Test
        @DisplayName("saves when If-Match names the current version")
        void currentVersion() throws IOException {
            final var raid = storedRaid();
            stubSave(raid);

            raidService.patchContributors(PREFIX, SUFFIX, List.of(contributor), IfMatch.parse("\"1\""));

            verify(raidHistoryService).save(raid);
            verify(dataciteService).update(eq(raid), eq(HANDLE), any(), any());
        }

        @Test
        @DisplayName("saves when If-Match is *")
        void anyVersion() throws IOException {
            final var raid = storedRaid();
            stubSave(raid);

            raidService.patchContributors(PREFIX, SUFFIX, List.of(contributor), IfMatch.parse("*"));

            verify(raidHistoryService).save(raid);
        }

        @Test
        @DisplayName("returns 412 and changes nothing when If-Match names an older version")
        void staleVersion() throws IOException {
            storedRaid();

            final var exception = assertThrows(PreconditionFailedException.class, () ->
                    raidService.patchContributors(PREFIX, SUFFIX, List.of(contributor), IfMatch.parse("\"0\"")));

            assertThat(exception.getStatus(), is(412));
            verify(raidHistoryService, never()).save(any(RaidDto.class));
            verifyNoInteractions(contributorService, dataciteService, raidIngestService, orcidIntegrationService);
        }

        @Test
        @DisplayName("returns 412 when a concurrent save took the next version first")
        void concurrentSaveWithIfMatch() throws IOException {
            final var raid = storedRaid();
            when(servicePointRepository.findById(SERVICE_POINT_ID)).thenReturn(Optional.of(new ServicePointRecord()));
            when(raidHistoryService.save(raid)).thenThrow(new InvalidVersionException(1));

            assertThrows(PreconditionFailedException.class, () ->
                    raidService.patchContributors(PREFIX, SUFFIX, List.of(contributor), IfMatch.parse("\"1\"")));

            verifyNoInteractions(dataciteService, raidIngestService, orcidIntegrationService);
        }

        @Test
        @DisplayName("keeps the stale-version error when a concurrent save wins and If-Match wasn't sent")
        void concurrentSaveWithoutIfMatch() throws IOException {
            final var raid = storedRaid();
            when(servicePointRepository.findById(SERVICE_POINT_ID)).thenReturn(Optional.of(new ServicePointRecord()));
            when(raidHistoryService.save(raid)).thenThrow(new InvalidVersionException(1));

            assertThrows(InvalidVersionException.class, () ->
                    raidService.patchContributors(PREFIX, SUFFIX, List.of(contributor), IfMatch.absent()));
        }
    }

    @Test
    @DisplayName("Updating a raid saves changes and returns updated raid")
    void update() throws JsonProcessingException {
        final var handle = "10378.1/1696639";
        final var raidJson = raidJson();
        final var servicePointId = 10_000_000L;
        final var repositoryId = "repository-id";
        final var password = "_password";

        final var servicePointRecord = new ServicePointRecord()
                .setRepositoryId(repositoryId)
                .setPassword(password);

        final var updateRequest = objectMapper.readValue(raidJson, RaidUpdateRequest.class);
        final var expected = objectMapper.readValue(raidJson, RaidDto.class);

        when(raidHistoryService.findByHandleAndVersion(handle, 1)).thenReturn(Optional.of(objectMapper.writeValueAsString(expected)));

        when(mapper.readValue(anyString(), eq(RaidDto.class))).thenReturn(expected);

        when(checksumService.fromRaidUpdateRequest(updateRequest)).thenReturn("a");
        when(checksumService.fromRaidDto(expected)).thenReturn("b");

        when(raidHistoryService.save(updateRequest)).thenReturn(expected);
        when(raidIngestService.update(expected)).thenReturn(expected);
        when(mapper.writeValueAsString(expected)).thenReturn(raidJson);

        try (MockedStatic<SecurityContextHolder> securityContextHolder = mockStatic(SecurityContextHolder.class)) {
            final var securityContext = mock(SecurityContext.class);
            // RAID-877: TokenUtil.hasRole() now reads authentication.getAuthorities() rather than
            // the raw JWT claims, so an unstubbed JwtAuthenticationToken (Mockito's default empty
            // authorities) is sufficient here - no token/claims stubbing needed for this path.
            final var authentication = mock(JwtAuthenticationToken.class);

            securityContextHolder.when(SecurityContextHolder::getContext).thenReturn(securityContext);
            when(securityContext.getAuthentication()).thenReturn(authentication);

            when(servicePointRepository.findById(servicePointId)).thenReturn(Optional.of(servicePointRecord));

            final var result = raidService.update(updateRequest, servicePointId);
            assertThat(result, Matchers.is(expected));

            verify(dataciteService).update(updateRequest, handle, repositoryId, password);
            verify(raidRepository).updateMetadata(eq(handle), eq(raidJson));
            final var inOrder = inOrder(contributorService, dataciteService);
            inOrder.verify(contributorService).setStatus(updateRequest.getContributor());
            inOrder.verify(dataciteService).update(updateRequest, handle, repositoryId, password);
            verify(orcidIntegrationService).notifyRaidChanged(expected);
        }
    }

    @Test
    @DisplayName("No update is performed if no diff is detected")
    void noUpdateWhenNoDiff() throws JsonProcessingException, ValidationFailureException {

        final var servicePointId = 10_000_000L;
        final var raidJson = raidJson();
        final var repositoryId = "repository-id";
        final var password = "_password";

        final var servicePointRecord = new ServicePointRecord()
                .setId(servicePointId)
                .setRepositoryId(repositoryId)
                .setPassword(password);

        final var updateRequest = objectMapper.readValue(raidJson, RaidUpdateRequest.class);
        final var expected = objectMapper.readValue(raidJson, RaidDto.class);


        final var id = new IdentifierParser().parseUrlWithException(updateRequest.getIdentifier().getId());
        final var handle = id.handle().format();

        when(servicePointRepository.findById(servicePointId)).thenReturn(Optional.of(servicePointRecord));

        when(checksumService.fromRaidDto(expected)).thenReturn("1");
        when(checksumService.fromRaidUpdateRequest(updateRequest)).thenReturn("1");

        when(raidHistoryService.findByHandleAndVersion(handle, 1)).thenReturn(Optional.of(objectMapper.writeValueAsString(expected)));

        when(mapper.readValue(anyString(), eq(RaidDto.class))).thenReturn(expected);

        try (MockedStatic<SecurityContextHolder> securityContextHolder = mockStatic(SecurityContextHolder.class)) {
            final var securityContext = mock(SecurityContext.class);
            // RAID-877: TokenUtil.hasRole() now reads authentication.getAuthorities() rather than
            // the raw JWT claims, so an unstubbed JwtAuthenticationToken (Mockito's default empty
            // authorities) is sufficient here - no token/claims stubbing needed for this path.
            final var authentication = mock(JwtAuthenticationToken.class);

            securityContextHolder.when(SecurityContextHolder::getContext).thenReturn(securityContext);
            when(securityContext.getAuthentication()).thenReturn(authentication);

            final var result = raidService.update(updateRequest, servicePointId);

            assertThat(result, Matchers.is(expected));

            verifyNoInteractions(dataciteService);
            verifyNoInteractions(raidIngestService);
        }
    }

    @Test
    @DisplayName("Retries minting handle with Datacite if handle is already in use")
    void retriesMint() throws IOException {
        final long servicePointId = 123;
        final var prefix = "_prefix";
        final var suffix = "_suffix";
        final var handle = new Handle(prefix, suffix);
        final var createRaidRequest = createRaidRequest();
        final var repositoryId = "repository-id";
        final var password = "_password";

        final var servicePointRecord = new ServicePointRecord()
                .setPrefix(prefix)
                .setRepositoryId(repositoryId)
                .setPassword(password);

        final var id = new Id();

        final var exception = new HttpClientErrorException(HttpStatusCode.valueOf(422));

        when(servicePointRepository.findById(servicePointId)).thenReturn(Optional.of(servicePointRecord));
        when(handleFactory.createWithPrefix(prefix)).thenReturn(handle);

        when(idFactory.create(handle.toString(), servicePointRecord)).thenReturn(id);

        doThrow(exception)
                .when(dataciteService).mint(createRaidRequest, handle.toString(), repositoryId, password);

        assertThrows(exception.getClass(), () -> raidService.mint(createRaidRequest, servicePointId));

        verifyNoInteractions(raidIngestService);
        verifyNoInteractions(raidHistoryService);

        verify(handleFactory, times(3)).createWithPrefix(prefix);
        verify(dataciteService, times(3)).mint(createRaidRequest, handle.toString(), repositoryId, password);
    }

    @Test
    @DisplayName("Empty optional is returned if raid not found")
    void raidNotFound() {
        final var prefix = "_prefix";
        final var suffix = "_suffix";
        final var handle = "%s/%s".formatted(prefix, suffix);

        when(raidHistoryService.findByHandle(handle)).thenReturn(Optional.empty());

        assertThat(raidService.getPermissions(prefix, suffix), is(Optional.empty()));
        verifyNoInteractions(servicePointRepository);
    }

    @Test
    @DisplayName("Can read and write when service point user")
    void servicePointUser() {
        final var prefix = "_prefix";
        final var suffix = "_suffix";
        final var handle = "%s/%s".formatted(prefix, suffix);
        final var servicePointId = 1L;
        final var servicePointGroupId = "service-point-group-id";
        final var servicePointRecord = new ServicePointRecord().setId(servicePointId);

        final var raid = new RaidDto()
            .identifier(new Id()
                    .owner(new Owner()
                        .servicePoint(BigDecimal.valueOf(servicePointId))))
                .access(new Access()
                    .type(new AccessType()
                        .id(AccessTypeIdEnum.HTTPS_VOCABULARIES_COAR_REPOSITORIES_ORG_ACCESS_RIGHTS_C_ABF2_)));

        when(raidHistoryService.findByHandle(handle)).thenReturn(Optional.of(raid));

        try (MockedStatic<SecurityContextHolder> securityContextHolder = mockStatic(SecurityContextHolder.class)) {
            final var securityContext = mock(SecurityContext.class);
            final var authentication = mock(JwtAuthenticationToken.class);
            final var token = mock(Jwt.class);
            final var claims = Map.<String, Object>of("service_point_group_id", servicePointGroupId);
            final var authorities = List.of((GrantedAuthority) () -> "ROLE_service-point-user");

            securityContextHolder.when(SecurityContextHolder::getContext).thenReturn(securityContext);
            when(securityContext.getAuthentication()).thenReturn(authentication);
            when(authentication.getToken()).thenReturn(token);
            when(token.getClaims()).thenReturn(claims);
            when(authentication.getAuthorities()).thenReturn(authorities);

            when(servicePointRepository.findByGroupId(servicePointGroupId)).thenReturn(Optional.of(servicePointRecord));

            final var permissions = raidService.getPermissions(prefix, suffix)
                    .orElseThrow();

            assertTrue(permissions.isRead());
            assertTrue(permissions.isWrite());
        }
    }

    @Test
    @DisplayName("Can read and write when raid user assigned to raid")
    void raidUser() {
        final var prefix = "_prefix";
        final var suffix = "_suffix";
        final var handle = "%s/%s".formatted(prefix, suffix);
        final var servicePointId = 1L;
        final var servicePointGroupId = "service-point-group-id";
        final var servicePointRecord = new ServicePointRecord().setId(servicePointId);

        final var raid = new RaidDto()
                .identifier(new Id()
                        .owner(new Owner()
                                .servicePoint(BigDecimal.valueOf(servicePointId))))
                .access(new Access()
                        .type(new AccessType()
                                .id(AccessTypeIdEnum.HTTPS_VOCABULARIES_COAR_REPOSITORIES_ORG_ACCESS_RIGHTS_C_ABF2_)));

        when(raidHistoryService.findByHandle(handle)).thenReturn(Optional.of(raid));

        try (MockedStatic<SecurityContextHolder> securityContextHolder = mockStatic(SecurityContextHolder.class)) {
            final var securityContext = mock(SecurityContext.class);
            final var authentication = mock(JwtAuthenticationToken.class);
            final var token = mock(Jwt.class);
            final var claims = Map.<String, Object>of("service_point_group_id", servicePointGroupId);

            final var authorities = List.of((GrantedAuthority) () -> "ROLE_raid-user");

            securityContextHolder.when(SecurityContextHolder::getContext).thenReturn(securityContext);
            when(securityContext.getAuthentication()).thenReturn(authentication);
            when(authentication.getToken()).thenReturn(token);
            when(token.getClaims()).thenReturn(claims);
            when(token.getSubject()).thenReturn(USER_ID);
            when(authentication.getAuthorities()).thenReturn(authorities);

            when(servicePointRepository.findByGroupId(servicePointGroupId)).thenReturn(Optional.of(servicePointRecord));

            var permissionsResponse = new RaidPermissionsResponse(List.of(handle), List.of());
            when(keycloakService.getRaidPermissions(USER_ID)).thenReturn(permissionsResponse);

            final var permissions = raidService.getPermissions(prefix, suffix)
                    .orElseThrow();

            assertTrue(permissions.isRead());
            assertTrue(permissions.isWrite());
        }
    }

    @Test
    @DisplayName("Can only read when raid user not assigned to raid")
    void raidUserNotAssigned() {
        final var prefix = "_prefix";
        final var suffix = "_suffix";
        final var handle = "%s/%s".formatted(prefix, suffix);
        final var servicePointId = 1L;
        final var servicePointGroupId = "service-point-group-id";
        final var servicePointRecord = new ServicePointRecord().setId(servicePointId);

        final var raid = new RaidDto()
                .identifier(new Id()
                        .owner(new Owner()
                                .servicePoint(BigDecimal.valueOf(servicePointId))))
                .access(new Access()
                        .type(new AccessType()
                                .id(AccessTypeIdEnum.HTTPS_VOCABULARIES_COAR_REPOSITORIES_ORG_ACCESS_RIGHTS_C_ABF2_)));

        when(raidHistoryService.findByHandle(handle)).thenReturn(Optional.of(raid));

        try (MockedStatic<SecurityContextHolder> securityContextHolder = mockStatic(SecurityContextHolder.class)) {
            final var securityContext = mock(SecurityContext.class);
            final var authentication = mock(JwtAuthenticationToken.class);
            final var token = mock(Jwt.class);
            final var claims = Map.<String, Object>of("service_point_group_id", servicePointGroupId);

            final var authorities = List.of((GrantedAuthority) () -> "ROLE_raid-user");

            securityContextHolder.when(SecurityContextHolder::getContext).thenReturn(securityContext);
            when(securityContext.getAuthentication()).thenReturn(authentication);
            when(authentication.getToken()).thenReturn(token);
            when(token.getClaims()).thenReturn(claims);
            when(token.getSubject()).thenReturn(USER_ID);
            when(authentication.getAuthorities()).thenReturn(authorities);

            when(servicePointRepository.findByGroupId(servicePointGroupId)).thenReturn(Optional.of(servicePointRecord));

            when(keycloakService.getRaidPermissions(USER_ID)).thenReturn(new RaidPermissionsResponse(List.of(), List.of()));

            final var permissions = raidService.getPermissions(prefix, suffix)
                    .orElseThrow();

            assertTrue(permissions.isRead());
            assertFalse(permissions.isWrite());
        }
    }

    @Test
    @DisplayName("Can only read when raid admin not assigned to raid")
    void raidAdminNotAssigned() {
        final var prefix = "_prefix";
        final var suffix = "_suffix";
        final var handle = "%s/%s".formatted(prefix, suffix);
        final var servicePointId = 1L;
        final var servicePointGroupId = "service-point-group-id";
        final var servicePointRecord = new ServicePointRecord().setId(servicePointId);

        final var raid = new RaidDto()
                .identifier(new Id()
                        .owner(new Owner()
                                .servicePoint(BigDecimal.valueOf(servicePointId))))
                .access(new Access()
                        .type(new AccessType()
                                .id(AccessTypeIdEnum.HTTPS_VOCABULARIES_COAR_REPOSITORIES_ORG_ACCESS_RIGHTS_C_ABF2_)));

        when(raidHistoryService.findByHandle(handle)).thenReturn(Optional.of(raid));

        try (MockedStatic<SecurityContextHolder> securityContextHolder = mockStatic(SecurityContextHolder.class)) {
            final var securityContext = mock(SecurityContext.class);
            final var authentication = mock(JwtAuthenticationToken.class);
            final var token = mock(Jwt.class);
            final var claims = Map.<String, Object>of("service_point_group_id", servicePointGroupId);

            final var authorities = List.of((GrantedAuthority) () -> "ROLE_raid-admin");

            securityContextHolder.when(SecurityContextHolder::getContext).thenReturn(securityContext);
            when(securityContext.getAuthentication()).thenReturn(authentication);
            when(authentication.getToken()).thenReturn(token);
            when(token.getClaims()).thenReturn(claims);
            when(token.getSubject()).thenReturn(USER_ID);
            when(authentication.getAuthorities()).thenReturn(authorities);

            when(servicePointRepository.findByGroupId(servicePointGroupId)).thenReturn(Optional.of(servicePointRecord));

            when(keycloakService.getRaidPermissions(USER_ID)).thenReturn(new RaidPermissionsResponse(List.of(), List.of()));

            final var permissions = raidService.getPermissions(prefix, suffix)
                    .orElseThrow();

            assertTrue(permissions.isRead());
            assertFalse(permissions.isWrite());
        }
    }

    @Test
    @DisplayName("Cannot read or write when raid user not assigned to raid and raid is embargoed")
    void raidUserNotAssignedToEmbargoedRaid() {
        final var prefix = "_prefix";
        final var suffix = "_suffix";
        final var handle = "%s/%s".formatted(prefix, suffix);
        final var servicePointId = 1L;
        final var servicePointGroupId = "service-point-group-id";
        final var servicePointRecord = new ServicePointRecord().setId(servicePointId);

        final var raid = new RaidDto()
                .identifier(new Id()
                        .owner(new Owner()
                                .servicePoint(BigDecimal.valueOf(servicePointId))))
                .access(new Access()
                        .type(new AccessType()
                                .id(AccessTypeIdEnum.HTTPS_VOCABULARIES_COAR_REPOSITORIES_ORG_ACCESS_RIGHTS_C_F1CF_)));

        when(raidHistoryService.findByHandle(handle)).thenReturn(Optional.of(raid));

        try (MockedStatic<SecurityContextHolder> securityContextHolder = mockStatic(SecurityContextHolder.class)) {
            final var securityContext = mock(SecurityContext.class);
            final var authentication = mock(JwtAuthenticationToken.class);
            final var token = mock(Jwt.class);
            final var claims = Map.<String, Object>of("service_point_group_id", servicePointGroupId);

            final var authorities = List.of((GrantedAuthority) () -> "ROLE_raid-user");

            securityContextHolder.when(SecurityContextHolder::getContext).thenReturn(securityContext);
            when(securityContext.getAuthentication()).thenReturn(authentication);
            when(authentication.getToken()).thenReturn(token);
            when(token.getClaims()).thenReturn(claims);
            when(token.getSubject()).thenReturn(USER_ID);
            when(authentication.getAuthorities()).thenReturn(authorities);

            when(servicePointRepository.findByGroupId(servicePointGroupId)).thenReturn(Optional.of(servicePointRecord));

            when(keycloakService.getRaidPermissions(USER_ID)).thenReturn(new RaidPermissionsResponse(List.of(), List.of()));

            final var permissions = raidService.getPermissions(prefix, suffix)
                    .orElseThrow();

            assertFalse(permissions.isRead());
            assertFalse(permissions.isWrite());
        }
    }

    @Test
    @DisplayName("Cannot read or write when raid admin not assigned to raid and raid is embargoed")
    void raidAdminNotAssignedToEmbargoedRaid() {
        final var prefix = "_prefix";
        final var suffix = "_suffix";
        final var handle = "%s/%s".formatted(prefix, suffix);
        final var servicePointId = 1L;
        final var servicePointGroupId = "service-point-group-id";
        final var servicePointRecord = new ServicePointRecord().setId(servicePointId);

        final var raid = new RaidDto()
                .identifier(new Id()
                        .owner(new Owner()
                                .servicePoint(BigDecimal.valueOf(servicePointId))))
                .access(new Access()
                        .type(new AccessType()
                                .id(AccessTypeIdEnum.HTTPS_VOCABULARIES_COAR_REPOSITORIES_ORG_ACCESS_RIGHTS_C_F1CF_)));

        when(raidHistoryService.findByHandle(handle)).thenReturn(Optional.of(raid));

        try (MockedStatic<SecurityContextHolder> securityContextHolder = mockStatic(SecurityContextHolder.class)) {
            final var securityContext = mock(SecurityContext.class);
            final var authentication = mock(JwtAuthenticationToken.class);
            final var token = mock(Jwt.class);
            final var claims = Map.<String, Object>of("service_point_group_id", servicePointGroupId);

            final var authorities = List.of((GrantedAuthority) () -> "ROLE_raid-admin");

            securityContextHolder.when(SecurityContextHolder::getContext).thenReturn(securityContext);
            when(securityContext.getAuthentication()).thenReturn(authentication);
            when(authentication.getToken()).thenReturn(token);
            when(token.getClaims()).thenReturn(claims);
            when(token.getSubject()).thenReturn(USER_ID);
            when(authentication.getAuthorities()).thenReturn(authorities);

            when(servicePointRepository.findByGroupId(servicePointGroupId)).thenReturn(Optional.of(servicePointRecord));

            when(keycloakService.getRaidPermissions(USER_ID)).thenReturn(new RaidPermissionsResponse(List.of(), List.of()));

            final var permissions = raidService.getPermissions(prefix, suffix)
                    .orElseThrow();

            assertFalse(permissions.isRead());
            assertFalse(permissions.isWrite());
        }
    }

    @Test
    @DisplayName("Can read and write when raid admin assigned to raid")
    void raidAdmin() {
        final var prefix = "_prefix";
        final var suffix = "_suffix";
        final var handle = "%s/%s".formatted(prefix, suffix);
        final var servicePointId = 1L;
        final var servicePointGroupId = "service-point-group-id";
        final var servicePointRecord = new ServicePointRecord().setId(servicePointId);

        final var raid = new RaidDto()
                .identifier(new Id()
                        .owner(new Owner()
                                .servicePoint(BigDecimal.valueOf(servicePointId))))
                .access(new Access()
                        .type(new AccessType()
                                .id(AccessTypeIdEnum.HTTPS_VOCABULARIES_COAR_REPOSITORIES_ORG_ACCESS_RIGHTS_C_ABF2_)));

        when(raidHistoryService.findByHandle(handle)).thenReturn(Optional.of(raid));

        try (MockedStatic<SecurityContextHolder> securityContextHolder = mockStatic(SecurityContextHolder.class)) {
            final var securityContext = mock(SecurityContext.class);
            final var authentication = mock(JwtAuthenticationToken.class);
            final var token = mock(Jwt.class);
            final var claims = Map.<String, Object>of("service_point_group_id", servicePointGroupId);

            final var authorities = List.of((GrantedAuthority) () -> "ROLE_raid-admin");

            securityContextHolder.when(SecurityContextHolder::getContext).thenReturn(securityContext);
            when(securityContext.getAuthentication()).thenReturn(authentication);
            when(authentication.getToken()).thenReturn(token);
            when(token.getClaims()).thenReturn(claims);
            when(token.getSubject()).thenReturn(USER_ID);
            when(authentication.getAuthorities()).thenReturn(authorities);

            when(servicePointRepository.findByGroupId(servicePointGroupId)).thenReturn(Optional.of(servicePointRecord));

            var permissionsResponse = new RaidPermissionsResponse(List.of(), List.of(handle));
            when(keycloakService.getRaidPermissions(USER_ID)).thenReturn(permissionsResponse);

            final var permissions = raidService.getPermissions(prefix, suffix)
                    .orElseThrow();

            assertTrue(permissions.isRead());
            assertTrue(permissions.isWrite());
        }
    }


    @Test
    @DisplayName("countRaids returns total count with no filters and nested service points")
    void countRaids_noFilters() {
        final var row = mock(Record4.class);
        when(row.value1()).thenReturn("https://ror.org/038sjwq14");
        when(row.value2()).thenReturn(20000001L);
        when(row.value3()).thenReturn("ARDC SP");
        when(row.value4()).thenReturn(42);

        when(raidRepository.countByFilters(null, null, null)).thenReturn(42);
        when(raidRepository.countByOrganisationAndServicePoint(null, null, null))
                .thenReturn(List.of(row));
        when(rorClient.getOrganisationName("https://ror.org/038sjwq14")).thenReturn("ARDC");

        final var result = raidService.countRaids(null, null, null);

        assertThat(result.getCount(), is(42L));
        assertNull(result.getServicePointId());
        assertNull(result.getServicePointName());
        assertThat(result.getOrganisations().size(), is(1));

        final var org = result.getOrganisations().get(0);
        assertThat(org.getId(), is("https://ror.org/038sjwq14"));
        assertThat(org.getName(), is("ARDC"));
        assertThat(org.getCount(), is(42L));
        assertThat(org.getServicePoints().size(), is(1));
        assertThat(org.getServicePoints().get(0).getId(), is(20000001L));
        assertThat(org.getServicePoints().get(0).getName(), is("ARDC SP"));
        assertThat(org.getServicePoints().get(0).getCount(), is(42L));

        verify(servicePointRepository, never()).findById(anyLong());
    }

    @Test
    @DisplayName("countRaids converts LocalDate to LocalDateTime boundaries and resolves service point name")
    void countRaids_convertsDateBoundaries() {
        final var startDate = java.time.LocalDate.of(2025, 1, 1);
        final var endDate = java.time.LocalDate.of(2025, 6, 30);
        final var servicePointId = 20000001L;
        final var startDateTime = startDate.atStartOfDay();
        final var endDateTime = endDate.plusDays(1).atStartOfDay();

        when(raidRepository.countByFilters(eq(servicePointId), eq(startDateTime), eq(endDateTime)))
                .thenReturn(10);
        when(servicePointRepository.findById(servicePointId))
                .thenReturn(Optional.of(new ServicePointRecord().setName("Test SP")));
        when(raidRepository.countByOrganisationAndServicePoint(eq(servicePointId), eq(startDateTime), eq(endDateTime)))
                .thenReturn(Collections.emptyList());

        final var result = raidService.countRaids(servicePointId, startDate, endDate);

        assertThat(result.getCount(), is(10L));
        assertThat(result.getServicePointId(), is(servicePointId));
        assertThat(result.getServicePointName(), is("Test SP"));
        assertThat(result.getStartDate(), is(startDate));
        assertThat(result.getEndDate(), is(endDate));
        assertThat(result.getOrganisations().size(), is(0));
    }

    @Test
    @DisplayName("countRaids degrades gracefully when ROR API fails")
    void countRaids_rorApiFailureDegradeGracefully() {
        final var row = mock(Record4.class);
        when(row.value1()).thenReturn("https://ror.org/038sjwq14");
        when(row.value2()).thenReturn(20000001L);
        when(row.value3()).thenReturn("ARDC SP");
        when(row.value4()).thenReturn(5);

        when(raidRepository.countByFilters(null, null, null)).thenReturn(5);
        when(raidRepository.countByOrganisationAndServicePoint(null, null, null))
                .thenReturn(List.of(row));
        when(rorClient.getOrganisationName("https://ror.org/038sjwq14"))
                .thenThrow(new RuntimeException("ROR API unavailable"));

        final var result = raidService.countRaids(null, null, null);

        assertThat(result.getCount(), is(5L));
        assertThat(result.getOrganisations().size(), is(1));
        assertThat(result.getOrganisations().get(0).getId(), is("https://ror.org/038sjwq14"));
        assertNull(result.getOrganisations().get(0).getName());
        assertThat(result.getOrganisations().get(0).getCount(), is(5L));
        assertThat(result.getOrganisations().get(0).getServicePoints().size(), is(1));
    }

    @Test
    @DisplayName("countRaids returns null service point name when service point not found")
    void countRaids_servicePointNotFound() {
        final var servicePointId = 99999L;

        when(raidRepository.countByFilters(eq(servicePointId), isNull(), isNull())).thenReturn(0);
        when(servicePointRepository.findById(servicePointId)).thenReturn(Optional.empty());
        when(raidRepository.countByOrganisationAndServicePoint(eq(servicePointId), isNull(), isNull()))
                .thenReturn(Collections.emptyList());

        final var result = raidService.countRaids(servicePointId, null, null);

        assertThat(result.getCount(), is(0L));
        assertThat(result.getServicePointId(), is(servicePointId));
        assertNull(result.getServicePointName());
    }

    @Test
    @DisplayName("countRaids groups multiple service points under the same organisation")
    void countRaids_multipleServicePointsPerOrg() {
        final var row1 = mock(Record4.class);
        when(row1.value1()).thenReturn("https://ror.org/038sjwq14");
        when(row1.value2()).thenReturn(20000001L);
        when(row1.value3()).thenReturn("SP One");
        when(row1.value4()).thenReturn(30);

        final var row2 = mock(Record4.class);
        when(row2.value1()).thenReturn("https://ror.org/038sjwq14");
        when(row2.value2()).thenReturn(20000002L);
        when(row2.value3()).thenReturn("SP Two");
        when(row2.value4()).thenReturn(25);

        when(raidRepository.countByFilters(null, null, null)).thenReturn(55);
        when(raidRepository.countByOrganisationAndServicePoint(null, null, null))
                .thenReturn(List.of(row1, row2));
        when(rorClient.getOrganisationName("https://ror.org/038sjwq14")).thenReturn("ARDC");

        final var result = raidService.countRaids(null, null, null);

        assertThat(result.getOrganisations().size(), is(1));

        final var org = result.getOrganisations().get(0);
        assertThat(org.getId(), is("https://ror.org/038sjwq14"));
        assertThat(org.getCount(), is(55L));
        assertThat(org.getServicePoints().size(), is(2));
        assertThat(org.getServicePoints().get(0).getId(), is(20000001L));
        assertThat(org.getServicePoints().get(0).getName(), is("SP One"));
        assertThat(org.getServicePoints().get(0).getCount(), is(30L));
        assertThat(org.getServicePoints().get(1).getId(), is(20000002L));
        assertThat(org.getServicePoints().get(1).getName(), is("SP Two"));
        assertThat(org.getServicePoints().get(1).getCount(), is(25L));
    }

    @Test
    @DisplayName("postToDatacite calls datacite update with correct handle, repositoryId and password")
    void postToDatacite() {
        final var servicePointId = 10_000_000L;
        final var repositoryId = "repository-id";
        final var password = "_password";

        final var servicePointRecord = new ServicePointRecord()
                .setRepositoryId(repositoryId)
                .setPassword(password);

        final var raid = new RaidUpdateRequest()
                .identifier(new Id()
                        .id("10.12345/abc123")
                        .owner(new Owner()
                                .servicePoint(BigDecimal.valueOf(servicePointId))));

        when(servicePointRepository.findById(servicePointId)).thenReturn(Optional.of(servicePointRecord));

        raidService.postToDatacite(raid);

        verify(dataciteService).update(raid, "10.12345/abc123", repositoryId, password);
    }

    @Test
    @DisplayName("postToDatacite throws ServicePointNotFoundException when service point not found")
    void postToDatacite_throwsWhenServicePointNotFound() {
        final var servicePointId = 99999L;

        final var raid = new RaidUpdateRequest()
                .identifier(new Id()
                        .id("10.12345/abc123")
                        .owner(new Owner()
                                .servicePoint(BigDecimal.valueOf(servicePointId))));

        when(servicePointRepository.findById(servicePointId)).thenReturn(Optional.empty());

        assertThrows(ServicePointNotFoundException.class, () -> raidService.postToDatacite(raid));
    }

    @Test
    @DisplayName("findAllPublic(null) passes null through to the repository, applying no updatedSince filter")
    void findAllPublic_nullUpdatedSince() throws JsonProcessingException {
        final var raidJson = raidJson();
        final var raidRecord = new RaidRecord().setHandle("10378.1/1696639");
        final var raidDto = objectMapper.readValue(raidJson, RaidDto.class);

        when(raidRepository.findAllPublic(null)).thenReturn(List.of(raidRecord));
        when(raidDtoReadService.toRaidDto(raidRecord)).thenReturn(Optional.of(raidDto));

        final var result = raidService.findAllPublic(null);

        assertThat(result, Matchers.is(List.of(raidDto)));
        verify(raidRepository).findAllPublic(null);
    }

    @Test
    @DisplayName("findAllPublic() converts a non-null updatedSince to the correct epoch-second BigDecimal")
    void findAllPublic_convertsUpdatedSinceToEpochSeconds() throws JsonProcessingException {
        final var raidJson = raidJson();
        final var raidRecord = new RaidRecord().setHandle("10378.1/1696639");
        final var raidDto = objectMapper.readValue(raidJson, RaidDto.class);

        // Deliberately includes sub-second precision (nanos): toEpochSecond() operates on
        // whole seconds, so the nanos are dropped (floored) during conversion.
        final var updatedSince = OffsetDateTime.parse("2026-01-15T10:30:45.999Z");
        final var expectedEpochSeconds = BigDecimal.valueOf(updatedSince.toEpochSecond());

        when(raidRepository.findAllPublic(expectedEpochSeconds)).thenReturn(List.of(raidRecord));
        when(raidDtoReadService.toRaidDto(raidRecord)).thenReturn(Optional.of(raidDto));

        final var result = raidService.findAllPublic(updatedSince);

        assertThat(result, Matchers.is(List.of(raidDto)));
        verify(raidRepository).findAllPublic(expectedEpochSeconds);
    }

    @Test
    @DisplayName("findAllEmbargoed(null) passes null through to the repository, applying no updatedSince filter")
    void findAllEmbargoed_nullUpdatedSince() throws JsonProcessingException {
        final var raidJson = raidJson();
        final var raidRecord = new RaidRecord().setHandle("10378.1/1696639");
        final var raidDto = objectMapper.readValue(raidJson, RaidDto.class);

        when(raidRepository.findAllEmbargoed(null)).thenReturn(List.of(raidRecord));
        when(raidDtoReadService.toRaidDto(raidRecord)).thenReturn(Optional.of(raidDto));

        final var result = raidService.findAllEmbargoed(null);

        assertThat(result, Matchers.is(List.of(raidDto)));
        verify(raidRepository).findAllEmbargoed(null);
    }

    @Test
    @DisplayName("findAllEmbargoed() converts a non-null updatedSince to the correct epoch-second BigDecimal")
    void findAllEmbargoed_convertsUpdatedSinceToEpochSeconds() throws JsonProcessingException {
        final var raidJson = raidJson();
        final var raidRecord = new RaidRecord().setHandle("10378.1/1696639");
        final var raidDto = objectMapper.readValue(raidJson, RaidDto.class);

        final var updatedSince = OffsetDateTime.parse("2026-01-15T10:30:45.999Z");
        final var expectedEpochSeconds = BigDecimal.valueOf(updatedSince.toEpochSecond());

        when(raidRepository.findAllEmbargoed(expectedEpochSeconds)).thenReturn(List.of(raidRecord));
        when(raidDtoReadService.toRaidDto(raidRecord)).thenReturn(Optional.of(raidDto));

        final var result = raidService.findAllEmbargoed(updatedSince);

        assertThat(result, Matchers.is(List.of(raidDto)));
        verify(raidRepository).findAllEmbargoed(expectedEpochSeconds);
    }

    private String raidJson() {
        return FileUtil.resourceContent("/fixtures/raid.json");
    }

    private RaidCreateRequest createRaidRequest() throws IOException {
        final String json = FileUtil.resourceContent("/fixtures/create-raid.json");
        return objectMapper.readValue(json, RaidCreateRequest.class);
    }

    @Nested
    @DisplayName("Refreshing contributor status")
    class RefreshContributorStatus {
        private static final String HANDLE = "10378.1/1696639";
        private static final String ORCID = "https://orcid.org/0009-0002-5128-5184";

        private RaidDto raidWithContributorStatus(final String status) throws JsonProcessingException {
            final var raid = objectMapper.readValue(raidJson(), RaidDto.class);
            raid.contributor(List.of(new Contributor()
                    .id(ORCID)
                    .schemaUri(ContributorSchemaUriEnum.HTTPS_ORCID_ORG_)
                    .status(status)));
            return raid;
        }

        private void storedStatusIs(final String status) {
            doAnswer(invocation -> {
                final List<Contributor> contributors = invocation.getArgument(0);
                contributors.forEach(contributor -> contributor.setStatus(status));
                return null;
            }).when(contributorService).setStatus(anyList());
        }

        @Test
        @DisplayName("A RAiD that already holds the stored status is left alone")
        void noNewVersionWhenStatusUnchanged() throws JsonProcessingException {
            final var raid = raidWithContributorStatus("AUTHENTICATED");
            when(raidHistoryService.findByHandle(HANDLE)).thenReturn(Optional.of(raid));
            storedStatusIs("AUTHENTICATED");

            assertThat(raidService.refreshContributorStatus(HANDLE), Matchers.is(false));

            verify(raidHistoryService, never()).save(any(RaidDto.class));
            verifyNoInteractions(dataciteService, raidIngestService, orcidIntegrationService);
        }

        @Test
        @DisplayName("A RAiD without contributors is left alone")
        void noNewVersionWithoutContributors() throws JsonProcessingException {
            final var raid = objectMapper.readValue(raidJson(), RaidDto.class).contributor(List.of());
            when(raidHistoryService.findByHandle(HANDLE)).thenReturn(Optional.of(raid));

            assertThat(raidService.refreshContributorStatus(HANDLE), Matchers.is(false));

            verifyNoInteractions(contributorService, dataciteService, raidIngestService);
        }

        @Test
        @DisplayName("A changed status gives the RAiD a new version, without calling DataCite or telling the updater")
        void newVersionWhenStatusChanged() throws JsonProcessingException {
            final var raid = raidWithContributorStatus("AWAITING_AUTHENTICATION");
            when(raidHistoryService.findByHandle(HANDLE)).thenReturn(Optional.of(raid));
            when(raidIngestService.update(raid)).thenReturn(raid);
            when(mapper.writeValueAsString(raid)).thenReturn("{}");
            storedStatusIs("AUTHENTICATED");

            assertThat(raidService.refreshContributorStatus(HANDLE), Matchers.is(true));

            assertThat(raid.getContributor().get(0).getStatus(), Matchers.is("AUTHENTICATED"));
            final var inOrder = inOrder(raidHistoryService, raidIngestService, raidRepository);
            inOrder.verify(raidHistoryService).save(raid);
            inOrder.verify(raidIngestService).update(raid);
            inOrder.verify(raidRepository).updateMetadata(HANDLE, "{}");
            verifyNoInteractions(dataciteService, dataciteResyncRepository, servicePointRepository, orcidIntegrationService);
        }

        @Test
        @DisplayName("An unknown handle is a not-found error")
        void unknownHandle() {
            when(raidHistoryService.findByHandle(HANDLE)).thenReturn(Optional.empty());

            assertThrows(ResourceNotFoundException.class, () -> raidService.refreshContributorStatus(HANDLE));
        }
    }
}
