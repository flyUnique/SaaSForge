package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport;
import io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowRetentionContributor;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeRetentionProbe;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import io.saasforge.retention.port.RetentionHoldLookup;
import io.saasforge.retention.port.RetentionResourceLock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingToolFlowRetentionStoreAutoConfigurationTest {
    private final ApplicationContextRunner runner=new ApplicationContextRunner().withConfiguration(
            AutoConfigurations.of(FileParsingToolFlowRetentionStoreAutoConfiguration.class));
    @Test void defaultCleanupMechanismHasNoSwitchAndDoesNotRequireExternalProviders() {
        runner.withBean(FileParseFlowPersistenceSupport.class,()->mock(FileParseFlowPersistenceSupport.class))
                .withBean(FileParseFlowRecoveryRepository.class,()->mock(FileParseFlowRecoveryRepository.class))
                .withBean(RetentionHoldLookup.class,()->mock(RetentionHoldLookup.class))
                .withBean(RetentionResourceLock.class,()->mock(RetentionResourceLock.class))
                .run(context->{assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowNativeRetentionProbe.class)
                        .hasSingleBean(FileParseFlowRetentionContributor.Store.class).hasSingleBean(FileParseFlowRetentionContributor.class);});
    }
    @Test void absentHoldSerializationCannotAdvertiseAnUnsafeCleanupContributor() {
        runner.withBean(FileParseFlowPersistenceSupport.class,()->mock(FileParseFlowPersistenceSupport.class))
                .withBean(FileParseFlowRecoveryRepository.class,()->mock(FileParseFlowRecoveryRepository.class))
                .withBean(RetentionHoldLookup.class,()->mock(RetentionHoldLookup.class))
                .run(context->assertThat(context).doesNotHaveBean(FileParseFlowRetentionContributor.class));
    }
}
