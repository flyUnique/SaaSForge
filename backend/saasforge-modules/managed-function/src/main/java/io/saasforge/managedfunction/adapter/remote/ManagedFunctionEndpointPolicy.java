package io.saasforge.managedfunction.adapter.remote;

import io.saasforge.common.http.PublicNetworkAddress;
import io.saasforge.managedfunction.port.ManagedFunctionEndpointValidator;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** Validates direct HTTP targets before they are allowed into the route configuration. */
public final class ManagedFunctionEndpointPolicy implements ManagedFunctionEndpointValidator {

    private final boolean allowInsecureHttp;
    private final Set<String> trustedInternalHosts;
    private final boolean production;
    private final HostResolver hostResolver;

    public ManagedFunctionEndpointPolicy(
            boolean allowInsecureHttp,
            Set<String> trustedInternalHosts,
            boolean production,
            HostResolver hostResolver
    ) {
        this.allowInsecureHttp = allowInsecureHttp;
        this.trustedInternalHosts = Objects.requireNonNull(trustedInternalHosts, "trustedInternalHosts must not be null")
                .stream()
                .map(ManagedFunctionEndpointPolicy::normalizeHost)
                .collect(Collectors.toUnmodifiableSet());
        this.production = production;
        this.hostResolver = Objects.requireNonNull(hostResolver, "hostResolver must not be null");
    }

    @Override
    public void validate(URI endpoint) {
        Objects.requireNonNull(endpoint, "endpoint must not be null");
        String scheme = endpoint.getScheme();
        boolean https = "https".equalsIgnoreCase(scheme);
        boolean http = "http".equalsIgnoreCase(scheme);
        if (!https && !http) {
            throw new IllegalArgumentException("managed function direct endpoint must use http or https");
        }
        String host = normalizeHost(endpoint.getHost());
        InetAddress[] addresses = resolve(host);
        boolean trusted = trustedInternalHosts.contains(host);
        if (https) {
            boolean publicAddresses = Arrays.stream(addresses).allMatch(PublicNetworkAddress::isPublicAddress);
            if (!publicAddresses && !trusted) {
                throw new IllegalArgumentException(
                        "managed function private HTTPS endpoint host must be explicitly trusted");
            }
            return;
        }
        if (!allowInsecureHttp) {
            throw new IllegalArgumentException("managed function insecure HTTP is disabled");
        }
        boolean privateAddresses = Arrays.stream(addresses).allMatch(ManagedFunctionEndpointPolicy::isPrivateHttpAddress);
        if (production && !privateAddresses) {
            throw new IllegalArgumentException("managed function production HTTP endpoint must resolve only to private addresses");
        }
        if (!trusted && !privateAddresses) {
            throw new IllegalArgumentException("managed function HTTP endpoint must resolve only to private or trusted addresses");
        }
    }

    private InetAddress[] resolve(String host) {
        try {
            InetAddress[] addresses = hostResolver.resolve(host);
            if (addresses == null || addresses.length == 0) {
                throw new IllegalArgumentException("managed function endpoint DNS resolution returned no addresses");
            }
            return addresses;
        } catch (UnknownHostException exception) {
            throw new IllegalArgumentException("managed function endpoint DNS resolution failed", exception);
        }
    }

    // Plain HTTP eligibility is an affirmative rule. Reserved ranges rejected by the public classifier add no eligibility.
    private static boolean isPrivateHttpAddress(InetAddress address) {
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int first = bytes[0] & 0xff;
            int second = bytes[1] & 0xff;
            return first == 0 || (first == 100 && second >= 64 && second <= 127);
        }
        return bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc;
    }

    private static String normalizeHost(String host) {
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("managed function endpoint host is required");
        }
        return host.toLowerCase(Locale.ROOT);
    }

    @FunctionalInterface
    public interface HostResolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }
}
