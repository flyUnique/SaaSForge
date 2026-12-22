package io.saasforge.dataexchange.adapter.sql.jdbc;

import io.saasforge.dataexchange.adapter.sql.postgresql.PostgresSessionContext;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.dataexchange.application.security.CanonicalDataScopeGrant;
import io.saasforge.dataexchange.application.security.CanonicalDataScopeSet;
import io.saasforge.dataexchange.application.security.DataScopeGuardProfile;
import io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class JdbcDataScopeBinder {

    private final PostgresSessionContext sessionContext;
    private final ObjectMapper objectMapper;
    private final DataScopeGuardProfileRegistry profiles;

    public JdbcDataScopeBinder(
            PostgresSessionContext sessionContext,
            ObjectMapper objectMapper,
            DataScopeGuardProfileRegistry profiles
    ) {
        this.sessionContext = Objects.requireNonNull(sessionContext, "sessionContext must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.profiles = Objects.requireNonNull(profiles, "profiles must not be null");
    }

    public Map<String, Object> trustedParameters(Long appId, Long tenantId, CanonicalDataScopeSet scopes, QuerySecurityScopeContract contract) {
        if (appId == null || appId <= 0) {
            throw new IllegalArgumentException("appId must be positive");
        }
        requireTenant(tenantId);
        Objects.requireNonNull(scopes, "scopes must not be null");
        Objects.requireNonNull(contract, "contract");
        LinkedHashMap<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("__appId", appId);
        parameters.put("__tenantId", tenantId);
        if (contract.enforcementMode() == QueryScopeEnforcementMode.SQL_GUARD) {
            parameters.putAll(profiles.require(contract.guardProfileCode()).trustedParameters(scopes));
        }
        return Collections.unmodifiableMap(parameters);
    }

    public void bindDatabasePolicy(
            Connection connection,
            Long tenantId,
            CanonicalDataScopeSet scopes,
            QuerySecurityScopeContract contract
    ) throws SQLException {
        Objects.requireNonNull(connection, "connection must not be null");
        requireTenant(tenantId);
        Objects.requireNonNull(scopes, "scopes must not be null");
        Objects.requireNonNull(contract, "contract must not be null");
        if (contract.enforcementMode() != QueryScopeEnforcementMode.DATABASE_POLICY) {
            throw new IllegalArgumentException("query contract must use DATABASE_POLICY");
        }
        if (!contract.requiredSessionKeys().equals(PostgresSessionContext.approvedKeys())) {
            throw new IllegalArgumentException(
                    "DATABASE_POLICY requiredSessionKeys must match the approved session context"
            );
        }
        sessionContext.set(connection, "app.tenant_id", tenantId.toString());
        sessionContext.set(connection, "app.principal_id", scopes.principalId().toString());
        sessionContext.set(connection, "app.org_ids", postgresLongArray(scopes.orgIds()));
        sessionContext.set(connection, "app.position_ids", postgresLongArray(scopes.positionIds()));
        sessionContext.set(connection, "app.data_scope_grants", canonicalGrantsJson(scopes.grants()));
    }

    public void bindQueryParameter(
            Connection connection,
            PreparedStatement statement,
            int index,
            String name,
            Object value
    ) throws SQLException {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(statement, "statement must not be null");
        if ("__orgIds".equals(name) || "__positionIds".equals(name)) {
            statement.setArray(index, connection.createArrayOf("bigint", listValues(value)));
            return;
        }
        statement.setObject(index, value);
    }

    private String canonicalGrantsJson(List<CanonicalDataScopeGrant> grants) {
        ArrayNode array = objectMapper.createArrayNode();
        for (CanonicalDataScopeGrant grant : grants) {
            ObjectNode node = array.addObject();
            if (grant.bindingId() == null) {
                node.putNull("bindingId");
            } else {
                node.put("bindingId", grant.bindingId());
            }
            node.put("scopeType", grant.scopeType().name());
        }
        return array.toString();
    }

    private static Object[] listValues(Object value) {
        if (!(value instanceof List<?> values)) {
            throw new IllegalArgumentException("trusted PostgreSQL array parameter must be a list");
        }
        return values.toArray();
    }

    private static String postgresLongArray(List<Long> values) {
        return values.stream()
                .map(String::valueOf)
                .collect(java.util.stream.Collectors.joining(",", "{", "}"));
    }

    private static void requireTenant(Long tenantId) {
        if (tenantId == null || tenantId <= 0) {
            throw new IllegalArgumentException("tenantId must be positive");
        }
    }
}
