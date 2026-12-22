package io.saasforge.dataexchange.application.datasource;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationSnapshotPort;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.SecretContext;
import io.saasforge.dataexchange.application.port.JdbcManagedCredentialPort;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.security.SecurityContext;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;

import java.time.Clock;
import java.util.Objects;

public final class DataSourceConfigurationRevisionService {

    private final ExchangeDataSourceRepository dataSources;
    private final DataSourceConfigurationRevisionRepository revisions;
    private final DataSourceConfigurationSnapshotPort snapshots;
    private final Clock clock;
    private final MetadataOwnerAuthorizationPort ownership;
    private final JdbcManagedCredentialPort credentials;

    public DataSourceConfigurationRevisionService(
            ExchangeDataSourceRepository dataSources,
            DataSourceConfigurationRevisionRepository revisions,
            DataSourceConfigurationSnapshotPort snapshots,
            Clock clock,
            MetadataOwnerAuthorizationPort ownership
    ) {
        this(dataSources, revisions, snapshots, clock, ownership, null);
    }

    public DataSourceConfigurationRevisionService(ExchangeDataSourceRepository dataSources,
            DataSourceConfigurationRevisionRepository revisions, DataSourceConfigurationSnapshotPort snapshots,
            Clock clock, MetadataOwnerAuthorizationPort ownership, JdbcManagedCredentialPort credentials) {
        this.dataSources = Objects.requireNonNull(dataSources, "dataSources must not be null");
        this.revisions = Objects.requireNonNull(revisions, "revisions must not be null");
        this.snapshots = Objects.requireNonNull(snapshots, "snapshots must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.ownership = Objects.requireNonNull(ownership, "ownership");
        this.credentials = credentials;
    }

    public Long capture(SecurityContext context, Long dataSourceVersionId) {
        requireMaintenance(context);
        ExchangeDataSourceVersion version = findVisibleVersion(context, dataSourceVersionId);
        ExchangeDataSource source = findSource(context, version);
        if (!version.isExecutableWhenPinned()) {
            throw failure("DATA_SOURCE_CONFIG_VERSION_NOT_EXECUTABLE");
        }
        if (snapshots.managed(version)) return managedDefault(source, version).id();
        var revision = captureRevision(context, source, version);
        revisions.save(revision);
        return revision.id();
    }

    private DataSourceConfigurationRevision captureRevision(SecurityContext context, ExchangeDataSource source,
                                                           ExchangeDataSourceVersion version) {
        SecretContext secretContext = secretContext(source, version);
        return createRevision(context, source, version, snapshots.capture(version, secretContext));
    }

    private DataSourceConfigurationRevision createRevision(SecurityContext context, ExchangeDataSource source,
            ExchangeDataSourceVersion version, DataSourceConfigurationSnapshotPort.CapturedConfiguration captured) {
        Long revisionId = MybatisPlusIdGenerator.nextId();
        return new DataSourceConfigurationRevision(
                revisionId,
                context.appId(),
                source.dataSourceId(),
                version.versionId(),
                version.contentDigest(),
                source.scope(),
                source.scope() == MetadataScope.TENANT ? source.tenantId() : null,
                captured.currentReference(),
                captured.connectionSnapshotJson(),
                captured.configurationIdentityDigest(),
                captured.secret(),
                context.actor().actorId(),
                clock.instant(),
                null
        );
    }

    public void bindManagedDraft(SecurityContext context, ExchangeDataSource source, ExchangeDataSourceVersion version,
            Long credentialId) {
        requireTransaction();
        if (credentialId == null || credentialId <= 0 || version.status() != ExchangeVersionStatus.DRAFT
                || !snapshots.managed(version) || credentials == null) {
            throw failure("DATA_SOURCE_MANAGED_CREDENTIAL_REQUIRED");
        }
        var revision = createRevision(context, source, version, snapshots.captureManaged(version, null));
        revisions.save(revision);
        credentials.bind(context, revision, snapshots.managedTarget(version, secretContext(source, version), revision),
                credentialId);
    }

    public boolean managed(ExchangeDataSourceVersion version) {
        return snapshots.managed(version);
    }

    public boolean credentialsConfigured(ExchangeDataSource source, ExchangeDataSourceVersion version) {
        if (!version.pinnedExecutionAllowed() || !source.dataSourceId().equals(version.dataSourceId())) {
            return false;
        }
        if (version.isCurrentApplicationReference()) {
            return "{}".equals(version.connectionConfigJson());
        }
        return credentials != null && snapshots.managed(version) && credentials.isConfigured(source.owner(), version);
    }

    private DataSourceConfigurationRevision managedDefault(ExchangeDataSource source, ExchangeDataSourceVersion version) {
        if (credentials == null) throw failure("DATA_SOURCE_MANAGED_CREDENTIAL_REQUIRED");
        var revision = credentials.findDefault(source.owner(), version)
                .orElseThrow(() -> failure("DATA_SOURCE_CONFIG_REVISION_NOT_FOUND"));
        verifySnapshot(version, source, revision);
        return revision;
    }

    private void verifySnapshot(ExchangeDataSourceVersion version, ExchangeDataSource source,
            DataSourceConfigurationRevision revision) {
        var context = secretContext(source, version);
        snapshots.verifySnapshot(version, context, revision);
        if (snapshots.managed(version)) {
            if (credentials == null) throw failure("DATA_SOURCE_MANAGED_CREDENTIAL_REQUIRED");
            try {
                credentials.verify(revision, snapshots.managedTarget(version, context, revision));
            } catch (ExchangeDataSourceAccessDeniedException rejected) {
                throw failure("DATA_SOURCE_MANAGED_CREDENTIAL_UNAVAILABLE");
            }
        }
    }

    /** Existing deployed configuration only; used by pure database CODE selection fences. */
    public DataSourceConfigurationRevision requireExistingPublishedConfiguration(SecurityContext original, NativeMetadataOwner owner, Long versionId) {
        var version = ownedExecutableVersion(original, owner, versionId);
        var revision = snapshots.managed(version)
                ? managedDefault(ownedSource(original, owner, version.dataSourceId()), version)
                : revisions.findLatestOwned(owner, versionId)
                        .orElseThrow(() -> failure("DATA_SOURCE_CONFIG_REVISION_NOT_FOUND"));
        return ownedExecutionBoundRevision(original, owner, revision.id(), versionId,
                version.contentDigest()).revision();
    }

    public DataSourceConfigurationRevision preparePublishedConfiguration(SecurityContext original, NativeMetadataOwner owner, Long versionId) {
        requireOutsideTransaction();
        requireOwnedMaintenance(original, owner);
        var version = ownedExecutableVersion(original, owner, versionId);
        if (snapshots.managed(version)) {
            return managedDefault(ownedSource(original, owner, version.dataSourceId()), version);
        }
        var existing = revisions.findLatestOwned(owner, versionId);
        if (existing.isPresent()) return verifyOwnedPublishedBinding(original, owner, existing.orElseThrow().id(), versionId, version.contentDigest());
        var source = ownedSource(original, owner, version.dataSourceId());
        var captured = captureRevision(original, source, version);
        ownedExecutableVersion(original, owner, versionId);
        revisions.save(captured);
        return verifyOwnedPublishedBinding(original, owner, captured.id(), versionId, version.contentDigest());
    }

    public DataSourceConfigurationRevision verifyOwnedPublishedBinding(SecurityContext original, NativeMetadataOwner owner,
            Long revisionId, Long versionId, String contentDigest) {
        requireOutsideTransaction();
        var bound = ownedExecutionBoundRevision(original, owner, revisionId, versionId, contentDigest);
        verifySnapshot(bound.version(), bound.source(), bound.revision());
        return ownedExecutionBoundRevision(original, owner, revisionId, versionId, contentDigest).revision();
    }

    public DataSourceConfigurationRevision lockOwnedPublishedBinding(SecurityContext original, NativeMetadataOwner owner,
            Long revisionId, Long versionId, String contentDigest) {
        return lockPublished(original, owner, revisionId, versionId, contentDigest, null);
    }

    public DataSourceConfigurationRevision lockOwnedPublishedConsumptionBinding(SecurityContext original, NativeMetadataOwner owner,
            Long revisionId, Long versionId, String contentDigest, Long consumingTenantId) {
        requireConsumingTenant(owner, consumingTenantId);
        return lockPublished(original, owner, revisionId, versionId, contentDigest, consumingTenantId);
    }

    private DataSourceConfigurationRevision lockPublished(SecurityContext original, NativeMetadataOwner owner,
            Long revisionId, Long versionId, String contentDigest, Long consumingTenantId) {
        requireTransaction();
        var selected = ownedExecutionBoundRevision(original, owner, revisionId, versionId, contentDigest);
        lockConfiguration(selected, owner, consumingTenantId);
        return ownedExecutionBoundRevision(original, owner, revisionId, versionId, contentDigest).revision();
    }

    private void lockConfiguration(BoundRevision selected, NativeMetadataOwner owner, Long consumingTenantId) {
        var revision = selected.revision();
        if (snapshots.managed(selected.version())) {
            if (credentials == null) throw failure("DATA_SOURCE_MANAGED_CREDENTIAL_REQUIRED");
            var target = snapshots.managedTarget(selected.version(), secretContext(selected.source(), selected.version()), revision);
            credentials.lock(revision, target, consumingTenantId);
        } else if (consumingTenantId == null) {
            revisions.lockOwned(owner, revision.id()).orElseThrow(() -> failure("DATA_SOURCE_CONFIG_SOURCE_NOT_VISIBLE"));
        } else {
            revisions.lock(owner.appId(), consumingTenantId, revision.id())
                    .orElseThrow(() -> failure("DATA_SOURCE_CONFIG_SOURCE_NOT_VISIBLE"));
        }
    }

    private static void requireConsumingTenant(NativeMetadataOwner owner, Long consumingTenantId) {
        if (consumingTenantId == null || consumingTenantId <= 0
                || owner.tenantId() != null && !owner.tenantId().equals(consumingTenantId))
            throw failure("DATA_SOURCE_CONFIG_SOURCE_NOT_VISIBLE");
    }

    private BoundRevision ownedExecutionBoundRevision(SecurityContext original, NativeMetadataOwner owner,
            Long revisionId, Long versionId, String contentDigest) {
        requireOwnedMaintenance(original, owner);
        var revision = findRevision(owner.appId(), revisionId);
        if (revision.revoked()) throw failure("DATA_SOURCE_CONFIG_REVISION_REVOKED");
        var version = ownedExecutableVersion(original, owner, versionId);
        var source = ownedSource(original, owner, version.dataSourceId());
        requireExactRevision(revision, source, version);
        if (!version.contentDigest().equals(contentDigest)) throw failure("DATA_SOURCE_CONFIG_REVISION_SCOPE_MISMATCH");
        return new BoundRevision(revision, source, version);
    }

    private ExchangeDataSourceVersion ownedExecutableVersion(SecurityContext original, NativeMetadataOwner owner, Long versionId) {
        var version = (owner.scope().equals(MetadataScope.APP) ? dataSources.findAppSharedVersion(owner.appId(), versionId)
                : dataSources.findVersionForManagement(owner.appId(), owner.tenantId(), versionId))
                .orElseThrow(() -> failure("DATA_SOURCE_CONFIG_VERSION_NOT_VISIBLE"));
        ownedSource(original, owner, version.dataSourceId());
        if (!version.isExecutableWhenPinned()) throw failure("DATA_SOURCE_CONFIG_VERSION_NOT_EXECUTABLE");
        return version;
    }

    /** Resolves target-only configuration outside transactions, before the candidate is sealed. */
    public DataSourceConfigurationRevision prepareInstallationConfiguration(SecurityContext original,
            NativeMetadataOwner owner, ExchangeDataSourceVersion candidate) {
        return prepareInstallationConfiguration(original, owner, candidate, null, null);
    }

    public DataSourceConfigurationRevision prepareInstallationConfiguration(SecurityContext original,
            NativeMetadataOwner owner, ExchangeDataSourceVersion candidate,
            ExchangeDataSourceVersion templateVersion, DataSourceConfigurationRevision template) {
        requireOutsideTransaction();
        requireOwnedMaintenance(original, owner);
        if (candidate.source() != ExchangeConfigSource.ONLINE
                || candidate.status() != ExchangeVersionStatus.DRAFT && candidate.status() != ExchangeVersionStatus.SEALED
                || !Objects.equals(candidate.audit().createdBy(), original.actor().actorId()))
            throw failure("DATA_SOURCE_CONFIG_CANDIDATE_INVALID");
        var source = ownedSource(original, owner, candidate.dataSourceId());
        var revision = snapshots.managed(candidate)
                ? createRevision(original, source, candidate,
                        snapshots.captureManaged(candidate, snapshots.managedJdbcUrl(templateVersion, template)))
                : captureRevision(original, source, candidate);
        requireOwnedMaintenance(original, owner);
        ownedSource(original, owner, candidate.dataSourceId());
        return revision;
    }

    /** Persists the prepared snapshot with the genuine sealed native version in the same short transaction. */
    public void storeInstallationConfiguration(SecurityContext original, NativeMetadataOwner owner,
                                              DataSourceConfigurationRevision revision) {
        storeInstallationConfiguration(original, owner, revision, null, null);
    }

    public void storeInstallationConfiguration(SecurityContext original, NativeMetadataOwner owner,
            DataSourceConfigurationRevision revision, DataSourceConfigurationRevision template, Long consumingTenantId) {
        requireTransaction();
        requireOwnedMaintenance(original, owner);
        if (!Objects.equals(original.appId(), revision.appId())
                || !Objects.equals(original.actor().actorId(), revision.createdBy()) || revision.revoked())
            throw failure("DATA_SOURCE_CONFIG_CANDIDATE_INVALID");
        var version = ownedCandidateVersion(original, owner, revision.dataSourceVersionId());
        if (version.status() != ExchangeVersionStatus.SEALED) throw failure("DATA_SOURCE_CONFIG_CANDIDATE_INVALID");
        var source = ownedSource(original, owner, version.dataSourceId());
        requireExactRevision(revision, source, version);
        if (!Objects.equals(version.audit().createdBy(), original.actor().actorId()))
            throw failure("DATA_SOURCE_CONFIG_CANDIDATE_INVALID");
        revisions.save(revision);
        if (snapshots.managed(version)) {
            if (credentials == null || template == null) throw failure("DATA_SOURCE_MANAGED_CREDENTIAL_REQUIRED");
            credentials.inherit(original, revision, snapshots.managedTarget(version, secretContext(source, version), revision),
                    template, consumingTenantId);
        }
    }

    /** Candidate-only external validation; normal execution continues to require an executable version. */
    public DataSourceConfigurationRevision verifyCandidateInstallationBinding(SecurityContext original,
            NativeMetadataOwner owner, Long revisionId, Long versionId, String contentDigest) {
        requireOutsideTransaction();
        var bound = candidateBoundRevision(original, owner, revisionId, versionId, contentDigest);
        verifySnapshot(bound.version(), bound.source(), bound.revision());
        candidateBoundRevision(original, owner, revisionId, versionId, contentDigest);
        return bound.revision();
    }

    /** Database-only owned fence; it neither grants runtime execution nor probes configuration providers. */
    public DataSourceConfigurationRevision lockCandidateInstallationBinding(SecurityContext original,
            NativeMetadataOwner owner, Long revisionId, Long versionId, String contentDigest) {
        return lockCandidate(original, owner, revisionId, versionId, contentDigest, null);
    }

    /** Fences the genuine future consumer grant for an enabled incoming dependency before proof issuance. */
    public DataSourceConfigurationRevision lockCandidateConsumptionBinding(SecurityContext original, NativeMetadataOwner owner,
            Long revisionId, Long versionId, String contentDigest, Long consumingTenantId) {
        requireConsumingTenant(owner, consumingTenantId);
        return lockCandidate(original, owner, revisionId, versionId, contentDigest, consumingTenantId);
    }

    private DataSourceConfigurationRevision lockCandidate(SecurityContext original, NativeMetadataOwner owner,
            Long revisionId, Long versionId, String contentDigest, Long consumingTenantId) {
        requireTransaction();
        var selected = candidateBoundRevision(original, owner, revisionId, versionId, contentDigest);
        lockConfiguration(selected, owner, consumingTenantId);
        return candidateBoundRevision(original, owner, revisionId, versionId, contentDigest).revision();
    }

    private BoundRevision candidateBoundRevision(SecurityContext original, NativeMetadataOwner owner,
            Long revisionId, Long versionId, String contentDigest) {
        requireOwnedMaintenance(original, owner);
        var revision = findRevision(owner.appId(), revisionId);
        if (revision.revoked()) throw failure("DATA_SOURCE_CONFIG_REVISION_REVOKED");
        if (!Objects.equals(versionId, revision.dataSourceVersionId())
                || !Objects.equals(contentDigest, revision.dataSourceVersionDigest()))
            throw failure("DATA_SOURCE_CONFIG_REVISION_SCOPE_MISMATCH");
        var version = ownedCandidateVersion(original, owner, versionId);
        var source = ownedSource(original, owner, version.dataSourceId());
        requireExactRevision(revision, source, version);
        return new BoundRevision(revision, source, version);
    }

    private ExchangeDataSourceVersion ownedCandidateVersion(SecurityContext original, NativeMetadataOwner owner, Long versionId) {
        var version = (owner.scope().equals(MetadataScope.APP) ? dataSources.findAppSharedVersion(owner.appId(), versionId)
                : dataSources.findVersion(owner.appId(), owner.tenantId(), versionId))
                .orElseThrow(() -> failure("DATA_SOURCE_CONFIG_VERSION_NOT_VISIBLE"));
        ownedSource(original, owner, version.dataSourceId());
        if (version.status() != ExchangeVersionStatus.SEALED && !version.isExecutableWhenPinned() || version.source() != ExchangeConfigSource.ONLINE)
            throw failure("DATA_SOURCE_CONFIG_CANDIDATE_INVALID");
        return version;
    }

    private ExchangeDataSource ownedSource(SecurityContext original, NativeMetadataOwner owner, Long sourceId) {
        var source = dataSources.findForAcquisition(original.appId(), sourceId)
                .orElseThrow(() -> failure("DATA_SOURCE_CONFIG_SOURCE_NOT_VISIBLE"));
        if (owner.scope().equals(MetadataScope.APP) && source.scope() != MetadataScope.APP
                || owner.scope().equals(MetadataScope.TENANT) && (source.scope() != MetadataScope.TENANT
                    || !Objects.equals(owner.tenantId(), source.tenantId())))
            throw failure("DATA_SOURCE_CONFIG_SOURCE_NOT_VISIBLE");
        return source;
    }

    private void requireOwnedMaintenance(SecurityContext original, NativeMetadataOwner owner) {
        requireMaintenance(original);
        if (original.actor().actorType() != io.saasforge.security.PrincipalType.SYS_USER
                || owner.scope().equals(MetadataScope.GLOBAL) || !Objects.equals(original.appId(), owner.appId()))
            throw failure("DATA_SOURCE_CONFIG_SOURCE_NOT_VISIBLE");
        var granted = ownership.requireAllowed(original, owner, ExchangePermissionCodes.DATA_SOURCE_UPDATE);
        if (granted == null || !owner.equals(granted.owner())
                || owner.scope().equals(MetadataScope.APP) && (!original.isSuperAdmin() || !granted.superAdministrator()))
            throw failure("DATA_SOURCE_CONFIG_MAINTENANCE_DENIED");
    }

    private static void requireOutsideTransaction() {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw failure("DATA_SOURCE_CONFIG_EXTERNAL_CHECK_IN_TRANSACTION");
    }

    private static void requireTransaction() {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw failure("DATA_SOURCE_CONFIG_LOCK_REQUIRES_TRANSACTION");
    }

    public void verify(SecurityContext context, Long configRevisionId) {
        requireMaintenance(context);
        verifyBound(context, configRevisionId, null);
    }

    public void verifyBound(
            SecurityContext context,
            Long configRevisionId,
            Long expectedDataSourceVersionId
    ) {
        var bound = boundRevision(context, configRevisionId, expectedDataSourceVersionId);
        verifySnapshot(bound.version(), bound.source(), bound.revision());
    }

    /** Database-only fence paired with a fresh external check before a publication transaction. */
    public void verifyBoundStored(SecurityContext context, Long configRevisionId, Long expectedVersionId) {
        var bound = boundRevision(context, configRevisionId, expectedVersionId);
        if (snapshots.managed(bound.version())) verifySnapshot(bound.version(), bound.source(), bound.revision());
    }

    /** Short-transaction database fence; no connections or secret-provider probes are performed here. */
    public void lockBound(SecurityContext context, Long revisionId, Long expectedVersionId) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw failure("DATA_SOURCE_CONFIG_LOCK_REQUIRES_TRANSACTION");
        var selected = boundRevision(context, revisionId, expectedVersionId);
        var revision = selected.revision();
        lockConfiguration(selected, new NativeMetadataOwner(revision.metadataScope(), revision.appId(), revision.tenantId()),
                context.tenantId());
        verifyBoundStored(context, revisionId, expectedVersionId);
    }

