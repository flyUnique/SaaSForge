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

import io.saasforge.cache.adapter.caffeine.CaffeineCacheLayer;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.adapter.transaction.SpringCacheReadGuard;
import io.saasforge.cache.core.CacheLoadCoordinator;
import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.core.DefaultCacheGateway;
import io.saasforge.cache.core.ResolvedCachePolicy;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class ExchangeNativeMetadataCacheTest {
    private final Clock clock = Clock.systemUTC();
    private final CacheLoadCoordinator loads = new CacheLoadCoordinator(4, Duration.ofSeconds(2));
    private CacheMode mode = CacheMode.LOCAL;
    private final CaffeineCacheLayer local = new CaffeineCacheLayer(clock, 1048576);
    private final NativeMetadataContentCache cache = new NativeMetadataContentCache(new DefaultCacheGateway("test",
            (scene, scope) -> new ResolvedCachePolicy(mode == CacheMode.OFF ? CachePolicy.off()
                    : new CachePolicy(mode, Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ZERO,
                            100, 1048576, 262144, true), mode.name()),
            local, null, loads, new SpringCacheReadGuard(), clock));

    private static final Long OPERATOR_ID = 7001L;
    private static final Instant CREATED_AT = Instant.parse("2026-07-15T01:02:03Z");
    private static final String SHA256 = "a".repeat(64);
    private final AtomicInteger bodies = new AtomicInteger();
    private final AtomicInteger headers = new AtomicInteger();
    private Long owner = 1L;
    private Long ownerTenant = 10L;
    private ExchangeQueryVersion queryState = queryVersion();
    private boolean bodyFailure;
    private boolean missingOwner;

    @AfterEach void cleanup() { TransactionSynchronizationManager.clear(); loads.close(); }
    private <T> T mapper(Class<T> type, java.util.function.Supplier<AbstractVersionEntity> row) {
        return mock(type, call -> {
            String name=call.getMethod().getName();

            if (name.equals("selectExactBodies") || name.equals("selectVisibleVersion") || name.endsWith("Descriptor")) {
                if (name.endsWith("Descriptor")) headers.incrementAndGet(); else { bodies.incrementAndGet(); if (bodyFailure) throw new IllegalStateException("database unavailable"); }
                var entity=row.get();
                try {
                    entity.getClass().getMethod("setOwnerAppId",Long.class).invoke(entity,missingOwner ? null : owner);
                    entity.getClass().getMethod("setOwnerTenantId",Long.class).invoke(entity,ownerTenant);
                    entity.getClass().getMethod("setOwnerScope",String.class).invoke(entity,ownerTenant==null?"APP":"TENANT");
                } catch (NoSuchMethodException ignored) { }
                return name.equals("selectExactBodies") ? List.of(entity) : entity;
            }
            return org.mockito.Answers.RETURNS_DEFAULTS.answer(call);
        });
    }
    private void check(java.util.function.Supplier<?> read) {
        assertThat(read.get()).isNotNull(); assertThat(read.get()).isNotNull(); assertThat(bodies).hasValue(1);
        owner=2L; read.get(); assertThat(bodies).hasValue(2);
        ownerTenant=11L; read.get(); assertThat(bodies).hasValue(3);
        mode=CacheMode.OFF; read.get(); assertThat(bodies).hasValue(4);
        mode=CacheMode.LOCAL; TransactionSynchronizationManager.setActualTransactionActive(true); read.get();
        assertThat(bodies).hasValue(5);
    }
    @Test void queryRuntimeCachesOnlyExactNativeBody() {
        var converter=new QueryEntityConverter();
        var vm=mapper(QueryVersionMapper.class,()->converter.toEntity(queryVersion()));
        var repository=new MybatisExchangeQueryRepository(mock(QueryMapper.class),vm,cache);
        check(()->repository.findVersion(owner,ownerTenant,2101L).orElseThrow());
    }
    @Test void datasourceRuntimeCachesPolicyAndRetainsCredentialHeader() {
        var converter=new DataSourceEntityConverter();
        var vm=mapper(DataSourceVersionMapper.class,()->converter.toEntity(dataSourceVersion()));
        var repository=new MybatisExchangeDataSourceRepository(mock(DataSourceMapper.class),vm,mock(DataSourceTenantGrantMapper.class),cache);
        check(()->repository.findVersion(owner,ownerTenant,3101L).orElseThrow());
    }
    @Test void templateRuntimeCachesNativeDefinition() {
        var converter=new TemplateEntityConverter();
        var vm=mapper(TemplateVersionMapper.class,()->converter.toEntity(templateVersion()));
        var repository=new MybatisExchangeTemplateRepository(mock(TemplateMapper.class),vm,cache);
        check(()->repository.findVersion(owner,ownerTenant,4101L).orElseThrow());
    }
    @Test void queryMutableDraftDigestAndLifecycleAreIndependentOfBusinessVersion() {
        var converter = new QueryEntityConverter();
        var vm = mapper(QueryVersionMapper.class, () -> converter.toEntity(queryState));
        var repository = new MybatisExchangeQueryRepository(mock(QueryMapper.class), vm, cache);
        var first = repository.findVersion(owner, ownerTenant, 2101L).orElseThrow();
        queryState = queryState.editSql("select record_no from archived_record where tenant_id = :tenantId", OPERATOR_ID, CREATED_AT.plusSeconds(1));
        var changed = repository.findVersion(owner, ownerTenant, 2101L).orElseThrow();
        assertThat(changed.sql()).isEqualTo(queryState.sql());
        assertThat(changed.versionNo()).isEqualTo(first.versionNo());
        assertThat(changed.contentDigest()).isNotEqualTo(first.contentDigest());
        assertThat(bodies).hasValue(2);
        queryState = queryState.submit(OPERATOR_ID, CREATED_AT.plusSeconds(2));
        assertThat(repository.findVersion(owner, ownerTenant, 2101L).orElseThrow().status()).isEqualTo(queryState.status());
        assertThat(bodies).hasValue(2);
        queryState = queryState.approve(7002L, CREATED_AT.plusSeconds(3));
        assertThat(repository.findVersion(owner, ownerTenant, 2101L).orElseThrow().status()).isEqualTo(queryState.status());
        queryState = queryState.securityRevoke(7002L, CREATED_AT.plusSeconds(4));
        assertThat(repository.findVersion(owner, ownerTenant, 2101L).orElseThrow().pinnedExecutionAllowed()).isFalse();
        assertThat(bodies).hasValue(2);
    }

    @Test void failedNativeBodySourcePropagatesAndDoesNotCacheAbsence() {
        var converter = new QueryEntityConverter();
        var vm = mapper(QueryVersionMapper.class, () -> converter.toEntity(queryState));
        var repository = new MybatisExchangeQueryRepository(mock(QueryMapper.class), vm, cache);
        bodyFailure = true;
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> repository.findVersion(owner, ownerTenant, 2101L))
                .hasMessageContaining("database unavailable");
        bodyFailure = false;
        assertThat(repository.findVersion(owner, ownerTenant, 2101L)).isPresent();
        assertThat(repository.findVersion(owner, ownerTenant, 2101L)).isPresent();
        assertThat(bodies).hasValue(2);
    }

    @Test void corruptNativeBodyCodecReloadsExactSourceAndRepairsCache() {
        var converter = new QueryEntityConverter();
        var vm = mapper(QueryVersionMapper.class, () -> converter.toEntity(queryState));
        var repository = new MybatisExchangeQueryRepository(mock(QueryMapper.class), vm, cache);
        assertThat(repository.findVersion(owner, ownerTenant, 2101L).orElseThrow()).isEqualTo(queryState);
        var header = converter.toEntity(queryState);
        header.setOwnerAppId(owner); header.setOwnerTenantId(ownerTenant); header.setOwnerScope("TENANT");
        var definition = ExchangeNativeMetadataDefinitions.EXCHANGE_QUERY_VERSION;
        var policy = new CachePolicy(CacheMode.LOCAL, Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ZERO,
                100, 1048576, 262144, true);
        var address = io.saasforge.cache.core.CacheAddress.of("test", definition.scene(),
                io.saasforge.cache.core.CacheDataScope.tenant(owner, ownerTenant), definition.reference().apply(header), "LOCAL");
        var lookup = local.read(address, policy, Duration.ofSeconds(30));
        assertThat(local.putIfCurrent(address, lookup.generation(), new io.saasforge.cache.core.CacheEntry(true,
                "{invalid-json".getBytes(java.nio.charset.StandardCharsets.UTF_8), clock.instant(), clock.instant().plusSeconds(30), 1),
                policy, Duration.ofSeconds(30), Duration.ofSeconds(10))).isTrue();

        assertThat(repository.findVersion(owner, ownerTenant, 2101L).orElseThrow()).isEqualTo(queryState);
        assertThat(repository.findVersion(owner, ownerTenant, 2101L).orElseThrow()).isEqualTo(queryState);
        assertThat(bodies).hasValue(2);
    }

    @Test void oversizedNativeSqlBypassesAdmissionAndAlwaysReturnsOriginalContent() {
        queryState = queryState.editSql("select '" + "x".repeat(300000) + "' as value from record where tenant_id=:tenantId",
                OPERATOR_ID, CREATED_AT.plusSeconds(1));
        var converter = new QueryEntityConverter();
        var vm = mapper(QueryVersionMapper.class, () -> converter.toEntity(queryState));
        var repository = new MybatisExchangeQueryRepository(mock(QueryMapper.class), vm, cache);

        assertThat(repository.findVersion(owner, ownerTenant, 2101L).orElseThrow()).isEqualTo(queryState);
        assertThat(repository.findVersion(owner, ownerTenant, 2101L).orElseThrow()).isEqualTo(queryState);
        assertThat(bodies).hasValue(2);
    }

    @Test void encryptedDatasourceCredentialAndConnectionBindingNeverEnterEncodedCacheValue() {
        var encrypted = ExchangeDataSourceVersion.draft(3101L,3001L,1,ExchangeConfigSource.ONLINE,"POSTGRESQL",
                CredentialMode.ENCRYPTED_DB,null,new io.saasforge.dataexchange.domain.datasource.EncryptedCredentialEnvelope(
                        "secret-ciphertext-marker","secret-iv-marker","secret-key-version-marker"),
                "{\"host\":\"db.internal\",\"port\":5432,\"database\":\"reporting\"}","{\"maxPoolSize\":4}",
                TenantIsolationMode.SQL_GUARD,OPERATOR_ID,CREATED_AT);
        var converter = new DataSourceEntityConverter();
        var vm = mapper(DataSourceVersionMapper.class, () -> converter.toEntity(encrypted));
        var repository = new MybatisExchangeDataSourceRepository(mock(DataSourceMapper.class), vm, mock(DataSourceTenantGrantMapper.class), cache);
        assertThat(repository.findVersion(owner,ownerTenant,3101L).orElseThrow()).isEqualTo(encrypted);
        var header = converter.toEntity(encrypted); header.setOwnerAppId(owner); header.setOwnerTenantId(ownerTenant); header.setOwnerScope("TENANT");
        var definition=ExchangeNativeMetadataDefinitions.EXCHANGE_DATA_SOURCE;
        var reference=definition.reference().apply(header);
        var policy=new CachePolicy(CacheMode.LOCAL,Duration.ofSeconds(10),Duration.ofSeconds(30),Duration.ZERO,100,1048576,262144,true);
        var address=io.saasforge.cache.core.CacheAddress.of("test",definition.scene(),io.saasforge.cache.core.CacheDataScope.tenant(owner,ownerTenant),reference,"LOCAL");
        var stored=local.read(address,policy,Duration.ofSeconds(30)).entry();
        assertThat(stored).isNotNull();
        String encoded=new String(stored.bytes(),java.nio.charset.StandardCharsets.UTF_8);
        assertThat(encoded).contains("resource_policy").doesNotContain("secret-ciphertext-marker","secret-iv-marker",
                "secret-key-version-marker","db.internal","connection_config","credential_mode","created_by","DRAFT");
    }

    @Test void appSharedContentUsesActualAppOwnerAcrossTwoAuthorizedCallers() {
        ownerTenant = null;
        var converter = new QueryEntityConverter();
        var vm = mapper(QueryVersionMapper.class, () -> converter.toEntity(queryState));
        var repository = new MybatisExchangeQueryRepository(mock(QueryMapper.class), vm, cache);
        assertThat(repository.findVersion(owner,20L,2101L)).isPresent();
        assertThat(repository.findVersion(owner,21L,2101L)).isPresent();
        assertThat(bodies).hasValue(1);
        assertThat(headers).hasValue(2);
    }

    @Test void missingNativeOwnerBypassesBodyCacheWithoutInventingDefaultApp() {
        missingOwner = true;
        var converter = new QueryEntityConverter();
        var vm = mapper(QueryVersionMapper.class, () -> converter.toEntity(queryState));
        var repository = new MybatisExchangeQueryRepository(mock(QueryMapper.class), vm, cache);
        assertThat(repository.findVersion(owner,ownerTenant,2101L)).isPresent();
        assertThat(repository.findVersion(owner,ownerTenant,2101L)).isPresent();
        assertThat(bodies).hasValue(2);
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
    @Test void persistenceConfigurationActuallyInjectsSharedNativeCache() {
        var source = mock(javax.sql.DataSource.class);
        var sqlConfiguration = new org.apache.ibatis.session.Configuration();
        sqlConfiguration.setEnvironment(new org.apache.ibatis.mapping.Environment("test", new org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory(),source));
        var factory = new org.apache.ibatis.session.SqlSessionFactoryBuilder().build(sqlConfiguration);
        var runner = new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(
                        io.saasforge.dataexchange.autoconfigure.DataExchangeMetadataCacheAutoConfiguration.class,
                        io.saasforge.dataexchange.autoconfigure.DataExchangePersistenceAutoConfiguration.class))
                .withBean(org.apache.ibatis.session.SqlSessionFactory.class, () -> factory)
                .withBean(javax.sql.DataSource.class, () -> source)
                .withBean(tools.jackson.databind.ObjectMapper.class, () -> new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build())
                .withBean(io.saasforge.cache.adapter.metadata.NativeMetadataContentCache.class, () -> cache)
                .withBean(io.saasforge.security.AppContextResolver.class, () -> id -> new io.saasforge.security.AppContext(id,"app-"+id,"App",0L));
        var converter = new QueryEntityConverter();
        var vm = mapper(QueryVersionMapper.class, () -> converter.toEntity(queryVersion()));
        runner = runner.withBean("queryVersionMapper", io.saasforge.dataexchange.adapter.persistence.mybatis.QueryVersionMapper.class, () -> vm);
        runner = runner.withBean("templateVersionMapper", io.saasforge.dataexchange.adapter.persistence.mybatis.TemplateVersionMapper.class, () -> mock(io.saasforge.dataexchange.adapter.persistence.mybatis.TemplateVersionMapper.class));
        runner = runner.withBean("dataSourceVersionMapper", io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceVersionMapper.class, () -> mock(io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceVersionMapper.class));
        runner = runner.withBean("exchangeInstallationCandidateMapper", io.saasforge.dataexchange.adapter.persistence.mybatis.ExchangeInstallationCandidateMapper.class, () -> mock(io.saasforge.dataexchange.adapter.persistence.mybatis.ExchangeInstallationCandidateMapper.class));
        runner = runner.withBean(ExportAcceptanceMapper.class, () -> mock(ExportAcceptanceMapper.class));
        runner = runner.withBean("dataSourceMapper", io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceMapper.class, () -> mock(io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceMapper.class));
        runner = runner.withBean("templateMapper", io.saasforge.dataexchange.adapter.persistence.mybatis.TemplateMapper.class, () -> mock(io.saasforge.dataexchange.adapter.persistence.mybatis.TemplateMapper.class));
        runner = runner.withBean("queryMapper", io.saasforge.dataexchange.adapter.persistence.mybatis.QueryMapper.class, () -> mock(io.saasforge.dataexchange.adapter.persistence.mybatis.QueryMapper.class));
        runner = runner.withBean("queryVersionBindingMapper", io.saasforge.dataexchange.adapter.persistence.mybatis.QueryVersionBindingMapper.class, () -> mock(io.saasforge.dataexchange.adapter.persistence.mybatis.QueryVersionBindingMapper.class));
        runner = runner.withBean("dataSourceTenantGrantMapper", io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceTenantGrantMapper.class, () -> mock(io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceTenantGrantMapper.class));
        runner = runner.withBean("dataSourceConfigurationRevisionMapper", io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceConfigurationRevisionMapper.class, () -> mock(io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceConfigurationRevisionMapper.class));
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            var wired = context.getBean(io.saasforge.dataexchange.application.port.ExchangeQueryRepository.class);
            assertThat(wired.findVersion(owner,ownerTenant,2101L)).isPresent();
            assertThat(wired.findVersion(owner,ownerTenant,2101L)).isPresent();
            assertThat(bodies).hasValue(1);
            assertThat(context.getBeansOfType(io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition.class)).hasSize(3);
        });
    }
}
