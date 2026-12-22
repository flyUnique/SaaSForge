package io.saasforge.app.credential.jdbc;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.bi.application.dashboard.BiDashboardShareAuthorityService;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.reporting.application.common.ReportSecurityDigests;
import io.saasforge.reporting.application.port.ReportDatasetReleasePort;
import io.saasforge.reporting.application.port.ReportExecutionContextPort;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportVersionDependencyRepository;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcConnectionPropertiesResolver;
import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcDataSourceConnectionFactory;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeReleaseAccessPort;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.ExportExecutionContextResolver;
import io.saasforge.dataexchange.application.port.QueryVersionBindingRepository;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.sharelink.application.ResourceShareLinkRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
public class ManagedJdbcCredentialConfiguration {

    @Bean
    @Lazy(false)
    JdbcCredentialSlots jdbcCredentialSlots(JdbcTemplate jdbc, CredentialAdoptionReadiness readiness,
            DataExchangeProperties properties) {
        boolean legacyConfigured = !properties.getSources().isEmpty();
        readiness.requireReady(JdbcCredentialSlots.BATCH, JdbcCredentialSlots.STAGE, legacyConfigured);
        readiness.requireReady(JdbcCredentialSlots.REJECTED_BATCH, JdbcCredentialSlots.REJECTED_STAGE, false);
        var slots = new JdbcCredentialSlots(jdbc);
        slots.requireCompleteAdoption();
        return slots;
    }

    @Bean
    JdbcExecutionAuthority jdbcExecutionAuthority(CurrentCredentialUser users, ExchangeQueryRepository queries,
            ExchangeTemplateRepository templates,
            QueryVersionBindingRepository bindings, AsyncJobRepository jobs, ExportExecutionContextResolver exports,
            MetadataOwnerAuthorizationPort owners, ObjectProvider<ExchangeReleaseAccessPort> release,
            ObjectProvider<ResourceShareLinkRepository> shares, ObjectProvider<BiDashboardShareAuthorityService> shareAuthority,
            IamTenantService tenants, JdbcTemplate jdbc, Clock clock,
            ObjectProvider<JdbcReportExecutionAuthority> reports, ObjectProvider<PublishedExchangeQueryReadService> publishedQueries) {
        return new JdbcExecutionAuthority(users, queries, templates, bindings, jobs, exports, owners, release, shares, shareAuthority,
                tenants, jdbc, clock, reports, publishedQueries);
    }

    @Bean
    JdbcReportExecutionAuthority jdbcReportExecutionAuthority(AsyncJobRepository jobs, ReportExecutionRepository executions,
            ReportVersionDependencyRepository dependencies, ReportExecutionContextPort contexts,
            ReportDatasetReleasePort release, ReportSecurityDigests digests, BiDatasetRepository datasets, Clock clock) {
        return new JdbcReportExecutionAuthority(jobs, executions, dependencies, contexts, release, digests, datasets, clock);
    }

    @Bean
    ManagedJdbcCredentials managedJdbcCredentials(JdbcCredentialSlots slots, DataSourceConfigurationRevisionRepository revisions,
            ExchangeDataSourceRepository sources, JdbcConnectionPropertiesResolver resolver, CurrentCredentialUser users,
            JdbcExecutionAuthority executions, CredentialRepository records, CredentialBindingRepository bindings,
            ObjectProvider<CredentialBindingService> bindingService, ObjectProvider<CredentialAccessService> access, Clock clock,
            ObjectProvider<JdbcDataSourceConnectionFactory> pools) {
        return new ManagedJdbcCredentials(slots, revisions, sources, resolver, users, executions, records, bindings,
                bindingService, access, clock, pools);
    }
}