    private BoundRevision boundRevision(SecurityContext context, Long configRevisionId, Long expectedVersionId) {
        Objects.requireNonNull(context, "context must not be null");
        var revision = findRevision(context.appId(), configRevisionId);
        if (revision.revoked()) throw failure("DATA_SOURCE_CONFIG_REVISION_REVOKED");
        if (expectedVersionId != null && !expectedVersionId.equals(revision.dataSourceVersionId()))
            throw failure("DATA_SOURCE_CONFIG_REVISION_SCOPE_MISMATCH");
        var version = findVisibleVersion(context, revision.dataSourceVersionId());
        var source = findSource(context, version);
        if (!source.enabled() || !version.isExecutableWhenPinned()) throw failure("DATA_SOURCE_CONFIG_VERSION_NOT_EXECUTABLE");
        requireExactRevision(revision, source, version);
        return new BoundRevision(revision, source, version);
    }

    private record BoundRevision(DataSourceConfigurationRevision revision, ExchangeDataSource source,
            ExchangeDataSourceVersion version) { }

    /** Installation binds a separately authorized owner; its audit caller remains the original session. */
    public DataSourceConfigurationRevision verifyInstallationBinding(SecurityContext original, NativeMetadataOwner owner,
            Long configRevisionId, Long expectedVersionId, Long authorizationTenantId) {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw failure("DATA_SOURCE_CONFIG_EXTERNAL_CHECK_IN_TRANSACTION");
        if (owner.scope().equals(MetadataScope.GLOBAL) || !original.appId().equals(owner.appId()))
            throw failure("DATA_SOURCE_CONFIG_SOURCE_NOT_VISIBLE");
        ownership.requireAllowed(original, owner, ExchangePermissionCodes.DATA_SOURCE_READ);
        ownership.requireAllowed(original, owner, ExchangePermissionCodes.DATA_SOURCE_UPDATE);
        var revision = findRevision(original.appId(), configRevisionId);
        if (revision.revoked()) throw failure("DATA_SOURCE_CONFIG_REVISION_REVOKED");
        if (expectedVersionId == null || !expectedVersionId.equals(revision.dataSourceVersionId()))
            throw failure("DATA_SOURCE_CONFIG_REVISION_SCOPE_MISMATCH");
        var version = (owner.scope().equals(MetadataScope.APP) ? dataSources.findAppSharedVersion(original.appId(), expectedVersionId)
                : dataSources.findVersion(original.appId(), owner.tenantId(), expectedVersionId))
                .orElseThrow(() -> failure("DATA_SOURCE_CONFIG_VERSION_NOT_VISIBLE"));
        var source = dataSources.findForAcquisition(original.appId(), version.dataSourceId())
                .orElseThrow(() -> failure("DATA_SOURCE_CONFIG_SOURCE_NOT_FOUND"));
        if (authorizationTenantId == null || authorizationTenantId <= 0
                || owner.scope().equals(MetadataScope.APP) && source.scope() != MetadataScope.APP
                || owner.scope().equals(MetadataScope.TENANT) && (source.scope() != MetadataScope.TENANT
                    || !Objects.equals(source.tenantId(), owner.tenantId()) || !Objects.equals(owner.tenantId(), authorizationTenantId)))
            throw failure("DATA_SOURCE_CONFIG_SOURCE_NOT_VISIBLE");
        if (source.scope() == MetadataScope.APP && !dataSources.hasActiveGrant(original.appId(),source.dataSourceId(),authorizationTenantId))
            throw failure("DATA_SOURCE_CONFIG_SOURCE_NOT_VISIBLE");
        if (!source.enabled() || !version.isExecutableWhenPinned()) throw failure("DATA_SOURCE_CONFIG_VERSION_NOT_EXECUTABLE");
        requireExactRevision(revision, source, version);
        verifySnapshot(version, source, revision);
        ownership.requireAllowed(original, owner, ExchangePermissionCodes.DATA_SOURCE_UPDATE);
        if (source.scope() == MetadataScope.APP && !dataSources.hasActiveGrant(original.appId(),source.dataSourceId(),authorizationTenantId))
            throw failure("DATA_SOURCE_CONFIG_SOURCE_NOT_VISIBLE");
        var current = findRevision(original.appId(), configRevisionId);
        if (current.revoked()) throw failure("DATA_SOURCE_CONFIG_REVISION_REVOKED");
        if (!current.equals(revision)) throw failure("DATA_SOURCE_CONFIG_REVISION_SCOPE_MISMATCH");
        return current;
    }

