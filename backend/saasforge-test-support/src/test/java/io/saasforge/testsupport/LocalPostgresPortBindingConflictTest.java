package io.saasforge.testsupport;

import com.github.dockerjava.api.exception.DockerException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.containers.ContainerLaunchException;

import static org.assertj.core.api.Assertions.assertThat;

class LocalPostgresPortBindingConflictTest {
    @ParameterizedTest
    @ValueSource(strings = {
            "Bind for 127.0.0.1:58421 failed: port is already allocated",
            "Bind for 127.0.0.1:58421 failed: port already allocated",
            "Ports are not available: listen tcp 127.0.0.1:58421: bind: address already in use"
    })
    void acceptsDockerRejectionOfTheExactLoopbackPort(String diagnostic) {
        var failure = new ContainerLaunchException("Container startup failed",
                new IllegalStateException("Retries exhausted", new DockerException(diagnostic, 500)));

        assertThat(LocalPostgresPortBindingIntegrationTest.isLoopbackPortConflict(failure, 58421)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Bind for 127.0.0.1:58422 failed: port is already allocated",
            "Bind for 127.0.0.1:584210 failed: port is already allocated",
            "Bind for 127.0.0.1:58421extra failed: port is already allocated",
            "Bind for 192.0.2.10:58421 failed: port is already allocated",
            "Bind for 1127.0.0.1:58421 failed: port is already allocated"
    })
    void rejectsOtherEndpointsAndUnrelatedDockerFailures(String diagnostic) {
        var failure = new ContainerLaunchException("Container startup failed", new DockerException(diagnostic, 500));

        assertThat(LocalPostgresPortBindingIntegrationTest.isLoopbackPortConflict(failure, 58421)).isFalse();
    }

    @Test
    void doesNotAcceptAnOrdinaryStartupTimeout() {
        var failure = new ContainerLaunchException("Container startup failed",
                new IllegalStateException("Timed out while waiting for 127.0.0.1:58421"));

        assertThat(LocalPostgresPortBindingIntegrationTest.isLoopbackPortConflict(failure, 58421)).isFalse();
    }

    @Test
    void doesNotAcceptMatchingTextFromANonDockerCause() {
        var failure = new ContainerLaunchException("Container startup failed",
                new IllegalStateException("Bind for 127.0.0.1:58421 failed: port is already allocated"));

        assertThat(LocalPostgresPortBindingIntegrationTest.isLoopbackPortConflict(failure, 58421)).isFalse();
    }

    @Test
    void doesNotCombineWrapperTextWithAnUnrelatedDockerCause() {
        var failure = new ContainerLaunchException("Bind for 127.0.0.1:58421 failed: port is already allocated",
                new DockerException("Image pull failed", 500));

        assertThat(LocalPostgresPortBindingIntegrationTest.isLoopbackPortConflict(failure, 58421)).isFalse();
    }
}
