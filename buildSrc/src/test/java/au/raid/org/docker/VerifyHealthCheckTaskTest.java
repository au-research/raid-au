package au.raid.org.docker;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

class VerifyHealthCheckTaskTest {

    @Test
    void passesWhenStatusReachesTheConnectionAttempt() {
        String output = """
                Calculated JVM Memory Configuration: -Xmx108863K
                Exception in thread "main" java.net.ConnectException: Connection refused
                \tat Status.main(Status.java:12)
                """;
        assertNull(VerifyHealthCheckTask.failureReason(output));
    }

    @Test
    void failsWhenTheLauncherCannotStartJava() {
        String output = "ERROR: failed to launch: exec: \"java\": executable file not found in $PATH";
        assertEquals("the buildpack launcher could not start java", VerifyHealthCheckTask.failureReason(output));
    }

    @Test
    void failsWhenStatusClassIsMissing() {
        String output = """
                Error: Could not find or load main class Status
                Caused by: java.lang.ClassNotFoundException: Status
                """;
        assertEquals("Status.class is missing from /opt", VerifyHealthCheckTask.failureReason(output));
    }

    @Test
    void failsOnAnyOtherOutput() {
        assertEquals("Status did not reach the connection attempt", VerifyHealthCheckTask.failureReason(""));
    }

    @Test
    void commandRunsJavaThroughTheLauncherWithoutBuildpackLayerPaths() {
        assertEquals(List.of("/cnb/lifecycle/launcher", "--", "java", "-classpath", "/opt", "Status"),
                VerifyHealthCheckTask.HEALTH_CHECK_COMMAND);
        assertFalse(VerifyHealthCheckTask.HEALTH_CHECK_COMMAND.stream().anyMatch(part -> part.startsWith("/layers/")));
    }
}
