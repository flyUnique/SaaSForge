package io.saasforge.testsupport;

import com.github.dockerjava.api.command.CreateContainerCmd;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.Ports;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.core.CreateContainerCmdModifier;
import org.testcontainers.utility.DockerImageName;

import java.net.URI;
import java.util.function.Supplier;

/** Keeps local macOS PostgreSQL and Ryuk traffic on the interface used to allocate their random ports. */
public final class LocalPostgresPortBinding implements CreateContainerCmdModifier {
    private static final ExposedPort POSTGRES_PORT = new ExposedPort(5432);
    private static final ExposedPort RYUK_PORT = new ExposedPort(8080);

    private final String osName;
    private final Supplier<URI> dockerHost;
    private final Supplier<String> hostAddress;

    public LocalPostgresPortBinding() {
        this(System.getProperty("os.name", ""),
                () -> DockerClientFactory.instance().getTransportConfig().getDockerHost(),
                () -> DockerClientFactory.instance().dockerHostIpAddress());
    }

    LocalPostgresPortBinding(String osName, Supplier<URI> dockerHost, Supplier<String> hostAddress) {
        this.osName = osName;
        this.dockerHost = dockerHost;
        this.hostAddress = hostAddress;
    }

    @Override
    public CreateContainerCmd modify(CreateContainerCmd command) {
        if (!osName.startsWith("Mac") || command.getHostConfig() == null
                || command.getHostConfig().getPortBindings() == null) {
            return command;
        }
        ExposedPort endpoint = supportedEndpoint(command.getImage());
        if (endpoint == null) {
            return command;
        }
        var ports = command.getHostConfig().getPortBindings();
        var bindings = ports.getBindings().get(endpoint);
        if (bindings == null || !hasDefaultRandomBinding(bindings)) {
            return command;
        }
        if (!"unix".equals(dockerHost.get().getScheme())) {
            return command;
        }
        String host = hostAddress.get();
        if (!"localhost".equals(host) && !"127.0.0.1".equals(host)) {
            return command;
        }
        var adjusted = bindings.clone();
        for (int index = 0; index < adjusted.length; index++) {
            if (isDefaultRandomBinding(adjusted[index])) {
                // Docker Desktop can overlap a wildcard random listener with an existing IPv4 loopback listener.
                adjusted[index] = Ports.Binding.bindIp("127.0.0.1");
            }
        }
        ports.getBindings().put(endpoint, adjusted);
        return command;
    }

    private static ExposedPort supportedEndpoint(String image) {
        if (image == null) {
            return null;
        }
        String name = DockerImageName.parse(image).getUnversionedPart();
        if ("postgres".equals(name) || name.endsWith("/postgres")) {
            return POSTGRES_PORT;
        }
        if ("testcontainers/ryuk".equals(name) || name.endsWith("/testcontainers/ryuk")) {
            return RYUK_PORT;
        }
        return null;
    }

    private static boolean hasDefaultRandomBinding(Ports.Binding[] bindings) {
        for (var binding : bindings) {
            if (isDefaultRandomBinding(binding)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isDefaultRandomBinding(Ports.Binding binding) {
        if (binding == null) {
            return false;
        }
        String ip = binding.getHostIp();
        String port = binding.getHostPortSpec();
        return (ip == null || ip.isEmpty()) && (port == null || port.isEmpty() || "0".equals(port));
    }
}
