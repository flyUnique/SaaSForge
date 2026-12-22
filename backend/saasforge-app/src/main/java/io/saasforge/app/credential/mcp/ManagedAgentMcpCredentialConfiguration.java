package io.saasforge.app.credential.mcp;

import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.context.AgentSessionSourcePolicy;
import io.saasforge.agent.application.mcp.AgentMcpSkillContextService;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.application.runtime.EffectiveAgentPolicyResolver;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.app.agent.workflow.WorkflowMcpExecutionAuthority;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthorityRepository;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import io.saasforge.workflow.port.graph.WorkflowGraphRunRepository;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.security.AuthorizationPort;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
public class ManagedAgentMcpCredentialConfiguration {
    @Bean
    @Lazy(false)
    AgentMcpCredentialSlots agentMcpCredentialSlots(JdbcTemplate jdbc, CredentialAdoptionReadiness readiness,
            Environment environment) {
        AgentMcpCredentialCutover.requireReady(readiness, jdbc, environment);
        return new AgentMcpCredentialSlots(jdbc);
    }

    @Bean
    WorkflowMcpExecutionAuthority workflowMcpExecutionAuthority(WorkflowInstanceRepository instances,
            WorkflowGraphRunRepository graph, WorkflowTemplateRepository templates,
            WorkflowRunExecutionAuthorityRepository authorities, AgentCurrentSecurityContextResolver identities,
            ObjectMapper mapper, Clock clock) {
        return new WorkflowMcpExecutionAuthority(instances, graph, templates, authorities, identities, mapper, clock);
    }

    @Bean
    AgentMcpCredentialAuthority agentMcpCredentialAuthority(AgentMcpConnectionRepository connections,
            AgentMcpCredentialSlots slots, CurrentCredentialUser users, AuthorizationPort authorization,
            AgentRunRepository runs, AgentToolCallRepository toolCalls, AgentCapabilityRepository capabilities,
            AgentSessionLeaseRepository leases, AgentCurrentSecurityContextResolver identities, AsyncJobRepository jobs, Clock clock,
            ObjectProvider<AgentSessionSourcePolicy> sessionSources, ObjectProvider<AgentMcpSkillContextService> skillSources,
            AgentPayloadCodec payloads, WorkflowMcpExecutionAuthority workflows, AgentReleaseRepository releases,
            EffectiveAgentPolicyResolver policies) {
        return new AgentMcpCredentialAuthority(connections, slots, users, authorization, runs, toolCalls, capabilities,
                leases, identities, jobs, clock, sessionSources, skillSources, payloads, workflows, releases, policies);
    }

    @Bean
    ManagedAgentMcpCredentials managedAgentMcpCredentials(AgentMcpCredentialSlots slots, AgentMcpCredentialAuthority authority,
            CredentialRepository records, CredentialBindingRepository bindings, CredentialBindingService bindingService,
            CredentialAccessService access, @Qualifier("agentTransactionOperations") TransactionOperations transactions, Clock clock) {
        return new ManagedAgentMcpCredentials(slots, authority, records, bindings, bindingService, access, transactions, clock);
    }
}
