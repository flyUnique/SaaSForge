package io.saasforge.dataexchange.application.release;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.QueryVersionBindingRepository;
import io.saasforge.dataexchange.application.port.SqlConnectionBinding;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

/** Frozen installation configuration for runtime; never resolves an environment binding or creates native history. */
public final class ExchangeInstallationRuntimeBindingService {
    private final ExchangeInstallationCandidateRepository candidates;
    private final ExchangeQueryRepository queries;
    private final QueryVersionBindingRepository bindings;
    private final DataSourceConfigurationRevisionService configurations;

    public ExchangeInstallationRuntimeBindingService(ExchangeInstallationCandidateRepository candidates, ExchangeQueryRepository queries,
            QueryVersionBindingRepository bindings, DataSourceConfigurationRevisionService configurations) {
        this.candidates = Objects.requireNonNull(candidates);
        this.queries = Objects.requireNonNull(queries);
        this.bindings = Objects.requireNonNull(bindings);
        this.configurations = Objects.requireNonNull(configurations);
    }

    public SqlConnectionBinding resolve(SecurityContext original, NativeInstallationReference preparation, Long versionId) {
        Objects.requireNonNull(original);
        Objects.requireNonNull(preparation);
        ExchangeQueryVersion version = queries.findVersion(original.appId(), original.tenantId(), versionId)
                .orElseThrow(ExchangeInstallationRuntimeBindingService::unavailable);
        if (!version.isExecutableWhenPinned()) throw unavailable();
        var platform = queries.findAppShared(original.appId(), version.queryId());
        var owner = new NativeMetadataOwner(platform.isPresent() ? MetadataScope.APP : MetadataScope.TENANT, original.appId(),
                platform.isPresent() ? null : original.tenantId());
        ExchangeCandidateBindings.DataSourceTarget target;
        String digest;
        var reused = candidates.findReuseByVersion(owner, ExchangeResourceType.QUERY, preparation, original.tenantId(), versionId);
        if (reused.isPresent()) {
            var fact = reused.orElseThrow();
            if (!fact.ref().preparation().equals(preparation) || !fact.ref().resourceId().equals(version.queryId())
                    || !fact.selection().contentDigest().equals(version.contentDigest()) || !fact.originAudit().equals(version.audit())) throw unavailable();
            target = fact.selection().dataSource();
            digest = fact.subjectDigest();
        } else {
            var candidate = candidates.findByVersion(owner, ExchangeResourceType.QUERY, versionId)
                    .orElseThrow(ExchangeInstallationRuntimeBindingService::unavailable);
            if (!candidate.ref().preparation().equals(preparation) || !candidate.ref().operationTenantId().equals(original.tenantId())
                    || !candidate.ref().resourceId().equals(version.queryId()) || !candidate.contentDigest().equals(version.contentDigest())) throw unavailable();
            var publication = candidates.findPublication(candidate.ref()).orElseThrow(ExchangeInstallationRuntimeBindingService::unavailable);
            if (!publication.subjectDigest().equals(candidate.subjectDigest())) throw unavailable();
            var review = candidates.findReview(candidate.ref()).orElseThrow(ExchangeInstallationRuntimeBindingService::unavailable);
            review.requireSubject(candidate.ref(), candidate.contentDigest(), candidate.bindingDigest(), candidate.originAudit());
            if (!review.publishedAudit().equals(version.audit())) throw unavailable();
            target = candidate.bindings().dataSource();
            digest = candidate.bindingDigest();
        }
        if (target == null || !target.owner().appId().equals(original.appId())
                || target.owner().tenantId() != null && !target.owner().tenantId().equals(original.tenantId())
                || !target.resourceId().equals(version.dataSourceId()) || !target.versionId().equals(version.dataSourceVersionId())
                || !target.contentDigest().equals(version.dataSourceVersionDigest())) throw unavailable();
        var stored = bindings.find(original.appId(), versionId);
        if (stored.isPresent()) {
            var binding = stored.orElseThrow();
            if (!binding.dataSourceVersionId().equals(target.versionId()) || !binding.configRevisionId().equals(target.configurationRevisionId())
                    || reused.isEmpty() && !binding.bindingDigest().equals(digest)) throw unavailable();
        } else if (version.source() != ExchangeConfigSource.CODE || reused.isEmpty()) throw unavailable();
        configurations.verifyBoundStored(original, target.configurationRevisionId(), target.versionId());
        return new SqlConnectionBinding(original, target.configurationRevisionId(), digest);
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("EXCHANGE_INSTALLATION_RUNTIME_QUERY_NOT_INSTALLED"); }
}
