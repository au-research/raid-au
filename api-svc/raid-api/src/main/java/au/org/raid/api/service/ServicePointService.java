package au.org.raid.api.service;

import au.org.raid.api.factory.ServicePointFactory;
import au.org.raid.api.factory.record.ServicePointRecordFactory;
import au.org.raid.api.repository.ServicePointRepository;
import au.org.raid.api.validator.ServicePointValidator;
import au.org.raid.idl.raidv2.model.PublicServicePoint;
import au.org.raid.idl.raidv2.model.ServicePoint;
import au.org.raid.idl.raidv2.model.ServicePointCreateRequest;
import au.org.raid.idl.raidv2.model.ServicePointUpdateRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.RandomStringUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Slf4j
@Component
@Transactional
@RequiredArgsConstructor
public class ServicePointService {
    private final ServicePointRepository servicePointRepository;
    private final ServicePointRecordFactory servicePointRecordFactory;
    private final ServicePointFactory servicePointFactory;
    private final RepositoryService repositoryService;
    private final ServicePointValidator servicePointValidator;

    public ServicePoint create(final ServicePointCreateRequest servicePoint) {
        // Validate before creating the DataCite repository, so a rejected request leaves nothing behind
        servicePointValidator.validateIdentifierOwner(servicePoint.getIdentifierOwner());

        final var password = RandomStringUtils.insecure().nextAlphanumeric(20);

        final var repository = repositoryService.create(servicePoint.getName(), password);

        final var repositoryId = repository.getData().getAttributes().getSymbol();
        final var prefix = repository.getData().getRelationships().getPrefixes().getData().get(0).getId();

        final var record = servicePointRecordFactory.create(servicePoint, repositoryId, prefix, password);
        return servicePointFactory.create(servicePointRepository.create(record));
    }

    public ServicePoint update(final ServicePointUpdateRequest servicePoint) {
        servicePointValidator.validateIdentifierOwner(servicePoint.getIdentifierOwner());

        final var record = servicePointRecordFactory.create(servicePoint);
        return servicePointFactory.create(servicePointRepository.update(record));
    }

    public Optional<ServicePoint> findById(final Long id) {
        return servicePointRepository.findById(id)
                .map(servicePointFactory::create)
                .or(Optional::empty);
    }

    public List<ServicePoint> findAll() {
        return servicePointRepository.findAll().stream()
                .map(servicePointFactory::create)
                .toList();
    }

    public List<PublicServicePoint> findAllPublic() {
        return servicePointRepository.findAll().stream()
                .map(servicePointFactory::createPublic)
                .toList();
    }

    public Optional<ServicePoint> findByGroupId(final String groupId) {
        return servicePointRepository.findByGroupId(groupId)
                .map(servicePointFactory::create)
                .or(Optional::empty);

    }
}
