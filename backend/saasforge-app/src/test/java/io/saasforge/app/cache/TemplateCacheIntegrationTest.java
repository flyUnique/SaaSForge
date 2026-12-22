package io.saasforge.app.cache;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.ai.adapter.persistence.mybatis.AiPromptTemplateEntityConverter;
import io.saasforge.ai.adapter.persistence.mybatis.AiPromptTemplateMapper;
import io.saasforge.ai.adapter.persistence.mybatis.MybatisPlusAiPromptTemplateRepository;
import io.saasforge.cache.adapter.caffeine.CaffeineCacheLayer;
import io.saasforge.cache.adapter.redis.RedisCacheLayer;
import io.saasforge.cache.adapter.transaction.SpringCacheReadGuard;
import io.saasforge.cache.core.CacheLoadCoordinator;
import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.core.CachePolicyResolver;
import io.saasforge.cache.core.DefaultCacheGateway;
import io.saasforge.cache.core.ResolvedCachePolicy;
import io.saasforge.notification.adapter.persistence.mybatis.InboxMessageMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageChannelAccountMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageDeliveryMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageEventRuleMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageRequestMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageTemplateMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MybatisPlusNotificationRepository;
import io.saasforge.notification.adapter.persistence.mybatis.NotificationEntityConverter;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageTemplateStatus;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

