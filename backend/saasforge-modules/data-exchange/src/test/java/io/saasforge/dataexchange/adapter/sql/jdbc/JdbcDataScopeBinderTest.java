package io.saasforge.dataexchange.adapter.sql.jdbc;

import io.saasforge.dataexchange.adapter.sql.postgresql.PostgresSessionContext;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.security.CanonicalDataScopeGrant;
import io.saasforge.dataexchange.application.security.CanonicalDataScopeSet;
import io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.security.DataScopeType;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class JdbcDataScopeBinderTest {

    private static final String POLICY_DIGEST = "a".repeat(64);

    private final PostgresSessionContext sessionContext = mock(PostgresSessionContext.class);
    private final JdbcDataScopeBinder binder = new JdbcDataScopeBinder(
            sessionContext,
            new tools.jackson.databind.json.JsonMapper(),
            DataScopeGuardProfileRegistry.firstPhase()
    );

    private static io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract contract() {
        return new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1,
                io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD,
                java.util.Set.of(DataScopeType.ALL, DataScopeType.SELF, DataScopeType.DEPARTMENT),
                java.util.List.of("public.records"), POLICY_DIGEST, java.util.Set.of(), "first-phase-v1", null);
    }

    @Test
    void buildsTypedTrustedParametersForTheCompleteGrantUnion() {
        CanonicalDataScopeSet scopes = scopes(List.of(
                new CanonicalDataScopeGrant(DataScopeType.DEPARTMENT, null),
                new CanonicalDataScopeGrant(DataScopeType.SELF, null)
        ));

        Map<String, Object> parameters = binder.trustedParameters(2L, 41L, scopes, contract());

        assertThat(parameters).containsEntry("__tenantId", 41L)
                .containsEntry("__appId", 2L)
                .containsEntry("__principalId", 701L)
                .containsEntry("__allScope", false);
        assertThat(parameters.get("__orgIds")).isEqualTo(List.of(3L, 4L));
        assertThat(parameters.get("__positionIds")).isEqualTo(List.of(11L, 12L));
        assertThat(parameters).hasSize(6);
    }

    @Test
    void keepsUngrantableScopeBranchesEmptyWithoutChangingTrustedContext() {
        Map<String, Object> self = binder.trustedParameters(2L, 41L, scopes(List.of(new CanonicalDataScopeGrant(DataScopeType.SELF, null))), contract());
        Map<String, Object> department = binder.trustedParameters(2L, 41L, scopes(List.of(new CanonicalDataScopeGrant(DataScopeType.DEPARTMENT, null))), contract());

        assertThat(self).containsEntry("__principalId", 701L)
                .containsEntry("__orgIds", List.of())
                .containsEntry("__tenantId", 41L)
                .containsEntry("__appId", 2L);
        assertThat(department).containsEntry("__principalId", null)
                .containsEntry("__orgIds", List.of(3L, 4L))
                .containsEntry("__tenantId", 41L)
                .containsEntry("__appId", 2L);
    }

    @Test
    void requiresExplicitAppAndNeverFallsBackAcrossApps() {
        var all = scopes(List.of(new CanonicalDataScopeGrant(DataScopeType.ALL, null)));
        assertThat(binder.trustedParameters(2L, 41L, all, contract())).containsEntry("__appId", 2L);
        assertThat(binder.trustedParameters(3L, 41L, all, contract())).containsEntry("__appId", 3L);
        assertThatThrownBy(() -> binder.trustedParameters(null, 41L, all, contract())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void databasePolicySetsOnlyApprovedKeysWithCanonicalValues() throws Exception {
        Connection connection = mock(Connection.class);
        CanonicalDataScopeSet scopes = scopes(List.of(
                new CanonicalDataScopeGrant(DataScopeType.DEPARTMENT, null),
                new CanonicalDataScopeGrant(DataScopeType.SELF, null)
        ));

        binder.bindDatabasePolicy(connection, 41L, scopes, databaseContract(Set.of(
                "app.tenant_id",
                "app.principal_id",
                "app.org_ids",
                "app.position_ids",
                "app.data_scope_grants"
        )));

        var ordered = inOrder(sessionContext);
        ordered.verify(sessionContext).set(connection, "app.tenant_id", "41");
        ordered.verify(sessionContext).set(connection, "app.principal_id", "701");
        ordered.verify(sessionContext).set(connection, "app.org_ids", "{3,4}");
        ordered.verify(sessionContext).set(connection, "app.position_ids", "{11,12}");
        ordered.verify(sessionContext).set(connection, "app.data_scope_grants", """
                [{"bindingId":null,"scopeType":"DEPARTMENT"},{"bindingId":null,"scopeType":"SELF"}]""");
    }

    @Test
    void databasePolicyRejectsIncompleteOrWrongModeContractsBeforeTouchingConnection() {
        Connection connection = mock(Connection.class);

        assertThatThrownBy(() -> binder.bindDatabasePolicy(
                connection,
                41L,
                scopes(List.of(new CanonicalDataScopeGrant(DataScopeType.ALL, null))),
                databaseContract(Set.of("app.tenant_id"))
        )).hasMessage("DATABASE_POLICY requiredSessionKeys must match the approved session context");
        assertThatThrownBy(() -> binder.bindDatabasePolicy(
                connection,
                41L,
                scopes(List.of(new CanonicalDataScopeGrant(DataScopeType.ALL, null))),
                sqlGuardContract()
        )).hasMessage("query contract must use DATABASE_POLICY");
        verifyNoInteractions(sessionContext);
    }

    @Test
    void bindsPostgresArraysWithoutStringConcatenation() throws Exception {
        Connection connection = mock(Connection.class);
        java.sql.Array longArray = mock(java.sql.Array.class);
        java.sql.Array positionArray = mock(java.sql.Array.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        when(connection.createArrayOf("bigint", new Object[]{3L, 4L})).thenReturn(longArray);
        when(connection.createArrayOf("bigint", new Object[]{11L, 12L})).thenReturn(positionArray);

        binder.bindQueryParameter(connection, statement, 1, "__orgIds", List.of(3L, 4L));
        binder.bindQueryParameter(connection, statement, 2, "__positionIds", List.of(11L, 12L));

        verify(statement).setArray(1, longArray);
        verify(statement).setArray(2, positionArray);
    }

    private static CanonicalDataScopeSet scopes(List<CanonicalDataScopeGrant> grants) {
        return new CanonicalDataScopeSet(
                "record:record",
                grants,
                List.of(3L, 4L),
                List.of(11L, 12L),
                701L,
                "b".repeat(64)
        );
    }

    private static QuerySecurityScopeContract databaseContract(Set<String> keys) {
        return new QuerySecurityScopeContract(
                "record:record",
                1,
                QueryScopeEnforcementMode.DATABASE_POLICY,
                Set.of(DataScopeType.ALL, DataScopeType.DEPARTMENT, DataScopeType.SELF),
                List.of("reporting.record_fact"),
                POLICY_DIGEST,
                keys,
                null
        );
    }

    private static QuerySecurityScopeContract sqlGuardContract() {
        return new QuerySecurityScopeContract(
                "record:record",
                1,
                QueryScopeEnforcementMode.SQL_GUARD,
                Set.of(DataScopeType.ALL),
                List.of("reporting.record_fact"),
                POLICY_DIGEST,
                Set.of(),
                "first-phase-v1"
        );
    }
}
