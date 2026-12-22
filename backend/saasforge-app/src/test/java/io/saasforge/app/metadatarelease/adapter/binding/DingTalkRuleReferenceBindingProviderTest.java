package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.domain.MessageChannelAccountStatus;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.port.NotificationProviderBindingCatalog;
import io.saasforge.security.AppContext;
import io.saasforge.security.TenantContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.PrincipalType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DingTalkRuleReferenceBindingProviderTest {
    @ParameterizedTest @ValueSource(longs = {21, 22})
    void onlyExactNativeEnabledGroupWithCurrentRegisteredCredentialsCanBeProjected(long app) {
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, app, 9L); var json = new PortableArtifactJson();
        var context = new SecurityContext(new TenantContext(9L, "tenant", "ADMIN", "Tenant", 1), new AppContext(app, "saasforge", "SaaSForge", 1),
                new SecurityActor(PrincipalType.SYS_USER, 42L, "Operator", "INTERNAL"), Set.of(), Set.of("notification:message:read"), List.of(), "session");
        var access = new ReleaseAccess(app, "saasforge", 9L, new ReleaseActor(PrincipalType.SYS_USER, 42L, null), context);
        var scope = new BindingScope(access, owner, "metadata-release:installation:install");
        var catalog = mock(NotificationProviderBindingCatalog.class); var authority = mock(MetadataOwnerAuthorizationPort.class);
        when(authority.requireAllowed(any(), any(), any())).thenAnswer(call -> new MetadataOwnerAuthorizationPort.Authorization(call.getArgument(1), "tenant", false));
        var account = new MessageChannelAccount(81L, app, 9L, MessageChannel.DINGTALK, "target-group", "Target group", null, null, 0,
                MessageChannelAccountStatus.ENABLED, "{}", "TARGET_SECRET_REF", null, null, null, null, Instant.now(), Instant.now(), 3L);
        var definition = new NotificationProviderBindingCatalog.Definition(owner, MessageChannel.DINGTALK, account.providerCode(), "81:managed:2", "a".repeat(64),
                Set.of(MessageContentFormat.PLAIN_TEXT, MessageContentFormat.MARKDOWN), Set.of());
        when(catalog.candidates(context, owner, MessageChannel.DINGTALK, 0, 20, "")).thenReturn(new NotificationProviderBindingCatalog.CandidatePage(List.of(definition), null));
        when(catalog.findCurrentDingTalkGroup(context, owner, account.providerCode())).thenReturn(Optional.of(
                new NotificationProviderBindingCatalog.DingTalkGroupDefinition(definition, account.accountName())));
        var provider = new DingTalkRuleReferenceBindingProvider(catalog, authority, json);
        String nativeContract = json.canonicalJson(Map.of("recipientType", "DINGTALK_GROUP", "channels", List.of("DINGTALK")));
        String contract = json.canonicalJson(Map.of("schemaVersion", 1, "namespace", provider.namespace(), "schemaDigest", json.digest(nativeContract)));
        var requirement = new EnvironmentRequirement("group", "BUSINESS_REFERENCE", contract, json.digest(contract));
        var target = provider.candidates(scope, requirement, new CandidateQuery(0, 20, "")).items().getFirst();
        assertThat(provider.resolve(scope, requirement, target.key())).contains(target);
        var projected = provider.nativeValue(scope, requirement, target.key(), nativeContract);
        assertThat(projected.path("recipientId").asText()).isEqualTo(account.providerCode());
        assertThat(projected.toString()).doesNotContain("TARGET_SECRET_REF", "81:managed:2");
        when(catalog.findCurrentDingTalkGroup(context, owner, account.providerCode())).thenReturn(Optional.empty());
        assertThat(provider.resolve(scope, requirement, target.key())).isEmpty();
        assertThatThrownBy(() -> provider.nativeValue(scope, requirement, target.key(), nativeContract)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> provider.candidates(new BindingScope(access, new NativeMetadataOwner(MetadataScope.APP, app, null), scope.permission()), requirement, new CandidateQuery(0, 20, "")))
                .isInstanceOf(RuntimeException.class);
    }
}
