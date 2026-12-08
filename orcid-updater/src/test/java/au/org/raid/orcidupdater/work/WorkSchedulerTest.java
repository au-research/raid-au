package au.org.raid.orcidupdater.work;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@DisplayName("WorkScheduler")
class WorkSchedulerTest {
    private final WorkProcessor processor = mock(WorkProcessor.class);
    private final WorkScheduler scheduler = new WorkScheduler(processor);

    @Test
    @DisplayName("Each scheduled run is one poll of the processor, which drains and survives failures itself")
    void polls() {
        scheduler.poll();

        verify(processor).poll();
    }
}
