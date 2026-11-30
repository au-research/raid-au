package au.org.raid.inttest;

import au.org.raid.idl.raidv2.model.Contributor;
import au.org.raid.idl.raidv2.model.RaidDto;
import au.org.raid.idl.raidv2.model.RaidPatchRequest;
import au.org.raid.idl.raidv2.model.ValidationFailure;
import au.org.raid.inttest.service.Handle;
import au.org.raid.inttest.service.RaidApiValidationException;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static au.org.raid.fixtures.TestConstants.REAL_TEST_ORCID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * PATCH with If-Match, so a client that read an older version can't overwrite a newer one.
 */
public class ConditionalPatchIntegrationTest extends AbstractIntegrationTest {
    private Handle handle;
    private RaidDto minted;

    @BeforeEach
    void mint() {
        minted = raidApi.mintRaid(createRequest).getBody();
        assertThat(minted).isNotNull();
        handle = new Handle(minted.getIdentifier().getId());
    }

    @Test
    @DisplayName("Reading a RAiD returns its version as a strong ETag")
    void readReturnsETag() {
        final var response = raidApi.findRaidByName(handle.getPrefix(), handle.getSuffix());

        assertThat(response.getHeaders().getETag())
                .isEqualTo("\"%d\"".formatted(response.getBody().getIdentifier().getVersion()));
    }

    @Test
    @DisplayName("PATCH with the current ETag saves the next version")
    void patchAtCurrentVersion() {
        final var read = raidApi.findRaidByName(handle.getPrefix(), handle.getSuffix());
        final var version = read.getBody().getIdentifier().getVersion();

        final var patched = raidApi.patchRaid(handle.getPrefix(), handle.getSuffix(),
                withFirstContributorId(read.getBody(), REAL_TEST_ORCID), read.getHeaders().getETag()).getBody();

        assertThat(patched.getIdentifier().getVersion()).isEqualTo(version + 1);
        assertThat(patched.getContributor().get(0).getId()).isEqualTo(REAL_TEST_ORCID);
    }

    @Test
    @DisplayName("PATCH with an older ETag returns 412 and changes nothing")
    void stalePatch() {
        final var read = raidApi.findRaidByName(handle.getPrefix(), handle.getSuffix());
        final var staleETag = read.getHeaders().getETag();
        final var originalId = read.getBody().getContributor().get(0).getId();

        // Someone else saves first
        final var saved = raidApi.patchRaid(handle.getPrefix(), handle.getSuffix(),
                withFirstContributorId(read.getBody(), REAL_TEST_ORCID), staleETag).getBody();

        // The first client sends a change made from the version it read
        final var exception = catchThrowableOfType(() -> raidApi.patchRaid(handle.getPrefix(), handle.getSuffix(),
                withFirstContributorId(read.getBody(), originalId), staleETag), FeignException.class);

        assertThat(exception.status()).isEqualTo(412);

        final var current = raidApi.findRaidByName(handle.getPrefix(), handle.getSuffix()).getBody();
        assertThat(current.getIdentifier().getVersion()).isEqualTo(saved.getIdentifier().getVersion());
        assertThat(current.getContributor().get(0).getId()).isEqualTo(REAL_TEST_ORCID);
    }

    @Test
    @DisplayName("PATCH without If-Match patches the latest version, as before")
    void patchWithoutIfMatch() {
        final var read = raidApi.findRaidByName(handle.getPrefix(), handle.getSuffix()).getBody();
        raidApi.patchRaid(handle.getPrefix(), handle.getSuffix(), withFirstContributorId(read, REAL_TEST_ORCID), null);

        // Made from the version read before the save above, and still accepted
        final var patched = raidApi.patchRaid(handle.getPrefix(), handle.getSuffix(),
                withFirstContributorId(read, read.getContributor().get(0).getId()), null).getBody();

        assertThat(patched.getIdentifier().getVersion()).isEqualTo(read.getIdentifier().getVersion() + 2);
    }

    @Test
    @DisplayName("Of two PATCHes from the same version at the same time, one is saved and the other gets 412")
    void concurrentPatches() throws Exception {
        final var read = raidApi.findRaidByName(handle.getPrefix(), handle.getSuffix());
        final var eTag = read.getHeaders().getETag();
        final var version = read.getBody().getIdentifier().getVersion();
        final var request = withFirstContributorId(read.getBody(), REAL_TEST_ORCID);

        final var start = new CountDownLatch(1);
        final ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            final var results = new ArrayList<Future<Integer>>();
            for (int i = 0; i < 2; i++) {
                results.add(executor.submit(() -> {
                    start.await();
                    try {
                        return raidApi.patchRaid(handle.getPrefix(), handle.getSuffix(), request, eTag)
                                .getStatusCode().value();
                    } catch (final FeignException e) {
                        return e.status();
                    }
                }));
            }
            start.countDown();

            final var statuses = new ArrayList<Integer>();
            for (final var result : results) {
                statuses.add(result.get(60, TimeUnit.SECONDS));
            }

            assertThat(statuses).containsExactlyInAnyOrder(200, 412);
        } finally {
            executor.shutdownNow();
        }

        final var current = raidApi.findRaidByName(handle.getPrefix(), handle.getSuffix()).getBody();
        assertThat(current.getIdentifier().getVersion()).isEqualTo(version + 1);
    }

    @Test
    @DisplayName("PATCH naming the same contributor twice returns 400, as PUT does")
    void duplicateContributor() {
        final var read = raidApi.findRaidByName(handle.getPrefix(), handle.getSuffix()).getBody();
        final var contributors = new ArrayList<>(read.getContributor());
        final var duplicate = copy(contributors.get(0)).leader(false).contact(false);
        contributors.add(duplicate);

        final var exception = catchThrowableOfType(() -> raidApi.patchRaid(handle.getPrefix(), handle.getSuffix(),
                new RaidPatchRequest().contributor(contributors), null), RaidApiValidationException.class);

        assertThat(exception.getFailures())
                .extracting(ValidationFailure::getErrorType)
                .contains("duplicateValue");

        final var current = raidApi.findRaidByName(handle.getPrefix(), handle.getSuffix()).getBody();
        assertThat(current.getIdentifier().getVersion()).isEqualTo(read.getIdentifier().getVersion());
    }

    private RaidPatchRequest withFirstContributorId(final RaidDto raid, final String id) {
        final List<Contributor> contributors = raid.getContributor().stream().map(this::copy).toList();
        contributors.get(0).setId(id);
        return new RaidPatchRequest().contributor(contributors);
    }

    private Contributor copy(final Contributor contributor) {
        final ObjectMapper mapper = objectMapper;
        return mapper.convertValue(contributor, Contributor.class);
    }
}
