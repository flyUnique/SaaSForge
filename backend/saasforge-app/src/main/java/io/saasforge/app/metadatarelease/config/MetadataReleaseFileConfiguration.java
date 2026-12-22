package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.file.ReleaseAttachmentFileMutationGuard;
import io.saasforge.app.metadatarelease.adapter.file.ReleaseAttachmentFileAuthority;
import io.saasforge.app.metadatarelease.adapter.file.ReleaseAttachmentFileStorageAdapter;
import io.saasforge.app.metadatarelease.adapter.file.ReleaseFileContentAdapter;
import io.saasforge.app.metadatarelease.adapter.file.ReleaseFileSourceProvider;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.autoconfigure.FilePersistenceAutoConfiguration;
import io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration;
import io.saasforge.file.port.FileRepository;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.metadatarelease.autoconfigure.MetadataReleasePersistenceAutoConfiguration;
import io.saasforge.metadatarelease.core.ReleaseAttachmentLimits;
import io.saasforge.metadatarelease.core.ReleaseAttachmentService;
import io.saasforge.metadatarelease.port.ReleaseAttachmentContentPort;
import io.saasforge.metadatarelease.port.ReleaseAttachmentRepository;
import io.saasforge.metadatarelease.port.ReleaseAttachmentStoragePort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;

@AutoConfiguration(after = {FilePersistenceAutoConfiguration.class,MetadataReleasePersistenceAutoConfiguration.class,IamPersistenceAutoConfiguration.class},
        before = {FileRuntimeAutoConfiguration.class,MetadataReleaseWebConfiguration.class})
@ConditionalOnBean({FileRepository.class,ReleaseAttachmentRepository.class,IamAuthenticationService.class})
@EnableConfigurationProperties(MetadataReleaseProperties.class)
public class MetadataReleaseFileConfiguration {
    @Bean @ConditionalOnMissingBean
    ReleaseAttachmentLimits releaseAttachmentLimits(MetadataReleaseProperties properties) { return properties.attachmentLimits(); }
    @Bean @ConditionalOnMissingBean
    ReleaseAttachmentFileAuthority releaseAttachmentFileAuthority(ReleaseAttachmentRepository repository,IamAuthenticationService authentication,IamAppRepository apps) {
        return new ReleaseAttachmentFileAuthority(repository,authentication,apps);
    }
    @Bean @ConditionalOnMissingBean
    ReleaseAttachmentFileMutationGuard releaseAttachmentFileMutationGuard(ReleaseAttachmentRepository repository) {
        return new ReleaseAttachmentFileMutationGuard(repository);
    }
    @Bean @ConditionalOnMissingBean(ReleaseAttachmentStoragePort.class)
    ReleaseAttachmentStoragePort releaseAttachmentStoragePort(FileApplicationService files,ReleaseAttachmentRepository repository,ReleaseAttachmentFileAuthority authority) {
        return new ReleaseAttachmentFileStorageAdapter(files,repository,authority);
    }
    @Bean @ConditionalOnMissingBean(ReleaseAttachmentContentPort.class)
    ReleaseAttachmentContentPort releaseAttachmentContentPort(FileApplicationService files,ObjectProvider<ReleaseFileSourceProvider> sources) {
        return new ReleaseFileContentAdapter(files,sources.orderedStream().toList());
    }
    @Bean @ConditionalOnMissingBean
    ReleaseAttachmentService releaseAttachmentService(ReleaseAttachmentRepository repository,ReleaseAttachmentStoragePort storage,
            PlatformTransactionManager transactions,Clock clock,ReleaseAttachmentLimits limits) {
        return new ReleaseAttachmentService(repository,storage,new TransactionTemplate(transactions),clock,limits);
    }
}
