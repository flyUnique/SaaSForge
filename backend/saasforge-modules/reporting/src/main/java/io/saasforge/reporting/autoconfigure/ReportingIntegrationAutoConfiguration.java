package io.saasforge.reporting.autoconfigure;

import io.saasforge.event.catalog.EventDefinitionProvider;
import io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.notification.port.MessageRecipientStrategyResolverPort;
import io.saasforge.reporting.adapter.notification.EventPublisherReportNotificationAdapter;
import io.saasforge.reporting.adapter.notification.ReportExecutionRequesterRecipientStrategyResolver;
import io.saasforge.reporting.adapter.notification.ReportScheduleRecipientsStrategyResolver;
import io.saasforge.reporting.adapter.notification.ReportShareCreatorRecipientStrategyResolver;
import io.saasforge.reporting.application.port.ReportNotificationPort;
import io.saasforge.reporting.domain.event.ReportingEventDefinitionProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {ReportingApplicationAutoConfiguration.class, EventRuntimeAutoConfiguration.class})
public class ReportingIntegrationAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(ReportingEventDefinitionProvider.class)
    EventDefinitionProvider reportingEventDefinitionProvider() {
        return new ReportingEventDefinitionProvider();
    }

    @Bean
    @ConditionalOnBean(EventPublisher.class)
    @ConditionalOnMissingBean(ReportNotificationPort.class)
    EventPublisherReportNotificationAdapter reportNotificationPort(EventPublisher eventPublisher) {
        return new EventPublisherReportNotificationAdapter(eventPublisher);
    }

    @Bean
    @ConditionalOnMissingBean(ReportScheduleRecipientsStrategyResolver.class)
    MessageRecipientStrategyResolverPort reportScheduleRecipientsStrategyResolver() {
        return new ReportScheduleRecipientsStrategyResolver();
    }

    @Bean
    @ConditionalOnMissingBean(ReportExecutionRequesterRecipientStrategyResolver.class)
    MessageRecipientStrategyResolverPort reportExecutionRequesterRecipientStrategyResolver() {
        return new ReportExecutionRequesterRecipientStrategyResolver();
    }

    @Bean
    @ConditionalOnMissingBean(ReportShareCreatorRecipientStrategyResolver.class)
    MessageRecipientStrategyResolverPort reportShareCreatorRecipientStrategyResolver() {
        return new ReportShareCreatorRecipientStrategyResolver();
    }
}
