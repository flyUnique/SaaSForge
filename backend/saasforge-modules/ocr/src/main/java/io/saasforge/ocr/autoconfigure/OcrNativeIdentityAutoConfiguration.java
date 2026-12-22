package io.saasforge.ocr.autoconfigure;

import io.saasforge.ocr.adapter.persistence.mybatis.JdbcOcrNativeIdentityLookup;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import io.saasforge.ocr.application.OcrProfileSelection;
import io.saasforge.ocr.port.OcrExecutionProfileCatalog;
import io.saasforge.ocr.port.OcrNativeIdentityLookup;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

@AutoConfiguration(after=OcrNativeAutoConfiguration.class)
@EnableConfigurationProperties(OcrProperties.class)
@ConditionalOnBean({DataSource.class,OcrNativeRecognitionRepository.class})
public class OcrNativeIdentityAutoConfiguration {
    @Bean @ConditionalOnMissingBean(OcrNativeIdentityLookup.class)
    public OcrNativeIdentityLookup ocrNativeIdentityLookup(DataSource source,OcrNativeRecognitionRepository facts) {return new JdbcOcrNativeIdentityLookup(new JdbcTemplate(source),facts);}
    @Bean @ConditionalOnBean(OcrExecutionProfileRegistry.class) @ConditionalOnMissingBean(OcrExecutionProfileCatalog.class)
    public OcrExecutionProfileCatalog ocrExecutionProfileCatalog(OcrProperties properties,OcrExecutionProfileRegistry profiles) {
        var selections=properties.getProfiles().stream().filter(OcrProperties.Profile::isActive)
                .map(value->new OcrExecutionProfileRegistry.RegisteredProfile(value.getSourceAppId(),value.getCode(),value.getVersion(),value.getProviderCode(),value.getOptions(),true)).toList();
        return app->selections.stream().filter(value->java.util.Objects.equals(app,value.sourceAppId()))
                .map(value->profiles.freeze(app,new OcrProfileSelection(value.code(),value.version())))
                .sorted(java.util.Comparator.comparing(io.saasforge.ocr.domain.OcrExecutionProfile::code).thenComparing(io.saasforge.ocr.domain.OcrExecutionProfile::version)).toList();
    }
}
