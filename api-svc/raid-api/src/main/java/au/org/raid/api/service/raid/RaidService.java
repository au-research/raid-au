package au.org.raid.api.service.raid;

import au.org.raid.api.client.ror.RorClient;
import au.org.raid.api.dto.RaidPermissionsDto;
import au.org.raid.api.dto.legacy.RaidDtoFactory;
import au.org.raid.api.exception.InvalidVersionException;
import au.org.raid.api.exception.ResourceNotFoundException;
import au.org.raid.api.exception.ServicePointNotFoundException;
import au.org.raid.api.exception.UnknownServicePointException;
import au.org.raid.api.factory.HandleFactory;
import au.org.raid.api.factory.IdFactory;
import au.org.raid.api.repository.DataciteResyncRepository;
import au.org.raid.api.repository.RaidRepository;
import au.org.raid.api.repository.ServicePointRepository;
import au.org.raid.api.service.*;
import au.org.raid.api.service.datacite.DataciteService;
import au.org.raid.api.service.keycloak.KeycloakService;
import au.org.raid.api.util.TokenUtil;
import au.org.raid.db.jooq.tables.records.ServicePointRecord;
import au.org.raid.idl.raidv2.model.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatusCode;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpClientErrorException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Collectors;

import static au.org.raid.api.util.TokenUtil.OPERATOR_ROLE;

@Slf4j
@Component
@RequiredArgsConstructor
public class RaidService {
    private static final int MAX_MINT_RETRIES = 2;
    private static final String SERVICE_POINT_USER_ROLE = "ROLE_service-point-user";
    private static final String RAID_USER_ROLE = "ROLE_raid-user";
    private static final String RAID_ADMIN_ROLE = "ROLE_raid-admin";
    public static final String SERVICE_POINT_GROUP_ID_CLAIM = "service_point_group_id";

    private final DataciteService dataciteSvc;
    private final ServicePointRepository servicePointRepository;
    private final IdFactory idFactory;
    private final RaidChecksumService checksumService;
    private final RaidHistoryService raidHistoryService;
    private final RaidIngestService raidIngestService;
    private final HandleFactory handleFactory;
    private final ContributorService contributorService;
    private final KeycloakService keycloakService;
    private final OrcidIntegrationService orcidIntegrationService;
    private final ObjectMapper objectMapper;

    private final RaidRepository raidRepository;
    private final RorClient rorClient;
    private final RaidDtoFactory raidDtoFactory;
    private final RaidDtoReadService raidDtoReadService;
    private final DataciteResyncRepository dataciteResyncRepository;
    private final TransactionTemplate transactionTemplate;

    /**
     * Mints a RAiD. A DOI registered at DataCite can't be deleted, so DataCite is the last step before
     * the commit: a failure in any earlier step rolls back without leaving a DOI behind.
     *
     * <p>Each attempt runs in its own transaction. When the generated handle is already taken, the
     * attempt rolls back and the mint is retried with a new handle. A handle can be taken here (the
     * save fails with a duplicate key) or at DataCite (it answers 422).
     */
    public RaidDto mint(
            final RaidCreateRequest raid,
            final long servicePointId
    ) {
        final var servicePointRecord =
                servicePointRepository.findById(servicePointId).orElseThrow(() ->
                        new UnknownServicePointException(servicePointId));

        // Before DataCite is called, so the DOI lists only the contributors whose stored status allows it.
        contributorService.setStatus(raid.getContributor());

        int retries = 0;
        while (true) {
            try {
                return transactionTemplate.execute(status -> mintOnce(raid, servicePointRecord));
            } catch (final HttpClientErrorException | DuplicateKeyException e) {
                if (retries < MAX_MINT_RETRIES && isHandleTaken(e)) {
                    retries++;
                    log.info("Handle already taken, re-attempting mint with a new handle. Retry {} of {}",
                            retries, MAX_MINT_RETRIES, e);
                } else {
                    throw e;
                }
            }
        }
    }

    private static boolean isHandleTaken(final RuntimeException e) {
        return e instanceof DuplicateKeyException
                || (e instanceof HttpClientErrorException clientError
                    && clientError.getStatusCode().equals(HttpStatusCode.valueOf(422)));
    }

