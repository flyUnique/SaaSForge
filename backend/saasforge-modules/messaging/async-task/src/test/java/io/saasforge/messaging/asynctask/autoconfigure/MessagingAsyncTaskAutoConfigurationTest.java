package io.saasforge.messaging.asynctask.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.adapter.trigger.MqAsyncJobTrigger;
import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobMessagePublisher;
import io.saasforge.messaging.asynctask.AsyncJobMessageHandler;
import io.saasforge.messaging.autoconfigure.MessagingRuntimeAutoConfiguration;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageConsumeStartResult;
import io.saasforge.messaging.core.MessageConsumerDispatcher;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessagePublishCommand;
import io.saasforge.messaging.port.MessageConsumeLogRepository;
import io.saasforge.messaging.port.BrokerConsumerRegistrar;
import io.saasforge.messaging.port.BrokerMessageSender;
import io.saasforge.messaging.port.MessagePublisher;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class MessagingAsyncTaskAutoConfigurationTest {

    private final MessagePublisher messagePublisher = org.mockito.Mockito.mock(MessagePublisher.class);
    private final AsyncJobWorker worker = mock(AsyncJobWorker.class);
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withBean(io.saasforge.messaging.asynctask.core.AsyncJobTargetBindingService.class,io.saasforge.messaging.asynctask.MessagingTaskTestTargets::bindings)
            .withBean(org.springframework.transaction.PlatformTransactionManager.class,io.saasforge.messaging.asynctask.MessagingTaskTestTargets::transactions)
            .withConfiguration(AutoConfigurations.of(
                    MessagingAsyncTaskPublisherAutoConfiguration.class,
                    MessagingAsyncTaskConsumerAutoConfiguration.class
            ));

    @Test
    void registersAsyncJobMessagingBridgeWhenDependenciesExist() {
        contextRunner
                .withPropertyValues("saasforge.messaging.enabled=true")
                .withBean(MessagePublisher.class, () -> messagePublisher)
                .withBean(AsyncJobWorker.class, () -> worker)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> {
                    assertThat(context).hasSingleBean(AsyncJobMessagePublisher.class);
                    assertThat(context).hasBean("asyncJobMessageHandler");
                    assertThat(context).hasSingleBean(AsyncJobMessageHandler.class);
                });
    }

    @Test
    void masterSwitchPreventsAsyncTaskBridgeBeans() {
        contextRunner
                .withBean(MessagePublisher.class, () -> messagePublisher)
                .withBean(AsyncJobWorker.class, () -> worker)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> {
                    assertThat(context).doesNotHaveBean(AsyncJobMessagePublisher.class);
                    assertThat(context).doesNotHaveBean(AsyncJobMessageHandler.class);
                });
    }

    @Test
    void wiresMqTriggerAndAsyncJobConsumerAcrossMessagingAndAsyncTaskRuntimes() {
        RecordingMessagePublisher publisher = new RecordingMessagePublisher();
        org.mockito.Mockito.when(worker.findById(9001L)).thenReturn(java.util.Optional.of(asyncJob()));

        new ApplicationContextRunner()
                .withBean(io.saasforge.messaging.asynctask.core.AsyncJobTargetBindingService.class,io.saasforge.messaging.asynctask.MessagingTaskTestTargets::bindings)
                .withBean(org.springframework.transaction.PlatformTransactionManager.class,io.saasforge.messaging.asynctask.MessagingTaskTestTargets::transactions)
                .withConfiguration(AutoConfigurations.of(
                        MessagingRuntimeAutoConfiguration.class,
                        AsyncTaskRuntimeAutoConfiguration.class,
                        MessagingAsyncTaskPublisherAutoConfiguration.class,
                        MessagingAsyncTaskConsumerAutoConfiguration.class
                ))
                .withPropertyValues(
                        "saasforge.messaging.enabled=true",
                        "saasforge.messaging.consumer.enabled=true",
                        "saasforge.messaging.channels.async-job.broker=rocketmq",
                        "saasforge.messaging.channels.async-job.publish-mode=direct",
                        "saasforge.messaging.channels.async-job.rocketmq.topic=async-job"
                )
                .withBean(io.saasforge.messaging.port.MessageTargetSender.class,() -> org.mockito.Mockito.mock(io.saasforge.messaging.port.MessageTargetSender.class))
                .withBean(io.saasforge.messaging.core.MessagingTargetResolver.class,() -> {
                    var targets=mock(io.saasforge.messaging.core.MessagingTargetResolver.class);
                    org.mockito.Mockito.when(targets.restore(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any()))
                            .thenReturn(new io.saasforge.messaging.core.ResolvedMessageTarget(envelope().target(),source().channel(),envelope().target().bindingOwner(),
                                    new io.saasforge.messaging.core.config.RocketMqConnectionSettings(List.of("fixture:9876"),"fixture-producer",false,
                                            io.saasforge.messaging.core.config.MessagingCredentialKind.NONE,java.time.Duration.ofSeconds(3))));return targets;
                })
                .withBean(MessagePublisher.class, () -> publisher)
                .withBean(AsyncJobRepository.class, () -> {
                    AsyncJobRepository repository = mock(AsyncJobRepository.class);
                    org.mockito.Mockito.when(repository.findById(9001L)).thenReturn(java.util.Optional.of(asyncJob()));
                    return repository;
                })
                .withBean(AsyncJobWorker.class, () -> worker)
                .withBean(MessageConsumeLogRepository.class, RecordingConsumeLog::new)
                .withBean(BrokerConsumerRegistrar.class, NoOpRocketMqRegistrar::new)
                .withBean(BrokerMessageSender.class, NoOpRocketMqSender::new)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> {
                    assertThat(context).hasSingleBean(MqAsyncJobTrigger.class);

                    context.getBean(MqAsyncJobTrigger.class).trigger(asyncJob());

                    assertThat(publisher.commands).singleElement().satisfies(command -> {
                        assertThat(command.channelCode()).isEqualTo("async-job");
                        assertThat(command.payload()).isEqualTo("{\"jobId\":\"9001\"}");
                    });

                    context.getBean(MessageConsumerDispatcher.class).dispatch(envelope(), source());

                    verify(worker).runById(9001L);
                });
    }

    private static final class NoOpRocketMqRegistrar implements BrokerConsumerRegistrar {

        @Override
        public MessageBrokerType brokerType() {
            return MessageBrokerType.ROCKETMQ;
        }

        @Override
        public void register(io.saasforge.messaging.core.MessageConsumerBinding binding) {
        }
    }

    private static final class NoOpRocketMqSender implements BrokerMessageSender {

        @Override
        public MessageBrokerType brokerType() {
            return MessageBrokerType.ROCKETMQ;
        }

        @Override
        public void send(MessageEnvelope envelope, io.saasforge.messaging.core.MessageChannel channel) {
        }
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

    private static io.saasforge.messaging.core.MessageReceiveContext source() {
        return new io.saasforge.messaging.core.MessageReceiveContext(101L,102L,501L,502L,io.saasforge.metadata.MetadataOwner.app(1L),"async-job",
                new io.saasforge.messaging.core.MessageChannel("async-job",MessageBrokerType.ROCKETMQ,io.saasforge.messaging.core.MessagePublishMode.RELIABLE_OUTBOX,
                        new io.saasforge.messaging.core.MessageDestination(Map.of("topic","async-job"))));
    }

    private static MessageEnvelope envelope() {
        return new MessageEnvelope(io.saasforge.security.ExecutionScope.APP,
                "message-1",
                "async-job",
                "async-job:9001",
                MessageBrokerType.ROCKETMQ,
                2L,
                1L,
                "trace-1",
                Map.of(),
                "{\"jobId\":\"9001\"}",
                Instant.EPOCH,
                new io.saasforge.messaging.core.MessageTargetReference(io.saasforge.metadata.MetadataOwner.app(1L),103L,101L,102L));
    }

    private static final class RecordingMessagePublisher implements MessagePublisher {
        private final List<MessagePublishCommand> commands = new ArrayList<>();

        @Override public MessageEnvelope publishRequired(MessagePublishCommand command) { commands.add(command);return null; }

        @Override
        public MessageEnvelope publishAfterCommit(MessagePublishCommand command) {
            commands.add(command);
            return null;
        }

        @Override
        public MessageEnvelope publish(MessagePublishCommand command) {
            commands.add(command);
            return null;
        }
    }

    private static final class RecordingConsumeLog implements MessageConsumeLogRepository {

        @Override
        public MessageConsumeStartResult tryStart(MessageEnvelope envelope, io.saasforge.messaging.core.MessageReceiveContext source) {
            return MessageConsumeStartResult.started(0L);
        }

        @Override
        public boolean markSucceeded(io.saasforge.security.ExecutionScope executionScope, Long tenantId, Long sourceAppId, Long connectionId, String consumerCode, String messageId, long expectedVersionNo, Instant now) {
            return true;
        }

        @Override
        public boolean markFailed(io.saasforge.security.ExecutionScope executionScope, Long tenantId, Long sourceAppId, Long connectionId, String consumerCode, String messageId, long expectedVersionNo, String lastError, Instant now) {
            return true;
        }
    }
}
