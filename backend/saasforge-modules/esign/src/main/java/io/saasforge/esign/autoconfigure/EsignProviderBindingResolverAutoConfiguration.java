package io.saasforge.esign.autoconfigure;

import io.saasforge.esign.application.EsignProviderBindingResolver;
import io.saasforge.esign.port.EsignProviderSealBindingRepository;
import io.saasforge.esign.port.EsignProviderSubjectBindingRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = EsignPersistenceAutoConfiguration.class)
@ConditionalOnBean({EsignProviderSubjectBindingRepository.class, EsignProviderSealBindingRepository.class})
public class EsignProviderBindingResolverAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    EsignProviderBindingResolver esignProviderBindingResolver(
            EsignProviderSubjectBindingRepository subjectRepository,
            EsignProviderSealBindingRepository sealRepository
    ) {
        return new EsignProviderBindingResolver(subjectRepository, sealRepository);
    }
}
