package io.saasforge.reporting.autoconfigure;

import io.saasforge.file.application.FileApplicationService;
import io.saasforge.reporting.adapter.file.FileModuleReportFileAdapter;
import io.saasforge.reporting.adapter.persistence.FileBackedReportSnapshotStore;
import io.saasforge.reporting.adapter.persistence.InlineReportSnapshotStore;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.port.ReportFilePort;
import io.saasforge.reporting.application.port.ReportSnapshotStore;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = ReportingRuntimeAutoConfiguration.class,
        afterName = "io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration")
@ConditionalOnBean(ReportCanonicalJson.class)
public class ReportingFileAutoConfiguration {

    @Bean
    @ConditionalOnBean(FileApplicationService.class)
    @ConditionalOnMissingBean(ReportFilePort.class)
    ReportFilePort reportFilePort(FileApplicationService files,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.file.application.InternalArtifactApplicationService> artifacts,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.reporting.application.port.ReportExportRepository> exports,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.reporting.application.business.ReportBusinessSnapshotApplicationService> business,
            io.saasforge.security.AppContextResolver appContextResolver) {
        return new FileModuleReportFileAdapter(
                files, artifacts.getIfAvailable(), exports::getIfAvailable, business::getIfAvailable, appContextResolver);
    }

    @Bean
    @ConditionalOnBean(FileApplicationService.class)
    @ConditionalOnMissingBean(ReportSnapshotStore.class)
    ReportSnapshotStore fileBackedReportSnapshotStore(ReportCanonicalJson canonicalJson, ReportFilePort files) {
        return new FileBackedReportSnapshotStore(canonicalJson, files);
    }

    @Bean
    @ConditionalOnMissingBean(ReportSnapshotStore.class)
    ReportSnapshotStore inlineReportSnapshotStore(ReportCanonicalJson canonicalJson) {
        return new InlineReportSnapshotStore(canonicalJson);
    }
}
