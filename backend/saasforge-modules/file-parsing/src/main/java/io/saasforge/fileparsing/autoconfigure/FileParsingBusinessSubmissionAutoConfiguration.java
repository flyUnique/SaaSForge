package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.debug.FileParseDebugSubmissionService;
import io.saasforge.fileparsing.application.request.FileParseArchiveExpansionService;
import io.saasforge.fileparsing.application.request.FileParseBatchBusinessSubmissionService;
import io.saasforge.fileparsing.application.request.FileParseBusinessSubmissionService;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.application.request.FileParseSubmissionBatchService;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.port.FileParseInputBindingPort;
import io.saasforge.fileparsing.port.FileParseArchiveInspector;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseSubmissionBatchRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;

import java.time.Clock;
import java.util.function.Supplier;

@AutoConfiguration(after = {
        FileParsingRuntimeAutoConfiguration.class,
        FileParsingApplicationAutoConfiguration.class
})
@ConditionalOnClass(FileParseBusinessSubmissionService.class)
public class FileParsingBusinessSubmissionAutoConfiguration {

    @Bean
    @ConditionalOnBean({
            FileParseProfileRepository.class,
            FileParseRequestRepository.class,
            FileParseRequestSubmissionService.class,
            FileParseBusinessHandlerRegistry.class,
            FileParseInputBindingPort.class
    })
    @ConditionalOnMissingBean
    FileParseBusinessSubmissionService fileParseBusinessSubmissionService(
            FileParseProfileRepository profileRepository,
            FileParseBusinessHandlerRegistry businessHandlerRegistry,
            FileParseInputBindingPort inputBindingPort,
            FileParseRequestSubmissionService submissionService,
            FileParseRequestRepository requestRepository
    ) {
        return new FileParseBusinessSubmissionService(
                profileRepository,
                businessHandlerRegistry,
                inputBindingPort,
                submissionService,
                requestRepository
        );
    }

    @Bean
    @ConditionalOnBean({
            FileParseInputBindingPort.class,
            FileParseArchiveInspector.class
    })
    @ConditionalOnMissingBean
    FileParseArchiveExpansionService fileParseArchiveExpansionService(
            FileParseInputBindingPort inputBindingPort,
            FileParseArchiveInspector archiveInspector,
            FileParsingProperties properties
    ) {
        return new FileParseArchiveExpansionService(inputBindingPort, archiveInspector, properties);
    }

    @Bean
    @ConditionalOnBean(value = {
            FileParseProfileRepository.class,
            FileParseRequestRepository.class,
            FileParseRequestSubmissionService.class,
            FileParseBusinessHandlerRegistry.class,
            FileParseInputBindingPort.class,
            FileParseArchiveInspector.class,
            FileParseSubmissionBatchRepository.class,
            Clock.class
    }, name = "fileParsingIdSupplier")
    @ConditionalOnMissingBean
    FileParseBatchBusinessSubmissionService fileParseBatchBusinessSubmissionService(
            FileParseBusinessSubmissionService businessSubmissionService,
            FileParseArchiveExpansionService archiveExpansionService,
            FileParseSubmissionBatchService batchService
    ) {
        return new FileParseBatchBusinessSubmissionService(businessSubmissionService, archiveExpansionService, batchService);
    }

    @Bean
    @ConditionalOnBean(value = {FileParseSubmissionBatchRepository.class, Clock.class}, name = "fileParsingIdSupplier")
    @ConditionalOnMissingBean
    FileParseSubmissionBatchService fileParseSubmissionBatchService(
            FileParseSubmissionBatchRepository repository,
            @Qualifier("fileParsingIdSupplier") Supplier<Long> idSupplier,
            Clock clock
    ) {
        return new FileParseSubmissionBatchService(repository, idSupplier, clock);
    }

    @Bean
    @ConditionalOnBean({
            FileParseProfileRepository.class,
            FileParseRequestSubmissionService.class,
            FileParseBusinessHandlerRegistry.class,
            FileParseInputBindingPort.class
    })
    @ConditionalOnMissingBean
    FileParseDebugSubmissionService fileParseDebugSubmissionService(
            FileParseProfileRepository profileRepository,
            FileParseBusinessHandlerRegistry businessHandlerRegistry,
            FileParseInputBindingPort inputBindingPort,
            FileParseRequestSubmissionService requestSubmissionService
    ) {
        return new FileParseDebugSubmissionService(
                profileRepository,
                businessHandlerRegistry,
                inputBindingPort,
                requestSubmissionService
        );
    }
}
