package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManagedFunctionControlPlaneProfileTest {

    @Test
    void acceptsOnlyAllowlistedPlatformAccountRegionFunctionAndQualifier() {
        ManagedFunctionControlPlaneProfile profile = profile();

        assertThat(profile.matches(target("cn-hongkong", "sandbox", "LATEST"))).isTrue();
        assertThat(profile.allowsAccount("123456789")).isTrue();
        assertThat(profile.matches(target("cn-shanghai", "sandbox", "LATEST"))).isFalse();
        assertThat(profile.matches(target("cn-hongkong", "other", "LATEST"))).isFalse();
        assertThat(profile.matches(target("cn-hongkong", "sandbox", "staging"))).isFalse();
        assertThat(profile.allowsAccount("987654321")).isFalse();
    }

    @Test
    void enforcesLeaseIdlePauseLimitsAndDoesNotContainResolvedSecrets() {
        ManagedFunctionControlPlaneProfile profile = profile();

        profile.validateLease(Duration.ofHours(20), Duration.ofMinutes(20));
        assertThatThrownBy(() -> profile.validateLease(Duration.ofHours(25), Duration.ofMinutes(20)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> profile.validateLease(Duration.ofHours(20), Duration.ofHours(2)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> profile.validatePause(Duration.ofHours(3)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(profile.toString()).contains("secret://managed-function/aliyun-primary")
                .doesNotContain("resolved-access-key")
                .doesNotContain("resolved-secret");
    }

    @Test
    void resolverNeverReturnsAProfileThatDoesNotMatchTheTarget() {
        ConfiguredManagedFunctionControlPlaneProfileResolver resolver =
                new ConfiguredManagedFunctionControlPlaneProfileResolver(List.of(profile()));

        assertThat(resolver.require(target("cn-hongkong", "sandbox", "LATEST"))).isEqualTo(profile());
        assertThatThrownBy(() -> resolver.require(target("cn-shanghai", "sandbox", "LATEST")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not allow");
    }

    @Test
    void sdkFactoryRejectsWrongFunctionBeforeAnyMaterialIsResolved() {
        var factory = new io.saasforge.managedfunction.adapter.session.aliyun.ResolvedAliyunFcSessionApiFactory(
                reference -> { throw new AssertionError("SDK opened credentials for an unapproved function"); });

        assertThatThrownBy(() -> factory.open(profile(), target("cn-hongkong", "other", "LATEST")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("does not allow");
    }

    private static ManagedFunctionControlPlaneProfile profile() {
        return new ManagedFunctionControlPlaneProfile(
                "aliyun-primary", ManagedFunctionPlatform.ALIYUN_FC,
                Set.of("123456789"), Set.of("cn-hongkong"), Set.of("sandbox"), Set.of("LATEST"),
                "secret://managed-function/aliyun-primary", Duration.ofHours(24), Duration.ofHours(1),
                Duration.ofHours(2), true, true, false, true);
    }

    private static ManagedFunctionTargetSnapshot target(String region, String function, String qualifier) {
        return new ManagedFunctionTargetSnapshot(
                "target", ManagedFunctionPlatform.ALIYUN_FC, ManagedFunctionTransport.DIRECT_HTTP,
                InvocationMode.SYNC, 100, true, "aliyun-primary", region, function, qualifier,
                URI.create("https://function.example.test/invoke"),
                ManagedFunctionSessionRouting.header("X-Fc-Session-Id"), Duration.ofSeconds(30), "v1");
    }
}
