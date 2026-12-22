package io.saasforge.dataexchange.adapter.persistence.mybatis;

import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class MybatisExchangeRepositoryAppScopeTest {

    private static final Long APP_ID = 2L;
    private static final Long OPERATOR_ID = 7001L;
    private static final Instant CREATED_AT = Instant.parse("2026-07-15T01:02:03Z");
    private static final String SHA256 = "a".repeat(64);

    @Test
    void dataSourceRepositoryRejectsVersionInsertWhenParentResourceIsOutsideAppScope() {
        MybatisExchangeDataSourceRepository repository = new MybatisExchangeDataSourceRepository(
                mock(DataSourceMapper.class),
                mock(DataSourceVersionMapper.class),
                mock(DataSourceTenantGrantMapper.class)
        );

        assertThatThrownBy(() -> repository.createVersion(APP_ID, dataSourceVersion()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("app");
    }

    @Test
    void queryRepositoryRejectsVersionInsertWhenParentResourceIsOutsideAppScope() {
        MybatisExchangeQueryRepository repository = new MybatisExchangeQueryRepository(
                mock(QueryMapper.class),
                mock(QueryVersionMapper.class)
        );

        assertThatThrownBy(() -> repository.createVersion(APP_ID, queryVersion()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("app");
    }

    @Test
    void templateRepositoryRejectsVersionInsertWhenParentResourceIsOutsideAppScope() {
        MybatisExchangeTemplateRepository repository = new MybatisExchangeTemplateRepository(
                mock(TemplateMapper.class),
                mock(TemplateVersionMapper.class)
        );

        assertThatThrownBy(() -> repository.createVersion(APP_ID, templateVersion()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("app");
    }

    private static ExchangeDataSourceVersion dataSourceVersion() {
        return ExchangeDataSourceVersion.draft(
                3101L,
                3001L,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "reporting-primary",
                "{\"host\":\"db.internal\",\"port\":5432,\"database\":\"reporting\"}",
                "{\"maxPoolSize\":4}",
                TenantIsolationMode.SQL_GUARD,
                OPERATOR_ID,
                CREATED_AT
        );
    }

    private static ExchangeQueryVersion queryVersion() {
        return ExchangeQueryVersion.draft(2101L, 2001L, 1, ExchangeConfigSource.ONLINE, "select record_no from record where tenant_id = :tenantId", QueryDataScope.TENANT, 3001L, 3101L, SHA256, new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("public.records"), "a".repeat(64), java.util.Set.of(), "first-phase-v1", null), "{\"type\":\"object\"}", "[{\"name\":\"record_no\",\"type\":\"string\",\"sensitive\":false}]", 1000, 60, OPERATOR_ID, CREATED_AT);
    }

    private static ExchangeTemplateVersion templateVersion() {
        return ExchangeTemplateVersion.draft(
                4101L,
                4001L,
                1,
                ExchangeConfigSource.ONLINE,
                ExchangeProcessingMode.STRICT_TEMPLATE,
                "FILE-TEMPLATE-001",
                null,
                "record-import-handler",
                null,
                null,
                "{\"sheet\":\"Records\"}",
                100000,
                600,
                OPERATOR_ID,
                CREATED_AT
        );
    }
}
