package io.saasforge.dataexchange.adapter.sql.jdbc;

import io.saasforge.dataexchange.application.port.SqlValidationRequest;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceSecurityPolicyDigest;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.security.DataScopeType;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class MultiDatabaseSqlSafetyTest {
    private final JdbcSqlSafetyValidator validator = new JdbcSqlSafetyValidator(new JsonMapper());

    @ParameterizedTest
    @ValueSource(strings = {"MYSQL", "CLICKHOUSE"})
    void validatesDepartmentInGuardWithoutAcceptingBypass(String type) {
        ExchangeDataSourceVersion source = source(type);
        QuerySecurityScopeContract contract = new QuerySecurityScopeContract("bi:dataset", 1,
                QueryScopeEnforcementMode.SQL_GUARD, Set.of(DataScopeType.DEPARTMENT),
                List.of("reporting.record"), ExchangeDataSourceSecurityPolicyDigest.calculate(source),
                Set.of(), "first-phase-v1");
        String sql = "select r.id as id from reporting.record r where r.tenant_id = :__tenantId"
                + " and r.org_id in (:__orgIds)";
        assertThat(validator.validate(new SqlValidationRequest(sql, QueryDataScope.TENANT, source,
                null, contract, null)).valid()).isTrue();
        assertThat(validator.validate(new SqlValidationRequest(sql + " or true", QueryDataScope.TENANT,
                source, null, contract, null)).valid()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "select r.id as id from reporting.record r settings readonly=0",
            "select r.id as id from reporting.record r format CSV",
            "select url('http://example.invalid') as id",
            "select sleep(10) as id",
            "select get_lock('x', 10) as id",
            "select /*!50000 sleep(10) */ r.id as id from reporting.record r",
            "select @x := 1 as id"
    })
    void rejectsEscapeSyntaxAndSideEffectsEvenWhenFunctionIsAllowlisted(String sql) {
        for (String type : List.of("MYSQL", "CLICKHOUSE")) {
            assertThat(validator.validate(new SqlValidationRequest(sql, QueryDataScope.PLATFORM,
                    source(type))).valid()).as(type + ": " + sql).isFalse();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {" and 0 || 1", " and false || true"})
    void rejectsMysqlDisjunctionWhoseParserPrecedenceDiffers(String suffix) {
        var version = source("MYSQL");
        var contract = new QuerySecurityScopeContract("bi:dataset", 1,
                QueryScopeEnforcementMode.SQL_GUARD, Set.of(DataScopeType.DEPARTMENT),
                List.of("reporting.record"), ExchangeDataSourceSecurityPolicyDigest.calculate(version),
                Set.of(), "first-phase-v1");
        String sql = "select r.id as id from reporting.record r where r.tenant_id=:__tenantId"
                + " and r.org_id in (:__orgIds)" + suffix;
        assertThat(validator.validate(new SqlValidationRequest(sql, QueryDataScope.TENANT, version,
                null, contract, null)).valid()).isFalse();
    }

    private static ExchangeDataSourceVersion source(String type) {
        return ExchangeDataSourceVersion.draft(201L, 101L, 1, ExchangeConfigSource.ONLINE,
                type, CredentialMode.CONFIG_REF, "saasforge.data-exchange.sources.reader", "{}",
                "{\"schemas\":[\"reporting\"],\"tables\":[\"reporting.record\"],"
                        + "\"functions\":[\"url\",\"sleep\",\"get_lock\"]}",
                TenantIsolationMode.SQL_GUARD, 701L, Instant.parse("2026-11-05T00:00:00Z"));
    }
}
