package io.saasforge.iam.autoconfigure;

import io.saasforge.iam.application.IamInitializationInstallationService;
import io.saasforge.iam.application.IamTenantAppInitializationService;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRepository;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after=IamPersistenceAutoConfiguration.class,
        afterName="io.saasforge.metadatarelease.autoconfigure.NativeInstallationJournalAutoConfiguration")
@ConditionalOnBean({IamTenantAppInitializationRepository.class,IamAccessRepository.class,IamTenantAppInitializationService.class,NativeInstallationJournal.class,Clock.class})
public class IamInitializationInstallationAutoConfiguration {
    @Bean @ConditionalOnMissingBean(IamInitializationInstallationService.class)
    IamInitializationInstallationService iamInitializationInstallationService(IamTenantAppInitializationRepository repository,IamAccessRepository access,
            IamTenantAppInitializationService management,NativeInstallationJournal journal,Clock clock) {
        return new IamInitializationInstallationService(repository,access,management,journal,clock);
    }
}
