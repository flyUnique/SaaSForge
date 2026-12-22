package io.saasforge.dataexchange.adapter.persistence.mybatis;

import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.EncryptedCredentialEnvelope;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceTenantGrant;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.security.DataScopeType;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.dataexchange.domain.template.ImportCommitMode;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExchangeEntityConverterTest {

    private static final Instant CREATED_AT = Instant.parse("2026-07-15T01:02:03Z");
    private static final Instant SUBMITTED_AT = Instant.parse("2026-07-15T01:03:03Z");
    private static final Instant DECIDED_AT = Instant.parse("2026-07-15T01:04:03Z");
    private static final Long APP_ID = 2L;
    private static final String SHA256 = "a".repeat(64);

    @Test
    void dataSourceValuesRoundTripWithoutPuttingSecretsInJson() {
        DataSourceEntityConverter converter = new DataSourceEntityConverter();
        ExchangeDataSource dataSource = ExchangeDataSource.create(101L, APP_ID, "reporting", MetadataScope.APP, null, CREATED_AT).publish(111L, SUBMITTED_AT);
        ExchangeDataSourceVersion version = ExchangeDataSourceVersion.draft(
                111L,
                101L,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "reporting-primary",
                "{\"host\":\"db.internal\",\"port\":5432,\"database\":\"reporting\"}",
                "{\"maxPoolSize\":4}",
                TenantIsolationMode.SQL_GUARD,
                1L,
                CREATED_AT
        ).submit(2L, SUBMITTED_AT).approve(3L, DECIDED_AT);
        ExchangeDataSourceTenantGrant grant = ExchangeDataSourceTenantGrant.create(
                121L, 101L, 9L, 3L, CREATED_AT
        );

        assertThat(converter.toDomain(converter.toEntity(APP_ID, dataSource))).isEqualTo(dataSource);
        assertThat(converter.toDomain(converter.toEntity(version))).isEqualTo(version);
        assertThat(converter.toDomain(converter.toEntity(grant))).isEqualTo(grant);
        assertThat(converter.toEntity(version).getConnectionConfigJson()).doesNotContain("password", "secret");
    }

    @Test
    void encryptedCredentialEnvelopeRoundTripsThroughDedicatedColumns() {
        DataSourceEntityConverter converter = new DataSourceEntityConverter();
        EncryptedCredentialEnvelope envelope = new EncryptedCredentialEnvelope(
                "ciphertext-material",
                "initialization-vector",
                "key-v2"
        );
        ExchangeDataSourceVersion version = ExchangeDataSourceVersion.draft(
                112L,
                101L,
                2,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.ENCRYPTED_DB,
                null,
                envelope,
                "{\"host\":\"db.internal\",\"port\":5432,\"database\":\"reporting\"}",
                "{\"maxPoolSize\":4}",
                TenantIsolationMode.SQL_GUARD,
                1L,
                CREATED_AT
        );

        DataSourceVersionEntity entity = converter.toEntity(version);
        assertThat(entity.getConfigRef()).isNull();
        assertThat(entity.getSecretCiphertext()).isEqualTo(envelope.ciphertext());
        assertThat(entity.getSecretIv()).isEqualTo(envelope.iv());
        assertThat(entity.getSecretKeyVersion()).isEqualTo(envelope.keyVersion());
        assertThat(converter.toDomain(entity)).isEqualTo(version);
    }

    @Test
    void queryValuesAndApprovalAuditRoundTrip() {
        QueryEntityConverter converter = new QueryEntityConverter();
        ExchangeQuery query = ExchangeQuery.create(201L, APP_ID, "record-export", MetadataScope.TENANT, 9L, CREATED_AT).publish(211L, DECIDED_AT);
        ExchangeQueryVersion version = ExchangeQueryVersion.draft(211L, 201L, 3, ExchangeConfigSource.CODE, "select record_no, display_name from record where tenant_id = :tenantId", QueryDataScope.TENANT, 101L, 111L, SHA256, new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("public.records"), "a".repeat(64), java.util.Set.of(), "first-phase-v1", null), "{\"type\":\"object\"}", "{\"type\":\"array\"}", 500000, 60, 1L, CREATED_AT).submit(2L, SUBMITTED_AT).approve(3L, DECIDED_AT);

        assertThat(converter.toDomain(converter.toEntity(APP_ID, query))).isEqualTo(query);
        assertThat(converter.toDomain(converter.toEntity(version))).isEqualTo(version);
    }

    @Test
    void querySecurityScopeContractRoundTripsWithItsCanonicalDigest() {
        QueryEntityConverter converter = new QueryEntityConverter();
        QuerySecurityScopeContract contract = new QuerySecurityScopeContract(
                "record:record", 1, QueryScopeEnforcementMode.DATABASE_POLICY,
                Set.of(DataScopeType.DEPARTMENT), List.of("reporting.record_fact"),
                SHA256, Set.of("app.tenant_id"), null
        );
        ExchangeQueryVersion version = ExchangeQueryVersion.draft(
                211L, 201L, 3, ExchangeConfigSource.ONLINE,
                "select record_id as record_id from reporting.record_fact", QueryDataScope.TENANT,
                101L, 111L, SHA256, contract, "{\"type\":\"object\"}",
                "[{\"name\":\"record_id\",\"type\":\"integer\",\"sensitive\":false}]",
                1000, 60, 1L, CREATED_AT
        );

        QueryVersionEntity entity = converter.toEntity(version);

        assertThat(entity.getSecurityScopeContractJson()).isEqualTo(contract.canonicalJson());
        assertThat(entity.getSecurityScopeContractDigest()).isEqualTo(contract.contentDigest());
        assertThat(converter.toDomain(entity)).isEqualTo(version);
    }

    @Test
    void templateValuesAndRejectedAuditRoundTrip() {
        TemplateEntityConverter converter = new TemplateEntityConverter();
        ExchangeTemplate template = ExchangeTemplate.create(301L, APP_ID, "record-import", ExchangeDirection.IMPORT, MetadataScope.TENANT, 9L, CREATED_AT).publish(311L, DECIDED_AT);
        ExchangeTemplateVersion version = ExchangeTemplateVersion.draft(
                311L,
                301L,
                2,
                ExchangeConfigSource.ONLINE,
                ExchangeProcessingMode.STRICT_TEMPLATE,
                "FILE-TEMPLATE-001",
                null,
                "record-import-handler",
                ImportCommitMode.ATOMIC,
                ImportExecutionMode.REQUIRE_CONFIRMATION,
                "{\"sheet\":\"Records\"}",
                100000,
                600,
                1L,
                CREATED_AT
        ).submit(2L, SUBMITTED_AT).reject(3L, DECIDED_AT);

        assertThat(converter.toDomain(converter.toEntity(APP_ID, template))).isEqualTo(template);
        assertThat(converter.toDomain(converter.toEntity(version))).isEqualTo(version);
    }

    @Test
    void persistenceBoundaryRejectsSensitiveConnectionJson() {
        assertThatThrownBy(() -> ExchangeDataSourceVersion.draft(
                112L,
                101L,
                2,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "reporting-primary",
                "{\"host\":\"db.internal\",\"password\":\"raw-secret\"}",
                "{}",
                TenantIsolationMode.SQL_GUARD,
                1L,
                CREATED_AT
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("connectionConfigJson");
    }

    @Test
    void directVersionLookupsJoinStableResourcesAndDataSourceGrant() throws Exception {
        assertSelectContains(
                DataSourceVersionMapper.class.getMethod("selectVisibleVersion", Long.class, Long.class, Long.class),
                "join exchange_data_source",
                "d.app_id = #{appId}",
                "exchange_data_source_tenant_grant",
                "g.tenant_id = #{tenantId}"
        );
        assertSelectContains(
                QueryVersionMapper.class.getMethod("selectVisibleVersion", Long.class, Long.class, Long.class),
                "join exchange_query",
                "q.app_id = #{appId}",
                "ds.app_id = q.app_id"
        );
        assertSelectContains(
                TemplateVersionMapper.class.getMethod("selectVisibleVersion", Long.class, Long.class, Long.class),
                "join exchange_template",
                "t.app_id = #{appId}",
                "ds.app_id = t.app_id"
        );
    }

    private static void assertSelectContains(Method method, String... fragments) {
        Select select = method.getAnnotation(Select.class);
        assertThat(select).isNotNull();
        assertThat(String.join(" ", select.value())).contains(fragments);
    }
}
