package io.saasforge.reporting.autoconfigure;

import io.saasforge.reporting.adapter.file.ReportInternalArtifactBindingPolicy;
import io.saasforge.reporting.adapter.file.ReportExportInternalArtifactBindingPolicy;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(beforeName = "io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration")
public class ReportingFileBindingAutoConfiguration {
    @Bean @ConditionalOnMissingBean(ReportExportInternalArtifactBindingPolicy.class)
    ReportExportInternalArtifactBindingPolicy reportExportInternalArtifactBindingPolicy() {
        return new ReportExportInternalArtifactBindingPolicy();
    }
    @Bean @ConditionalOnMissingBean(ReportInternalArtifactBindingPolicy.class)
    ReportInternalArtifactBindingPolicy reportInternalArtifactBindingPolicy() {
        return new ReportInternalArtifactBindingPolicy();
    }
}
