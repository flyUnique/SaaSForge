package io.saasforge.managedfunction.autoconfigure;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManagedFunctionPropertiesTest {

    @Test
    void usesDbRouteBootstrapDefaults() {
        ManagedFunctionProperties properties = new ManagedFunctionProperties();

        assertThat(properties.isBootstrapFromConfig()).isTrue();
    }

    @Test
    void allowsHttpsDirectHttpWithoutInsecureFlag() {
        ManagedFunctionProperties properties = propertiesWithEndpoint("https://function.example.test/invoke");
        properties.setHostResolver(host -> new InetAddress[]{
                InetAddress.getByAddress(host, new byte[]{8, 8, 8, 8})
        });

        assertThatCode(properties::validate).doesNotThrowAnyException();
    }

    @Test
    void rejectsHttpWhenInsecureFlagDisabled() {
        ManagedFunctionProperties properties = propertiesWithEndpoint("http://10.0.0.8/invoke");
        properties.setHostResolver(host -> new InetAddress[]{
                InetAddress.getByAddress(host, new byte[]{10, 0, 0, 8})
        });

        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("insecure HTTP is disabled");
    }

    @Test
    void allowsPrivateHttpWhenInsecureFlagEnabled() {
        ManagedFunctionProperties properties = propertiesWithEndpoint("http://10.0.0.8/invoke");
        properties.setAllowInsecureHttp(true);
        properties.setHostResolver(host -> new InetAddress[]{
                InetAddress.getByAddress(host, new byte[]{10, 0, 0, 8})
        });

        assertThatCode(properties::validate).doesNotThrowAnyException();
    }

    @Test
    void rejectsPublicHttpEvenWhenTrustedInProduction() throws Exception {
        ManagedFunctionProperties properties = propertiesWithEndpoint("http://public.example.test/invoke");
        properties.setAllowInsecureHttp(true);
        properties.setTrustedInternalHosts(Set.of("public.example.test"));
        properties.setHostResolver(host -> new InetAddress[]{
                InetAddress.getByAddress(host, new byte[]{8, 8, 8, 8})
        });
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        properties.setEnvironment(environment);

        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("production");
    }

    @Test
    void convertsOnlyCredentialReferencesIntoControlPlaneProfiles() {
        ManagedFunctionProperties properties = new ManagedFunctionProperties();
        ManagedFunctionProperties.ControlPlaneProperties profile =
                new ManagedFunctionProperties.ControlPlaneProperties();
        profile.setPlatform(ManagedFunctionPlatform.ALIYUN_FC);
        profile.setAllowedAccountIds(Set.of("123456789"));
        profile.setAllowedRegions(Set.of("cn-hongkong"));
        profile.setAllowedFunctionNames(Set.of("sandbox"));
        profile.setAllowedQualifiers(Set.of("LATEST"));
        profile.setCredentialRef("secret://managed-function/aliyun-primary");
        properties.setControlPlanes(Map.of("aliyun-primary", profile));

        assertThat(properties.controlPlaneProfiles()).singleElement().satisfies(actual -> {
            assertThat(actual.code()).isEqualTo("aliyun-primary");
            assertThat(actual.credentialReference()).isEqualTo("secret://managed-function/aliyun-primary");
            assertThat(actual.maximumSessionTtl()).isEqualTo(Duration.ofHours(24));
        });
    }

    private static ManagedFunctionProperties propertiesWithEndpoint(String endpoint) {
        ManagedFunctionProperties properties = new ManagedFunctionProperties();
        ManagedFunctionProperties.LogicalFunctionProperties logical =
                new ManagedFunctionProperties.LogicalFunctionProperties();
        logical.setRouteConfigVersion("v1");
        ManagedFunctionProperties.TargetProperties target = new ManagedFunctionProperties.TargetProperties();
        target.setCode("http-default");
        target.setPlatform("GENERIC");
        target.setTransport("DIRECT_HTTP");
        target.setSessionRoutingType("NONE");
        target.setInvocationMode("SYNC");
        target.setWeight(1);
        target.setEnabled(true);
        target.setEndpoint(endpoint);
        target.setTimeout(Duration.ofSeconds(30));
        logical.setTargets(List.of(target));
        properties.setLogicalFunctions(Map.of("demo.echo", logical));
        return properties;
    }
}
