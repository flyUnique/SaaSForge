package io.saasforge.app.im;

import io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.app.credential.upgrade.EnvironmentImSecretResolver;
import io.saasforge.app.im.channel.SignedImBindingProofVerifier;
import io.saasforge.app.im.channel.ImSignedProtocol;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImException;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImPolicyAndBindingProofTest {
    private final Instant now = Instant.parse("2026-09-08T09:00:00Z");
    private final ImChannel channel = new ImChannel(501L, 101L, 201L, "opaque-channel", ImChannelType.SIGNED_HTTP,
            ImChannelStatus.ACTIVE, 601L, "main", "https://receiver.example/im", true,
            301L, 301L, now, now, 0L);
    private final byte[] key = new byte[32];
    private final EnvironmentImSecretResolver secrets = new EnvironmentImSecretResolver(List.of(
            new EnvironmentImSecretResolver.Grant("im-key", 201L, 101L, channel.destination(), "IM_TEST_KEY")),
            name -> Base64.getEncoder().encodeToString(key));

    @Test
    void policyUsesCurrentAuthorityForBusinessTenantExecutionAndManagement() {
        var original = ImIdentityAdapterTest.context(101L, 201L, 301L, 401L);
        var current = new java.util.concurrent.atomic.AtomicReference<>(original);
        AgentCurrentSecurityContextResolver resolver = snapshot -> current.get();
        var policy = new ImApplicationPolicy(
                new ImScope(101L, 201L)::equals,
                () -> true,
                resolver,
                new AgentRunIdentitySnapshotFactory());
        policy.requireSend(original);
        current.set(ImIdentityAdapterTest.contextWithoutImScope(101L, 201L, 301L, 401L));
        assertThatThrownBy(() -> policy.requireSend(original))
                .isInstanceOf(ImException.class)
                .hasMessage("IM_PERMISSION_DENIED");
        assertThat(policy.available(original)).isFalse();
        current.set(original);
        assertThatThrownBy(() -> policy.requireSend(ImIdentityAdapterTest.context(101L, 202L, 301L, 401L)))
                .isInstanceOf(ImException.class);
        assertThatThrownBy(() -> policy.requireSend(ImIdentityAdapterTest.context(102L, 201L, 301L, 401L)))
                .isInstanceOf(ImException.class);
        assertThatThrownBy(() -> policy.requireConfigurationManager(ImIdentityAdapterTest.context(101L, 201L, 301L, 401L)))
                .isInstanceOf(ImException.class);
    }

    @Test
    void resultReadUsesCurrentPermissionAndDataScopeWithoutRequiringSendPermission() {
        var original = ImIdentityAdapterTest.context(101L, 201L, 301L, 401L);
        var readable = new io.saasforge.security.SecurityContext(
                original.tenantContext(), original.appContext(), original.tenantIds(), original.actor(),
                Set.of(), Set.of("im:conversation:read"), original.dataScopes(), original.primaryOrgId(),
                original.orgIds(), original.positionIds(), original.traceId(), original.authMethod(), original.sessionId());
        var current = new java.util.concurrent.atomic.AtomicReference<>(readable);
        var policy = new ImApplicationPolicy(new ImScope(101L, 201L)::equals, () -> true,
                snapshot -> current.get(), new AgentRunIdentitySnapshotFactory());
        assertThat(policy.currentForRead(original)).isSameAs(readable);
        assertThatThrownBy(() -> policy.currentForSend(original))
                .isInstanceOf(ImException.class).hasMessage("IM_PERMISSION_DENIED");
        current.set(original);
        assertThatThrownBy(() -> policy.currentForRead(readable))
                .isInstanceOf(ImException.class).hasMessage("IM_PERMISSION_DENIED");
        current.set(new io.saasforge.security.SecurityContext(
                readable.tenantContext(), readable.appContext(), readable.tenantIds(), readable.actor(),
                readable.roleCodes(), readable.permissionCodes(), List.of(), readable.primaryOrgId(),
                readable.orgIds(), readable.positionIds(), readable.traceId(), readable.authMethod(), readable.sessionId()));
        assertThatThrownBy(() -> policy.currentForRead(readable))
                .isInstanceOf(ImException.class).hasMessage("IM_PERMISSION_DENIED");
    }

    @Test
    void resultReadDoesNotTranslateInfrastructureFailureIntoPermissionRevocation() {
        var unavailable = new IllegalStateException("fixture authority store unavailable");
        var policy = new ImApplicationPolicy(new ImScope(101L, 201L)::equals, () -> true,
                snapshot -> { throw unavailable; }, new AgentRunIdentitySnapshotFactory());
        assertThatThrownBy(() -> policy.currentForRead(ImIdentityAdapterTest.context(101L, 201L, 301L, 401L)))
                .isSameAs(unavailable);
    }

    @Test
    void externalProofIsBoundToAuthenticatedTargetScopeAndDifferentProtocolPurpose() {
        var protocol = new ImSignedProtocol(Clock.fixed(now, ZoneOffset.UTC));
        var verifier = new SignedImBindingProofVerifier(ImCredentialFixture.keys(secrets.resolve(new ImScope(101L,201L), "im-key", channel.destination())), protocol);
        var target = ImIdentityAdapterTest.context(101L, 201L, 301L, 401L);
        byte[] claim = SignedImBindingProofVerifier.claim(target, "external-alice");
        String time = Long.toString(now.getEpochSecond());
        String proof = time + ":" + protocol.sign(key, "binding", "POST", channel.publicKey(), time, claim);
        verifier.verify(target, channel, "external-alice", proof);
        assertThatThrownBy(() -> verifier.verify(ImIdentityAdapterTest.context(101L, 201L, 302L, 402L), channel,
                "external-alice", proof)).isInstanceOf(ImException.class);
        assertThatThrownBy(() -> verifier.verify(target, channel, "external-bob", proof)).isInstanceOf(ImException.class);
        String messageSignature = time + ":" + protocol.sign(key, "message", "POST", channel.publicKey(), time, claim);
        assertThatThrownBy(() -> verifier.verify(target, channel, "external-alice", messageSignature)).isInstanceOf(ImException.class);
    }

    @Test
    void secretReferenceCannotEscapeConfiguredScopeOrEndpointGrant() {
        assertThat(secrets.resolve(new ImScope(channel.tenantId(),channel.sourceAppId()), "im-key", channel.destination())).isEqualTo(key);
        var other = new ImChannel(502L, 102L, 201L, "other", ImChannelType.SIGNED_HTTP, ImChannelStatus.ACTIVE,
                601L, "main", channel.destination(), true, 301L, 301L, now, now, 0L);
        assertThatThrownBy(() -> secrets.resolve(new ImScope(other.tenantId(),other.sourceAppId()), "im-key", other.destination())).isInstanceOf(ImException.class).hasMessage("IM_SECRET_GRANT_DENIED");
    }
}
