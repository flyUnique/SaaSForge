package io.saasforge.app.fileparsing.security;

import io.saasforge.app.security.AppContextResolverConfiguration;
import io.saasforge.fileparsing.autoconfigure.FileParsingPersistenceAutoConfiguration;
import io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.security.AppContextResolver;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {
        FileParsingPersistenceAutoConfiguration.class,
        IamPersistenceAutoConfiguration.class,
        AppContextResolverConfiguration.class
})
@ConditionalOnBean({
        FileParseRequestRepository.class,
        AppContextResolver.class,
        IamAuthenticationService.class
})
public class FileParseAiExecutionContextConfiguration {

    @Bean
    @ConditionalOnMissingBean(io.saasforge.fileparsing.port.FileParseDebugRequesterResolver.class)
    public io.saasforge.fileparsing.port.FileParseDebugRequesterResolver fileParseDebugRequesterResolver(
            AppContextResolver apps, IamAuthenticationService authentication) {
        return new RequestedByFileParseDebugContextResolver(apps, authentication);
    }

    @Bean
    @ConditionalOnMissingBean(FileParseAiExecutionContextResolver.class)
    public FileParseAiExecutionContextResolver fileParseAiExecutionContextResolver(
            FileParseRequestRepository requestRepository,
            AppContextResolver appContextResolver,
            IamAuthenticationService iamAuthenticationService
    ) {
        return new RequestedByFileParseAiExecutionContextResolver(
                requestRepository,
                appContextResolver,
                iamAuthenticationService
        );
    }
}
