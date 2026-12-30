package au.raid.org.docker;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.TaskAction;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs the ECS container health check command inside a built image, so a build fails when the
 * check could not run in production.
 *
 * <p>The command must match the one in the CDK task definitions (raido-v2-aws-private,
 * status-health-check.ts). It points Status at a closed port: reaching a ConnectException proves
 * the launcher found java and java loaded Status, whatever the buildpack calls its JRE layer.
 */
public abstract class VerifyHealthCheckTask extends DefaultTask {

    /** The health check command, without the URL. */
    public static final List<String> HEALTH_CHECK_COMMAND =
            List.of("/cnb/lifecycle/launcher", "--", "java", "-classpath", "/opt", "Status");

    static final String CLOSED_PORT_URL = "http://127.0.0.1:1/";

    @Input
    public abstract Property<String> getImage();

    @TaskAction
    public void verify() throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("docker", "run", "--rm", "--entrypoint", HEALTH_CHECK_COMMAND.get(0), getImage().get()));
        command.addAll(HEALTH_CHECK_COMMAND.subList(1, HEALTH_CHECK_COMMAND.size()));
        command.add(CLOSED_PORT_URL);

        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        process.waitFor();

        String failure = failureReason(output);
        if (failure != null) {
            throw new GradleException("The ECS container health check cannot run in " + getImage().get()
                    + ": " + failure + "\n" + output);
        }
        getLogger().lifecycle("Health check command runs in {}", getImage().get());
    }

    /**
     * Returns why the health check could not run, or null when it ran Status as far as the
     * connection attempt.
     */
    static String failureReason(String output) {
        if (output.contains("java.net.ConnectException")) {
            return null;
        }
        if (output.contains("failed to launch")) {
            return "the buildpack launcher could not start java";
        }
        if (output.contains("Could not find or load main class Status")
                || output.contains("ClassNotFoundException: Status")) {
            return "Status.class is missing from /opt";
        }
        return "Status did not reach the connection attempt";
    }
}
