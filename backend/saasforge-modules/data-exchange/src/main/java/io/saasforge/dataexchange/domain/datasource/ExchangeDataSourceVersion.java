package io.saasforge.dataexchange.domain.datasource;

import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeArchiveReason;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.dataexchange.domain.common.ExchangeJsonCanonicalizer;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.common.VersionAudit;
import io.saasforge.dataexchange.domain.common.CodeVersionExecution;

import java.time.Instant;
import java.util.Objects;

public record ExchangeDataSourceVersion(
        Long versionId,
        Long dataSourceId,
        int versionNo,
        ExchangeConfigSource source,
        String databaseType,
        CredentialMode credentialMode,
        String configRef,
        EncryptedCredentialEnvelope credentialEnvelope,
        String connectionConfigJson,
        String resourcePolicyJson,
        TenantIsolationMode tenantIsolationMode,
        String contentDigest,
        ExchangeVersionStatus status,
        VersionAudit audit,
        Instant createdAt,
        ExchangeArchiveReason archiveReason,
        boolean pinnedExecutionAllowed,
        boolean legacyMaterialOmitted
) {

    public ExchangeDataSourceVersion(
            Long versionId, Long dataSourceId, int versionNo, ExchangeConfigSource source,
            String databaseType, CredentialMode credentialMode, String configRef,
            EncryptedCredentialEnvelope credentialEnvelope, String connectionConfigJson,
            String resourcePolicyJson, TenantIsolationMode tenantIsolationMode, String contentDigest,
            ExchangeVersionStatus status, VersionAudit audit, Instant createdAt
    ) {
        this(versionId, dataSourceId, versionNo, source, databaseType, credentialMode, configRef,
                credentialEnvelope, connectionConfigJson, resourcePolicyJson, tenantIsolationMode,
                contentDigest, status, audit, createdAt,
                status == ExchangeVersionStatus.ARCHIVED ? ExchangeArchiveReason.SUPERSEDED : null,
                true);
    }

    public ExchangeDataSourceVersion(
            Long versionId, Long dataSourceId, int versionNo, ExchangeConfigSource source,
            String databaseType, CredentialMode credentialMode, String configRef,
            EncryptedCredentialEnvelope credentialEnvelope, String connectionConfigJson,
            String resourcePolicyJson, TenantIsolationMode tenantIsolationMode, String contentDigest,
            ExchangeVersionStatus status, VersionAudit audit, Instant createdAt,
            ExchangeArchiveReason archiveReason, boolean pinnedExecutionAllowed) {
        this(versionId, dataSourceId, versionNo, source, databaseType, credentialMode, configRef,
                credentialEnvelope, connectionConfigJson, resourcePolicyJson, tenantIsolationMode,
                contentDigest, status, audit, createdAt, archiveReason, pinnedExecutionAllowed, false);
    }

    public ExchangeDataSourceVersion {
        requirePositive(versionId, "versionId");
        requirePositive(dataSourceId, "dataSourceId");
        if (versionNo <= 0) {
            throw new IllegalArgumentException("versionNo must be positive");
        }
        Objects.requireNonNull(source, "source");
        ExchangeDatabaseType.require(databaseType).validateIsolation(tenantIsolationMode);
        Objects.requireNonNull(credentialMode, "credentialMode");
        if (legacyMaterialOmitted) {
            if (credentialMode != CredentialMode.ENCRYPTED_DB || configRef != null || credentialEnvelope != null) {
                throw new IllegalArgumentException("invalid historical data source projection");
            }
        } else {
            validateCredential(credentialMode, configRef, credentialEnvelope);
        }
        connectionConfigJson = ExchangeJsonCanonicalizer.canonicalObject(
                connectionConfigJson,
                "connectionConfigJson"
        );
        resourcePolicyJson = ExchangeJsonCanonicalizer.canonicalObject(
                resourcePolicyJson,
                "resourcePolicyJson"
        );
        ExchangeDataSourceJsonPolicy.validateConnectionConfig(connectionConfigJson, ExchangeDatabaseType.require(databaseType));
        ExchangeDataSourceJsonPolicy.validateResourcePolicy(resourcePolicyJson, ExchangeDatabaseType.require(databaseType));
        Objects.requireNonNull(tenantIsolationMode, "tenantIsolationMode");
        if (legacyMaterialOmitted) {
            ExchangeContentDigest.requireLowercaseSha256(contentDigest, "contentDigest");
        } else {
            ExchangeContentDigest.requireMatches(
                    contentDigest,
                    contentValues(
                            source,
                            databaseType,
                            credentialMode,
                            configRef,
                            credentialEnvelope,
                            connectionConfigJson,
                            resourcePolicyJson,
                            tenantIsolationMode
                    )
            );
        }
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(audit, "audit");
        Objects.requireNonNull(createdAt, "createdAt");
        if (!createdAt.equals(audit.createdAt())) {
            throw new IllegalArgumentException("createdAt must match audit.createdAt");
        }
        audit.requireSource(source);
        audit.requireStatus(status);
        if (status == ExchangeVersionStatus.ARCHIVED) {
            Objects.requireNonNull(archiveReason, "archiveReason");
            if (pinnedExecutionAllowed != archiveReason.pinnedExecutionAllowed()) {
                throw new IllegalArgumentException("pinned execution policy must match archive reason");
            }
        } else if (archiveReason != null || !pinnedExecutionAllowed) {
            throw new IllegalArgumentException("only archived versions can change pinned execution policy");
        }
    }

    public static ExchangeDataSourceVersion draft(
            Long versionId,
            Long dataSourceId,
            int versionNo,
            ExchangeConfigSource source,
            String databaseType,
            CredentialMode credentialMode,
            String configRef,
            String connectionConfigJson,
            String resourcePolicyJson,
            TenantIsolationMode tenantIsolationMode,
            Long creatorId,
            Instant createdAt
    ) {
        return draft(
                versionId,
                dataSourceId,
                versionNo,
                source,
                databaseType,
                credentialMode,
                configRef,
                null,
                connectionConfigJson,
                resourcePolicyJson,
                tenantIsolationMode,
                creatorId,
                createdAt
        );
    }

    public static ExchangeDataSourceVersion draft(
            Long versionId,
            Long dataSourceId,
            int versionNo,
            ExchangeConfigSource source,
            String databaseType,
            CredentialMode credentialMode,
            String configRef,
            EncryptedCredentialEnvelope credentialEnvelope,
            String connectionConfigJson,
            String resourcePolicyJson,
            TenantIsolationMode tenantIsolationMode,
            Long creatorId,
            Instant createdAt
    ) {
        return new ExchangeDataSourceVersion(
                versionId,
                dataSourceId,
                versionNo,
                source,
                databaseType,
                credentialMode,
                configRef,
                credentialEnvelope,
                connectionConfigJson,
                resourcePolicyJson,
                tenantIsolationMode,
                calculateContentDigest(
                        source,
                        databaseType,
                        credentialMode,
                        configRef,
                        credentialEnvelope,
                        connectionConfigJson,
                        resourcePolicyJson,
                        tenantIsolationMode
                ),
                ExchangeVersionStatus.DRAFT,
                VersionAudit.created(creatorId, createdAt),
                createdAt
        );
    }

    public ExchangeDataSourceVersion editConfiguration(
            String connectionConfigJson,
            String resourcePolicyJson,
            Long editorId,
            Instant editedAt
    ) {
        requireDraft();
        if (legacyMaterialOmitted) throw new IllegalStateException("DATA_SOURCE_MANAGED_CREDENTIAL_REQUIRED");
        requireEventTime(editedAt, "editedAt");
        return new ExchangeDataSourceVersion(
                versionId,
                dataSourceId,
                versionNo,
                source,
                databaseType,
                credentialMode,
                configRef,
                credentialEnvelope,
                connectionConfigJson,
                resourcePolicyJson,
                tenantIsolationMode,
                calculateContentDigest(
                        source,
                        databaseType,
                        credentialMode,
                        configRef,
                        credentialEnvelope,
                        connectionConfigJson,
                        resourcePolicyJson,
                        tenantIsolationMode
                ),
                status,
                audit.edit(editorId),
                createdAt
        );
    }

    /** Freezes installation content without submitting or publishing an author version. */
    public ExchangeDataSourceVersion seal() {
        requireDraft();
        return withStatus(ExchangeVersionStatus.SEALED, audit);
    }

    /** Publishes this exact sealed version; the owned finalizer verifies the independent decision and targets. */
    public ExchangeDataSourceVersion publishReviewed(VersionAudit reviewed) {
        if (status != ExchangeVersionStatus.SEALED)
            throw new IllegalStateException("EXCHANGE_INSTALLATION_VERSION_NOT_SEALED");
        return withStatus(ExchangeVersionStatus.PUBLISHED, audit.adoptPublishedReview(reviewed));
    }

    public ExchangeDataSourceVersion submit(Long submitterId, Instant submittedAt) {
        requireDraft();
        return withStatus(
                ExchangeVersionStatus.PENDING_REVIEW,
                audit.submit(submitterId, submittedAt)
        );
    }

    public ExchangeDataSourceVersion approve(Long approverId, Instant decidedAt) {
        requirePendingReview();
        return withStatus(
                ExchangeVersionStatus.PUBLISHED,
                audit.approve(approverId, decidedAt)
        );
    }

    public ExchangeDataSourceVersion approveByPrivilegedReviewer(Long approverId, Instant decidedAt) {
        requirePendingReview();
        return withStatus(
                ExchangeVersionStatus.PUBLISHED,
                audit.approveByPrivilegedReviewer(approverId, decidedAt)
        );
    }

    public ExchangeDataSourceVersion reject(Long reviewerId, Instant decidedAt) {
        requirePendingReview();
        return withStatus(
                ExchangeVersionStatus.REJECTED,
                audit.reject(reviewerId, decidedAt)
        );
    }

    public ExchangeDataSourceVersion archive(Long actorId, Instant archivedAt) {
        return archive(ExchangeArchiveReason.SUPERSEDED, actorId, archivedAt);
    }

    public ExchangeDataSourceVersion archive(
            ExchangeArchiveReason reason,
            Long actorId,
            Instant archivedAt
    ) {
        Objects.requireNonNull(reason, "reason");
        if (audit.codeAudit() != null) throw new IllegalStateException("CODE retirement requires an explicit executor");
        requirePositive(actorId, "actorId");
        requireEventTime(archivedAt, "archivedAt");
        if (archiveReason == ExchangeArchiveReason.SECURITY_REVOKED) {
            throw new IllegalStateException("security-revoked execution policy cannot be relaxed");
        }
        if (status != ExchangeVersionStatus.PUBLISHED) {
            throw new IllegalStateException("only published version can be archived");
        }
        if (archivedAt.isBefore(audit.publishedAt())) {
            throw new IllegalArgumentException("archivedAt cannot precede decidedAt");
        }
        return withExecutionPolicy(reason);
    }

    public ExchangeDataSourceVersion archive(CodeVersionExecution execution, Instant archivedAt) {
        return archive(ExchangeArchiveReason.SUPERSEDED, execution, archivedAt);
    }

    public ExchangeDataSourceVersion archive(ExchangeArchiveReason reason, CodeVersionExecution execution, Instant archivedAt) {
        Objects.requireNonNull(reason, "reason");
        requireEventTime(archivedAt, "archivedAt");
        if (audit.codeAudit() == null) {
            if (execution.actorId() == null) throw new IllegalStateException("system execution cannot retire human-governed metadata");
            return archive(reason, execution.actorId(), archivedAt);
        }
        if (status != ExchangeVersionStatus.PUBLISHED)
            throw new IllegalStateException("only published CODE version can be retired");
        return withExecutionPolicy(reason, audit.retireCode(execution, archivedAt));
    }

    public ExchangeDataSourceVersion securityRevoke(CodeVersionExecution execution, Instant revokedAt) {
        if (audit.codeAudit() == null) return securityRevoke(execution.actorId(), revokedAt);
        requireEventTime(revokedAt, "revokedAt");
        if (status != ExchangeVersionStatus.PUBLISHED && status != ExchangeVersionStatus.ARCHIVED)
            throw new IllegalStateException("only published or archived version can be security revoked");
        return withExecutionPolicy(ExchangeArchiveReason.SECURITY_REVOKED,
                status == ExchangeVersionStatus.PUBLISHED ? audit.retireCode(execution, revokedAt) : audit);
    }

    public ExchangeDataSourceVersion securityRevoke(Long actorId, Instant revokedAt) {
        if (audit.codeAudit() != null) throw new IllegalStateException("CODE retirement requires an explicit executor");
        requirePositive(actorId, "actorId");
        requireEventTime(revokedAt, "revokedAt");
        if (status != ExchangeVersionStatus.PUBLISHED && status != ExchangeVersionStatus.ARCHIVED) {
            throw new IllegalStateException("only published or archived version can be security revoked");
        }
        if (status == ExchangeVersionStatus.PUBLISHED && revokedAt.isBefore(audit.publishedAt())) {
            throw new IllegalArgumentException("revokedAt cannot precede decidedAt");
        }
        return withExecutionPolicy(ExchangeArchiveReason.SECURITY_REVOKED);
    }

    public boolean isCurrentApplicationReference() {
        return credentialMode == CredentialMode.CONFIG_REF && "POSTGRESQL".equals(databaseType)
                && "saasforge.data-exchange.sources.current".equals(configRef);
    }

    public boolean isExecutableWhenPinned() {
        return status == ExchangeVersionStatus.PUBLISHED
                || (status == ExchangeVersionStatus.ARCHIVED && pinnedExecutionAllowed);
    }

    public void requirePendingReview() {
        if (status != ExchangeVersionStatus.PENDING_REVIEW) {
            throw new IllegalStateException("version must be pending review");
        }
    }

    public void requireDifferentApprover(Long approverId) {
        requirePendingReview();
        audit.requireDifferentReviewer(approverId);
    }

    public ExchangeDataSourceVersion restoreSuperseded() {
        if (status != ExchangeVersionStatus.ARCHIVED || archiveReason != ExchangeArchiveReason.SUPERSEDED
                || !pinnedExecutionAllowed || source != ExchangeConfigSource.ONLINE) {
            throw new IllegalStateException("DATA_SOURCE_NATIVE_RESTORE_UNAVAILABLE");
        }
        return new ExchangeDataSourceVersion(versionId, dataSourceId, versionNo, source, databaseType, credentialMode,
                configRef, credentialEnvelope, connectionConfigJson, resourcePolicyJson, tenantIsolationMode,
                contentDigest, ExchangeVersionStatus.PUBLISHED, audit, createdAt, null, true, legacyMaterialOmitted);
    }

    private ExchangeDataSourceVersion withStatus(
            ExchangeVersionStatus status,
            VersionAudit audit
    ) {
        return new ExchangeDataSourceVersion(
                versionId,
                dataSourceId,
                versionNo,
                source,
                databaseType,
                credentialMode,
                configRef,
                credentialEnvelope,
                connectionConfigJson,
                resourcePolicyJson,
                tenantIsolationMode,
                contentDigest,
                status,
                audit,
                createdAt,
                archiveReason,
                pinnedExecutionAllowed,
                legacyMaterialOmitted
        );
    }

    private ExchangeDataSourceVersion withExecutionPolicy(ExchangeArchiveReason reason) {
        return withExecutionPolicy(reason, audit);
    }

    private ExchangeDataSourceVersion withExecutionPolicy(ExchangeArchiveReason reason, VersionAudit audit) {
        return new ExchangeDataSourceVersion(
                versionId, dataSourceId, versionNo, source, databaseType, credentialMode, configRef,
                credentialEnvelope, connectionConfigJson, resourcePolicyJson, tenantIsolationMode,
                contentDigest, ExchangeVersionStatus.ARCHIVED, audit, createdAt, reason,
                reason.pinnedExecutionAllowed(),
                legacyMaterialOmitted
        );
    }

    private void requireDraft() {
        if (status != ExchangeVersionStatus.DRAFT) {
            throw new IllegalStateException("only draft version can be edited or submitted");
        }
    }

    private void requireEventTime(Instant eventAt, String name) {
        Objects.requireNonNull(eventAt, name);
        if (eventAt.isBefore(createdAt)) {
            throw new IllegalArgumentException(name + " cannot precede createdAt");
        }
    }


    private static void validateCredential(
            CredentialMode credentialMode,
            String configRef,
            EncryptedCredentialEnvelope credentialEnvelope
    ) {
        if (credentialMode == CredentialMode.MANAGED) {
            if (configRef != null || credentialEnvelope != null) {
                throw new IllegalArgumentException("MANAGED cannot carry legacy connection material");
            }
        } else if (credentialMode == CredentialMode.CONFIG_REF) {
            requireText(configRef, "configRef");
            if (credentialEnvelope != null) {
                throw new IllegalArgumentException("CONFIG_REF cannot carry an encrypted credential envelope");
            }
        } else {
            if (configRef != null) {
                throw new IllegalArgumentException("ENCRYPTED_DB cannot carry a configRef");
            }
            if (credentialEnvelope == null) {
                throw new IllegalArgumentException("ENCRYPTED_DB requires an encrypted credential envelope");
            }
        }
    }

    private static String calculateContentDigest(
            ExchangeConfigSource source,
            String databaseType,
            CredentialMode credentialMode,
            String configRef,
            EncryptedCredentialEnvelope credentialEnvelope,
            String connectionConfigJson,
            String resourcePolicyJson,
            TenantIsolationMode tenantIsolationMode
    ) {
        return ExchangeContentDigest.sha256(contentValues(
                source,
                databaseType,
                credentialMode,
                configRef,
                credentialEnvelope,
                ExchangeJsonCanonicalizer.canonicalObject(
                        connectionConfigJson,
                        "connectionConfigJson"
                ),
                ExchangeJsonCanonicalizer.canonicalObject(
                        resourcePolicyJson,
                        "resourcePolicyJson"
                ),
                tenantIsolationMode
        ));
    }

    private static Object[] contentValues(
            ExchangeConfigSource source,
            String databaseType,
            CredentialMode credentialMode,
            String configRef,
            EncryptedCredentialEnvelope credentialEnvelope,
            String connectionConfigJson,
            String resourcePolicyJson,
            TenantIsolationMode tenantIsolationMode
    ) {
        return new Object[]{
                source,
                databaseType,
                credentialMode,
                configRef,
                credentialEnvelope == null ? null : credentialEnvelope.ciphertext(),
                credentialEnvelope == null ? null : credentialEnvelope.iv(),
                credentialEnvelope == null ? null : credentialEnvelope.keyVersion(),
                connectionConfigJson,
                resourcePolicyJson,
                tenantIsolationMode
        };
    }

    private static void requireText(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }

    private static void requirePositive(Long value, String name) {
        Objects.requireNonNull(value, name);
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