    /** Pure database fence for an exact existing target and the trusted consuming tenant, without impersonating the operator. */
    public DataSourceConfigurationRevision lockInstallationBinding(SecurityContext original, NativeMetadataOwner owner,
            Long revisionId, Long versionId, Long authorizationTenantId) {
        requireTransaction();
        requireConsumingTenant(owner, authorizationTenantId);
        var revision = findRevision(owner.appId(), revisionId);
        var selected = ownedExecutionBoundRevision(original, owner, revisionId, versionId, revision.dataSourceVersionDigest());
        if (!selected.source().enabled()) throw failure("DATA_SOURCE_CONFIG_VERSION_NOT_EXECUTABLE");
        lockConfiguration(selected, owner, authorizationTenantId);
        return ownedExecutionBoundRevision(original, owner, revisionId, versionId, revision.dataSourceVersionDigest()).revision();
    }

    private ExchangeDataSourceVersion findVisibleVersion(SecurityContext context, Long versionId) {
        if (versionId == null || versionId <= 0) {
            throw failure("DATA_SOURCE_CONFIG_REVISION_INVALID");
        }
        return dataSources.findVersion(context.appId(), context.tenantId(), versionId)
                .orElseThrow(() -> failure("DATA_SOURCE_CONFIG_VERSION_NOT_VISIBLE"));
    }

