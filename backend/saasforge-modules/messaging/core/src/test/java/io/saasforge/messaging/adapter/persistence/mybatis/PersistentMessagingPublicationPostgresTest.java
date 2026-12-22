package io.saasforge.messaging.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.autoconfigure.MessagingConfigurationAutoConfiguration;
import io.saasforge.messaging.autoconfigure.MessagingConfigurationPersistenceAutoConfiguration;
import io.saasforge.messaging.autoconfigure.MessagingPersistenceAutoConfiguration;
import io.saasforge.messaging.autoconfigure.MessagingRuntimeAutoConfiguration;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessageOutboxDispatcher;
import io.saasforge.messaging.core.MessagePublishCommand;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.MessageTargetReference;
import io.saasforge.messaging.core.config.ConnectionRevisionReference;
import io.saasforge.messaging.core.config.CredentialUpdate;
import io.saasforge.messaging.core.config.KafkaConnectionSettings;
import io.saasforge.messaging.core.config.MessagingChannelDefinition;
import io.saasforge.messaging.core.config.MessagingConfigurationQuery;
import io.saasforge.messaging.core.config.TopicDestination;
import io.saasforge.messaging.core.config.service.MessagingBindingService;
import io.saasforge.messaging.core.config.service.MessagingConnectionService;
import io.saasforge.messaging.port.MessagePublisher;
import io.saasforge.messaging.port.MessageTargetSender;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.MessagingConnectionSettingsValidator;
import io.saasforge.security.AppContext;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import javax.sql.DataSource;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class PersistentMessagingPublicationPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");
    static DataSource source;
    static final AtomicLong ids = new AtomicLong();
    private final List<MessageEnvelope> sent = new CopyOnWriteArrayList<>();
    @BeforeAll static void initialize() throws Exception {
        source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        PlatformSchemaFixture.initialize(source); PlatformSchemaFixture.seedScope(source, 11L, 1L); PlatformSchemaFixture.seedScope(source, 22L, 2L);
    }
    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withBean(DataSource.class, () -> source)
                .withBean(MessagingConnectionSettingsValidator.class, () -> settings -> { })
                .withBean("jobsDefinition", MessagingChannelDefinition.class, () -> new MessagingChannelDefinition("async-job", true))
                .withBean("directDefinition", MessagingChannelDefinition.class, () -> new MessagingChannelDefinition("fast-path", false))
                .withBean(MessageTargetSender.class, () -> (target, envelope) -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse(); sent.add(envelope);
                })
                .withConfiguration(AutoConfigurations.of(MybatisPlusAutoConfiguration.class, DataSourceTransactionManagerAutoConfiguration.class,
                        TransactionAutoConfiguration.class, MessagingPersistenceAutoConfiguration.class, MessagingConfigurationPersistenceAutoConfiguration.class,
                        MessagingConfigurationAutoConfiguration.class, MessagingRuntimeAutoConfiguration.class))
                .withPropertyValues("saasforge.messaging.enabled=true");
    }
    @Test void callerRollbackRemovesPublicationAndAfterCommitAdmissionIsIndependentlyDurable() {
        runner().run(context -> {
            assertThat(context).hasNotFailed(); var target = target(context, "async-job", MessagePublishMode.RELIABLE_OUTBOX, true);
            var tx = transactions(context); var publisher = context.getBean(MessagePublisher.class); var accepted = new AtomicReference<MessageEnvelope>();
            tx.executeWithoutResult(status -> { accepted.set(publisher.publishRequired(command("async-job"))); status.setRollbackOnly(); });
            assertThat(count(accepted.get())).isZero(); assertThat(sent).isEmpty();
            tx.executeWithoutResult(status -> TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { accepted.set(publisher.publishAfterCommit(command("async-job"))); }
            }));
            assertThat(count(accepted.get())).isEqualTo(1); assertThat(accepted.get().target()).isEqualTo(target);
            assertThat(sent).isEmpty();
        });
    }
    @Test void concurrentDefaultSwitchAndPublicationObserveOneCompleteCommittedTarget() {
        runner().run(context -> {
            assertThat(context).hasNotFailed(); target(context, "async-job", MessagePublishMode.RELIABLE_OUTBOX, true);
            var next = target(context, "async-job", MessagePublishMode.RELIABLE_OUTBOX, false);
            var bindings = context.getBean(MessagingBindingRepository.class); var service = context.getBean(MessagingBindingService.class);
            var nextRoot = bindings.findRevision(MetadataOwner.app(11L), next.bindingRevisionId()).orElseThrow().bindingId();
            var root = bindings.find(MetadataOwner.app(11L), nextRoot).orElseThrow();
            var changed = new CountDownLatch(1); var commit = new CountDownLatch(1);
            try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
                var switcher = workers.submit(() -> transactions(context).executeWithoutResult(status -> {
                    service.setDefault(security(), root.owner(), root.id(), root.versionNo()); changed.countDown(); await(commit);
                }));
                assertThat(changed.await(5, TimeUnit.SECONDS)).isTrue();
                var publication = workers.submit(() -> context.getBean(MessagePublisher.class).publish(command("async-job")));
                try { assertThatThrownBy(() -> publication.get(150, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class); }
                finally { commit.countDown(); }
                switcher.get(5, TimeUnit.SECONDS); var envelope = publication.get(5, TimeUnit.SECONDS);
                assertThat(envelope.target()).isEqualTo(next); assertThat(count(envelope)).isEqualTo(1);
                var row = new JdbcTemplate(source).queryForMap("select binding_revision_id,connection_id,connection_revision_id from messaging_outbox_message where message_id=?", envelope.messageId());
                assertThat(row).containsEntry("binding_revision_id", next.bindingRevisionId()).containsEntry("connection_id", next.connectionId()).containsEntry("connection_revision_id", next.connectionRevisionId());
            } finally { commit.countDown(); }
        });
    }
    @Test void acceptedOutboxKeepsItsOriginalClusterWhenTheDefaultChanges() {
        runner().run(context -> {
            assertThat(context).hasNotFailed(); var first = target(context, "async-job", MessagePublishMode.RELIABLE_OUTBOX, true);
            var publisher = context.getBean(MessagePublisher.class); var old = publisher.publish(command("async-job"));
            var next = target(context, "async-job", MessagePublishMode.RELIABLE_OUTBOX, true); var recent = publisher.publish(command("async-job"));
            context.getBean(MessageOutboxDispatcher.class).dispatchBatch(Instant.now().plusSeconds(1), 100);
            assertThat(old.target()).isEqualTo(first); assertThat(recent.target()).isEqualTo(next);
            assertThat(sent).contains(old, recent);
        });
    }
    @Test void missingAppDefaultLeavesNoOutboxAndDirectSdkRunsOutsideAdmissionTransaction() {
        runner().run(context -> {
            assertThat(context).hasNotFailed(); target(context, "fast-path", MessagePublishMode.DIRECT, true);
            var publisher = context.getBean(MessagePublisher.class);
            var direct = publisher.publish(command("fast-path")); assertThat(sent).containsExactly(direct); assertThat(count(direct)).isZero();
            long before = new JdbcTemplate(source).queryForObject("select count(*) from messaging_outbox_message", Long.class);
            assertThatThrownBy(() -> publisher.publish(new MessagePublishCommand(ExecutionScope.APP, "async-job", "key", 2L, 22L, "trace", Map.of(), "{}")))
                    .isInstanceOf(RuntimeException.class);
            assertThat(new JdbcTemplate(source).queryForObject("select count(*) from messaging_outbox_message", Long.class)).isEqualTo(before);
        });
    }
    private static MessageTargetReference target(ApplicationContext context, String channel, MessagePublishMode mode, boolean makeDefault) {
        var owner = MetadataOwner.app(11L); var security = security(); String code = "case-" + ids.incrementAndGet();
        var connections = context.getBean(MessagingConnectionService.class); var bindings = context.getBean(MessagingBindingService.class);
        var connection = connections.create(security, owner, code, "Connection", new KafkaConnectionSettings(List.of(code + ":9092"), "PLAINTEXT", "NONE", Duration.ofSeconds(3)), CredentialUpdate.clear());
        var cr = context.getBean(MessagingConnectionRepository.class).revisions(owner, connection.id(), 1, 1).items().getFirst();
        connections.activate(security, owner, connection.id(), connection.versionNo(), cr.id());
        var binding = bindings.create(security, owner, code, "Target", channel, new ConnectionRevisionReference(owner, cr.id()), new TopicDestination("jobs", null, null), mode);
        var br = context.getBean(MessagingBindingRepository.class).revisions(owner, binding.id(), 1, 1).items().getFirst();
        binding = bindings.activate(security, owner, binding.id(), binding.versionNo(), br.id());
        if (makeDefault) bindings.setDefault(security, owner, binding.id(), binding.versionNo());
        return new MessageTargetReference(owner, br.id(), connection.id(), cr.id());
    }
    private static long count(MessageEnvelope frame) { return new JdbcTemplate(source).queryForObject("select count(*) from messaging_outbox_message where message_id=?", Long.class, frame.messageId()); }
    private static TransactionTemplate transactions(ApplicationContext context) { return new TransactionTemplate(context.getBean(PlatformTransactionManager.class)); }
    private static MessagePublishCommand command(String channel) { return new MessagePublishCommand(ExecutionScope.APP, channel, "key-" + ids.incrementAndGet(), 1L, 11L, "trace", Map.of(), "{}"); }
    private static void await(CountDownLatch latch) {
        try { if (!latch.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test coordination timed out"); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException("interrupted test coordination"); }
    }
    private static SecurityContext security() {
        return new SecurityContext(new TenantContext(1L,"admin","ADMIN","Admin",1L),new AppContext(11L,"app-11","App",1L),
                new SecurityActor(PrincipalType.SYS_USER,9001L,"Maintainer","INTERNAL"),Set.of(SecurityRoles.SUPER_ADMIN),Set.of(SecurityRoles.SUPER_ADMIN),List.of(),"publication-pg");
    }
}
