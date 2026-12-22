package io.saasforge.app.metadatarelease.config;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import io.saasforge.app.metadatarelease.adapter.MetadataApplicationRouteAdapter;
import io.saasforge.app.metadatarelease.adapter.MetadataApplicationUsageAdapter;
import io.saasforge.metadatarelease.autoconfigure.MetadataReleasePersistenceAutoConfiguration;
import io.saasforge.metadatarelease.core.application.MetadataApplicationDigest;
import io.saasforge.metadatarelease.core.application.MetadataApplicationRegistry;
import io.saasforge.metadatarelease.core.application.MetadataApplicationService;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationRoutePort;
import io.saasforge.metadatarelease.port.MetadataApplicationUsagePort;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.time.Clock;
import java.util.List;

@AutoConfiguration(after = {
        io.saasforge.app.metadatachange.routing.MetadataRouteConfiguration.class,
        BiMetadataContributorConfiguration.class,
        BiDimensionContributorConfiguration.class,
        BiChartContributorConfiguration.class,
        BiDashboardContributorConfiguration.class,
        MetadataReleasePersistenceAutoConfiguration.class,
        ReportingMetadataApplicationConfiguration.class,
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
        WorkflowContributorConfiguration.class,
        MetadataReleaseRequesterConfiguration.class
})
@ConditionalOnBean({MetadataApplicationContributor.class, MetadataApplicationRepository.class, ReleaseInstallationRepository.class,
        InstallationMaterialRepository.class, RouteService.class,
        LiveReleaseAuthorizationPort.class,
        DataSource.class, PlatformTransactionManager.class, Clock.class})
public class MetadataApplicationConfiguration {
    @Bean
    @ConditionalOnMissingBean(MetadataApplicationRoutePort.class)
    MetadataApplicationRoutePort metadataApplicationRoutePort(io.saasforge.metadatarelease.core.routing.RouteRegistry registry, RouteService routes) {
        return new MetadataApplicationRouteAdapter(registry, routes);
    }
    @Bean
    @ConditionalOnMissingBean(MetadataApplicationUsagePort.class)
    MetadataApplicationUsagePort metadataApplicationUsagePort(DataSource source) { return new MetadataApplicationUsageAdapter(source); }
    @Bean
    @ConditionalOnMissingBean(MetadataApplicationService.class)
    MetadataApplicationService metadataApplicationService(List<MetadataApplicationContributor> contributors,
            ReleaseInstallationRepository installations, InstallationMaterialRepository materials,
            MetadataApplicationRepository repository, MetadataApplicationRoutePort routes,
            MetadataApplicationUsagePort usage, PlatformTransactionManager transactions, Clock clock,
            LiveReleaseAuthorizationPort authorization) {
        return new MetadataApplicationService(new MetadataApplicationRegistry(contributors), installations, materials, repository, routes,
                usage, new MetadataApplicationDigest(), transactions, clock, IdWorker::getId, authorization);
    }
}
