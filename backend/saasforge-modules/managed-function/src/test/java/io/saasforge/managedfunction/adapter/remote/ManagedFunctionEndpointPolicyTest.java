package io.saasforge.managedfunction.adapter.remote;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.URI;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManagedFunctionEndpointPolicyTest {

    @Test
    void rejectsUntrustedHttpsEndpointThatResolvesToCloudMetadataNetwork() throws Exception {
        ManagedFunctionEndpointPolicy.HostResolver resolver = host -> new InetAddress[]{
                InetAddress.getByAddress(host, new byte[]{(byte) 169, (byte) 254, (byte) 169, (byte) 254})
        };

        assertThatThrownBy(() -> new ManagedFunctionEndpointPolicy(false, java.util.Set.of(), true, resolver)
                .validate(URI.create("https://metadata.example.test/latest/meta-data")))
                .hasMessageContaining("private");
    }

    @Test
    void sharedNonPublicRangesDoNotBecomeEligibleForPrivateHttp() {
        ManagedFunctionEndpointPolicy.HostResolver resolver = host ->
                new InetAddress[]{InetAddress.getByName("2001:db8::1")};
        var policy = new ManagedFunctionEndpointPolicy(true, java.util.Set.of(), true, resolver);

        assertThatThrownBy(() -> policy.validate(URI.create("https://documentation.example.test")))
                .hasMessageContaining("private");
        assertThatThrownBy(() -> policy.validate(URI.create("http://documentation.example.test")))
                .hasMessageContaining("production");
    }

    @Test
    void rejectsUntrustedPublicHttpAndProductionTrustedPublicHttp() throws Exception {
        ManagedFunctionEndpointPolicy.HostResolver resolver = host -> new InetAddress[]{
                InetAddress.getByAddress(host, new byte[]{8, 8, 8, 8})
        };

        assertThatThrownBy(() -> new ManagedFunctionEndpointPolicy(true, java.util.Set.of(), false, resolver)
                .validate(URI.create("http://public.example.test")))
                .hasMessageContaining("private or trusted");
        assertThatThrownBy(() -> new ManagedFunctionEndpointPolicy(true, java.util.Set.of("public.example.test"), true, resolver)
                .validate(URI.create("http://public.example.test")))
                .hasMessageContaining("production");
    }

    @Test
    void allowsHttpsAndExplicitlyEnabledPrivateHttp() throws Exception {
        ManagedFunctionEndpointPolicy.HostResolver resolver = host -> "public.example.test".equals(host)
                ? new InetAddress[]{InetAddress.getByAddress(host, new byte[]{8, 8, 8, 8})}
                : new InetAddress[]{InetAddress.getByAddress(host, new byte[]{10, 1, 2, 3})};
        ManagedFunctionEndpointPolicy policy = new ManagedFunctionEndpointPolicy(true, java.util.Set.of(), false, resolver);

        policy.validate(URI.create("https://public.example.test"));
        policy.validate(URI.create("http://private.example.test"));
    }

    @Test
    void allowsPrivateHttpsOnlyForExplicitlyTrustedHost() throws Exception {
        ManagedFunctionEndpointPolicy.HostResolver resolver = host -> new InetAddress[]{
                InetAddress.getByAddress(host, new byte[]{10, 1, 2, 3})
        };

        new ManagedFunctionEndpointPolicy(false, java.util.Set.of("internal.example.test"), true, resolver)
                .validate(URI.create("https://internal.example.test/invoke"));
    }
}
