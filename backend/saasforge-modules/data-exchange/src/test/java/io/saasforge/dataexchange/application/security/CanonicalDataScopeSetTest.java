package io.saasforge.dataexchange.application.security;

import io.saasforge.dataexchange.domain.query.QueryDataScopeGuardProfile;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CanonicalDataScopeSetTest {

    private static final String POLICY_DIGEST = "a".repeat(64);

    @Test
    void canonicalizesDepartmentAndSelfUnionWithoutChoosingTheWidestAtRuntime() {
        SecurityContext context = contextWithScopes(List.of(
                new SecurityDataScope("record:record", DataScopeType.SELF, null),
                new SecurityDataScope("record:record", DataScopeType.DEPARTMENT, null),
                new SecurityDataScope("record:record", DataScopeType.SELF, null)
        ), Set.of(4L, 3L), Set.of(12L, 11L));

        CanonicalDataScopeSet result = CanonicalDataScopeSet.resolve(
                context,
                contractSupporting(DataScopeType.DEPARTMENT, DataScopeType.SELF)
        );

        assertThat(result.grants()).containsExactly(
                new CanonicalDataScopeGrant(DataScopeType.DEPARTMENT, null),
                new CanonicalDataScopeGrant(DataScopeType.SELF, null)
        );
        assertThat(result.orgIds()).containsExactly(3L, 4L);
        assertThat(result.positionIds()).containsExactly(11L, 12L);
        assertThat(result.principalId()).isEqualTo(701L);
    }

    @Test
    void allDominatesOnlyTheScopeUnionAndRetainsTrustedPrincipalContext() {
        SecurityContext context = contextWithScopes(List.of(
                new SecurityDataScope("record:record", DataScopeType.SELF, null),
                new SecurityDataScope("record:record", DataScopeType.ALL, null),
                new SecurityDataScope("record:record", DataScopeType.DEPARTMENT, null)
        ), Set.of(3L), Set.of(11L));

        CanonicalDataScopeSet result = CanonicalDataScopeSet.resolve(
                context,
                contractSupporting(DataScopeType.ALL, DataScopeType.SELF, DataScopeType.DEPARTMENT)
        );

        assertThat(result.grants()).containsExactly(
                new CanonicalDataScopeGrant(DataScopeType.ALL, null)
        );
        assertThat(result.principalId()).isEqualTo(701L);
        assertThat(result.orgIds()).containsExactly(3L);
        assertThat(result.positionIds()).containsExactly(11L);
    }

    @Test
    void firstPhaseProfileValidatesContextPerScopeType() {
        assertThatCode(() -> resolve(scope(DataScopeType.ALL, null), Set.of(), PrincipalType.SYS_USER))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> resolve(
                scope(DataScopeType.ALL, "unexpected"), Set.of(), PrincipalType.SYS_USER))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("ALL must not define bindingIds");
        assertThatCode(() -> resolve(scope(DataScopeType.SELF, null), Set.of(), PrincipalType.SYS_USER))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> resolve(
                scope(DataScopeType.DEPARTMENT, null), Set.of(), PrincipalType.SYS_USER))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("DEPARTMENT requires orgIds");
        assertThatThrownBy(() -> resolve(
                scope(DataScopeType.SELF, null), Set.of(), PrincipalType.ANONYMOUS))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("no data scope grant for record:record");
    }

    @Test
    void genericScopesRejectUnexpectedAndBlankBindings() {
        assertThatThrownBy(() -> resolve(
                scope(DataScopeType.SELF, "7"), Set.of(), PrincipalType.SYS_USER))
                .hasMessage("SELF must not define bindingIds");
        assertThatThrownBy(() -> resolve(
                scope(DataScopeType.DEPARTMENT, "7"), Set.of(3L), PrincipalType.SYS_USER))
                .hasMessage("DEPARTMENT must not define bindingIds");
        assertThatThrownBy(() -> resolve(
                scope(DataScopeType.SELF, " "), Set.of(), PrincipalType.SYS_USER))
                .hasMessage("bindingId must not be blank");
    }

    @Test
    void unsupportedOrMissingExplicitGrantsFailClosed() {
        SecurityContext unsupported = contextWithScopes(List.of(
                new SecurityDataScope("record:record", DataScopeType.ASSIGNED, "9")
        ), Set.of(), Set.of());

        assertThatThrownBy(() -> CanonicalDataScopeSet.resolve(
                unsupported,
                contractSupporting(DataScopeType.ASSIGNED)
        )).hasMessage("guard profile first-phase-v1 does not support ASSIGNED");
        assertThatThrownBy(() -> CanonicalDataScopeSet.resolve(
                contextWithScopes(List.of(), Set.of(), Set.of()),
                contractSupporting(DataScopeType.ALL)
        )).hasMessage("no data scope grant for record:record");
    }

    @Test
    void trustedSysUserSuperAdminGetsTenantBoundAllOnlyWhenNoExplicitGrantExists() {
        SecurityContext superAdmin = context(
                PrincipalType.SYS_USER,
                Set.of(SecurityRoles.SUPER_ADMIN),
                List.of(),
                Set.of(),
                Set.of()
        );

        CanonicalDataScopeSet fallback = CanonicalDataScopeSet.resolve(
                superAdmin,
                contractSupporting(DataScopeType.ALL)
        );

        assertThat(fallback.grants()).containsExactly(
                new CanonicalDataScopeGrant(DataScopeType.ALL, null)
        );
        assertThat(fallback.principalId()).isEqualTo(701L);

        SecurityContext forgedPrincipalType = context(
                PrincipalType.ANONYMOUS,
                Set.of(SecurityRoles.SUPER_ADMIN),
                List.of(),
                Set.of(),
                Set.of()
        );
        assertThatThrownBy(() -> CanonicalDataScopeSet.resolve(
                forgedPrincipalType,
                contractSupporting(DataScopeType.ALL)
        )).hasMessage("no data scope grant for record:record");

        SecurityContext explicitUnsupported = context(
                PrincipalType.SYS_USER,
                Set.of(SecurityRoles.SUPER_ADMIN),
                List.of(new SecurityDataScope("record:record", DataScopeType.ASSIGNED, "9")),
                Set.of(),
                Set.of()
        );
        assertThatThrownBy(() -> CanonicalDataScopeSet.resolve(
                explicitUnsupported,
                contractSupporting(DataScopeType.ALL)
        )).hasMessage("data scope ASSIGNED is not supported by the query contract");
    }

    @Test
    void fingerprintIsStableAcrossInputOrderingAndChangesWithTrustedContext() {
        QuerySecurityScopeContract contract = contractSupporting(
                DataScopeType.DEPARTMENT,
                DataScopeType.SELF
        );
        CanonicalDataScopeSet first = CanonicalDataScopeSet.resolve(contextWithScopes(List.of(
                scope(DataScopeType.SELF, null),
                scope(DataScopeType.DEPARTMENT, null)
        ), Set.of(4L, 3L), Set.of(12L, 11L)), contract);
        CanonicalDataScopeSet reordered = CanonicalDataScopeSet.resolve(contextWithScopes(List.of(
                scope(DataScopeType.DEPARTMENT, null),
                scope(DataScopeType.SELF, null)
        ), Set.of(3L, 4L), Set.of(11L, 12L)), contract);
        CanonicalDataScopeSet changed = CanonicalDataScopeSet.resolve(contextWithScopes(List.of(
                scope(DataScopeType.SELF, null),
                scope(DataScopeType.DEPARTMENT, null)
        ), Set.of(3L, 5L), Set.of(11L, 12L)), contract);

        assertThat(first.fingerprint()).isEqualTo(reordered.fingerprint());
        assertThat(first.fingerprint()).hasSize(64).isNotEqualTo(changed.fingerprint());
    }

    @Test
    void fingerprintUsesInjectiveEncodingForDelimiterContainingGrantBindings() {
        QuerySecurityScopeContract contract = contractSupporting(DataScopeType.ASSIGNED);
        DataScopeGuardProfileRegistry customProfiles = new DataScopeGuardProfileRegistry(
                List.of(new AssignedProfile())
        );
        CanonicalDataScopeSet embeddedGrantDelimiter = CanonicalDataScopeSet.resolve(
                contextWithScopes(List.of(
                        scope(DataScopeType.ASSIGNED, "alpha|ASSIGNED:beta")
                ), Set.of(), Set.of()),
                contract,
                customProfiles
        );
        CanonicalDataScopeSet twoDistinctGrants = CanonicalDataScopeSet.resolve(
                contextWithScopes(List.of(
                        scope(DataScopeType.ASSIGNED, "beta"),
                        scope(DataScopeType.ASSIGNED, "alpha")
                ), Set.of(), Set.of()),
                contract,
                customProfiles
        );
        CanonicalDataScopeSet reordered = CanonicalDataScopeSet.resolve(
                contextWithScopes(List.of(
                        scope(DataScopeType.ASSIGNED, "alpha"),
                        scope(DataScopeType.ASSIGNED, "beta")
                ), Set.of(), Set.of()),
                contract,
                customProfiles
        );

        assertThat(embeddedGrantDelimiter.fingerprint())
                .isNotEqualTo(twoDistinctGrants.fingerprint());
        assertThat(twoDistinctGrants.fingerprint()).isEqualTo(reordered.fingerprint());
    }

    @Test
    void fingerprintSeparatesOtherwiseIdenticalAppsAndTenants() {
        QuerySecurityScopeContract contract = contractSupporting(DataScopeType.SELF);
        List<SecurityDataScope> scopes = List.of(scope(DataScopeType.SELF, null));

        CanonicalDataScopeSet first = CanonicalDataScopeSet.resolve(
                context(41L, 1L, scopes),
                contract
        );
        CanonicalDataScopeSet otherTenant = CanonicalDataScopeSet.resolve(
                context(42L, 1L, scopes),
                contract
        );
        CanonicalDataScopeSet otherApp = CanonicalDataScopeSet.resolve(
                context(41L, 2L, scopes),
                contract
        );

        assertThat(first.fingerprint())
                .isNotEqualTo(otherTenant.fingerprint())
                .isNotEqualTo(otherApp.fingerprint());
        assertThat(otherTenant.fingerprint()).isNotEqualTo(otherApp.fingerprint());
    }

    private static CanonicalDataScopeSet resolve(
            SecurityDataScope scope,
            Set<Long> orgIds,
            PrincipalType principalType
    ) {
        return CanonicalDataScopeSet.resolve(
                context(principalType, Set.of(), List.of(scope), orgIds, Set.of()),
                contractSupporting(scope.scopeType())
        );
    }

    private static SecurityDataScope scope(DataScopeType type, String bindingId) {
        return new SecurityDataScope("record:record", type, bindingId);
    }

    private static QuerySecurityScopeContract contractSupporting(DataScopeType... supported) {
        return new QuerySecurityScopeContract(
                "record:record",
                1,
                QueryScopeEnforcementMode.SQL_GUARD,
                Set.of(supported),
                List.of("reporting.record_fact"),
                POLICY_DIGEST,
                Set.of(),
                QueryDataScopeGuardProfile.FIRST_PHASE_V1.code()
        );
    }

    private static SecurityContext contextWithScopes(
            List<SecurityDataScope> scopes,
            Set<Long> orgIds,
            Set<Long> positionIds
    ) {
        return context(PrincipalType.SYS_USER, Set.of(), scopes, orgIds, positionIds);
    }

    private static SecurityContext context(
            PrincipalType principalType,
            Set<String> roles,
            List<SecurityDataScope> scopes,
            Set<Long> orgIds,
            Set<Long> positionIds
    ) {
        if (principalType == PrincipalType.ANONYMOUS) {
            return SecurityContext.anonymousRequest(new TenantContext(41L, "tenant", "INTERNAL", "Tenant", 1L),
                    new AppContext(1L, "app-one", "App One", 0L), "trace", "test:canonical-scope", Set.of());
        }
        return new SecurityContext(
                new TenantContext(41L, "tenant-41", "INTERNAL", "Tenant 41", 1L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(principalType, principalType == PrincipalType.ANONYMOUS ? null : 701L, "Principal", principalType == io.saasforge.security.PrincipalType.SYS_USER ? "INTERNAL" : null),
                roles,
                Set.of(),
                scopes,
                null,
                orgIds,
                positionIds,
                "11111111111111111111111111111111"
        );
    }

    private static SecurityContext context(
            Long tenantId,
            Long appId,
            List<SecurityDataScope> scopes
    ) {
        return new SecurityContext(
                new TenantContext(tenantId, "tenant-" + tenantId, "INTERNAL", "Tenant", 1L),
                new AppContext(appId, "app-" + appId, "App", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 701L, "Principal", "INTERNAL"),
                Set.of(),
                Set.of(),
                scopes,
                null,
                Set.of(),
                Set.of(),
                "11111111111111111111111111111111"
        );
    }

    private static final class AssignedProfile implements DataScopeGuardProfile {

        @Override
        public String code() {
            return QueryDataScopeGuardProfile.FIRST_PHASE_V1.code();
        }

        @Override
        public Set<DataScopeType> supportedTypes() {
            return Set.of(DataScopeType.ASSIGNED);
        }

        @Override
        public void validateRequiredContext(
                DataScopeType type,
                SecurityContext context,
                List<String> bindingIds
        ) {
            if (type != DataScopeType.ASSIGNED || bindingIds.isEmpty()
                    || bindingIds.stream().anyMatch(id -> id == null || id.isBlank())) {
                throw new IllegalArgumentException("ASSIGNED requires registered bindings");
            }
        }

        @Override
        public Map<String, Object> trustedParameters(CanonicalDataScopeSet scopes) {
            return Map.of();
        }
    }
}
