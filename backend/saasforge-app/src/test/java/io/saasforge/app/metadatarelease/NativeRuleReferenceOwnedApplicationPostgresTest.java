package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.app.metadatarelease.adapter.binding.IamRuleReferenceBindingProvider;
import io.saasforge.iam.port.IamOwnedReferenceRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NativeRuleReferenceOwnedApplicationPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired MetadataOwnerAuthorizationPort owners;
    @Autowired IamOwnedReferenceRepository nativeIdentities;
    private final PortableArtifactJson json = new PortableArtifactJson();

    @ParameterizedTest @ValueSource(longs = {1, 2})
    void exactNativeUserRoleAndOrganizationCandidatesAreBoundedScopedAndReauthorized(long app) {
        var repository = nativeIdentities;
        var scope = new BindingScope(access(app), new NativeMetadataOwner(MetadataScope.TENANT, app, 1L), "metadata-release:installation:install");
        for (var mode : IamRuleReferenceBindingProvider.Mode.values()) {
            var provider = new IamRuleReferenceBindingProvider(repository, owners, json, mode);
            String contract = mode == IamRuleReferenceBindingProvider.Mode.SYS_USER
                    ? json.canonicalJson(Map.of("recipientType", "SYS_USER", "channels", java.util.List.of("INBOX")))
                    : json.canonicalJson(Map.of("selector", mode.selector()));
            var requirement = requirement(provider.namespace(), contract);
            var page = provider.candidates(scope, requirement, new CandidateQuery(0, 1, ""));
            assertThat(page.items()).hasSize(1);
            if (!page.items().isEmpty()) {
                var target = page.items().getFirst();
                assertThat(provider.resolve(scope, requirement, target.key())).contains(target);
                var value = provider.nativeValue(scope, requirement, target.key(), contract);
                if (mode == IamRuleReferenceBindingProvider.Mode.SYS_USER) {
                    assertThat(value.path("recipientType").asText()).isEqualTo("SYS_USER");
                    assertThat(value.path("recipientId").isTextual()).isTrue();
                    assertThat(value.path("channels").get(0).asText()).isEqualTo("INBOX");
                } else { assertThat(value.isTextual()).isTrue(); }
                assertThatThrownBy(() -> provider.resolve(new BindingScope(access(app == 1 ? 2 : 1), scope.owner(), scope.permission()), requirement, target.key()))
                        .isInstanceOf(RuntimeException.class);
                assertThatThrownBy(() -> provider.nativeValue(scope, requirement, target.key(), "{}"))
                        .isInstanceOf(RuntimeException.class);
            }
            assertThatThrownBy(() -> provider.candidates(new BindingScope(access(app), new NativeMetadataOwner(MetadataScope.APP, app, null), scope.permission()),
                    requirement, new CandidateQuery(0, 1, ""))).isInstanceOf(RuntimeException.class);
        }
    }

    @ParameterizedTest @ValueSource(longs = {1, 2})
    void fixedUserNeverUsesAnUnregisteredIdentityAndChangesItsEvidenceWhenCurrentMembershipChanges(long app) {
        var provider = new IamRuleReferenceBindingProvider(nativeIdentities, owners, json,
                IamRuleReferenceBindingProvider.Mode.SYS_USER);
        var scope = new BindingScope(access(app), new NativeMetadataOwner(MetadataScope.TENANT, app, 1L), "metadata-release:installation:install");
        String contract = json.canonicalJson(Map.of("recipientType", "SYS_USER", "channels", java.util.List.of("INBOX")));
        var requirement = requirement(provider.namespace(), contract);
        var before = provider.resolve(scope, requirement, "1").orElseThrow();
        assertThat(provider.resolve(scope, requirement, "90002")).isEmpty();
        jdbc.update("update sys_user_tenant set updated_at=updated_at+interval '1 second' where tenant_id=1 and user_id=1");
        try { assertThat(provider.resolve(scope, requirement, "1").orElseThrow().targetEvidenceDigest()).isNotEqualTo(before.targetEvidenceDigest()); }
        finally { jdbc.update("update sys_user_tenant set updated_at=updated_at-interval '1 second' where tenant_id=1 and user_id=1"); }
        assertThat(provider.resolve(scope, requirement, "0")).isEmpty();
        assertThat(provider.resolve(scope, requirement, "9223372036854775808")).isEmpty();
    }

    private EnvironmentRequirement requirement(String namespace, String nativeContract) {
        String contract = json.canonicalJson(Map.of("schemaVersion", 1, "namespace", namespace, "schemaDigest", json.digest(nativeContract)));
        return new EnvironmentRequirement("native-reference", "BUSINESS_REFERENCE", contract, json.digest(contract));
    }
}
