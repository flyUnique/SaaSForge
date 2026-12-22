package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.MetadataInstallRequesterAccessResolver;
import io.saasforge.app.metadatarelease.adapter.SessionValidatedPreparationExecutionAdapter;
import io.saasforge.app.metadatarelease.adapter.SessionValidatedReleaseAuthorizationAdapter;
import io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort;
import io.saasforge.app.security.AppContextResolverConfiguration;
import io.saasforge.asynctask.autoconfigure.AsyncTaskPersistenceAutoConfiguration;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.config.AuthSessionAutoConfiguration;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.metadatarelease.adapter.async.MetadataReleaseInstallJobHandler.InstallationAccessResolver;
import io.saasforge.metadatarelease.autoconfigure.MetadataReleasePersistenceAutoConfiguration;
import io.saasforge.metadatarelease.port.PreparationExecutionPort;
import io.saasforge.security.AppContextResolver;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {AsyncTaskPersistenceAutoConfiguration.class, AuthSessionAutoConfiguration.class,
        IamPersistenceAutoConfiguration.class, AppContextResolverConfiguration.class},
        before = {MetadataReleasePersistenceAutoConfiguration.class,
                io.saasforge.contract.autoconfigure.ContractInstallationPreviewFileAutoConfiguration.class,
                io.saasforge.contract.autoconfigure.ContractInstallationPreviewProofPersistenceAutoConfiguration.class,
                io.saasforge.contract.autoconfigure.ContractInstallationPreviewExecutionAutoConfiguration.class})
@ConditionalOnBean({IamAuthenticationService.class, AppContextResolver.class,
        RefreshSessionService.class, IamAccessRepository.class, Clock.class})
public class MetadataReleaseRequesterConfiguration {
    @Bean
    @ConditionalOnMissingBean(LiveReleaseAuthorizationPort.class)
    LiveReleaseAuthorizationPort liveMetadataReleaseAuthorization(IamAuthenticationService authentication,
            AppContextResolver applications, RefreshSessionService sessions, IamAccessRepository permissions) {
        return new SessionValidatedReleaseAuthorizationAdapter(authentication, applications, sessions, permissions);
    }
    @Bean
    @ConditionalOnMissingBean(io.saasforge.contract.port.ContractInstallationPreviewExecutionAccessPort.class)
    io.saasforge.contract.port.ContractInstallationPreviewExecutionAccessPort contractInstallationPreviewExecutionAccess(
            LiveReleaseAuthorizationPort authorization,IamAuthenticationService authentication,
            AppContextResolver applications,RefreshSessionService sessions) {
        return new io.saasforge.app.metadatarelease.adapter.SessionValidatedContractPreviewAccessAdapter(
                authentication,applications,sessions,authorization);
    }

    @Bean
    @ConditionalOnMissingBean(InstallationAccessResolver.class)
    InstallationAccessResolver metadataInstallRequesterAccessResolver(IamAuthenticationService authentication,
            AppContextResolver applications, RefreshSessionService sessions) {
        return new MetadataInstallRequesterAccessResolver(authentication, applications, sessions);
    }

    @Bean
    @ConditionalOnBean(AsyncJobRepository.class)
    @ConditionalOnMissingBean(PreparationExecutionPort.class)
    PreparationExecutionPort sessionValidatedPreparationExecutionPort(AsyncJobRepository jobs, Clock clock,
            InstallationAccessResolver requester) {
        return new SessionValidatedPreparationExecutionAdapter(jobs, clock, requester);
    }
}
