package io.saasforge.app.metadatarelease.adapter;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.importing.ImportHandlerRegistry;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer;
import io.saasforge.dataexchange.application.release.ExchangeInstallationPreparationService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationReuseService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationValidationService;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;

import java.time.Clock;
import java.util.Objects;

/** Mandatory owned services shared by the three transport/application adapters. No optional fallback. */
public record ExchangeReleaseServices(ExchangePortableArtifactExporter exporter, ExchangeInstallationPreparationService preparation,
        ExchangeInstallationValidationService validation, ExchangeInstallationReuseService reuse, ExchangeInstallationCandidateRepository candidates,
        ExchangeInstallationFinalizer finalizer, ExchangeInstallationWorkbookAdapter workbooks,
        DataSourceConfigurationRevisionService configurations, ExchangeDataSourceRepository sources, ExchangeQueryRepository queries,
        ExchangeTemplateRepository templates, ImportHandlerRegistry handlers, MetadataOwnerAuthorizationPort owners,
        PortableArtifactJson json, ObjectMapper mapper, Clock clock) {
    public ExchangeReleaseServices {
        for (Object dependency : new Object[]{exporter, preparation, validation, reuse, candidates, finalizer, workbooks, configurations,
                sources, queries, templates, handlers, owners, json, mapper, clock}) Objects.requireNonNull(dependency);
    }
}
