package io.saasforge.app.agent.schedule;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.autoconfigure.AgentApplicationAutoConfiguration;
import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.app.agent.config.AgentSecurityBridgeConfiguration;
import io.saasforge.scheduledtask.autoconfigure.ScheduledTaskRuntimeAutoConfiguration;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDefinitionService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskScheduleService;
import io.saasforge.scheduledtask.port.ScheduledTaskDefinitionRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.function.Supplier;

@AutoConfiguration(after = {
        AgentApplicationAutoConfiguration.class,
        AgentSecurityBridgeConfiguration.class,
        ScheduledTaskRuntimeAutoConfiguration.class
})
@ConditionalOnBean({ScheduledTaskDefinitionService.class, ScheduledTaskScheduleService.class})
public class AgentScheduleConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public AgentScheduleBindingRepository agentScheduleBindingRepository(JdbcTemplate jdbc, ObjectMapper json) {
        return new JdbcAgentScheduleBindingRepository(jdbc, json);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({AgentAliasRepository.class, AgentReleaseRepository.class,
            AgentPayloadCodec.class, AgentCurrentSecurityContextResolver.class,
            AgentRunSubmissionService.class, AgentThreadRepository.class})
    public AgentRunScheduledTaskHandler agentRunScheduledTaskHandler(
            AgentScheduleBindingRepository bindings,
            AgentAliasRepository aliases,
            AgentReleaseRepository releases,
            AgentPayloadCodec payloads,
            AgentCurrentSecurityContextResolver contexts,
            AgentRunSubmissionService submissions,
            AgentThreadRepository threads,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            ObjectMapper json,
            Clock clock
    ) {
        return new AgentRunScheduledTaskHandler(
                bindings, aliases, releases, payloads, contexts, submissions, threads, transactions, json, clock
        );
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({AgentAliasRepository.class, AgentReleaseRepository.class,
            AgentPayloadCodec.class, AgentCurrentSecurityContextResolver.class,
            AgentRunSubmissionService.class, AgentThreadRepository.class})
    public AgentScheduleAsyncJobHandler agentScheduleAsyncJobHandler(
            ScheduledTaskScheduleService schedules,
            AgentRunScheduledTaskHandler dispatcher
    ) {
        return new AgentScheduleAsyncJobHandler(schedules, dispatcher);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({AgentAliasRepository.class, AgentReleaseRepository.class,
            AgentPayloadCodec.class, AgentCurrentSecurityContextResolver.class,
            AgentRunSubmissionService.class, AgentThreadRepository.class})
    public AgentScheduleService agentScheduleService(
            AgentScheduleBindingRepository bindings,
            AgentAliasRepository aliases,
            ScheduledTaskDefinitionService definitions,
            ScheduledTaskDefinitionRepository definitionRows,
            ScheduledTaskScheduleService schedules,
            AgentPayloadCodec payloads,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            @Qualifier("agentIdSupplier") Supplier<Long> ids,
            Clock clock,
            ObjectMapper json
    ) {
        return new AgentScheduleService(
                bindings, aliases, definitions, definitionRows, schedules, payloads, transactions, ids, clock, json
        );
    }
}
