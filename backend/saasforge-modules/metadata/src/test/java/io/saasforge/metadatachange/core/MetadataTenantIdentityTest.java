package io.saasforge.metadatachange.core;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MetadataTenantIdentityTest {
    @Test void privateHistoryHasExplicitAppAndTenantAndDoesNotAliasSharedHistory() {
        assertThat(MetadataScope.values()).extracting(Enum::name).contains("TENANT");
        var privateA = identity("TENANT", 2L, 9L);
        assertThat(privateA).isNotEqualTo(identity("TENANT", 2L, 10L))
                .isNotEqualTo(identity("TENANT", 3L, 9L))
                .isNotEqualTo(new MetadataIdentity(MetadataScope.APP, 2L, "CONFIG", "one"));
    }
    @Test void legalFourArgumentAppAndGlobalIdentitiesKeepTheirExistingNamespace() {
        assertThat(new MetadataIdentity(MetadataScope.APP, 2L, "CONFIG", "one"))
                .isEqualTo(identity("APP", 2L, null));
        assertThat(new MetadataIdentity(MetadataScope.GLOBAL, null, "CONFIG", "one"))
                .isEqualTo(identity("GLOBAL", null, null));
        assertThatThrownBy(() -> new MetadataIdentity(MetadataScope.TENANT, 2L, "CONFIG", "one"))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void scopeRejectsMissingOrUnexpectedTenantRatherThanFallingBack() {
        assertThatThrownBy(() -> identity("TENANT", 2L, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> identity("TENANT", null, 9L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> identity("TENANT", 2L, 0L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> identity("APP", 2L, 9L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> identity("GLOBAL", null, 9L)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void authorizationRequiresBothPrivateNamespaceCoordinates() {
        var privateA = identity("TENANT", 2L, 9L);
        MetadataAccess.requireContext(context(2L, 9L), privateA);
        assertThatThrownBy(() -> MetadataAccess.requireContext(context(2L, 10L), privateA))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThatThrownBy(() -> MetadataAccess.requireContext(context(3L, 9L), privateA))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        MetadataAccess.requireContext(context(2L, 10L), new MetadataIdentity(MetadataScope.APP, 2L, "CONFIG", "one"));
    }
    private static MetadataIdentity identity(String scope, Long appId, Long tenantId) {
        return new MetadataIdentity(MetadataScope.valueOf(scope), appId, tenantId, "CONFIG", "one");
    }
    private static SecurityContext context(Long appId, Long tenantId) {
        return new SecurityContext(new TenantContext(tenantId, "t", "ADMIN", "Tenant", 1),
                new AppContext(appId, "app", "App", 1), new SecurityActor(PrincipalType.SYS_USER, 42L, "Editor", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "test");
    }
}
