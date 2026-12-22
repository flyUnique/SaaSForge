package io.saasforge.ocr.autoconfigure;

import io.saasforge.ocr.application.NativeOcrRecognitionService;
import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import io.saasforge.ocr.port.OcrRecognitionRepository;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class OcrNativeAutoConfigurationTest {
    private ApplicationContextRunner persistence() {
        var source=mock(DataSource.class);
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(OcrNativeAutoConfiguration.class))
                .withBean(DataSource.class,()->source).withBean(PlatformTransactionManager.class,()->new DataSourceTransactionManager(source))
                .withBean(OcrRecognitionRepository.class,()->mock(OcrRecognitionRepository.class));
    }
    @Test void ownedFactsCanBeReadWithoutSupplierCredentialsOrAnExecutionService() {
        persistence().run(context->assertThat(context).hasNotFailed().hasSingleBean(OcrNativeRecognitionRepository.class)
                .doesNotHaveBean(NativeOcrRecognitionService.class));
    }
    @Test void realRegisteredSynchronousCapabilityEnablesNativeDispatchWithoutAnAdditionalSwitch() {
        persistence().withBean(SynchronousOcrRecognitionService.class,()->mock(SynchronousOcrRecognitionService.class))
                .run(context->assertThat(context).hasNotFailed().hasSingleBean(NativeOcrRecognitionService.class));
    }
    @Test void anExplicitOwningRepositoryIsPreserved() {
        var custom=mock(OcrNativeRecognitionRepository.class);
        persistence().withBean(OcrNativeRecognitionRepository.class,()->custom).run(context->{
            assertThat(context).hasNotFailed();assertThat(context.getBean(OcrNativeRecognitionRepository.class)).isSameAs(custom);});
    }
}