    private ExchangeDataSource findSource(SecurityContext context, ExchangeDataSourceVersion version) {
        ExchangeDataSource source = dataSources.findForAcquisition(context.appId(), version.dataSourceId())
                .orElseThrow(() -> failure("DATA_SOURCE_CONFIG_SOURCE_NOT_FOUND"));
        if (source.scope() == MetadataScope.TENANT
                && !context.tenantId().equals(source.tenantId())) {
            throw failure("DATA_SOURCE_CONFIG_SOURCE_NOT_VISIBLE");
        }
        return source;
    }

    private static void requireExactRevision(
            DataSourceConfigurationRevision revision,
            ExchangeDataSource source,
            ExchangeDataSourceVersion version
    ) {
        if (!revision.appId().equals(source.appId()) || !revision.dataSourceId().equals(source.dataSourceId())
                || !revision.dataSourceVersionId().equals(version.versionId())
                || !revision.dataSourceVersionDigest().equals(version.contentDigest())
                || revision.metadataScope() != source.scope()
                || !Objects.equals(revision.tenantId(), source.tenantId())) {
            throw failure("DATA_SOURCE_CONFIG_REVISION_SCOPE_MISMATCH");
        }
    }

    private static SecretContext secretContext(
            ExchangeDataSource source,
            ExchangeDataSourceVersion version
    ) {
        return new SecretContext(source.dataSourceId(), version.versionId(), source.owner());
    }

    private DataSourceConfigurationRevision findRevision(Long appId, Long revisionId) {
        if (revisionId == null || revisionId <= 0) {
            throw failure("DATA_SOURCE_CONFIG_REVISION_INVALID");
        }
        return revisions.find(appId, revisionId)
                .orElseThrow(() -> failure("DATA_SOURCE_CONFIG_REVISION_NOT_FOUND"));
    }

    private static void requireMaintenance(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (!context.hasPermission(ExchangePermissionCodes.DATA_SOURCE_UPDATE)
                || context.actor().actorId() == null
                || context.actor().actorId() <= 0) {
            throw failure("DATA_SOURCE_CONFIG_MAINTENANCE_DENIED");
        }
    }

    private static DataSourceConfigurationRevisionException failure(String code) {
        return new DataSourceConfigurationRevisionException(code);
    }
}
