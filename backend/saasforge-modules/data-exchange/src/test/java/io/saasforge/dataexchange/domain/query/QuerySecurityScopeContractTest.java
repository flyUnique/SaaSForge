package io.saasforge.dataexchange.domain.query;

import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.security.DataScopeType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QuerySecurityScopeContractTest {

    private static final String POLICY_DIGEST = ExchangeContentDigest.sha256("policy");

    @Test
    void contractRequiresAnEnforcementSpecificProfile() {
        assertThatThrownBy(() -> new QuerySecurityScopeContract(
                "record:record",
                1,
                QueryScopeEnforcementMode.SQL_GUARD,
                Set.of(DataScopeType.DEPARTMENT),
                List.of("reporting.record_fact"),
                POLICY_DIGEST,
                Set.of(),
                null
        )).hasMessage("SQL_GUARD requires guardProfileCode");
    }

    @Test
    void contractCanonicalizesCollectionOrderAndBindsEverySecurityField() {
        QuerySecurityScopeContract first = new QuerySecurityScopeContract(
                "record:record",
                2,
                QueryScopeEnforcementMode.DATABASE_POLICY,
                Set.of(DataScopeType.SELF, DataScopeType.DEPARTMENT),
                List.of("reporting.record_fact", "reporting.record_view", "reporting.record_fact"),
                POLICY_DIGEST,
                Set.of("app.data_scope_grants", "app.tenant_id"),
                null
        );
        QuerySecurityScopeContract reordered = new QuerySecurityScopeContract(
                "record:record",
                2,
                QueryScopeEnforcementMode.DATABASE_POLICY,
                Set.of(DataScopeType.DEPARTMENT, DataScopeType.SELF),
                List.of("reporting.record_view", "reporting.record_fact"),
                POLICY_DIGEST,
                Set.of("app.tenant_id", "app.data_scope_grants"),
                null
        );

        assertThat(first.canonicalJson()).isEqualTo(reordered.canonicalJson());
        assertThat(first.contentDigest()).isEqualTo(reordered.contentDigest());
        assertThat(first.canonicalJson()).isEqualTo("""
                {"contractVersion":2,"dataSourceSecurityPolicyDigest":"%s","enforcementMode":"DATABASE_POLICY","protectedRelationsOrViews":["reporting.record_fact","reporting.record_view"],"requiredSessionKeys":["app.data_scope_grants","app.tenant_id"],"resourceCode":"record:record","supportedDataScopeTypes":["DEPARTMENT","SELF"]}
                """.formatted(POLICY_DIGEST).trim());
    }

    @Test
    void guardRegistrationIsCheckedByTheRegistryAndUnapprovedDatabaseSessionKeysAreRejected() {
        QuerySecurityScopeContract custom = new QuerySecurityScopeContract(
                "record:record", 1, QueryScopeEnforcementMode.SQL_GUARD,
                Set.of(DataScopeType.DEPARTMENT), List.of("reporting.record_fact"), POLICY_DIGEST,
                Set.of(), "unregistered-profile");
        assertThatThrownBy(() -> io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry.firstPhase()
                .require(custom.guardProfileCode())).hasMessage("data scope guard profile is not registered: unregistered-profile");
        assertThatThrownBy(() -> new QuerySecurityScopeContract(
                "record:record", 1, QueryScopeEnforcementMode.DATABASE_POLICY,
                Set.of(DataScopeType.DEPARTMENT), List.of("reporting.record_fact"), POLICY_DIGEST,
                Set.of("app.untrusted"), null
        )).hasMessage("requiredSessionKeys contains an unapproved key");
    }

    @Test
    void canonicalJsonUsesAlphabeticalScopeNamesRatherThanEnumDeclarationOrder() {
        QuerySecurityScopeContract contract = new QuerySecurityScopeContract(
                "record:record", 1, QueryScopeEnforcementMode.DATABASE_POLICY,
                Set.of(DataScopeType.SELF, DataScopeType.ASSIGNED),
                List.of("reporting.record_fact"), POLICY_DIGEST, Set.of("app.tenant_id"), null
        );

        assertThat(contract.canonicalJson()).contains("\"supportedDataScopeTypes\":[\"ASSIGNED\",\"SELF\"]");
    }

    @Test
    void canonicalParserRejectsUnknownAndModeIncompatibleFields() {
        assertThatThrownBy(() -> QuerySecurityScopeContract.fromCanonicalJson("""
                {"contractVersion":1,"dataSourceSecurityPolicyDigest":"%s","enforcementMode":"DATABASE_POLICY","protectedRelationsOrViews":["reporting.record_fact"],"requiredSessionKeys":["app.tenant_id"],"resourceCode":"record:record","supportedDataScopeTypes":["DEPARTMENT"],"unknown":true}
                """.formatted(POLICY_DIGEST)))
                .hasMessage("securityScopeContract must be valid canonical JSON");
        assertThatThrownBy(() -> QuerySecurityScopeContract.fromCanonicalJson("""
                {"contractVersion":1,"dataSourceSecurityPolicyDigest":"%s","enforcementMode":"DATABASE_POLICY","protectedRelationsOrViews":["reporting.record_fact"],"requiredSessionKeys":["app.tenant_id"],"resourceCode":"record:record"}
                """.formatted(POLICY_DIGEST)))
                .hasMessage("securityScopeContract must be valid canonical JSON");
        assertThatThrownBy(() -> QuerySecurityScopeContract.fromCanonicalJson("""
                {"contractVersion":1,"dataSourceSecurityPolicyDigest":"%s","enforcementMode":"DATABASE_POLICY","protectedRelationsOrViews":["reporting.record_fact"],"requiredSessionKeys":["app.tenant_id"],"resourceCode":"record:record","supportedDataScopeTypes":["DEPARTMENT"],"guardProfileCode":"first-phase-v1"}
                """.formatted(POLICY_DIGEST)))
                .hasMessage("securityScopeContract must be valid canonical JSON");
        assertThatThrownBy(() -> QuerySecurityScopeContract.fromCanonicalJson("""
                {"contractVersion":1,"dataSourceSecurityPolicyDigest":"%s","enforcementMode":"SQL_GUARD","protectedRelationsOrViews":["reporting.record_fact"],"requiredSessionKeys":["app.tenant_id"],"resourceCode":"record:record","supportedDataScopeTypes":["DEPARTMENT"],"guardProfileCode":"first-phase-v1"}
                """.formatted(POLICY_DIGEST)))
                .hasMessage("securityScopeContract must be valid canonical JSON");
        assertThatThrownBy(() -> QuerySecurityScopeContract.fromCanonicalJson("""
                {"contractVersion":"1","dataSourceSecurityPolicyDigest":"%s","enforcementMode":"DATABASE_POLICY","protectedRelationsOrViews":["reporting.record_fact"],"requiredSessionKeys":["app.tenant_id"],"resourceCode":"record:record","supportedDataScopeTypes":["DEPARTMENT"]}
                """.formatted(POLICY_DIGEST)))
                .hasMessage("securityScopeContract must be valid canonical JSON");
    }
}
