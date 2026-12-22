package io.saasforge.esign.autoconfigure;

import io.saasforge.esign.adapter.file.FileModuleEsignFilePort;
import io.saasforge.esign.port.EsignFilePort;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration;
import io.saasforge.file.port.FileRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = FileRuntimeAutoConfiguration.class)
public class EsignFileAdapterAutoConfiguration {

    @Bean
    @ConditionalOnBean({FileApplicationService.class, FileRepository.class})
    @ConditionalOnMissingBean(EsignFilePort.class)
    FileModuleEsignFilePort fileModuleEsignFilePort(FileApplicationService fileApplicationService, FileRepository files) {
        return new FileModuleEsignFilePort(fileApplicationService, files);
    }
}
