package au.org.raid.api.service;

import au.org.raid.api.factory.ServicePointFactory;
import au.org.raid.api.factory.record.ServicePointRecordFactory;
import au.org.raid.api.model.datacite.repository.*;
import au.org.raid.api.exception.ValidationException;
import au.org.raid.api.repository.ServicePointRepository;
import au.org.raid.api.validator.ServicePointValidator;
import au.org.raid.db.jooq.tables.records.ServicePointRecord;
import au.org.raid.idl.raidv2.model.PublicServicePoint;
import au.org.raid.idl.raidv2.model.ServicePoint;
import au.org.raid.idl.raidv2.model.ServicePointCreateRequest;
import au.org.raid.idl.raidv2.model.ServicePointUpdateRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.hasLength;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ServicePointServiceTest {
    @Mock
    private ServicePointRepository servicePointRepository;
    @Mock
    private ServicePointRecordFactory servicePointRecordFactory;
    @Mock
    private ServicePointFactory servicePointFactory;
    @Mock
    private RepositoryService repositoryService;
    @Mock
    private ServicePointValidator servicePointValidator;
    @InjectMocks
    private ServicePointService servicePointService;

    @Test
    @DisplayName("create() saves new service point with datacite repository")
    void createSavesNewServicePoint() {
        final var name = "Test Service Point";
        final var email = "admin@test.com";
        final var prefix = "10.12345";
        final var repositorySymbol = "TEST.REPO123";

        final var request = new ServicePointCreateRequest()
                .name(name)
                .adminEmail(email);
        final var record = new ServicePointRecord();
        final var saved = new ServicePointRecord().setId(123L);
        final var servicePoint = new ServicePoint();

        final var dataciteRepository = DataciteRepository.builder()
                .data(DataciteRepositoryData.builder()
                        .attributes(DataciteRepositoryAttributes.builder()
                                .symbol(repositorySymbol)
                                .build())
                        .relationships(DataciteRepositoryRelationships.builder()
                                .prefixes(DataciteRepositoryPrefixes.builder()
                                        .data(List.of(DataciteRepositoryPrefixesData.builder()
                                                .id(prefix)
                                                .build()))
                                        .build())
                                .build())
                        .build())
                .build();

        final var passwordCaptor = ArgumentCaptor.forClass(String.class);
        when(repositoryService.create(eq(name), passwordCaptor.capture())).thenReturn(dataciteRepository);
        when(servicePointRecordFactory.create(eq(request), eq(repositorySymbol), eq(prefix), any(String.class))).thenReturn(record);
        when(servicePointRepository.create(record)).thenReturn(saved);
        when(servicePointFactory.create(saved)).thenReturn(servicePoint);

        final var result = servicePointService.create(request);

        assertThat(result, is(servicePoint));
        assertThat(passwordCaptor.getValue(), hasLength(20));
        verify(servicePointRecordFactory).create(request, repositorySymbol, prefix, passwordCaptor.getValue());
        verify(servicePointValidator).validateIdentifierOwner(request.getIdentifierOwner());
    }

    @Test
    @DisplayName("create() with an invalid owner creates no DataCite repository and no service point")
    void createWithInvalidOwnerCreatesNothing() {
        final var request = new ServicePointCreateRequest()
                .name("Test Service Point")
                .identifierOwner("not-a-ror");
        doThrow(new ValidationException(List.of())).when(servicePointValidator).validateIdentifierOwner("not-a-ror");

        assertThrows(ValidationException.class, () -> servicePointService.create(request));

        verifyNoInteractions(repositoryService, servicePointRecordFactory, servicePointRepository, servicePointFactory);
    }

    @Test
    @DisplayName("update() with an invalid owner leaves the stored service point unchanged")
    void updateWithInvalidOwnerUpdatesNothing() {
        final var request = new ServicePointUpdateRequest()
                .id(123L)
                .identifierOwner("not-a-ror");
        doThrow(new ValidationException(List.of())).when(servicePointValidator).validateIdentifierOwner("not-a-ror");

        assertThrows(ValidationException.class, () -> servicePointService.update(request));

        verifyNoInteractions(servicePointRecordFactory, servicePointRepository, servicePointFactory);
    }

    @Test
    @DisplayName("reads do not validate the identifier owner, so a stored non-ROR owner stays readable")
    void readsDoNotValidate() {
        final var record = new ServicePointRecord().setId(123L).setIdentifierOwner("not-a-ror");
        when(servicePointRepository.findById(123L)).thenReturn(Optional.of(record));
        when(servicePointRepository.findAll()).thenReturn(List.of(record));
        when(servicePointRepository.findByGroupId("group")).thenReturn(Optional.of(record));
        when(servicePointFactory.create(record)).thenReturn(new ServicePoint());
        when(servicePointFactory.createPublic(record)).thenReturn(new PublicServicePoint());

        servicePointService.findById(123L);
        servicePointService.findAll();
        servicePointService.findAllPublic();
        servicePointService.findByGroupId("group");

        verifyNoInteractions(servicePointValidator);
    }

    @Test
    @DisplayName("update()")
    void update() {
        final var input = new ServicePointUpdateRequest();
        final var record = new ServicePointRecord();
        final var updated = new ServicePointRecord()
                .setId(123L);
        final var servicePoint = new ServicePoint();

        when(servicePointRecordFactory.create(input)).thenReturn(record);
        when(servicePointRepository.update(record)).thenReturn(updated);
        when(servicePointFactory.create(updated)).thenReturn(servicePoint);

        assertThat(servicePointService.update(input), is(servicePoint));
        verify(servicePointValidator).validateIdentifierOwner(input.getIdentifierOwner());
    }

    @Test
    @DisplayName("findById() returns optional service point")
    void findById() {
        final var id = 123L;

        final var record = new ServicePointRecord();
        final var servicePoint = new ServicePoint();

        when(servicePointRepository.findById(id)).thenReturn(Optional.of(record));
        when(servicePointFactory.create(record)).thenReturn(servicePoint);

        assertThat(servicePointService.findById(id), is(Optional.of(servicePoint)));
    }

    @Test
    @DisplayName("findById() returns empty optional")
    void findByIdReturnsEmptyOptional() {
        final var id = 123L;

        when(servicePointRepository.findById(id)).thenReturn(Optional.empty());

        assertThat(servicePointService.findById(id), is(Optional.empty()));
        verifyNoInteractions(servicePointFactory);
    }

    @Test
    @DisplayName("findAll() returns list of service points")
    void findAll() {
        final var record = new ServicePointRecord();
        final var servicePoint = new ServicePoint();

        when(servicePointRepository.findAll()).thenReturn(List.of(record));
        when(servicePointFactory.create(record)).thenReturn(servicePoint);

        assertThat(servicePointService.findAll(), is(List.of(servicePoint)));
    }

    @Test
    @DisplayName("findAll() returns empty list")
    void findAllReturnsEmptyList() {
        when(servicePointRepository.findAll()).thenReturn(Collections.emptyList());
        assertThat(servicePointService.findAll(), is(Collections.emptyList()));
        verifyNoInteractions(servicePointFactory);
    }

    @Test
    @DisplayName("findAllPublic() maps every record with the public factory method")
    void findAllPublic() {
        final var record = new ServicePointRecord();
        final var publicServicePoint = new PublicServicePoint();

        when(servicePointRepository.findAll()).thenReturn(List.of(record));
        when(servicePointFactory.createPublic(record)).thenReturn(publicServicePoint);

        assertThat(servicePointService.findAllPublic(), is(List.of(publicServicePoint)));
        verify(servicePointFactory, never()).create(any(ServicePointRecord.class));
    }

    @Test
    @DisplayName("findAllPublic() returns empty list")
    void findAllPublicReturnsEmptyList() {
        when(servicePointRepository.findAll()).thenReturn(Collections.emptyList());

        assertThat(servicePointService.findAllPublic(), is(Collections.emptyList()));
        verifyNoInteractions(servicePointFactory);
    }
}
