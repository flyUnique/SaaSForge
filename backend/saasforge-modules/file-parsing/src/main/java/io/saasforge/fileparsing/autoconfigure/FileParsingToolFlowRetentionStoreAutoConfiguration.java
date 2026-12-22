package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowRetentionStore;
import io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowRetentionContributor;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeRetentionService;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeRetentionProbe;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowReadOnlyNativeInspection;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import io.saasforge.retention.port.RetentionHoldLookup;
import io.saasforge.retention.port.RetentionResourceLock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {FileParsingToolFlowPersistenceAutoConfiguration.class,FileParsingToolFlowRetentionAutoConfiguration.class},
        afterName = "io.saasforge.retention.autoconfigure.DataRetentionPersistenceAutoConfiguration")
@ConditionalOnBean({FileParseFlowPersistenceSupport.class,FileParseFlowRecoveryRepository.class,RetentionHoldLookup.class,RetentionResourceLock.class})
public class FileParsingToolFlowRetentionStoreAutoConfiguration {
    @Bean @ConditionalOnMissingBean(FileParseFlowNativeRetentionProbe.class)
    public FileParseFlowNativeRetentionProbe fileParseFlowNativeRetentionProbe(FileParseFlowRecoveryRepository facts,
            ObjectProvider<FileParseFlowReadOnlyNativeInspection> inspectors) {
        return new FileParseFlowNativeRetentionService(facts,(candidate,preparation)->{
            var inspector=inspectors.getIfUnique();
            return inspector==null?new NativeCallOutcome.Unknown(preparation.reference(),"NATIVE_READ_ONLY_INSPECTION_UNAVAILABLE"):
                    inspector.readOnly(candidate,preparation);
        });
    }
    @Bean @ConditionalOnMissingBean(FileParseFlowRetentionContributor.Store.class)
    public FileParseFlowRetentionContributor.Store fileParseFlowRetentionStore(FileParseFlowPersistenceSupport support,
            RetentionHoldLookup holds,RetentionResourceLock resources,FileParseFlowNativeRetentionProbe nativeFacts) {
        return new MybatisFileParseFlowRetentionStore(support,holds,resources,nativeFacts);
    }
    @Bean @ConditionalOnMissingBean(FileParseFlowRetentionContributor.class)
    public FileParseFlowRetentionContributor fileParseFlowRetentionContributor(FileParseFlowRetentionContributor.Store store) {
        return new FileParseFlowRetentionContributor(store);
    }
}