    private RaidDto mintOnce(final RaidCreateRequest raid, final ServicePointRecord servicePointRecord) {
        final var handle = handleFactory.createWithPrefix(servicePointRecord.getPrefix()).toString();
        raid.setIdentifier(idFactory.create(handle, servicePointRecord));

        // Saved before the user is given admin rights on the handle: if the handle already belongs to a
        // RAiD, the save fails first, so a user is never given a RAiD that isn't theirs.
        final var raidDto = raidHistoryService.save(raid);
        raidIngestService.create(raidDto);
        updateMaterialisedMetadata(handle, raidDto);

        keycloakService.addHandleToAdminRaids(handle);

        dataciteSvc.mint(raid, handle, servicePointRecord.getRepositoryId(), servicePointRecord.getPassword());

        orcidIntegrationService.notifyRaidChanged(raidDto);
        return raidDto;
    }

    @SneakyThrows
    @Transactional
    public RaidDto update(final RaidUpdateRequest raid, final long userServicePointId) {
        final var raidServicePointId = raid.getIdentifier().getOwner().getServicePoint().longValueExact();

        if (!TokenUtil.hasRole(OPERATOR_ROLE) && raidServicePointId != userServicePointId) {
            throw new IllegalAccessException("User service point id (%d) does not match raid service point id (%d)"
                    .formatted(userServicePointId, raidServicePointId));
        }

        final var servicePointRecord =
                servicePointRepository.findById(raidServicePointId).orElseThrow(() ->
                        new UnknownServicePointException(raid.getIdentifier().getOwner().getServicePoint().longValueExact()));

        final Integer version = raid.getIdentifier().getVersion();

        if (version == null) {
            throw new InvalidVersionException(version);
        }

        final var handle = new Handle(raid.getIdentifier().getId()).toString();

        final var raidString = raidHistoryService.findByHandleAndVersion(handle, version)
                .orElseThrow(() -> new ResourceNotFoundException(handle));

        final var existing = objectMapper.readValue(raidString, RaidDto.class);

        final var existingChecksum = checksumService.fromRaidDto(existing);
        final var updateChecksum = checksumService.fromRaidUpdateRequest(raid);

        if (updateChecksum.equals(existingChecksum)) {
            return existing;
        }

        contributorService.setStatus(raid.getContributor());

        final var raidDto = raidHistoryService.save(raid);

        dataciteSvc.update(raid, handle, servicePointRecord.getRepositoryId(), servicePointRecord.getPassword());
        dataciteResyncRepository.clearResyncRequired(handle);

        final var saved = raidIngestService.update(raidDto);
        updateMaterialisedMetadata(handle, saved);
        orcidIntegrationService.notifyRaidChanged(saved);
        return saved;
    }

    @Transactional
    public RaidDto patchContributors(final String prefix, final String suffix, final List<Contributor> contributors) {
        final var handle = "%s/%s".formatted(prefix, suffix);
        final var raid = raidHistoryService.findByHandle(handle)
                .orElseThrow(() -> new ResourceNotFoundException(handle));

        final var servicePointId = raid.getIdentifier().getOwner().getServicePoint().longValueExact();

        final var servicePointRecord = resolveServicePoint(servicePointId);

        contributorService.setStatus(contributors);
        raid.setContributor(contributors);

        raidHistoryService.save(raid);
        dataciteSvc.update(raid, handle, servicePointRecord.getRepositoryId(), servicePointRecord.getPassword());
        dataciteResyncRepository.clearResyncRequired(handle);

        final var saved = raidIngestService.update(raid);
        updateMaterialisedMetadata(handle, saved);

        orcidIntegrationService.notifyRaidChanged(saved);
        return saved;
    }

    /**
     * Brings the RAiD's contributors up to date with their stored status, after the ORCID updater has
     * changed one. When any status differs, the RAiD gets a new version. DataCite isn't called: a
     * contributor's status isn't part of what the DOI records, so the DOI already matches. The ORCID
     * updater isn't told, since the change came from it.
     *
     * @return true when a new version was saved, false when every status was already current
     */
    @Transactional
    public boolean refreshContributorStatus(final String handle) {
        final var raid = raidHistoryService.findByHandle(handle)
                .orElseThrow(() -> new ResourceNotFoundException(handle));

        final var contributors = raid.getContributor();
        if (contributors == null || contributors.isEmpty()) {
            return false;
        }

        final var saved = contributors.stream().map(Contributor::getStatus).toList();
        contributorService.setStatus(contributors);
        if (saved.equals(contributors.stream().map(Contributor::getStatus).toList())) {
            return false;
        }

        raidHistoryService.save(raid);

        final var updated = raidIngestService.update(raid);
        updateMaterialisedMetadata(handle, updated);
        return true;
    }

