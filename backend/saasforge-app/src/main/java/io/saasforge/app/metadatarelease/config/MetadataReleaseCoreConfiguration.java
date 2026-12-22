package io.saasforge.app.metadatarelease.config;

import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.ReleaseBundleService;
import io.saasforge.metadatarelease.core.ReleaseDependencyGraph;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.metadatarelease.port.ReleaseAttachmentContentPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import java.util.List;

@AutoConfiguration(after = {
        BiMetadataContributorConfiguration.class,
        BiDimensionContributorConfiguration.class,
        BiChartContributorConfiguration.class,
        BiDashboardContributorConfiguration.class,
        MetadataReleaseJsonConfiguration.class,
        io.saasforge.app.metadatarelease.adapter.MetadataReleaseAdapterConfiguration.class,
        AgentCapabilityContributorConfiguration.class,
        AgentSkillContributorConfiguration.class,
        AgentReleaseContributorConfiguration.class,
        AgentPolicyContributorConfiguration.class,
        AiPromptContributorConfiguration.class,
        CacheContributorConfiguration.class,
        ContractContributorConfiguration.class,
        DocumentContributorConfiguration.class,
        ExchangeContributorConfiguration.class,
        FileParseProfileContributorConfiguration.class,
        IamInitializationContributorConfiguration.class,
        MessageRuleContributorConfiguration.class,
        MessageTemplateContributorConfiguration.class,
        SandboxContributorConfiguration.class,
        WorkflowContributorConfiguration.class
}, before = {MetadataReleaseRuntimeConfiguration.class, MetadataReleaseWebConfiguration.class})
@EnableConfigurationProperties(MetadataReleaseProperties.class)
@ConditionalOnBean({MetadataContributor.class, PortableArtifactJson.class})
public class MetadataReleaseCoreConfiguration {
    @Bean
    @ConditionalOnMissingBean(ReleaseBundleService.class)
    ReleaseBundleService releaseBundleService(List<MetadataContributor> contributors, PortableArtifactJson json,
            MetadataReleaseProperties properties, ObjectProvider<ReleaseAttachmentContentPort> files) {
        return new ReleaseBundleService(contributors, json, new ReleaseDependencyGraph(), properties.getMaxBundleBytes(),
                properties.attachmentLimits(), files.getIfAvailable(ReleaseAttachmentContentPort::unavailable));
    }
}
