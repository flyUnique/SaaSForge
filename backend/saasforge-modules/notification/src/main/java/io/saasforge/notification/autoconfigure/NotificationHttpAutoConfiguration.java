package io.saasforge.notification.autoconfigure;

import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.httpclient.autoconfigure.HttpClientRuntimeAutoConfiguration;
import io.saasforge.httpclient.core.service.HttpInvocationService;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.notification.adapter.channel.http.HttpCallbackMessageChannelPort;
import io.saasforge.notification.adapter.messaging.NotificationDeliveryProperties;
import io.saasforge.notification.adapter.persistence.jdbc.JdbcNotificationHttpRepository;
import io.saasforge.notification.application.NotificationSecretCodec;
import io.saasforge.notification.application.http.NotificationHttpExecutionService;
import io.saasforge.notification.application.http.NotificationHttpSubmissionService;
import io.saasforge.notification.port.NotificationExecutionContextPort;
import io.saasforge.notification.port.NotificationHttpRepository;
import io.saasforge.notification.port.NotificationRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Clock;

@AutoConfiguration(after={NotificationPersistenceAutoConfiguration.class,HttpClientRuntimeAutoConfiguration.class,
        AsyncTaskRuntimeAutoConfiguration.class},before=NotificationRuntimeAutoConfiguration.class)
@ConditionalOnBean({NotificationRepository.class,HttpInvocationService.class,AsyncJobRepository.class,JdbcTemplate.class,PlatformTransactionManager.class})
@EnableConfigurationProperties(NotificationDeliveryProperties.class)
public class NotificationHttpAutoConfiguration {
    @Bean @ConditionalOnMissingBean(NotificationHttpRepository.class)
    public NotificationHttpRepository notificationHttpRepository(JdbcTemplate jdbc) { return new JdbcNotificationHttpRepository(jdbc); }

    @Bean @ConditionalOnMissingBean(io.saasforge.notification.port.NotificationHttpRetentionPort.class)
    public io.saasforge.notification.adapter.retention.JdbcNotificationHttpRetentionPort notificationHttpRetention(JdbcTemplate jdbc) {
        return new io.saasforge.notification.adapter.retention.JdbcNotificationHttpRetentionPort(jdbc);
    }

    @Bean @ConditionalOnMissingBean(NotificationHttpSubmissionService.class)
    public NotificationHttpSubmissionService notificationHttpSubmissionService(NotificationRepository notifications,
            NotificationHttpRepository ledger,HttpEndpointProfileRepository profiles,AsyncJobService submissions,
            AsyncJobRepository jobs,NotificationDeliveryProperties properties,ObjectProvider<NotificationSecretCodec> secrets,
            ObjectProvider<Clock> clock,PlatformTransactionManager transactions,
            ObjectProvider<io.saasforge.notification.port.NotificationDeliveryRouting> routing) {
        return new NotificationHttpSubmissionService(notifications,ledger,profiles,submissions,jobs,properties,
                secrets.getIfAvailable(NotificationSecretCodec::unavailable),MybatisPlusIdGenerator::nextId,
                clock.getIfAvailable(Clock::systemUTC),new TransactionTemplate(transactions),
                routing.getIfAvailable(io.saasforge.notification.port.NotificationDeliveryRouting::threadOnly));
    }

    @Bean @ConditionalOnMissingBean(NotificationHttpExecutionService.class)
    public NotificationHttpExecutionService notificationHttpExecutionService(NotificationRepository notifications,
            NotificationHttpRepository ledger,AsyncJobRepository jobs,HttpEndpointProfileRepository profiles,
            NotificationHttpSubmissionService submissions,HttpInvocationService http,ObjectProvider<NotificationExecutionContextPort> contexts,
            ObjectProvider<NotificationSecretCodec> secrets,ObjectProvider<Clock> clock,PlatformTransactionManager transactions) {
        return new NotificationHttpExecutionService(notifications,ledger,jobs,profiles,submissions,http,
                job -> contexts.getIfAvailable(() -> ignored -> { throw new IllegalStateException("NOTIFICATION_IAM_CONTEXT_UNAVAILABLE"); }).restore(job),
                secrets.getIfAvailable(NotificationSecretCodec::unavailable),MybatisPlusIdGenerator::nextId,
                clock.getIfAvailable(Clock::systemUTC),new TransactionTemplate(transactions));
    }
    @Bean @ConditionalOnMissingBean(io.saasforge.notification.application.http.NotificationHttpReconciliationService.class)
    public io.saasforge.notification.application.http.NotificationHttpReconciliationService notificationHttpReconciliationService(
            NotificationRepository notifications,NotificationHttpRepository ledger,AsyncJobRepository jobs,
            ObjectProvider<io.saasforge.notification.port.NotificationHttpReconciliationProofPort> proof,
            ObjectProvider<Clock> clock,PlatformTransactionManager transactions,NotificationHttpSubmissionService submissions) {
        return new io.saasforge.notification.application.http.NotificationHttpReconciliationService(notifications,ledger,jobs,
                proof.getIfAvailable(io.saasforge.notification.port.NotificationHttpReconciliationProofPort::unavailable),
                MybatisPlusIdGenerator::nextId,clock.getIfAvailable(Clock::systemUTC),new TransactionTemplate(transactions),submissions);
    }
    @Bean @ConditionalOnMissingBean(HttpCallbackMessageChannelPort.class)
    public HttpCallbackMessageChannelPort notificationHttpChannel(NotificationHttpExecutionService executions) { return executions.channel(); }
}
