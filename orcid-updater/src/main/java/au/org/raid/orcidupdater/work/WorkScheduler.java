package au.org.raid.orcidupdater.work;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Runs the worker on every instance. Turned off in tests that call {@link WorkProcessor} themselves. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "orcid-updater.work", name = "enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class WorkScheduler {
    private final WorkProcessor workProcessor;

    @Scheduled(fixedDelayString = "${orcid-updater.work.poll-interval:5s}")
    public void poll() {
        workProcessor.poll();
    }
}
