package io.saasforge.dataexchange.domain.query;

import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeArchiveReason;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.dataexchange.domain.common.ExchangeJsonCanonicalizer;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.common.VersionAudit;
import io.saasforge.dataexchange.domain.common.CodeVersionExecution;

import java.time.Instant;
import java.util.Objects;

public record ExchangeQueryVersion(
        Long versionId,
        Long queryId,
        int versionNo,
        ExchangeConfigSource source,
        String sql,
        QueryDataScope dataScope,
        Long dataSourceId,
        Long dataSourceVersionId,
        String dataSourceVersionDigest,
        String parameterSchemaJson,
        String outputSchemaJson,
        int maxRows,
        int queryTimeoutSeconds,
        String contentDigest,
        ExchangeVersionStatus status,
        VersionAudit audit,
        Instant createdAt,
        ExchangeArchiveReason archiveReason,
        boolean pinnedExecutionAllowed,
        QuerySecurityScopeContract securityScopeContract,
        String securityScopeContractDigest
) {

    public ExchangeQueryVersion {
        requirePositive(versionId, "versionId");
        requirePositive(queryId, "queryId");
        if (versionNo <= 0) {
            throw new IllegalArgumentException("versionNo must be positive");
        }
        Objects.requireNonNull(source, "source");
        requireText(sql, "sql");
        Objects.requireNonNull(dataScope, "dataScope");
        requirePositive(dataSourceId, "dataSourceId");
        requirePositive(dataSourceVersionId, "dataSourceVersionId");
        ExchangeContentDigest.requireLowercaseSha256(
                dataSourceVersionDigest,
                "dataSourceVersionDigest"
        );
        parameterSchemaJson = ExchangeJsonCanonicalizer.canonicalObject(
                parameterSchemaJson,
                "parameterSchemaJson"
        );
        outputSchemaJson = ExchangeJsonCanonicalizer.canonicalObjectOrArray(
                outputSchemaJson,
                "outputSchemaJson"
        );
        if (maxRows <= 0) {
            throw new IllegalArgumentException("maxRows must be positive");
        }
        if (queryTimeoutSeconds <= 0) {
            throw new IllegalArgumentException("queryTimeoutSeconds must be positive");
        }
        if (dataScope == QueryDataScope.TENANT) {
            Objects.requireNonNull(securityScopeContract, "TENANT query requires securityScopeContract");
            ExchangeContentDigest.requireLowercaseSha256(securityScopeContractDigest, "securityScopeContractDigest");
            if (!securityScopeContractDigest.equals(securityScopeContract.contentDigest())) {
                throw new IllegalArgumentException("securityScopeContractDigest does not match securityScopeContract");
            }
        } else if (securityScopeContract != null || securityScopeContractDigest != null) {
            throw new IllegalArgumentException("PLATFORM query must not bind a tenant security scope contract");
        }
        ExchangeContentDigest.requireMatches(
                contentDigest,
                contentValues(
                        source,
                        sql,
                        dataScope,
                        dataSourceId,
                        dataSourceVersionId,
                        dataSourceVersionDigest,
                        parameterSchemaJson,
                        outputSchemaJson,
                        maxRows,
                        queryTimeoutSeconds,
                        securityScopeContract,
                        securityScopeContractDigest
                )
        );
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

    public static ExchangeQueryVersion draft(
            Long versionId,
            Long queryId,
            int versionNo,
            ExchangeConfigSource source,
            String sql,
            QueryDataScope dataScope,
            Long dataSourceId,
            Long dataSourceVersionId,
            String dataSourceVersionDigest,
            QuerySecurityScopeContract securityScopeContract,
            String parameterSchemaJson,
            String outputSchemaJson,
            int maxRows,
            int queryTimeoutSeconds,
            Long creatorId,
            Instant createdAt
    ) {
        String canonicalParameterSchema = ExchangeJsonCanonicalizer.canonicalObject(
                parameterSchemaJson, "parameterSchemaJson"
        );
        String canonicalOutputSchema = ExchangeJsonCanonicalizer.canonicalObjectOrArray(
                outputSchemaJson, "outputSchemaJson"
        );
        String securityScopeContractDigest = securityScopeContract == null ? null : securityScopeContract.contentDigest();
        return new ExchangeQueryVersion(
                versionId, queryId, versionNo, source, sql, dataScope, dataSourceId,
                dataSourceVersionId, dataSourceVersionDigest, canonicalParameterSchema, canonicalOutputSchema,
                maxRows, queryTimeoutSeconds,
                calculateContentDigest(source, sql, dataScope, dataSourceId, dataSourceVersionId,
                        dataSourceVersionDigest, canonicalParameterSchema, canonicalOutputSchema, maxRows,
                        queryTimeoutSeconds, securityScopeContract),
                ExchangeVersionStatus.DRAFT, VersionAudit.created(creatorId, createdAt), createdAt,
                null, true, securityScopeContract, securityScopeContractDigest
        );
    }

    public static ExchangeQueryVersion publishedCode(
            Long versionId, Long queryId, int versionNo, String sql, QueryDataScope dataScope,
            Long dataSourceId, Long dataSourceVersionId, String dataSourceVersionDigest,
            QuerySecurityScopeContract securityScopeContract, String parameterSchemaJson, String outputSchemaJson,
            int maxRows, int queryTimeoutSeconds, Instant publishedAt, CodeVersionExecution execution
    ) {
        return new ExchangeQueryVersion(versionId, queryId, versionNo, ExchangeConfigSource.CODE, sql, dataScope,
                dataSourceId, dataSourceVersionId, dataSourceVersionDigest, parameterSchemaJson, outputSchemaJson,
                maxRows, queryTimeoutSeconds,
                calculateContentDigest(ExchangeConfigSource.CODE, sql, dataScope, dataSourceId, dataSourceVersionId,
                        dataSourceVersionDigest, parameterSchemaJson, outputSchemaJson, maxRows, queryTimeoutSeconds,
                        securityScopeContract),
                ExchangeVersionStatus.PUBLISHED, VersionAudit.publishedCode(execution, publishedAt), publishedAt,
                null, true, securityScopeContract, securityScopeContract == null ? null : securityScopeContract.contentDigest());
    }

    public ExchangeQueryVersion editSql(String sql, Long editorId, Instant editedAt) {
        requireDraft();
        requireEventTime(editedAt, "editedAt");
        return new ExchangeQueryVersion(
                versionId,
                queryId,
                versionNo,
                source,
                sql,
                dataScope,
                dataSourceId,
                dataSourceVersionId,
                dataSourceVersionDigest,
                parameterSchemaJson,
                outputSchemaJson,
                maxRows,
                queryTimeoutSeconds,
                calculateContentDigest(
                        source,
                        sql,
                        dataScope,
                        dataSourceId,
                        dataSourceVersionId,
                        dataSourceVersionDigest,
                        parameterSchemaJson,
                        outputSchemaJson,
                        maxRows,
                        queryTimeoutSeconds,
                        securityScopeContract
                ),
                status,
                audit.edit(editorId),
                createdAt,
                archiveReason,
                pinnedExecutionAllowed,
                securityScopeContract,
                securityScopeContractDigest
        );
    }

    /** Freezes installation content without submitting or publishing an author version. */
    public ExchangeQueryVersion seal() {
        requireDraft();
        return withStatus(ExchangeVersionStatus.SEALED, audit);
    }

    /** Publishes this exact sealed version; the owned finalizer verifies the independent decision and targets. */
    public ExchangeQueryVersion publishReviewed(VersionAudit reviewed) {
        if (status != ExchangeVersionStatus.SEALED)
            throw new IllegalStateException("EXCHANGE_INSTALLATION_VERSION_NOT_SEALED");
        return withStatus(ExchangeVersionStatus.PUBLISHED, audit.adoptPublishedReview(reviewed));
    }

    public ExchangeQueryVersion submit(Long submitterId, Instant submittedAt) {
        requireDraft();
        return withStatus(
                ExchangeVersionStatus.PENDING_REVIEW,
                audit.submit(submitterId, submittedAt)
        );
    }

    public ExchangeQueryVersion approve(Long approverId, Instant decidedAt) {
        requirePendingReview();
        return withStatus(
                ExchangeVersionStatus.PUBLISHED,
                audit.approve(approverId, decidedAt)
        );
    }

    public ExchangeQueryVersion approveByPrivilegedReviewer(Long approverId, Instant decidedAt) {
        requirePendingReview();
        return withStatus(
                ExchangeVersionStatus.PUBLISHED,
                audit.approveByPrivilegedReviewer(approverId, decidedAt)
        );
    }

    public ExchangeQueryVersion reject(Long reviewerId, Instant decidedAt) {
        requirePendingReview();
        return withStatus(
                ExchangeVersionStatus.REJECTED,
                audit.reject(reviewerId, decidedAt)
        );
    }

    public ExchangeQueryVersion archive(Long actorId, Instant archivedAt) {
        return archive(ExchangeArchiveReason.SUPERSEDED, actorId, archivedAt);
    }

    public ExchangeQueryVersion archive(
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

    public ExchangeQueryVersion archive(CodeVersionExecution execution, Instant archivedAt) {
        return archive(ExchangeArchiveReason.SUPERSEDED, execution, archivedAt);
    }

    public ExchangeQueryVersion archive(ExchangeArchiveReason reason, CodeVersionExecution execution, Instant archivedAt) {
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

    public ExchangeQueryVersion securityRevoke(CodeVersionExecution execution, Instant revokedAt) {
        if (audit.codeAudit() == null) return securityRevoke(execution.actorId(), revokedAt);
        requireEventTime(revokedAt, "revokedAt");
        if (status != ExchangeVersionStatus.PUBLISHED && status != ExchangeVersionStatus.ARCHIVED)
            throw new IllegalStateException("only published or archived version can be security revoked");
        return withExecutionPolicy(ExchangeArchiveReason.SECURITY_REVOKED,
                status == ExchangeVersionStatus.PUBLISHED ? audit.retireCode(execution, revokedAt) : audit);
    }

    public ExchangeQueryVersion securityRevoke(Long actorId, Instant revokedAt) {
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

    /** Only a superseded native version may become the current head again. Approval facts stay unchanged. */
    public ExchangeQueryVersion restoreSuperseded() {
        if (status != ExchangeVersionStatus.ARCHIVED || archiveReason != ExchangeArchiveReason.SUPERSEDED
                || !pinnedExecutionAllowed || source != ExchangeConfigSource.ONLINE) {
            throw new IllegalStateException("QUERY_NATIVE_RESTORE_UNAVAILABLE");
        }
        return new ExchangeQueryVersion(versionId, queryId, versionNo, source, sql, dataScope,
                dataSourceId, dataSourceVersionId, dataSourceVersionDigest, parameterSchemaJson, outputSchemaJson,
                maxRows, queryTimeoutSeconds, contentDigest, ExchangeVersionStatus.PUBLISHED, audit,
                createdAt, null, true, securityScopeContract, securityScopeContractDigest);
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

    private ExchangeQueryVersion withStatus(ExchangeVersionStatus status, VersionAudit audit) {
        return new ExchangeQueryVersion(
                versionId,
                queryId,
                versionNo,
                source,
                sql,
                dataScope,
                dataSourceId,
                dataSourceVersionId,
                dataSourceVersionDigest,
                parameterSchemaJson,
                outputSchemaJson,
                maxRows,
                queryTimeoutSeconds,
                contentDigest,
                status,
                audit,
                createdAt,
                archiveReason,
                pinnedExecutionAllowed,
                securityScopeContract,
                securityScopeContractDigest
        );
    }

    private ExchangeQueryVersion withExecutionPolicy(ExchangeArchiveReason reason) {
        return withExecutionPolicy(reason, audit);
    }

    private ExchangeQueryVersion withExecutionPolicy(ExchangeArchiveReason reason, VersionAudit audit) {
        return new ExchangeQueryVersion(
                versionId, queryId, versionNo, source, sql, dataScope, dataSourceId,
                dataSourceVersionId, dataSourceVersionDigest, parameterSchemaJson, outputSchemaJson,
                maxRows, queryTimeoutSeconds, contentDigest, ExchangeVersionStatus.ARCHIVED, audit,
                createdAt, reason, reason.pinnedExecutionAllowed(), securityScopeContract,
                securityScopeContractDigest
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


    private static String calculateContentDigest(
            ExchangeConfigSource source,
            String sql,
            QueryDataScope dataScope,
            Long dataSourceId,
            Long dataSourceVersionId,
            String dataSourceVersionDigest,
            String parameterSchemaJson,
            String outputSchemaJson,
            int maxRows,
            int queryTimeoutSeconds,
            QuerySecurityScopeContract securityScopeContract
    ) {
        return ExchangeContentDigest.sha256(contentValues(
                source, sql, dataScope, dataSourceId, dataSourceVersionId, dataSourceVersionDigest,
                ExchangeJsonCanonicalizer.canonicalObject(parameterSchemaJson, "parameterSchemaJson"),
                ExchangeJsonCanonicalizer.canonicalObjectOrArray(outputSchemaJson, "outputSchemaJson"),
                maxRows, queryTimeoutSeconds, securityScopeContract, securityScopeContract == null ? null : securityScopeContract.contentDigest()
        ));
    }

    private static Object[] contentValues(
            ExchangeConfigSource source,
            String sql,
            QueryDataScope dataScope,
            Long dataSourceId,
            Long dataSourceVersionId,
            String dataSourceVersionDigest,
            String parameterSchemaJson,
            String outputSchemaJson,
            int maxRows,
            int queryTimeoutSeconds,
            QuerySecurityScopeContract securityScopeContract,
            String securityScopeContractDigest
    ) {
        return new Object[]{
                source, sql, dataScope, dataSourceId, dataSourceVersionId, dataSourceVersionDigest,
                parameterSchemaJson, outputSchemaJson, maxRows, queryTimeoutSeconds,
                securityScopeContract == null ? null : securityScopeContract.canonicalJson(), securityScopeContractDigest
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
