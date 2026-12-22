package io.saasforge.dataexchange.application.release;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.query.PublishedQueryCatalogItem;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Objects;

/** Original-caller, same-plan query schema access for consumers preparing their own native candidates. */
public final class ExchangeInstallationQueryReadService {
    private final ExchangeInstallationCandidateRepository candidates;
    private final ExchangeQueryRepository queries;
    private final ExchangeInstallationValidationService validation;
    private final ExchangeInstallationReuseService reuse;
    private final MetadataOwnerAuthorizationPort owners;

    public ExchangeInstallationQueryReadService(ExchangeInstallationCandidateRepository candidates, ExchangeQueryRepository queries,
            ExchangeInstallationValidationService validation, ExchangeInstallationReuseService reuse, MetadataOwnerAuthorizationPort owners) {
        this.candidates = Objects.requireNonNull(candidates);
        this.queries = Objects.requireNonNull(queries);
        this.validation = Objects.requireNonNull(validation);
        this.reuse = Objects.requireNonNull(reuse);
        this.owners = Objects.requireNonNull(owners);
    }

    public PublishedQueryCatalogItem resolve(SecurityContext original, NativeInstallationReference consumer, Long versionId, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        Objects.requireNonNull(consumer);
        ExchangeCandidateRef.positive(versionId, "versionId");
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("EXCHANGE_INSTALLATION_VALIDATION_IN_TRANSACTION");
        var owner = new NativeMetadataOwner(MetadataScope.APP, original.appId(), null);
        ExchangeInstallationChecks.authorizeOwner(owners, original, owner, ExchangePermissionCodes.QUERY_READ);
        var selected = candidates.findReuseByVersion(owner, ExchangeResourceType.QUERY, consumer, original.tenantId(), versionId);
        var candidate = selected.isPresent() ? null : candidates.findByVersion(owner, ExchangeResourceType.QUERY, versionId).orElseThrow(ExchangeInstallationQueryReadService::unavailable);
        var ref = selected.isPresent() ? selected.orElseThrow().ref() : candidate.ref();
        if (!ref.owner().equals(owner) || ref.type() != ExchangeResourceType.QUERY || !ref.versionId().equals(versionId)
                || !ref.preparation().installationId().equals(consumer.installationId()) || ref.preparation().planRevision() != consumer.planRevision()
                || !ref.operationTenantId().equals(original.tenantId())) throw unavailable();
        var version = queries.findAppSharedVersion(owner.appId(), versionId).orElseThrow(ExchangeInstallationQueryReadService::unavailable);
        String expected = selected.isPresent() ? selected.orElseThrow().selection().contentDigest() : candidate.contentDigest();
        if (!ref.resourceId().equals(version.queryId()) || !expected.equals(version.contentDigest()) || version.dataScope() != QueryDataScope.TENANT || version.securityScopeContract() == null
                || version.status() != ExchangeVersionStatus.SEALED && !version.isExecutableWhenPinned()) throw unavailable();
        var parent = queries.findAppShared(owner.appId(), ref.resourceId()).orElseThrow(ExchangeInstallationQueryReadService::unavailable);
        if (selected.isPresent()) reuse.verifySelectedVersion(original, ref, fence);
        else if (version.status() == ExchangeVersionStatus.SEALED) validation.validate(original, ref, candidate.subjectDigest(), fence);
        else validation.preparePublishedSelection(original, owner, ExchangeResourceType.QUERY, ref.resourceId(), versionId, original.tenantId(), parent.enabled(), fence);
        var contract = version.securityScopeContract();
        return new PublishedQueryCatalogItem(parent.queryId(), parent.queryCode(), version.versionId(), version.versionNo(), version.contentDigest(),
                version.dataSourceId(), version.dataSourceVersionId(), version.dataSourceVersionDigest(), version.parameterSchemaJson(), version.outputSchemaJson(),
                version.maxRows(), version.queryTimeoutSeconds(), contract.resourceCode(), contract.enforcementMode(), version.securityScopeContractDigest());
    }

    private static IllegalArgumentException unavailable() { return new IllegalArgumentException("EXCHANGE_INSTALLATION_QUERY_UNAVAILABLE"); }
}
