package io.saasforge.app.metadatachange.config;

import io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class NativeMetadataVersionConfigurationTest {
    static final List<String> TYPES = List.of("REPORT", "BI_DATASET", "BI_DIMENSION", "BI_METRIC", "BI_CHART", "BI_DASHBOARD",
            "EXCHANGE_DATA_SOURCE", "EXCHANGE_QUERY", "EXCHANGE_TEMPLATE", "AI_PROMPT", "MESSAGE_TEMPLATE",
            "WORKFLOW_TEMPLATE", "FILE_PARSE_PROFILE", "CONTRACT_TEMPLATE", "AGENT_RELEASE", "AGENT_SKILL_RELEASE",
            "AGENT_CAPABILITY", "SANDBOX_TEMPLATE", "SANDBOX_PROFILE", "SANDBOX_PROVIDER_ROUTE", "IAM_INITIALIZATION_TEMPLATE", "MESSAGING_CONNECTION", "MESSAGING_BINDING", "MESSAGING_SUBSCRIPTION");
    private static final List<String> PORTS = List.of(
            "io.saasforge.bi.application.port.BiDatasetRepository",
            "io.saasforge.bi.application.port.BiChartRepository",
            "io.saasforge.bi.application.port.BiSemanticRepository",
            "io.saasforge.bi.application.port.BiDashboardRepository",
            "io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository",
            "io.saasforge.dataexchange.application.port.ExchangeQueryRepository",
            "io.saasforge.dataexchange.application.port.ExchangeTemplateRepository",
            "io.saasforge.ai.port.AiPromptTemplateRepository",
            "io.saasforge.ai.port.AiUseCaseRepository",
            "io.saasforge.notification.port.NotificationRepository",
            "io.saasforge.workflow.port.WorkflowTemplateRepository",
            "io.saasforge.fileparsing.port.FileParseProfileRepository",
            "io.saasforge.agent.port.metadata.AgentDefinitionRepository",
            "io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository",
            "io.saasforge.agent.port.metadata.AgentCapabilityRepository",
            "io.saasforge.agent.port.metadata.AgentReleaseRepository",
            "io.saasforge.agent.port.metadata.AgentSkillReleaseRepository",
            "io.saasforge.iam.core.initialization.IamTenantAppInitializationRepository",
            "io.saasforge.contract.port.ContractTemplateRepository",
            "io.saasforge.contract.port.ContractTemplateVersionRepository",
            "io.saasforge.reporting.application.port.ReportVersionRepository",
            "io.saasforge.reporting.application.port.ReportDefinitionRepository",
            "io.saasforge.sandbox.port.SandboxConfigurationRepository",
            "io.saasforge.messaging.port.config.MessagingConnectionRepository",
            "io.saasforge.messaging.port.config.MessagingBindingRepository",
            "io.saasforge.messaging.port.config.MessagingSubscriptionRepository");

    private ApplicationContextRunner context() throws Exception {
        var configurations = new ArrayList<Class<?>>();
        configurations.add(MetadataChangeRuntimeAutoConfiguration.class);
        for (String candidate : ImportCandidates.load(org.springframework.boot.autoconfigure.AutoConfiguration.class,
                getClass().getClassLoader())) {
            if (candidate.startsWith("io.saasforge.app.metadatachange.config.") && candidate.endsWith("VersionConfiguration")) {
                configurations.add(Class.forName(candidate));
            }
        }
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(configurations.toArray(Class<?>[]::new)))
                .withBean(MetadataRevisionRepository.class, () -> mock(MetadataRevisionRepository.class))
                .withBean(Clock.class, Clock::systemUTC);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    @Test void allDeclaredNativeSourcesAreRegisteredBeforeTheSharedReaderIsAssembled() throws Exception {
        var runner = context().withBean(ReportCanonicalJson.class, ReportCanonicalJson::new);
        for (String port : PORTS) {
            Class type = Class.forName(port);
            runner = runner.withBean(type, () -> mock(type));
        }
        runner.run(c -> {
            assertThat(c).hasNotFailed();
            var registry = c.getBean(MetadataResourceRegistry.class);
            assertThat(TYPES.stream().filter(type -> registry.nativeProvider(type).isPresent()).toList()).containsExactlyInAnyOrderElementsOf(TYPES);
        });
    }

    @Test void unavailableModulesDoNotClaimAnyNativeSource() throws Exception {
        context().run(c -> {
            assertThat(c).hasNotFailed();
            var registry = c.getBean(MetadataResourceRegistry.class);
            TYPES.forEach(type -> assertThat(registry.nativeProvider(type)).isEmpty());
        });
    }
}
