package io.saasforge.testsupport;

import com.github.dockerjava.api.command.CreateContainerCmd;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.Ports;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URI;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LocalPostgresPortBindingTest {
    private static final ExposedPort POSTGRES_PORT = ExposedPort.tcp(5432);
    private static final URI LOCAL_DOCKER = URI.create("unix:///var/run/docker.sock");

    @Test
    void constructingTheModifierDoesNotDiscoverDocker() {
        assertThatCode(() -> new LocalPostgresPortBinding("Mac OS X", unexpectedEnvironmentLookup(),
                unexpectedEnvironmentLookup())).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @MethodSource("defaultBindings")
    void bindsDefaultPostgresPortsToIpv4WhileKeepingDockerPortAllocation(String hostIp, String hostPort) {
        var ports = new Ports(POSTGRES_PORT, new Ports.Binding(hostIp, hostPort));
        var hostConfig = HostConfig.newHostConfig().withPortBindings(ports);
        var command = command("postgres:16-alpine", hostConfig);

        assertThat(localModifier().modify(command)).isSameAs(command);

        assertBinding(hostConfig, POSTGRES_PORT, "127.0.0.1", null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"localhost", "127.0.0.1"})
    void acceptsBothLocalDockerHostAddresses(String hostAddress) {
        var hostConfig = defaultPostgresHostConfig();
        var command = command("postgres:16-alpine", hostConfig);
        var modifier = new LocalPostgresPortBinding("Mac OS X", () -> LOCAL_DOCKER, () -> hostAddress);

        modifier.modify(command);

        assertBinding(hostConfig, POSTGRES_PORT, "127.0.0.1", null);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "postgres:18-alpine", "docker.io/library/postgres:16-alpine",
            "mirror.example.test/platform/postgres:16-alpine"
    })
    void protectsPostgresImagesRegardlessOfRegistryPrefix(String image) {
        var hostConfig = defaultPostgresHostConfig();

        localModifier().modify(command(image, hostConfig));

        assertBinding(hostConfig, POSTGRES_PORT, "127.0.0.1", null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"testcontainers/ryuk:0.14.0", "docker.io/testcontainers/ryuk:0.14.0",
            "mirror.example.test/testcontainers/ryuk:0.14.0"})
    void bindsRyukToLoopbackWhileKeepingDockerPortAllocation(String image) {
        var ryukPort = ExposedPort.tcp(8080);
        var hostConfig = HostConfig.newHostConfig().withPortBindings(new Ports(ryukPort, Ports.Binding.empty()));

        localModifier().modify(command(image, hostConfig));

        assertBinding(hostConfig, ryukPort, "127.0.0.1", null);
    }

    @ParameterizedTest
    @MethodSource("explicitBindings")
    void preservesExplicitRyukBindingsWithoutDiscoveringDocker(String hostIp, String hostPort) {
        var ryukPort = ExposedPort.tcp(8080);
        var hostConfig = HostConfig.newHostConfig()
                .withPortBindings(new Ports(ryukPort, new Ports.Binding(hostIp, hostPort)));
        var modifier = new LocalPostgresPortBinding("Mac OS X", unexpectedEnvironmentLookup(),
                unexpectedEnvironmentLookup());

        modifier.modify(command("testcontainers/ryuk:0.14.0", hostConfig));

        assertBinding(hostConfig, ryukPort, hostIp, hostPort);
    }

    @ParameterizedTest
    @ValueSource(strings = {"redis:7-alpine", "postgresql:16", "team/postgres-tools:16", "postgres/redis:7"})
    void leavesOtherImagesUntouchedWithoutDiscoveringDocker(String image) {
        var hostConfig = defaultPostgresHostConfig();
        var modifier = new LocalPostgresPortBinding("Mac OS X", unexpectedEnvironmentLookup(),
                unexpectedEnvironmentLookup());

        modifier.modify(command(image, hostConfig));

        assertBinding(hostConfig, POSTGRES_PORT, null, null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Linux", "Windows 11"})
    void leavesOtherOperatingSystemsUntouchedWithoutDiscoveringDocker(String osName) {
        var hostConfig = defaultPostgresHostConfig();
        var modifier = new LocalPostgresPortBinding(osName, unexpectedEnvironmentLookup(),
                unexpectedEnvironmentLookup());

        modifier.modify(command("postgres:16-alpine", hostConfig));

        assertBinding(hostConfig, POSTGRES_PORT, null, null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"tcp://remote.example.test:2376", "tcp://127.0.0.1:2375", "ssh://remote.example.test"})
    void leavesNonUnixDaemonsUntouchedWithoutResolvingTheirPublishedHost(String dockerHost) {
        var hostConfig = defaultPostgresHostConfig();
        var modifier = new LocalPostgresPortBinding("Mac OS X", () -> URI.create(dockerHost),
                unexpectedEnvironmentLookup());

        modifier.modify(command("postgres:16-alpine", hostConfig));

        assertBinding(hostConfig, POSTGRES_PORT, null, null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"remote.example.test", "192.0.2.10", "::1"})
    void preservesPublishedHostOverridesEvenWhenDockerUsesAUnixSocket(String hostAddress) {
        var hostConfig = defaultPostgresHostConfig();
        var modifier = new LocalPostgresPortBinding("Mac OS X", () -> LOCAL_DOCKER, () -> hostAddress);

        modifier.modify(command("postgres:16-alpine", hostConfig));

        assertBinding(hostConfig, POSTGRES_PORT, null, null);
    }

    @ParameterizedTest
    @MethodSource("explicitBindings")
    void preservesExplicitAddressesAndFixedPortsWithoutDiscoveringDocker(String hostIp, String hostPort) {
        var ports = new Ports(POSTGRES_PORT, new Ports.Binding(hostIp, hostPort));
        var hostConfig = HostConfig.newHostConfig().withPortBindings(ports);
        var modifier = new LocalPostgresPortBinding("Mac OS X", unexpectedEnvironmentLookup(),
                unexpectedEnvironmentLookup());

        modifier.modify(command("postgres:16-alpine", hostConfig));

        assertBinding(hostConfig, POSTGRES_PORT, hostIp, hostPort);
    }

    @Test
    void preservesOtherPortMappingsWhenChangingThePostgresBinding() {
        var otherPort = ExposedPort.tcp(6379);
        var ports = new Ports(POSTGRES_PORT, Ports.Binding.empty());
        ports.bind(otherPort, Ports.Binding.bindIpAndPort("192.0.2.20", 16379));
        var hostConfig = HostConfig.newHostConfig().withPortBindings(ports);

        localModifier().modify(command("postgres:16-alpine", hostConfig));

        assertThat(hostConfig.getPortBindings().getBindings()).hasSize(2);
        assertBinding(hostConfig, POSTGRES_PORT, "127.0.0.1", null);
        assertBinding(hostConfig, otherPort, "192.0.2.20", "16379");
    }

    @Test
    void leavesNonPostgresPortsUntouchedWithoutDiscoveringDocker() {
        var otherPort = ExposedPort.tcp(15432);
        var hostConfig = HostConfig.newHostConfig().withPortBindings(new Ports(otherPort, Ports.Binding.empty()));
        var modifier = new LocalPostgresPortBinding("Mac OS X", unexpectedEnvironmentLookup(),
                unexpectedEnvironmentLookup());

        modifier.modify(command("postgres:16-alpine", hostConfig));

        assertThat(hostConfig.getPortBindings().getBindings()).hasSize(1);
        assertBinding(hostConfig, otherPort, null, null);
    }

    @Test
    void doesNotTreatUdpPort5432AsThePostgresTcpEndpoint() {
        var udpPort = ExposedPort.udp(5432);
        var hostConfig = HostConfig.newHostConfig().withPortBindings(new Ports(udpPort, Ports.Binding.empty()));
        var modifier = new LocalPostgresPortBinding("Mac OS X", unexpectedEnvironmentLookup(),
                unexpectedEnvironmentLookup());

        modifier.modify(command("postgres:16-alpine", hostConfig));

        assertBinding(hostConfig, udpPort, null, null);
    }

    @ParameterizedTest
    @MethodSource("missingPortConfigurations")
    void leavesMissingPortConfigurationUntouchedWithoutDiscoveringDocker(HostConfig hostConfig) {
        var command = command("postgres:16-alpine", hostConfig);
        var modifier = new LocalPostgresPortBinding("Mac OS X", unexpectedEnvironmentLookup(),
                unexpectedEnvironmentLookup());

        assertThat(modifier.modify(command)).isSameAs(command);

        if (hostConfig != null && hostConfig.getPortBindings() != null) {
            assertThat(hostConfig.getPortBindings().getBindings()).isEmpty();
        }
    }

    private static Stream<Arguments> defaultBindings() {
        return Stream.of(Arguments.of(null, null), Arguments.of("", ""), Arguments.of(null, "0"));
    }

    private static Stream<Arguments> explicitBindings() {
        return Stream.of(
                Arguments.of(null, "58421"),
                Arguments.of("127.0.0.1", null),
                Arguments.of("0.0.0.0", null),
                Arguments.of("::", null),
                Arguments.of("192.0.2.10", "0"),
                Arguments.of(null, "55432-55442")
        );
    }

    private static Stream<Arguments> missingPortConfigurations() {
        return Stream.of(
                Arguments.of((HostConfig) null),
                Arguments.of(HostConfig.newHostConfig()),
                Arguments.of(HostConfig.newHostConfig().withPortBindings(new Ports()))
        );
    }

    private static LocalPostgresPortBinding localModifier() {
        return new LocalPostgresPortBinding("Mac OS X", () -> LOCAL_DOCKER, () -> "localhost");
    }

    private static HostConfig defaultPostgresHostConfig() {
        return HostConfig.newHostConfig().withPortBindings(new Ports(POSTGRES_PORT, Ports.Binding.empty()));
    }

    private static CreateContainerCmd command(String image, HostConfig hostConfig) {
        var command = mock(CreateContainerCmd.class);
        when(command.getImage()).thenReturn(image);
        when(command.getHostConfig()).thenReturn(hostConfig);
        return command;
    }

    private static void assertBinding(HostConfig hostConfig, ExposedPort port, String hostIp, String hostPort) {
        var bindings = hostConfig.getPortBindings().getBindings().get(port);
        assertThat(bindings).hasSize(1);
        assertThat(bindings[0].getHostIp()).isEqualTo(hostIp);
        assertThat(bindings[0].getHostPortSpec()).isEqualTo(hostPort);
    }

    private static <T> Supplier<T> unexpectedEnvironmentLookup() {
        return () -> {
            throw new AssertionError("Docker discovery is outside this operation's scope");
        };
    }
}
