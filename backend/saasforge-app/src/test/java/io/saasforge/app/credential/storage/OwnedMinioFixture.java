package io.saasforge.app.credential.storage;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.SetBucketVersioningArgs;
import io.minio.messages.VersioningConfiguration;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import java.util.UUID;

/** Loopback-only MinIO owned by one test, with an independently bootstrapped bucket. */
final class OwnedMinioFixture implements AutoCloseable {
    private final String access = "fixture-" + UUID.randomUUID();
    private final String secret = UUID.randomUUID().toString() + UUID.randomUUID();
    private final String bucket;
    private final GenericContainer<?> server = new GenericContainer<>("minio/minio:RELEASE.2025-09-07T16-13-09Z")
            .withEnv("MINIO_ROOT_USER", access).withEnv("MINIO_ROOT_PASSWORD", secret)
            .withCommand("server", "/data").withExposedPorts(9000)
            .withStartupAttempts(3)
            .withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                    new PortBinding(Ports.Binding.bindIpAndPort("127.0.0.1", 0), new ExposedPort(9000))))
            .waitingFor(Wait.forHttp("/minio/health/ready").forPort(9000));

    OwnedMinioFixture() throws Exception {
        this(false);
    }

    OwnedMinioFixture(boolean versioned) throws Exception {
        try {
            server.start();
            bucket = createBucket(versioned);
        } catch (Exception failure) {
            server.close();
            throw failure;
        }
    }

    String createBucket(boolean versioned) throws Exception {
        String name = "owned-" + UUID.randomUUID();
        try (var bootstrap = MinioClient.builder().endpoint(endpoint()).region("us-east-1").credentials(access, secret).build()) {
            bootstrap.makeBucket(MakeBucketArgs.builder().bucket(name).build());
            if (versioned) {
                bootstrap.setBucketVersioning(SetBucketVersioningArgs.builder().bucket(name).config(
                        new VersioningConfiguration(VersioningConfiguration.Status.ENABLED, null, null, null)).build());
            }
        }
        return name;
    }

    String access() { return access; }
    String secret() { return secret; }
    String bucket() { return bucket; }
    String endpoint() { return "http://127.0.0.1:" + server.getMappedPort(9000); }

    @Override public void close() { server.close(); }
}
