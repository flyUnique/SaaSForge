package io.saasforge.dataexchange.adapter.sql.jdbc;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.port.SqlValidationRequest;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JdbcSqlSafetyValidatorTest {

    private static final Instant NOW = Instant.parse("2026-07-15T08:00:00Z");
    private static final String RESOURCE_POLICY = """
            {
              "schemas": ["reporting"],
              "tables": ["reporting.record", "reporting.record_order"],
              "views": ["reporting.record_view"],
              "functions": ["lower", "count"]
            }
            """;
    private static final String RECORD_OUTPUT_SCHEMA = """
            [{"name":"record_id","type":"integer"}]
            """;

    private final JdbcSqlSafetyValidator validator = new JdbcSqlSafetyValidator(
            new tools.jackson.databind.json.JsonMapper()
    );

    @ParameterizedTest
    @ValueSource(strings = {"__principalId", "__userId", "__actorId"})
    void publicDelegationRefusesPersonalAndUnknownTrustedParameters(String name) {
        assertThat(validator.supportsIndependentShare("select 1 where owner_id=:" + name)).isFalse();
    }

    @Test
    void publicDelegationUsesTheExistingSqlScannerRatherThanMatchingQuotedTextOrComments() {
        assertThat(validator.supportsIndependentShare(
                "select ':__principalId' as label from reporting.record where tenant_id=:__tenantId "
                        + "and :__allScope=true /* :__userId */ -- :__actorId\n")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "insert into reporting.record(id) values (1)",
            "update reporting.record set name = 'x'",
            "delete from reporting.record",
            "merge into reporting.record c using reporting.record_view v on c.id=v.id "
                    + "when matched then update set name='x'",
            "create table reporting.leaked(id bigint)",
            "alter table reporting.record add column leaked text",
            "drop table reporting.record",
            "truncate table reporting.record",
            "call reporting.refresh_record()",
            "copy reporting.record to '/tmp/leak'",
            "begin",
            "commit",
            "set role reporting_admin",
            "show search_path",
            "explain select c.id from reporting.record c",
            "values (1)"
    })
    void rejectsEveryNonSelectStatementClass(String sql) {
        assertInvalid(sql, QueryDataScope.PLATFORM, TenantIsolationMode.DATABASE_POLICY);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "select c.id from reporting.record c;",
            "select c.id from reporting.record c; select c.id from reporting.record c",
            "select c.id from reporting.record c -- comment",
            "select /* comment */ c.id from reporting.record c",
            "select c.id from reporting.record c where c.name = $$body$$",
            "select $body$payload$body$ as literal_value",
            "select $tag_1$payload$tag_1$ as literal_value",
            "select c.id into temporary leaked from reporting.record c",
            "select c.id from reporting.record c for update",
            "select c.id from reporting.record c for share",
            "select c.id from reporting.record c for no key update",
            "select c.id from reporting.record c for key share"
    })
    void rejectsStatementBoundariesCommentsDollarBodiesIntoAndLocks(String sql) {
        assertInvalid(sql, QueryDataScope.PLATFORM, TenantIsolationMode.DATABASE_POLICY);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "select * from reporting.record c",
            "select c.* from reporting.record c",
            "select \"id\" from reporting.record c",
            "select c.id from \"reporting\".record c",
            "select c.id from reporting.\"record\" c",
            "select c.id as \"recordId\" from reporting.record c",
            "select c.id from :relation c",
            "select c.id from ${relation} c",
            "select c.id from reporting.record c where c.id = ?",
            "declare tenant_id bigint",
            "select @tenant_id as tenant_id"
    })
    void rejectsWildcardsQuotedOrDynamicIdentifiersAndVariables(String sql) {
        assertInvalid(sql, QueryDataScope.PLATFORM, TenantIsolationMode.DATABASE_POLICY);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "select p.oid from pg_catalog.pg_class p",
            "select c.id from private.record c",
            "select c.id from reporting.unlisted c",
            "select c.id from record c",
            "select pg_read_file('/etc/passwd') as content",
            "select current_setting('app.tenant_id') as tenant_id",
            "select current_user as session_identity",
            "select session_user as session_identity",
            "select current_role as session_identity",
            "select current_catalog as catalog_name",
            "select current_schema as schema_name",
            "with exposed as (select u.id from reporting.unlisted u) "
                    + "select e.id from exposed e",
            "with changed as (delete from reporting.record returning id) "
                    + "select c.id from changed c"
    })
    void rejectsEveryUnlistedPhysicalResourceAndUnsafeCteComponent(String sql) {
        assertInvalid(sql, QueryDataScope.PLATFORM, TenantIsolationMode.DATABASE_POLICY);
    }

    @Test
    void acceptsExplicitReadOnlySelectCteSetAndSubqueryWhenEveryResourceIsAllowed() {
        assertValid("""
                with active as (
                    select c.id, lower(c.name) as normalized_name
                    from reporting.record c
                    where c.status = :status
                )
                select a.id as record_id, a.normalized_name
                from active a
                union all
                select v.id as record_id, lower(v.name) as normalized_name
                from reporting.record_view v
                where v.status = :status
                """, QueryDataScope.PLATFORM, TenantIsolationMode.DATABASE_POLICY);

        assertValid("""
                select c.id as record_id,
                       (select count(o.id) from reporting.record_order o where o.record_id = c.id)
                           as order_count
                from reporting.record c
                """, QueryDataScope.PLATFORM, TenantIsolationMode.DATABASE_POLICY);
        assertValid("select ':not -- a comment' as literal_value",
                QueryDataScope.PLATFORM, TenantIsolationMode.DATABASE_POLICY);
    }

    @Test
    void databasePolicyAndTenantDedicatedDoNotRequireInlineTenantPredicate() {
        String sql = "select c.id from reporting.record c where c.status = :status";

        assertValid(sql, QueryDataScope.TENANT, TenantIsolationMode.DATABASE_POLICY);
        assertValid(sql, QueryDataScope.TENANT, TenantIsolationMode.TENANT_DEDICATED);
    }

    @Test
    void sqlGuardAcceptsOnlyConjunctiveQualifiedTrustedTenantPredicatesForEveryRelation() {
        assertValid("""
                select c.id
                from reporting.record c
                where c.tenant_id = :__tenantId
                  and (c.status = :status or c.status = :fallbackStatus)
                """, QueryDataScope.TENANT, TenantIsolationMode.SQL_GUARD);
        assertValid("""
                select c.id
                from reporting.record c
                join reporting.record_order o on o.record_id = c.id
                where c.tenant_id = :__tenantId
                  and o.tenant_id = :__tenantId
                """, QueryDataScope.TENANT, TenantIsolationMode.SQL_GUARD);
        assertValid("""
                with guarded as (
                    select c.id from reporting.record c
                    where c.tenant_id = :__tenantId
                )
                select g.id from guarded g
                """, QueryDataScope.TENANT, TenantIsolationMode.SQL_GUARD);
        assertValid("""
                select c.id from reporting.record c
                where c.tenant_id = :__tenantId
                union all
                select v.id from reporting.record_view v
                where v.tenant_id = :__tenantId
                """, QueryDataScope.TENANT, TenantIsolationMode.SQL_GUARD);
        assertValid("""
                select c.id
                from reporting.record c
                join (
                    reporting.record nested_record
                    join reporting.record_order o on o.record_id = nested_record.id
                ) on nested_record.id = c.id
                where c.tenant_id = :__tenantId
                  and nested_record.tenant_id = :__tenantId
                  and o.tenant_id = :__tenantId
                """, QueryDataScope.TENANT, TenantIsolationMode.SQL_GUARD);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "select c.id from reporting.record c",
            "select c.id from reporting.record c where tenant_id = :__tenantId",
            "select c.id from reporting.record c where record.tenant_id = :__tenantId",
            "select c.id from reporting.record c where c.tenant_id = :tenantId",
            "select c.id from reporting.record c where c.tenant_id = 9",
            "select c.id from reporting.record c "
                    + "where c.tenant_id = :__tenantId or c.status = 'ACTIVE'",
            "select c.id from reporting.record c "
                    + "where (c.tenant_id = :__tenantId and c.status = 'ACTIVE') or c.is_admin",
            "select c.id from reporting.record c "
                    + "join reporting.record_order o on o.record_id = c.id "
                    + "where c.tenant_id = :__tenantId",
            "select c.id from reporting.record c "
                    + "where c.tenant_id = :__tenantId and exists "
                    + "(select 1 from reporting.record_order o where o.record_id = c.id)",
            "with unguarded as (select c.id from reporting.record c) "
                    + "select u.id from unguarded u",
            "select c.id from reporting.record c "
                    + "join (reporting.record hidden "
                    + "join reporting.record_order o on o.record_id = hidden.id) "
                    + "on hidden.id = c.id "
                    + "where c.tenant_id = :__tenantId and o.tenant_id = :__tenantId",
            "select duplicate_alias.id from reporting.record duplicate_alias "
                    + "join reporting.record_order duplicate_alias "
                    + "on duplicate_alias.record_id = duplicate_alias.id "
                    + "where duplicate_alias.tenant_id = :__tenantId"
    })
    void sqlGuardRejectsMissingAmbiguousAlternateOrBypassableTenantPredicates(String sql) {
        assertInvalid(sql, QueryDataScope.TENANT, TenantIsolationMode.SQL_GUARD);
    }

    @Test
    void validationRequestToStringNeverExposesSql() {
        SqlValidationRequest request = request(
                "select 'sensitive-marker' as literal_value",
                QueryDataScope.PLATFORM,
                TenantIsolationMode.DATABASE_POLICY
        );

        assertThat(request.toString())
                .doesNotContain("select", "sensitive-marker")
                .contains("dataScope=PLATFORM", "dataSourceVersionId=201");
    }

    @Test
    void acceptsOnlyExplicitUniqueOutputAliasesMatchingPublishedSchema() {
        assertThat(validator.validate(outputRequest(
                "select c.id as record_id from reporting.record c",
                RECORD_OUTPUT_SCHEMA
        )).valid()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "select c.id from reporting.record c",
            "select c.id as record_id, c.tenant_id as record_id from reporting.record c",
            "select c.id as tenant_id from reporting.record c",
            "select c.id as record_id, c.status as status from reporting.record c",
            "with active as (select c.id from reporting.record c) "
                    + "select a.id as record_id from active a"
    })
    void rejectsUnaliasedDuplicateMissingOrExtraPublishedOutputColumns(String sql) {
        assertThat(validator.validate(outputRequest(sql, RECORD_OUTPUT_SCHEMA)).valid()).isFalse();
    }

    @Test
    void rejectsEmptyObjectOutputSchemaForAQueryThatProducesColumns() {
        assertThat(validator.validate(outputRequest(
                "select c.id as record_id from reporting.record c",
                "{}"
        )).valid()).isFalse();
    }

    @Test
    void outputContractAcceptsDeclaredSensitivityButRejectsUnknownKeysAndNonBooleanFlags() {
        assertThatCode(() -> SqlOutputContract.parse(
                new tools.jackson.databind.json.JsonMapper(), "[{\"name\":\"amount\",\"type\":\"number\",\"sensitive\":false}]"
        )).doesNotThrowAnyException();
        assertThatThrownBy(() -> SqlOutputContract.parse(
                new tools.jackson.databind.json.JsonMapper(), "[{\"name\":\"amount\",\"type\":\"number\",\"formatter\":\"js\"}]"
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SqlOutputContract.parse(
                new tools.jackson.databind.json.JsonMapper(), "[{\"name\":\"amount\",\"type\":\"number\",\"sensitive\":\"false\"}]"
        )).isInstanceOf(IllegalArgumentException.class);
    }

    private void assertValid(
            String sql,
            QueryDataScope dataScope,
            TenantIsolationMode isolationMode
    ) {
        assertThat(validator.validate(request(sql, dataScope, isolationMode)).valid()).isTrue();
    }

    private void assertInvalid(
            String sql,
            QueryDataScope dataScope,
            TenantIsolationMode isolationMode
    ) {
        assertThat(validator.validate(request(sql, dataScope, isolationMode)).valid()).isFalse();
    }

    private SqlValidationRequest request(
            String sql,
            QueryDataScope dataScope,
            TenantIsolationMode isolationMode
    ) {
        return new SqlValidationRequest(sql, dataScope, dataSourceVersion(isolationMode));
    }

    private SqlValidationRequest outputRequest(String sql, String outputSchemaJson) {
        return new SqlValidationRequest(
                sql,
                QueryDataScope.PLATFORM,
                dataSourceVersion(TenantIsolationMode.DATABASE_POLICY),
                outputSchemaJson
        );
    }

    private ExchangeDataSourceVersion dataSourceVersion(TenantIsolationMode isolationMode) {
        return ExchangeDataSourceVersion.draft(
                201L,
                101L,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "saasforge.data-exchange.sources.reporting-hk",
                "{}",
                RESOURCE_POLICY,
                isolationMode,
                701L,
                NOW
        );
    }
}
