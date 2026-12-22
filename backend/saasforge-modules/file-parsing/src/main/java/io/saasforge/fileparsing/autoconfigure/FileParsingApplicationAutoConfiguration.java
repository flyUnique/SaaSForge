package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.application.flow.FileParseRoutingConfiguration;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseInputBindingPort;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;
import java.util.function.Supplier;

@AutoConfiguration(after = {
        FileParsingRuntimeAutoConfiguration.class,
        FileParsingPersistenceAutoConfiguration.class,
        AsyncTaskRuntimeAutoConfiguration.class
})
@ConditionalOnClass({FileParseRequestSubmissionService.class, AsyncJobService.class})
public class FileParsingApplicationAutoConfiguration {

    @Bean
    @ConditionalOnBean(value = {
            FileParseProfileRepository.class,
            FileParseRequestRepository.class,
            FileParseInputItemRepository.class,
            FileParseArtifactRepository.class,
            FileParseInputBindingPort.class,
            AsyncJobService.class,
            Clock.class
    }, name = "fileParsingIdSupplier")
    @ConditionalOnMissingBean
    FileParseRequestSubmissionService fileParseRequestSubmissionService(
            FileParseProfileRepository profileRepository,
            FileParseRequestRepository requestRepository,
            FileParseInputItemRepository inputItemRepository,
            FileParseArtifactRepository artifactRepository,
            FileParseInputBindingPort inputBindingPort,
            AsyncJobService asyncJobService,
            @Qualifier("fileParsingIdSupplier") Supplier<Long> idSupplier,
            Clock clock,
            FileParsingProperties properties, ObjectProvider<FileParseArtifactPort> artifactPort,
            ObjectProvider<FileParseRoutingConfiguration> routing
    ) {
        return new FileParseRequestSubmissionService(
                profileRepository,
                requestRepository,
                inputItemRepository,
                artifactRepository,
                inputBindingPort,
                asyncJobService,
                idSupplier,
                clock,
                properties
        ).withFormalAiOutput(() -> {
            var files = artifactPort.getIfAvailable();
            return files != null && files.supportsFormalAiOutput();
        }).withBusinessRouting(routing::getIfAvailable);
    }
}
