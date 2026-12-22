package io.saasforge.dataexchange.application.security;

import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QueryRequiredPermissionTest {
    @Test
    void dataScopeAloneCannotAuthorizeAQueryThatRequiresBusinessReadPermission() {
        var contract = contract("example:ledger:read");
        assertThat(CanonicalDataScopeSet.resolve(context(Set.of("example:ledger:read")), contract).principalId()).isEqualTo(7L);
        assertThatThrownBy(() -> CanonicalDataScopeSet.resolve(context(Set.of()), contract))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("required query permission");
        assertThatThrownBy(() -> CanonicalDataScopeSet.resolve(context(Set.of("example:ledger:export")), contract))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void preservesLegacyCanonicalJsonAndIncludesPermissionInNewVersionDigest() {
        var old = new QuerySecurityScopeContract("example:ledger", 1, QueryScopeEnforcementMode.SQL_GUARD,
                Set.of(DataScopeType.ALL), List.of("reporting.ledger"), "a".repeat(64), Set.of(), "first-phase-v1");
        assertThat(old.canonicalJson()).doesNotContain("requiredPermissionCode");
        assertThat(QuerySecurityScopeContract.fromCanonicalJson(old.canonicalJson())).isEqualTo(old);
        var secured = contract("example:ledger:read");
        assertThat(QuerySecurityScopeContract.fromCanonicalJson(secured.canonicalJson())).isEqualTo(secured);
        assertThat(secured.contentDigest()).isNotEqualTo(old.contentDigest());
        assertThat(secured.contentDigest()).isNotEqualTo(contract("example:ledger:export").contentDigest());
    }

    private static QuerySecurityScopeContract contract(String permission) {
        return new QuerySecurityScopeContract("example:ledger", 1, QueryScopeEnforcementMode.SQL_GUARD,
                Set.of(DataScopeType.ALL), List.of("reporting.ledger"), "a".repeat(64), Set.of(), "first-phase-v1", permission);
    }

    private static SecurityContext context(Set<String> permissions) {
        return new SecurityContext(new TenantContext(10L, "tenant", "BUSINESS", "Tenant", 0L),
                new AppContext(2L, "example", "Example", 0L), new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7L, "User", "INTERNAL"),
                Set.of(), permissions, List.of(new SecurityDataScope("example:ledger", DataScopeType.ALL, null)), "trace");
    }
}
