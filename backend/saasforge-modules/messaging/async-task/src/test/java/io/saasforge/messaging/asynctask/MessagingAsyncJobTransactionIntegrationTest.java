package io.saasforge.messaging.asynctask;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.adapter.trigger.MqAsyncJobTrigger;
import io.saasforge.asynctask.adapter.trigger.SpringTransactionAwareAsyncJobTrigger;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.messaging.core.DefaultMessagePublisher;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageDestination;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessageOutboxMessage;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.port.BrokerMessageSender;
import io.saasforge.messaging.port.MessageOutboxRepository;
import io.saasforge.messaging.port.MessagePublishFailureHandler;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class MessagingAsyncJobTransactionIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-07-23T00:00:00Z");

    @Test
    void reliableMqAsyncJobTriggerAdmitsOutboxBeforeOuterTransactionCommits() {
        JdbcDataSource dataSource = dataSource();
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        jdbcTemplate.execute("create table recorded_outbox (message_id varchar(64) primary key)");
        DataSourceTransactionManager transactionManager = new DataSourceTransactionManager(dataSource);
        JdbcOutboxRepository outboxRepository = new JdbcOutboxRepository(jdbcTemplate);
        DefaultMessagePublisher publisher = publisher(
                MessagePublishMode.RELIABLE_OUTBOX,
                outboxRepository,
                List.of(new RecordingSender()),
                requiresNew(transactionManager)
        );
        AsyncJobTrigger trigger = trigger(publisher);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            trigger.trigger(asyncJob());
            assertThat(jdbcTemplate.queryForObject("select count(*) from recorded_outbox", Integer.class)).isOne();
        });

        Integer count = jdbcTemplate.queryForObject("select count(*) from recorded_outbox where message_id = 'msg-1'", Integer.class);
        assertThat(count).isEqualTo(1);
    }

    @Test
    void reliableAdmissionRollsBackWithTheOwningTaskTransaction() {
        JdbcDataSource source = dataSource();
        JdbcTemplate jdbc = new JdbcTemplate(source);
        jdbc.execute("create table recorded_outbox (message_id varchar(64) primary key)");
        jdbc.execute("create table recorded_job (job_id bigint primary key)");
        DataSourceTransactionManager manager = new DataSourceTransactionManager(source);
        AsyncJobTrigger trigger = trigger(publisher(MessagePublishMode.RELIABLE_OUTBOX,
                new JdbcOutboxRepository(jdbc), List.of(new RecordingSender()), requiresNew(manager)));
        new TransactionTemplate(manager).executeWithoutResult(status -> {
            jdbc.update("insert into recorded_job(job_id) values (9001)");
            trigger.trigger(asyncJob());
            assertThat(jdbc.queryForObject("select count(*) from recorded_outbox", Integer.class)).isOne();
            status.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject("select count(*) from recorded_outbox", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from recorded_job", Integer.class)).isZero();
    }

    @Test void directMqTargetIsRejectedBeforeAnyPostCommitOrSdkWork() {
        var sender=new RecordingSender();var manager=new DataSourceTransactionManager(dataSource());
        var publisher=publisher(MessagePublishMode.DIRECT,new JdbcOutboxRepository(new JdbcTemplate(dataSource())),List.of(sender),requiresNew(manager));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new TransactionTemplate(manager).executeWithoutResult(status -> trigger(publisher).trigger(asyncJob())))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("RELIABLE_OUTBOX");
        assertThat(sender.sent).isEmpty();
    }
    @Test void directMqTargetIsRejectedOutsideACallerTransaction() {
        var sender=new RecordingSender();
        var publisher=publisher(MessagePublishMode.DIRECT,new JdbcOutboxRepository(new JdbcTemplate(dataSource())),List.of(sender),null);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> trigger(publisher).trigger(asyncJob()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("RELIABLE_OUTBOX");
        assertThat(sender.sent).isEmpty();
    }

    private static AsyncJobTrigger trigger(DefaultMessagePublisher publisher) {
        return new SpringTransactionAwareAsyncJobTrigger(
                new MqAsyncJobTrigger(new MessagingAsyncJobMessagePublisher(publisher, new tools.jackson.databind.json.JsonMapper(), io.saasforge.messaging.asynctask.MessagingTaskTestTargets.bindings(), new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(dataSource()))))
        );
    }

    private static DefaultMessagePublisher publisher(
            MessagePublishMode publishMode,
            MessageOutboxRepository outboxRepository,
            List<BrokerMessageSender> senders,
            TransactionTemplate committedOutboxTransaction
    ) {
        var target = new io.saasforge.messaging.core.ResolvedMessageTarget(
                new io.saasforge.messaging.core.MessageTargetReference(io.saasforge.metadata.MetadataOwner.app(1L),103L,101L,102L),
                channel(publishMode),io.saasforge.metadata.MetadataOwner.app(1L),
                new io.saasforge.messaging.core.config.RocketMqConnectionSettings(List.of("fixture:9876"),"fixture-producer",false,
                        io.saasforge.messaging.core.config.MessagingCredentialKind.NONE,java.time.Duration.ofSeconds(3)));
        var resolver = org.mockito.Mockito.mock(io.saasforge.messaging.core.MessagingTargetResolver.class);
        org.mockito.Mockito.when(resolver.resolve(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any())).thenReturn(target);
        return new DefaultMessagePublisher(resolver,(resolved,envelope) -> senders.getFirst().send(envelope,resolved.channel()),
                outboxRepository,() -> "msg-1",Clock.fixed(NOW,ZoneOffset.UTC),MessagePublishFailureHandler.noOp(),10,
                committedOutboxTransaction == null ? requiresNew(new DataSourceTransactionManager(dataSource())) : committedOutboxTransaction,
                () -> null,io.saasforge.messaging.core.MessageMetrics.noop());
    }

    private static TransactionTemplate requiresNew(DataSourceTransactionManager transactionManager) {
        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
        transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return transactionTemplate;
    }

    private static MessageChannel channel(MessagePublishMode publishMode) {
        return new MessageChannel(
                "async-job",
                MessageBrokerType.ROCKETMQ,
                publishMode,
                new MessageDestination(Map.of("topic", "saasforge-async-job", "tag", "async-job"))
        );
    }

    private static AsyncJob asyncJob() {
        return AsyncJob.create(
                2L,
                1L,
                9001L,
                "async_job",
                "order",
                "order-1",
                Map.of(),
                1,
                null,
                AsyncJobTriggerMode.MQ,
                0,
                null,
                "trace-1",
                Instant.EPOCH
        );
    }

    private static JdbcDataSource dataSource() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:mq_async_job_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        return dataSource;
    }

    private static final class RecordingSender implements BrokerMessageSender {
        private final List<MessageEnvelope> sent = new ArrayList<>();
        private boolean fail;

        @Override
        public MessageBrokerType brokerType() {
            return MessageBrokerType.ROCKETMQ;
        }

        @Override
        public void send(MessageEnvelope envelope, MessageChannel channel) {
            sent.add(envelope);
            if (fail) {
                throw new IllegalStateException("controlled direct broker failure");
            }
        }
    }

    private static final class JdbcOutboxRepository implements MessageOutboxRepository {
        private final JdbcTemplate jdbcTemplate;

        private JdbcOutboxRepository(JdbcTemplate jdbcTemplate) {
            this.jdbcTemplate = jdbcTemplate;
        }

        @Override
        public Long insert(MessageOutboxMessage message) {
            jdbcTemplate.update("insert into recorded_outbox (message_id) values (?)", message.messageId());
            return 9001L;
        }

        @Override
        public List<MessageOutboxMessage> claimRunnable(Instant now, Instant staleBefore, int limit) {
            return List.of();
        }

        @Override
        public java.util.Optional<MessageOutboxMessage> claimById(Long outboxId, Instant now, Instant staleBefore) {
            return java.util.Optional.empty();
        }

        @Override
        public boolean markSent(Long outboxId, long expectedVersionNo, Instant sentAt) {
            return false;
        }

        @Override
        public boolean markRetry(Long outboxId, long expectedVersionNo, String lastError, Instant nextRunAt) {
            return false;
        }

        @Override
        public boolean markFailed(Long outboxId, long expectedVersionNo, String lastError) {
            return false;
        }
    }
}
