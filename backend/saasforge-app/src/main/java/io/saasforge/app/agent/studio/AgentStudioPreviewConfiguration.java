package io.saasforge.app.agent.studio;

import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.application.studio.AgentDraftMaterializationService;
import io.saasforge.agent.autoconfigure.AgentApplicationAutoConfiguration;
import io.saasforge.agent.autoconfigure.AgentManagementAutoConfiguration;
import io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.support.TransactionOperations;

@AutoConfiguration(
        after = {AgentApplicationAutoConfiguration.class, AgentManagementAutoConfiguration.class}, afterName = {"io.saasforge.agent.autoconfigure.AgentStudioMaterializationAutoConfiguration"})
public class AgentStudioPreviewConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(value = {
        AgentDraftMaterializationService.class,
        AgentRunSubmissionService.class,
        AgentReleaseRepository.class
    }, name = "agentTransactionOperations")
    public AgentPreviewService agentPreviewService(
            AgentDraftMaterializationService materialization,
            AgentRunSubmissionService submissions,
            AgentReleaseRepository releases,
            Clock clock,
            ObjectProvider<AgentModelProfileCompatibilityPort> models,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions) {
        return new AgentPreviewService(
                materialization,
                submissions,
                releases,
                clock,
                (context, code, required) -> {
                    var compatibility = models.getIfAvailable();
                    if (compatibility == null)
                        throw new ApplicationException(
                                ErrorType.BUSINESS,
                                "AGENT_MODEL_PROFILE_UNSUPPORTED",
                                "AGENT_MODEL_PROFILE_UNSUPPORTED");
                    compatibility.requireCompatible(context, code, required);
                },
                transactions);
    }
}
