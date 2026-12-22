package io.saasforge.scheduledtask.autoconfigure;

import io.saasforge.scheduledtask.adapter.scheduler.xxl.ScheduledTaskXxlJobProperties;
import io.saasforge.scheduledtask.adapter.scheduler.xxl.XxlJobScheduledTaskHandler;
import com.xxl.job.core.executor.impl.XxlJobSpringExecutor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(before = ScheduledTaskXxlJobAutoConfiguration.class)
@ConditionalOnClass(XxlJobSpringExecutor.class)
@EnableConfigurationProperties(ScheduledTaskXxlJobProperties.class)
@ConditionalOnProperty(prefix = "saasforge.scheduled-task.xxl-job", name = "enabled", havingValue = "true")
public class ScheduledTaskXxlJobValidationAutoConfiguration {

    @Bean
    public XxlJobConfigurationValidator xxlJobConfigurationValidator(ScheduledTaskXxlJobProperties properties) {
        validate(properties);
        return XxlJobConfigurationValidator.INSTANCE;
    }

    private static void validate(ScheduledTaskXxlJobProperties properties) {
        if (!hasText(properties.getAdmin().getAddresses())) {
            throw new IllegalArgumentException("saasforge.scheduled-task.xxl-job.admin.addresses must not be blank");
        }
        if (properties.getAdmin().getJobGroupId() == null) {
            throw new IllegalArgumentException("saasforge.scheduled-task.xxl-job.admin.job-group-id is required");
        }
        if (!hasText(properties.getExecutor().getAppname())) {
            throw new IllegalArgumentException("saasforge.scheduled-task.xxl-job.executor.appname must not be blank");
        }
        String handlerName = properties.getExecutor().getHandlerName();
        if (hasText(handlerName) && !XxlJobScheduledTaskHandler.HANDLER_NAME.equals(handlerName)) {
            throw new IllegalArgumentException("saasforge.scheduled-task.xxl-job.executor.handler-name must be "
                    + XxlJobScheduledTaskHandler.HANDLER_NAME);
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}

final class XxlJobConfigurationValidator {

    static final XxlJobConfigurationValidator INSTANCE = new XxlJobConfigurationValidator();

    private XxlJobConfigurationValidator() {
    }
}