    @Transactional(readOnly = true)
    public Optional<RaidDto> findByHandle(String handle) {
        final var optional = raidHistoryService.findByHandle(handle);

        if (optional.isPresent()) {
            return optional;
        }

        return raidIngestService.findByHandle(handle);
    }

    public Optional<RaidPermissionsDto> getPermissions(final String prefix, final String suffix) {
        final var handle = "%s/%s".formatted(prefix, suffix);

        final var raidOptional = raidHistoryService.findByHandle(handle);

        if (raidOptional.isEmpty()) {
            return Optional.empty();
        }

        var servicePointMatch = false;
        var canWrite = false;
        var canRead = raidOptional.get().getAccess().getType().getId() == AccessTypeIdEnum.HTTPS_VOCABULARIES_COAR_REPOSITORIES_ORG_ACCESS_RIGHTS_C_ABF2_;

        final var token = ((JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication()).getToken();

        final var groupId = (String) token.getClaims().get(SERVICE_POINT_GROUP_ID_CLAIM);

        final var servicePoint = servicePointRepository.findByGroupId(groupId)
                .orElseThrow(() -> new ServicePointNotFoundException(groupId));

        final var authorities = SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .toList();

        if (raidOptional.get().getIdentifier().getOwner().getServicePoint().longValueExact() == servicePoint.getId()) {
            servicePointMatch = true;
        }

        if (authorities.contains(SERVICE_POINT_USER_ROLE)) {
            if (servicePointMatch) {
                return Optional.of(RaidPermissionsDto.builder()
                        .servicePointMatch(servicePointMatch)
                        .read(true)
                        .write(true)
                        .build());
            }
        }

        if (authorities.contains(RAID_USER_ROLE) || authorities.contains(RAID_ADMIN_ROLE)) {
            final var userId = token.getSubject();
            final var permissions = keycloakService.getRaidPermissions(userId);

            if (permissions.getUserRaids().contains(handle)) {
                canRead = true;
                canWrite = true;
            }

            if (permissions.getAdminRaids().contains(handle)) {
                canRead = true;
                canWrite = true;
            }
        }

        return Optional.of(RaidPermissionsDto.builder()
                .servicePointMatch(servicePointMatch)
                .read(canRead)
                .write(canWrite)
                .build());
    }

    public List<RaidDto> findAllPublic(final OffsetDateTime updatedSince) {
        final var updatedSinceEpochSeconds = updatedSince == null ? null : BigDecimal.valueOf(updatedSince.toEpochSecond());
        final var raidRecords = raidRepository.findAllPublic(updatedSinceEpochSeconds);
        final var raids = new ArrayList<RaidDto>();

        for (final var record : raidRecords) {
            raids.add(raidDtoReadService.toRaidDto(record)
                    .orElseThrow(() -> new ResourceNotFoundException(record.getHandle())));
        }

        return raids;
    }

    public List<RaidDto> findAllNonLegacy() {
        final var raidRecords = raidRepository.findAllNonLegacyRaids();
        final var raids = new ArrayList<RaidDto>();

        for (final var record : raidRecords) {
            raids.add(raidDtoReadService.toRaidDto(record)
                    .orElseThrow(() -> new ResourceNotFoundException(record.getHandle())));
        }

        return raids;
    }

    @Transactional(readOnly = true)
    public RaidCountResponse countRaids(final Long servicePointId,
                                        final LocalDate startDate,
                                        final LocalDate endDate) {
        final var startDateTime = startDate != null
                ? startDate.atStartOfDay()
                : null;
        final var endDateTime = endDate != null
                ? endDate.plusDays(1).atStartOfDay()
                : null;

        final int count = raidRepository.countByFilters(servicePointId, startDateTime, endDateTime);

        String servicePointName = null;
        if (servicePointId != null) {
            servicePointName = servicePointRepository.findById(servicePointId)
                    .map(ServicePointRecord::getName)
                    .orElse(null);
        }

        final var rows = raidRepository.countByOrganisationAndServicePoint(
                servicePointId, startDateTime, endDateTime);

        // Group rows by org PID, preserving insertion order
        final var orgMap = new LinkedHashMap<String, List<ServicePointCount>>();
        for (final var row : rows) {
            final var orgPid = row.value1();
            final var spId = row.value2();
            final var spName = row.value3();
            final var spCount = row.value4();

            orgMap.computeIfAbsent(orgPid, k -> new ArrayList<>())
                    .add(new ServicePointCount()
                            .id(spId)
                            .name(spName)
                            .count((long) spCount));
        }

        final var organisations = orgMap.entrySet().stream()
                .map(entry -> {
                    final var orgPid = entry.getKey();
                    final var servicePoints = entry.getValue();
                    final var orgCount = servicePoints.stream()
                            .mapToLong(ServicePointCount::getCount)
                            .sum();

                    String name = null;
                    try {
                        name = rorClient.getOrganisationName(orgPid);
                    } catch (Exception e) {
                        log.warn("Failed to resolve organisation name for {}", orgPid, e);
                    }

                    return new OrganisationCount()
                            .id(orgPid)
                            .name(name)
                            .count(orgCount)
                            .servicePoints(servicePoints);
                })
                .toList();

        return new RaidCountResponse()
                .count((long) count)
                .servicePointId(servicePointId)
                .servicePointName(servicePointName)
                .startDate(startDate)
                .endDate(endDate)
                .organisations(organisations);
    }

    public void postToDatacite(RaidUpdateRequest raid) {
        final var handle = new Handle(raid.getIdentifier().getId());

        final var servicePointId = raid.getIdentifier().getOwner().getServicePoint().longValueExact();

        final var servicePointRecord = resolveServicePoint(servicePointId);

        dataciteSvc.update(raid, handle.toString(), servicePointRecord.getRepositoryId(), servicePointRecord.getPassword());
        dataciteResyncRepository.clearResyncRequired(handle.toString());
    }

    /**
     * Re-pushes a previously-minted raid's current metadata to DataCite via the same
     * idempotent full-document PUT used by {@link #postToDatacite}, resolving the raid and
     * its service point credentials by handle. Intended for in-process re-sync (RAID-832),
     * e.g. by {@code DataciteResyncWorker}, where there is no HTTP request to hang a
     * {@code RaidUpdateRequest} off. Does not clear the resync flag itself; the caller does
     * that only once this call returns without throwing.
     */
    public void resyncWithDatacite(final String handle) {
        final var raidDto = findByHandle(handle)
                .orElseThrow(() -> new ResourceNotFoundException(handle));

        final var servicePointId = raidDto.getIdentifier().getOwner().getServicePoint().longValueExact();

        final var servicePointRecord = resolveServicePoint(servicePointId);

        dataciteSvc.update(raidDto, handle, servicePointRecord.getRepositoryId(), servicePointRecord.getPassword());
    }

    /**
     * Resolves the service point that owns a raid, for looking up its DataCite repository
     * credentials (repositoryId/password). Shared by every call site that needs to reach
     * DataCite for an already-known service point id, other than {@code mint}/{@code
     * update}, which resolve the service point earlier for other purposes (e.g. the handle
     * prefix) and so already hold the record before DataCite is called.
     */
    private ServicePointRecord resolveServicePoint(final long servicePointId) {
        return servicePointRepository.findById(servicePointId)
                .orElseThrow(() -> new ServicePointNotFoundException(servicePointId));
    }

    public List<RaidDto> findAllEmbargoed(final OffsetDateTime updatedSince) {
        final var updatedSinceEpochSeconds = updatedSince == null ? null : BigDecimal.valueOf(updatedSince.toEpochSecond());
        final var raidRecords = raidRepository.findAllEmbargoed(updatedSinceEpochSeconds);

        final var raids = new ArrayList<RaidDto>();

        for (final var record : raidRecords) {
            raids.add(raidDtoReadService.toRaidDto(record)
                    .orElseThrow(() -> new ResourceNotFoundException(record.getHandle())));
        }

        return raids;
    }

    @SneakyThrows
    private void updateMaterialisedMetadata(final String handle, final RaidDto raidDto) {
        final var json = objectMapper.writeValueAsString(raidDto);
        final var rowsUpdated = raidRepository.updateMetadata(handle, json);
        if (rowsUpdated == 0) {
            log.warn("Failed to materialise metadata for handle {}: no matching raid record", handle);
        }
    }
}
