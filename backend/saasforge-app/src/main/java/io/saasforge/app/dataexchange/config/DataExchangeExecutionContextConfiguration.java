package io.saasforge.app.dataexchange.config;

import io.saasforge.app.dataexchange.security.IamExportExecutionContextResolver;
import io.saasforge.app.security.AppContextResolverConfiguration;
import io.saasforge.dataexchange.application.port.ExportExecutionContextResolver;
import io.saasforge.dataexchange.autoconfigure.DataExchangeExportAutoConfiguration;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.security.AppContextResolver;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {IamPersistenceAutoConfiguration.class, AppContextResolverConfiguration.class},
        before = DataExchangeExportAutoConfiguration.class)
@ConditionalOnBean({IamAuthenticationService.class, AppContextResolver.class})
public class DataExchangeExecutionContextConfiguration {
    @Bean
    @ConditionalOnMissingBean(ExportExecutionContextResolver.class)
    ExportExecutionContextResolver exportExecutionContextResolver(IamAuthenticationService authentication, AppContextResolver applications) {
        return new IamExportExecutionContextResolver(authentication, applications);
    }
}
