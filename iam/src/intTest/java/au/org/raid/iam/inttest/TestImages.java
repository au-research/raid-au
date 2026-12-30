package au.org.raid.iam.inttest;

import org.testcontainers.utility.DockerImageName;

/**
 * Container images for the integration tests. Postgres comes from the AWS mirror of Docker's official
 * images, because CI pulls anonymously from shared AWS addresses and Docker Hub rate-limits those pulls.
 */
public final class TestImages {

    public static final DockerImageName POSTGRES =
            DockerImageName.parse("public.ecr.aws/docker/library/postgres:16-alpine").asCompatibleSubstituteFor("postgres");

    private TestImages() {
    }
}