@Testcontainers
class TemplateCacheIntegrationTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
    JdbcTemplate jdbc;
    DriverManagerDataSource dataSource;
    SqlSessionTemplate sessions;
    SqlCounter counter;
    RedissonClient redis;
    CacheLoadCoordinator loads;
    MybatisPlusAiPromptTemplateRepository ai;
    MybatisPlusNotificationRepository messages;

    @BeforeEach void setup() throws Exception {
        dataSource = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("drop schema public cascade");
        jdbc.execute("create schema public");
        io.saasforge.testsupport.PlatformSchemaFixture.initialize(dataSource);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(dataSource, 1L, 10L);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(dataSource, 1L, 20L);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(dataSource, 2L, 10L);
        counter = new SqlCounter();
        var configuration = new MybatisConfiguration();
        configuration.addMapper(AiPromptTemplateMapper.class);
        configuration.addMapper(MessageTemplateMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource); factory.setConfiguration(configuration);
        var optimistic = new MybatisPlusInterceptor();
        optimistic.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
        factory.setPlugins(counter, optimistic);
        assertThat(configuration.getLocalCacheScope()).isEqualTo(org.apache.ibatis.session.LocalCacheScope.SESSION);
        sessions = new SqlSessionTemplate(factory.getObject());
        var config = new Config();
        config.useSingleServer().setAddress("redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
        redis = Redisson.create(config);
        redis.getKeys().flushdb();
        loads = new CacheLoadCoordinator(8, Duration.ofSeconds(3));
    }

    @AfterEach void close() {
        if (loads != null) loads.close();
        if (redis != null) redis.shutdown();
    }

    void mode(CacheMode mode) {
        CachePolicyResolver resolver = (scene, scope) -> new ResolvedCachePolicy(
                new CachePolicy(mode, Duration.ofSeconds(20), Duration.ofSeconds(30), Duration.ZERO,
                        100, 1048576, 1048576, true), "test");
        var gateway = new DefaultCacheGateway("test", resolver, new CaffeineCacheLayer(Clock.systemUTC(), 4194304),
                new RedisCacheLayer(redis, Clock.systemUTC()), loads, new SpringCacheReadGuard(), Clock.systemUTC());
        ai = new MybatisPlusAiPromptTemplateRepository(sessions.getMapper(AiPromptTemplateMapper.class),
                new AiPromptTemplateEntityConverter(), new NativeMetadataContentCache(gateway));
        messages = new MybatisPlusNotificationRepository( sessions.getMapper(MessageTemplateMapper.class),
                mock(MessageEventRuleMapper.class), mock(MessageRequestMapper.class), mock(MessageDeliveryMapper.class),
                mock(InboxMessageMapper.class), mock(MessageChannelAccountMapper.class), new NotificationEntityConverter(),
                new NativeMetadataContentCache(gateway));
    }

    @ParameterizedTest @EnumSource(CacheMode.class)
    void aiKeepsLiveSelectionAndRevisionContent(CacheMode mode) {
        mode(mode);
        prompt(1, 1, null, "shared"); prompt(2, 1, 10L, "tenant");
        prompt(3, 2, 10L, "app-two"); prompt(4, 1, 20L, "tenant-two");
        assertThat(ai.findEffectiveActive(1L, 10L, "demo", 1).orElseThrow().systemPromptTemplate()).isEqualTo("tenant");
        long contentBefore = counter.contentReads();
        assertThat(ai.findEffectiveActive(1L, 10L, "demo", 1).orElseThrow().systemPromptTemplate()).isEqualTo("tenant");
        assertThat(counter.contentReads() - contentBefore).isEqualTo(mode == CacheMode.OFF ? 1 : 0);
        assertThat(ai.findEffectiveActive(2L, 10L, "demo", 1).orElseThrow().systemPromptTemplate()).isEqualTo("app-two");
        assertThat(ai.findEffectiveActive(1L, 20L, "demo", 1).orElseThrow().systemPromptTemplate()).isEqualTo("tenant-two");
        var current = ai.findEffectiveActive(1L, 10L, "demo", 1).orElseThrow();
        ai.update(current.retire(1001L,Clock.systemUTC().instant()));
        assertThat(ai.findEffectiveActive(1L, 10L, "demo", 1).orElseThrow().systemPromptTemplate()).isEqualTo("shared");
        ai.insert(new io.saasforge.ai.core.AiPromptTemplate(5L,current.appId(),current.tenantId(),current.useCaseCode(),2,
                "new publication",current.userPromptTemplate(),current.variableSchemaJson(),current.outputJsonSchema(),current.temperature(),current.maxOutputTokens(),
                io.saasforge.ai.core.AiPromptTemplate.Status.ACTIVE,1001L,1001L,Clock.systemUTC().instant(),Clock.systemUTC().instant(),0L));
        assertThat(ai.findEffectiveActive(1L,10L,"demo",2).orElseThrow().systemPromptTemplate()).isEqualTo("new publication");
        assertThat(ai.deleteDraftsByScope(1L, 10L, "demo")).isZero();
        assertThat(ai.findExactById(1L,10L,"demo",current.id()).orElseThrow().status()).isEqualTo(io.saasforge.ai.core.AiPromptTemplate.Status.RETIRED);
        assertThat(ai.findEffectiveActive(1L, 10L, "demo", 1).orElseThrow().systemPromptTemplate()).isEqualTo("shared");
        assertThatThrownBy(() -> jdbc.update("UPDATE ai_prompt_template SET version_no=null WHERE id=1"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class)
                .hasMessageContaining("version_no");
        assertThatThrownBy(() -> ai.findEffectiveActive(1L, 10L, "demo", 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest @EnumSource(CacheMode.class)
    void messagesKeepTenantVersionIdChannelAndArchivedExactIdSemantics(CacheMode mode) {
        mode(mode);
        message(1, 1, null, 9, "shared", "EMAIL");
        message(2, 1, 10L, 1, "tenant-v1", "EMAIL");
        message(3, 1, 10L, 2, "tenant-v2", "EMAIL");
        message(4, 1, 10L, 3, "tenant-v3", "EMAIL");
        message(5, 1, 10L, 8, "sms", "SMS");
        message(6, 2, 10L, 1, "other-app", "EMAIL");
        message(7, 1, 20L, 1, "other-tenant", "EMAIL");
        assertThat(published(1, 10).bodyTemplate()).isEqualTo("tenant-v3");
        long before = counter.contentReads();
        assertThat(published(1, 10).bodyTemplate()).isEqualTo("tenant-v3");
        assertThat(counter.contentReads() - before).isEqualTo(mode == CacheMode.OFF ? 1 : 0);
        assertThat(published(2, 10).bodyTemplate()).isEqualTo("other-app");
        assertThat(published(1, 20).bodyTemplate()).isEqualTo("other-tenant");
        var template = published(1, 10);
        messages.saveTemplate(template.archive(
                1001L,
                java.time.Instant.now()
        ));
        assertThat(published(1, 10).bodyTemplate()).isEqualTo("tenant-v2");
        var historical = messages.findRuntimeTemplateById(1L, 10L, 4L).orElseThrow();
        assertThat(historical.status()).isEqualTo(MessageTemplateStatus.ARCHIVED);
        assertThat(historical.bodyTemplate()).isEqualTo("tenant-v3");
        assertThat(messages.findRuntimeTemplateById(2L, 10L, 4L)).isEmpty();
        message(8, 1, 10L, 4, "edited", "EMAIL");
        assertThat(published(1, 10).bodyTemplate()).isEqualTo("edited");
        jdbc.update("UPDATE message_template SET status='ARCHIVED',version_no=version_no+1 WHERE tenant_id=10 AND app_id=1 AND status='PUBLISHED'");
        assertThat(published(1, 10).bodyTemplate()).isEqualTo("shared");
        assertThatThrownBy(() -> jdbc.update("UPDATE message_template SET version_no=null WHERE id=1"))
                .isInstanceOf(org.springframework.dao.DataAccessException.class)
                .hasMessageContaining("Published template content is immutable");
        long readsBeforeInvalidScope = counter.contentReads();
        assertThat(messages.findRuntimeTemplateById(null, 10L, 1L)).isEmpty();
        assertThat(counter.contentReads()).isEqualTo(readsBeforeInvalidScope);
    }

    @ParameterizedTest @EnumSource(CacheMode.class)
    void readOnlyExactPromptAndMessageContentUsesSharedCacheOnItsOwnTransactionThread(CacheMode mode) {
        mode(mode);
        var readOnly = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        readOnly.setReadOnly(true);
        for (long app : List.of(1L, 2L)) {
            prompt(app, app, 10L, "prompt-" + app);
            message(app, app, 10L, 1, "message-" + app, "EMAIL");
            readOnly.executeWithoutResult(status -> {
                Thread caller = Thread.currentThread();
                counter.beforeContent.set(() -> {
                    assertThat(Thread.currentThread()).isSameAs(caller);
                    assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                    assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isTrue();
                });
                long before = counter.contentReads();
                assertThat(ai.findEffectiveActive(app, 10L, "demo", 1).orElseThrow().systemPromptTemplate()).isEqualTo("prompt-" + app);
                assertThat(published(app, 10L).bodyTemplate()).isEqualTo("message-" + app);
                assertThat(counter.contentReads() - before).isEqualTo(2);
                assertThat(ai.findEffectiveActive(app, 10L, "demo", 1).orElseThrow().systemPromptTemplate()).isEqualTo("prompt-" + app);
                assertThat(published(app, 10L).bodyTemplate()).isEqualTo("message-" + app);
                assertThat(counter.contentReads() - before).isEqualTo(mode == CacheMode.OFF ? 4 : 2);
            });
        }
    }

    @ParameterizedTest @EnumSource(CacheMode.class)
    void transactionReadsNeverPopulateSharedCache(CacheMode mode) {
        mode(mode); prompt(1, 1, null, "committed");
        var tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        tx.executeWithoutResult(status -> {
            prompt(2, 1, 10L, "uncommitted");
            assertThat(ai.findEffectiveActive(1L, 10L, "demo", 1).orElseThrow().systemPromptTemplate()).isEqualTo("uncommitted");
            status.setRollbackOnly();
        });
        assertThat(ai.findEffectiveActive(1L, 10L, "demo", 1).orElseThrow().systemPromptTemplate()).isEqualTo("committed");
    }

    @ParameterizedTest @EnumSource(value = CacheMode.class, names = {"LOCAL", "REDIS", "TIERED"})
    void reselectsAfterConcurrentPublicationWithdrawal(CacheMode mode) {
        mode(mode); prompt(1, 1, null, "new"); prompt(2, 1, 10L, "old");
        counter.beforeContent.set(() -> jdbc.update("UPDATE ai_prompt_template SET status='RETIRED',version_no=version_no+1 WHERE id=2"));
        assertThat(ai.findEffectiveActive(1L, 10L, "demo", 1).orElseThrow().systemPromptTemplate()).isEqualTo("new");
        assertThat(ai.findEffectiveActive(1L, 10L, "demo", 1).orElseThrow().systemPromptTemplate()).isEqualTo("new");
    }

    @ParameterizedTest @EnumSource(CacheMode.class)
    void recordsIoBaselineForRepeatedLargeContent(CacheMode mode) {
        mode(mode);
        String body = "x".repeat(32768);
        prompt(1, 1, null, body);
        int count = 100;
        long[] times = new long[count];
        long contentStart = counter.contentReads();
        for (int i = 0; i < count; i++) {
            long start = System.nanoTime();
            assertThat(ai.findEffectiveActive(1L, 10L, "demo", 1).orElseThrow().systemPromptTemplate()).isEqualTo(body);
            times[i] = System.nanoTime() - start;
        }
        java.util.Arrays.sort(times);
        long contentReads = counter.contentReads() - contentStart;
        assertThat(contentReads).isEqualTo(mode == CacheMode.OFF ? count : 1);
        System.out.printf("CACHE_IO scene=ai mode=%s requests=%d concurrency=1 bodyBytes=%d contentSql=%d bodyBytesTransferred=%d p50Micros=%d p95Micros=%d heapUsed=%d%n",
                mode, count, body.length(), contentReads, contentReads * body.length(), times[49] / 1000, times[94] / 1000,
                Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory());
    }

    @ParameterizedTest @EnumSource(CacheMode.class)
    void recordsMessageCandidateBodyBaseline(CacheMode mode) {
        mode(mode);
        String body = "m".repeat(32768);
        for (int i = 1; i <= 4; i++) message(i, 1, i == 1 ? null : 10L, i, body, "EMAIL");
        long[] times = new long[100];
        long before = counter.contentReads();
        for (int i = 0; i < times.length; i++) {
            long start = System.nanoTime();
            assertThat(published(1, 10).id()).isEqualTo(4L);
            times[i] = System.nanoTime() - start;
        }
        java.util.Arrays.sort(times);
        long reads = counter.contentReads() - before;
        assertThat(reads).isEqualTo(mode == CacheMode.OFF ? 100 : 1);
        System.out.printf("CACHE_IO scene=message mode=%s requests=100 concurrency=1 candidates=4 bodyBytes=%d contentSql=%d bodyBytesTransferred=%d p50Micros=%d p95Micros=%d heapUsed=%d%n",
                mode, body.length(), reads, reads * body.length(), times[49] / 1000, times[94] / 1000,
                Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory());
    }

    @ParameterizedTest @EnumSource(value = org.springframework.transaction.annotation.Isolation.class,
            names = {"READ_COMMITTED", "REPEATABLE_READ"})
    void absentHelperAiEmptyAndActiveSelectionsRetainDatabaseIsolation(org.springframework.transaction.annotation.Isolation isolation) {
        prompt(1, 1, null, "original");
        jdbc.update("update ai_prompt_template set status='DRAFT' where id=1");
        var repository = new MybatisPlusAiPromptTemplateRepository(sessions.getMapper(AiPromptTemplateMapper.class), new AiPromptTemplateEntityConverter(), null);
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transaction.setReadOnly(true); transaction.setIsolationLevel(isolation.value());
        var writer = new JdbcTemplate(new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword()));
        transaction.executeWithoutResult(status -> {
            assertThat(repository.findEffectiveActive(1L, 10L, "demo", 1)).isEmpty();
            assertThat(repository.findEffectiveActive(1L, 10L, "demo", 1)).isEmpty();
            writer.update("update ai_prompt_template set status='ACTIVE' where id=1");
            var result = repository.findEffectiveActive(1L, 10L, "demo", 1);
            if (isolation == org.springframework.transaction.annotation.Isolation.REPEATABLE_READ) assertThat(result).isEmpty();
            else {
                assertThat(result.orElseThrow().systemPromptTemplate()).isEqualTo("original");
                writer.update("update ai_prompt_template set status='RETIRED',version_no=version_no+1 where id=1");
                assertThat(repository.findEffectiveActive(1L, 10L, "demo", 1)).isEmpty();
            }
        });
        assertThat(counter.contentReads()).isEqualTo(isolation == org.springframework.transaction.annotation.Isolation.READ_COMMITTED ? 4 : 3);
    }

    @ParameterizedTest @EnumSource(value = org.springframework.transaction.annotation.Isolation.class,
            names = {"READ_COMMITTED", "REPEATABLE_READ"})
    void absentHelperNotificationEmptyAndExactSelectionsRetainDatabaseIsolation(org.springframework.transaction.annotation.Isolation isolation) {
        var repository = new MybatisPlusNotificationRepository( sessions.getMapper(MessageTemplateMapper.class),
                mock(MessageEventRuleMapper.class), mock(MessageRequestMapper.class), mock(MessageDeliveryMapper.class),
                mock(InboxMessageMapper.class), mock(MessageChannelAccountMapper.class), new NotificationEntityConverter(), null);
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transaction.setReadOnly(true); transaction.setIsolationLevel(isolation.value());
        var writer = new JdbcTemplate(new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword()));
        transaction.executeWithoutResult(status -> {
            assertThat(repository.findPublishedTemplate(1L, 10L, "demo", MessageChannel.EMAIL)).isEmpty();
            assertThat(repository.findPublishedTemplate(1L, 10L, "demo", MessageChannel.EMAIL)).isEmpty();
            writer.update("""
                    INSERT INTO message_template (id,app_id,template_code,template_name,channels,message_type,
                    content_format,language_tag,version,status,subject_template,body_template,variables_schema,config_payload,
                    version_no,created_by,updated_by,created_at,updated_at,published_at,published_by)
                    VALUES (1,1,'demo','Demo','["EMAIL"]','TRANSACTIONAL','PLAIN_TEXT','en',1,'PUBLISHED','subject','original','{}','{}',
                    0,1001,1001,now(),now(),now(),1001)
                    """);
            var result = repository.findPublishedTemplate(1L, 10L, "demo", MessageChannel.EMAIL);
            if (isolation == org.springframework.transaction.annotation.Isolation.REPEATABLE_READ) assertThat(result).isEmpty();
            else assertThat(result.orElseThrow().bodyTemplate()).isEqualTo("original");
            var exact = repository.findRuntimeTemplateById(1L, 10L, 1L);
            if (isolation == org.springframework.transaction.annotation.Isolation.REPEATABLE_READ) assertThat(exact).isEmpty();
            else {
                assertThat(exact.orElseThrow().status()).isEqualTo(MessageTemplateStatus.PUBLISHED);
                writer.update("update message_template set status='ARCHIVED',version_no=version_no+1 where id=1");
                assertThat(repository.findRuntimeTemplateById(1L, 10L, 1L).orElseThrow().status()).isEqualTo(MessageTemplateStatus.ARCHIVED);
            }
        });
        assertThat(counter.contentReads()).isEqualTo(isolation == org.springframework.transaction.annotation.Isolation.READ_COMMITTED ? 5 : 4);
    }

    io.saasforge.notification.domain.MessageTemplate published(long app, long tenant) {
        return messages.findPublishedTemplate(app, tenant, "demo", MessageChannel.EMAIL).orElseThrow();
    }
    void prompt(long id, long app, Long tenant, String body) {
        jdbc.update("""
                INSERT INTO ai_prompt_template (id,app_id,tenant_id,use_case_code,template_version,system_prompt_template,
                user_prompt_template,variable_schema_json,output_json_schema,temperature,max_output_tokens,status,
                created_by,updated_by,created_at,updated_at,version_no)
                VALUES (?,?,?,'demo',1,?,'user','{}','{}',0.2,100,'ACTIVE',1001,1001,now(),now(),0)
                """, id, app, tenant, body);
    }
    void message(long id, long app, Long tenant, int version, String body, String channel) {
        jdbc.update("""
                INSERT INTO message_template (id,app_id,tenant_id,template_code,template_name,channels,message_type,
                content_format,language_tag,version,status,subject_template,body_template,variables_schema,config_payload,
                version_no,created_by,updated_by,created_at,updated_at,published_at,published_by)
                VALUES (?,?,?,'demo','Demo',?::jsonb,'TRANSACTIONAL','PLAIN_TEXT','en',?,'PUBLISHED','subject',?,'{}','{}',
                0,1001,1001,now(),now(),now(),1001)
                """, id, app, tenant, "[\"" + channel + "\"]", version, body);
    }

    @Intercepts(@Signature(type = StatementHandler.class, method = "prepare", args = {Connection.class, Integer.class}))
    static class SqlCounter implements Interceptor {
        final List<String> statements = new CopyOnWriteArrayList<>();
        final java.util.concurrent.atomic.AtomicReference<Runnable> beforeContent = new java.util.concurrent.atomic.AtomicReference<>();
        @Override public Object intercept(Invocation invocation) throws Throwable {
            String sql = ((StatementHandler) invocation.getTarget()).getBoundSql().getSql();
            statements.add(sql);
            if (selectsBody(sql, "ai_prompt_template", "system_prompt_template")) {
                var callback = beforeContent.getAndSet(null);
                if (callback != null) callback.run();
            }
            return invocation.proceed();
        }
        private static boolean selectsBody(String raw, String table, String field) {
            String sql = raw.toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", " ").trim();
            if (!sql.startsWith("select") || !sql.contains(" from " + table + " ")) return false;
            String projection = sql.substring(0, sql.indexOf(" from "));
            return projection.contains(field) || projection.contains("*");
        }
        long contentReads() {
            return statements.stream().filter(sql -> selectsBody(sql, "ai_prompt_template", "system_prompt_template")
                    || selectsBody(sql, "message_template", "body_template")).count();
        }
    }
}
