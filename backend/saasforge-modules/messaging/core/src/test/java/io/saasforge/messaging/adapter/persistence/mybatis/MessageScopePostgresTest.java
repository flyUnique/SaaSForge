package io.saasforge.messaging.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.messaging.adapter.persistence.mybatis.consume.MessageConsumeLogMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.consume.MybatisPlusMessageConsumeLogRepository;
import io.saasforge.messaging.adapter.persistence.mybatis.outbox.MessageOutboxMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.outbox.MybatisPlusMessageOutboxRepository;
import io.saasforge.messaging.adapter.retention.MessagingOutboxRetentionContributor;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageConsumeStartResult;
import io.saasforge.messaging.core.MessageDestination;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessageOutboxMessage;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.security.ExecutionScope;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.SqlSessionTemplate;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class MessageScopePostgresTest {
    private static final Instant NOW = Instant.parse("2026-10-01T00:00:00Z");

    @Test
    void twoAppsAndPlatformShareMessageIdsWithoutCrossingDeduplicationOrCleanupBoundaries() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:18-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            PlatformSchemaFixture.initialize(source);
            PlatformSchemaFixture.seedScope(source, 11L, 1L);
            PlatformSchemaFixture.seedScope(source, 22L, 1L);
            var jdbc = new JdbcTemplate(source);
            var configuration = new MybatisConfiguration();
            configuration.addMapper(MessageConsumeLogMapper.class);
            configuration.addMapper(MessageOutboxMapper.class);
            var bean = new MybatisSqlSessionFactoryBean();
            bean.setDataSource(source);
            bean.setConfiguration(configuration);
            SqlSessionFactory factory = bean.getObject();
            var session = new SqlSessionTemplate(factory);
            var consume = new MybatisPlusMessageConsumeLogRepository(session.getMapper(MessageConsumeLogMapper.class), Clock.fixed(NOW, ZoneOffset.UTC));
            var outboxMapper = session.getMapper(MessageOutboxMapper.class);
            var outbox = new MybatisPlusMessageOutboxRepository(outboxMapper, Clock.fixed(NOW, ZoneOffset.UTC));
            var appOne = envelope(ExecutionScope.APP, 11L);
            var appTwo = envelope(ExecutionScope.APP, 22L);
            var platform = envelope(ExecutionScope.PLATFORM, null);
            for (var message : List.of(appOne, appTwo, platform)) {
                assertThat(consume.tryStart(message,io.saasforge.messaging.core.MessagingTestTargets.source(message,"consumer")).status()).isEqualTo(MessageConsumeStartResult.Status.STARTED);
                outbox.insert(MessageOutboxMessage.pending(message, new MessageDestination(Map.of("topic", "scope-test")), NOW));
            }
            assertThat(consume.markSucceeded(ExecutionScope.APP,1L,11L,101L,"consumer","shared-message",0L,NOW)).isTrue();
            assertThat(consume.tryStart(appOne,io.saasforge.messaging.core.MessagingTestTargets.source(appOne,"consumer")).status()).isEqualTo(MessageConsumeStartResult.Status.ALREADY_SUCCEEDED);
            assertThat(consume.tryStart(appTwo,io.saasforge.messaging.core.MessagingTestTargets.source(appTwo,"consumer")).status()).isEqualTo(MessageConsumeStartResult.Status.ALREADY_PROCESSING);
            assertThat(consume.tryStart(platform,io.saasforge.messaging.core.MessagingTestTargets.source(platform,"consumer")).status()).isEqualTo(MessageConsumeStartResult.Status.ALREADY_PROCESSING);
            var claimed = outbox.claimRunnable(NOW, NOW.minusSeconds(300), 10);
            assertThat(claimed).hasSize(3);
            assertThat(claimed).filteredOn(message -> message.executionScope() == ExecutionScope.PLATFORM)
                    .singleElement().satisfies(message -> assertThat(message.toEnvelope().sourceAppId()).isNull());
            for (var message : claimed) {
                assertThat(outbox.markSent(message.outboxId(), message.versionNo(), NOW)).isTrue();
            }
            var appCleanup = new MessagingOutboxRetentionContributor(outboxMapper, false, ExecutionScope.APP);
            var appContext = new RetentionCleanupContext(1L, 11L, 99L, NOW, NOW, false, RetentionResourceScope.APP);
            var appBatch = appCleanup.findCandidates(appContext, null, 10);
            assertThat(appBatch.candidates()).hasSize(1);
            appCleanup.apply(appContext, RetentionAction.DELETE, appBatch.candidates().stream().map(candidate -> candidate.resourceId()).toList());
            assertThat(jdbc.queryForObject("select count(*) from messaging_outbox_message where source_app_id=22", Long.class)).isEqualTo(1L);
            assertThat(jdbc.queryForObject("select count(*) from messaging_outbox_message where execution_scope='PLATFORM' and source_app_id is null", Long.class)).isEqualTo(1L);
            var platformCleanup = new MessagingOutboxRetentionContributor(outboxMapper, false, ExecutionScope.PLATFORM);
            var platformContext = new RetentionCleanupContext(1L, null, 99L, NOW, NOW, false, RetentionResourceScope.TENANT);
            var platformBatch = platformCleanup.findCandidates(platformContext, null, 10);
            assertThat(platformBatch.candidates()).hasSize(1);
            platformCleanup.apply(platformContext, RetentionAction.DELETE, platformBatch.candidates().stream().map(candidate -> candidate.resourceId()).toList());
            assertThat(jdbc.queryForObject("select count(*) from messaging_outbox_message", Long.class)).isEqualTo(1L);
        }
    }

    private static MessageEnvelope envelope(ExecutionScope scope, Long app) {
        return new MessageEnvelope(scope,
                "shared-message",
                "scope-test",
                "shared-key",
                MessageBrokerType.KAFKA,
                1L,
                app,
                "trace-1",
                Map.of(),
                "{}",
                NOW,
                io.saasforge.messaging.core.MessagingTestTargets.reference(scope,app));
    }
}
