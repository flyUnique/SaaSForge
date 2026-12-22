package io.saasforge.app.messaging;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.messaging.autoconfigure.MessagingPersistenceAutoConfiguration;
import io.saasforge.messaging.autoconfigure.MessagingProperties;
import io.saasforge.messaging.autoconfigure.MessagingPropertiesAutoConfiguration;
import io.saasforge.messaging.autoconfigure.MessagingRuntimeAutoConfiguration;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageDestination;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessagePublishCommand;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.kafka.autoconfigure.KafkaMessagingAutoConfiguration;
import io.saasforge.messaging.port.BrokerMessageSender;
import io.saasforge.messaging.port.MessageHandler;
import io.saasforge.messaging.port.MessagePublisher;
import io.saasforge.messaging.rocketmq.autoconfigure.RocketMqMessagingAutoConfiguration;
import io.saasforge.security.ExecutionScope;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.LockSupport;

/** A real, killable JVM; all fault controls and observations stay in test sources. */
public final class BrokerAcceptanceProcess {
    private BrokerAcceptanceProcess() { }

    public static void main(String[] args) throws Exception {
        AcceptanceCommandLoop.run(args, BrokerAcceptanceProcess::command, ConfigurationUnderTest.class);
    }

    private static Object command(org.springframework.context.ConfigurableApplicationContext context,
            String[] command) throws Exception {
        ObjectMapper json = context.getBean(ObjectMapper.class);
        JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
        TransactionTemplate transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        Object response;
        if ("configure".equals(command[1])) {
            return PersistentMessagingAcceptanceFixture.configure(context,command[2],command[3],command[4],"acceptance","acceptance",command.length<=5,command.length>5?command[5]:command[4]);
        }
        if (List.of("default","subscription","observations","add-subscription").contains(command[1])) return PersistentMessagingAcceptanceFixture.managementCommand(context,command);
        if ("wire".equals(command[1])) {
            var original=json.readValue(command[2],MessageEnvelope.class);
            var selector=io.saasforge.messaging.core.MessageTargetSelector.named(command[3],PersistentMessagingAcceptanceFixture.authority(jdbc,original.sourceAppId()));
            var publication=new MessagePublishCommand(original.executionScope(),original.channelCode(),original.messageKey(),original.tenantId(),original.sourceAppId(),original.traceId(),original.headers(),original.payload(),selector);
            var target=context.getBean(io.saasforge.messaging.core.MessagingTargetResolver.class).resolve(publication,selector);
            var wire=publication.toEnvelope(command[4],target.channel().brokerType(),original.createdAt(),target.reference());
            BrokerAcceptanceReplay.send(context,wire);
            return Map.of("messageId",wire.messageId(),"connectionId",target.reference().connectionId().toString());
        }
        if ("publish".equals(command[1])) {
            long tenant = Long.parseLong(command[2]);
            long app = Long.parseLong(command[3]);
            // A closed server-owned fixture catalog, not client-selected production context.
            if (!List.of(1L, 2L).contains(tenant) || !List.of(11L, 22L).contains(app)) {
                throw new IllegalArgumentException("unregistered acceptance scope");
            }
            response = transaction.execute(status -> {
                jdbc.update("""
                        insert into mq_acceptance_request(tenant_id,source_app_id,request_key,fail_consumer,block_consumer)
                        values (?,?,?,?,?)
                        """, tenant, app, command[4], Boolean.parseBoolean(command[6]), Boolean.parseBoolean(command[7]));
                MessageEnvelope envelope = context.getBean(MessagePublisher.class).publishRequired(
                        new MessagePublishCommand(ExecutionScope.APP, "acceptance", command[4], tenant, app,
                                "trace-" + command[4], Map.of("acceptance-marker", "wire-value"),
                                "{\"value\":\"durable-effect\"}",command.length>8?io.saasforge.messaging.core.MessageTargetSelector.named(command[8],PersistentMessagingAcceptanceFixture.authority(jdbc,app)):io.saasforge.messaging.core.MessageTargetSelector.defaultTarget()));
                if (Boolean.parseBoolean(command[5])) {
                    status.setRollbackOnly();
                }
                return envelope;
            });
        } else if ("metrics".equals(command[1])) {
            long skipped = context.getBean(MeterRegistry.class).find("saasforge.messaging.consumer.duration")
                    .tag("outcome", "skipped").timers().stream().mapToLong(io.micrometer.core.instrument.Timer::count).sum();
            response = Map.of("skipped", skipped);
        } else if ("replay".equals(command[1])) {
            MessageEnvelope original = json.readValue(command[2], MessageEnvelope.class);
            MessageEnvelope envelope=original;
            if (command.length==5) {
                long tenant=Long.parseLong(command[3]);long app=Long.parseLong(command[4]);
                if (!List.of(1L,2L).contains(tenant) || !List.of(11L,22L).contains(app)) throw new IllegalArgumentException("unregistered fixture scope");
                var publication=new MessagePublishCommand(original.executionScope(),original.channelCode(),original.messageKey(),tenant,app,original.traceId(),original.headers(),original.payload());
                var target=context.getBean(io.saasforge.messaging.core.MessagingTargetResolver.class).resolve(publication,publication.targetSelector());
                envelope=publication.toEnvelope(original.messageId(),target.channel().brokerType(),original.createdAt(),target.reference());
            }
            BrokerAcceptanceReplay.send(context,envelope);
            response = Map.of("replayed", envelope.messageId());
        } else {
            throw new IllegalArgumentException("unknown command: " + command[1]);
        }
        return response;
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableScheduling
    @org.springframework.transaction.annotation.EnableTransactionManagement
    @ImportAutoConfiguration({DataSourceAutoConfiguration.class, DataSourceTransactionManagerAutoConfiguration.class,
            JdbcTemplateAutoConfiguration.class, MybatisPlusAutoConfiguration.class, JacksonAutoConfiguration.class,
            TaskSchedulingAutoConfiguration.class, MessagingPropertiesAutoConfiguration.class,
            MessagingPersistenceAutoConfiguration.class, MessagingRuntimeAutoConfiguration.class,
            io.saasforge.messaging.autoconfigure.MessagingConfigurationPersistenceAutoConfiguration.class,
            io.saasforge.messaging.autoconfigure.MessagingConfigurationAutoConfiguration.class,
            io.saasforge.messaging.autoconfigure.MessagingSubscriptionAutoConfiguration.class,
            io.saasforge.messaging.autoconfigure.MessagingClientMaintenanceAutoConfiguration.class,
            KafkaMessagingAutoConfiguration.class, RocketMqMessagingAutoConfiguration.class})
    static class ConfigurationUnderTest {
        @Bean
        io.saasforge.messaging.core.config.MessagingChannelDefinition acceptanceChannel() {
            return new io.saasforge.messaging.core.config.MessagingChannelDefinition("acceptance",true);
        }
        @Bean
        io.saasforge.messaging.core.MessagingNodeIdentity acceptanceNode(JdbcTemplate jdbc,MessagingProperties properties) {
            if (!"ADMIN".equals(jdbc.queryForObject("select tenant_type from sys_tenant where id=1 and status='ACTIVE'",String.class))) throw new IllegalStateException("registered ADMIN fixture required");
            return new io.saasforge.messaging.core.MessagingNodeIdentity(1L,"process-"+ProcessHandle.current().pid(),"pid-"+ProcessHandle.current().pid()+"-"+java.util.UUID.randomUUID(),properties.consumer().workerGroup());
        }
        @Bean
        MeterRegistry acceptanceMetrics() {
            return new SimpleMeterRegistry();
        }

        @Bean
        MessageHandler acceptanceHandler(JdbcTemplate jdbc) {
            return new MessageHandler() {
                @Override public String consumerCode() { return "acceptance"; }
                @Override public String channelCode() { return "acceptance"; }

                @Override
                public void handle(MessageEnvelope envelope) {
                    var request = jdbc.queryForMap("""
                            select fail_consumer,block_consumer from mq_acceptance_request
                            where tenant_id=? and source_app_id=? and request_key=?
                            """, envelope.tenantId(), envelope.sourceAppId(), envelope.messageKey());
                    jdbc.update("""
                            insert into mq_acceptance_attempt(id,tenant_id,source_app_id,connection_id,message_id,execution_ref)
                            values (?,?,?,?,?,?)
                            """, MybatisPlusIdGenerator.nextId(), envelope.tenantId(), envelope.sourceAppId(), envelope.target().connectionId(),
                            envelope.messageId(), "acceptance-process:" + ProcessHandle.current().pid());
                    if (Boolean.TRUE.equals(request.get("block_consumer"))) {
                        while (!Thread.currentThread().isInterrupted()) {
                            LockSupport.parkNanos(100_000_000L);
                        }
                        throw new IllegalStateException("acceptance process interrupted");
                    }
                    if (Boolean.TRUE.equals(request.get("fail_consumer"))) {
                        throw new IllegalStateException("controlled durable consumer failure");
                    }
                    jdbc.update("""
                            insert into mq_acceptance_effect(tenant_id,source_app_id,connection_id,message_id,request_key,payload,trace_id,marker)
                            values (?,?,?,?,?,?,?,?) on conflict (tenant_id,source_app_id,connection_id,message_id) do nothing
                            """, envelope.tenantId(), envelope.sourceAppId(), envelope.target().connectionId(), envelope.messageId(), envelope.messageKey(),
                            envelope.payload(), envelope.traceId(), envelope.headers().get("acceptance-marker"));
                }
            };
        }
    }
}
