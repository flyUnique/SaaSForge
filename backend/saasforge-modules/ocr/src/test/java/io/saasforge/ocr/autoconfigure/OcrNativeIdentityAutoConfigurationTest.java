package io.saasforge.ocr.autoconfigure;

import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import io.saasforge.ocr.port.OcrExecutionProfileCatalog;
import io.saasforge.ocr.port.OcrNativeIdentityLookup;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class OcrNativeIdentityAutoConfigurationTest {
    @Test void passiveLookupAndActualConfiguredCatalogUseExplicitAppAndActiveSelections() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(OcrNativeIdentityAutoConfiguration.class))
                .withBean(DataSource.class,()->mock(DataSource.class)).withBean(OcrNativeRecognitionRepository.class,()->mock(OcrNativeRecognitionRepository.class))
                .withBean(OcrExecutionProfileRegistry.class,()->new OcrExecutionProfileRegistry(List.of(
                        new OcrExecutionProfileRegistry.RegisteredProfile(10L,"text","1","local",Map.of(),true),
                        new OcrExecutionProfileRegistry.RegisteredProfile(20L,"other","1","local",Map.of(),true),
                        new OcrExecutionProfileRegistry.RegisteredProfile(10L,"retired","1","local",Map.of(),false))))
                .withPropertyValues("saasforge.ocr.profiles[0].source-app-id=10","saasforge.ocr.profiles[0].code=text","saasforge.ocr.profiles[0].version=1","saasforge.ocr.profiles[0].provider-code=local",
                        "saasforge.ocr.profiles[1].source-app-id=20","saasforge.ocr.profiles[1].code=other","saasforge.ocr.profiles[1].version=1","saasforge.ocr.profiles[1].provider-code=local",
                        "saasforge.ocr.profiles[2].source-app-id=10","saasforge.ocr.profiles[2].code=retired","saasforge.ocr.profiles[2].version=1","saasforge.ocr.profiles[2].provider-code=local","saasforge.ocr.profiles[2].active=false")
                .run(context->{
                    assertThat(context).hasNotFailed().hasSingleBean(OcrNativeIdentityLookup.class).hasSingleBean(OcrExecutionProfileCatalog.class);
                    var catalog=context.getBean(OcrExecutionProfileCatalog.class);
                    assertThat(catalog.listActive(10L)).extracting(value->value.code()).containsExactly("text");
                    assertThat(catalog.listActive(20L)).extracting(value->value.code()).containsExactly("other");
                    assertThat(catalog.listActive(30L)).isEmpty();
                });
    }
}
