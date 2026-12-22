package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.port.FileRepository;
import io.saasforge.fileparsing.adapter.file.FileParseSourceIntakeAdapter;
import io.saasforge.fileparsing.adapter.source.HttpFileParseUrlDownloader;
import io.saasforge.fileparsing.application.source.FileParseUrlSubmissionService;
import io.saasforge.fileparsing.application.request.FileParseBusinessSubmissionService;
import io.saasforge.fileparsing.config.FileParseSourceProperties;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.port.FileParseInputBindingPort;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseSourceIntakePort;
import io.saasforge.fileparsing.port.FileParseUrlDownloader;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = FileParsingBusinessSubmissionAutoConfiguration.class)
@ConditionalOnBean({FileRepository.class, FileApplicationService.class, FileParseInputBindingPort.class, FileParseProfileRepository.class,
        FileParseBusinessHandlerRegistry.class, FileParseBusinessSubmissionService.class})
@EnableConfigurationProperties(FileParseSourceProperties.class)
public class FileParsingSourceIntakeAutoConfiguration {
    @Bean @ConditionalOnMissingBean(FileParseUrlDownloader.class)
    HttpFileParseUrlDownloader fileParseUrlDownloader(FileParseSourceProperties properties) {
        return new HttpFileParseUrlDownloader(new HttpFileParseUrlDownloader.Policy(properties.getAllowedHosts(),
                properties.getMaximumBytes(), properties.getTimeout(), properties.getMaximumRedirects(), false));
    }
    @Bean @ConditionalOnMissingBean(FileParseSourceIntakePort.class)
    FileParseSourceIntakeAdapter fileParseSourceIntakeAdapter(FileApplicationService files, FileParseInputBindingPort bindings, FileRepository repository) {
        return new FileParseSourceIntakeAdapter(files, bindings, repository);
    }
    @Bean @ConditionalOnMissingBean
    FileParseUrlSubmissionService fileParseUrlSubmissionService(FileParseProfileRepository profiles,
            FileParseBusinessHandlerRegistry handlers, FileParseSourceIntakePort sources,
            FileParseUrlDownloader downloader, FileParseBusinessSubmissionService submissions) {
        return new FileParseUrlSubmissionService(profiles, handlers, sources, downloader, submissions);
    }
}
