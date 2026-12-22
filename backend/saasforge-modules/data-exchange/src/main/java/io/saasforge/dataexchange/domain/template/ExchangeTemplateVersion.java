package io.saasforge.dataexchange.domain.template;

import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.dataexchange.domain.common.ExchangeJsonCanonicalizer;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.common.ExchangeVersionSupersession;
import io.saasforge.dataexchange.domain.common.VersionAudit;
import io.saasforge.dataexchange.domain.common.CodeVersionExecution;

import java.time.Instant;
import java.util.Objects;

public record ExchangeTemplateVersion(
        Long versionId,
        Long templateId,
        int versionNo,
        ExchangeConfigSource source,
        ExchangeProcessingMode processingMode,
        String templateFileCode,
        Long queryVersionId,
        String importHandlerCode,
        ImportCommitMode importCommitMode,
        ImportExecutionMode importExecutionMode,
        String definitionJson,
        int maxRows,
        int timeoutSeconds,
        String contentDigest,
        ExchangeVersionStatus status,
        VersionAudit audit,
        Instant createdAt
) {

    public ExchangeTemplateVersion {
        requirePositive(versionId, "versionId");
        requirePositive(templateId, "templateId");
        if (versionNo <= 0) {
            throw new IllegalArgumentException("versionNo must be positive");
        }
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(processingMode, "processingMode");
        requireOptionalText(templateFileCode, "templateFileCode");
        requireOptionalPositive(queryVersionId, "queryVersionId");
        requireOptionalText(importHandlerCode, "importHandlerCode");
        definitionJson = ExchangeJsonCanonicalizer.canonicalObject(
                definitionJson,
                "definitionJson"
        );
        if (maxRows <= 0) {
            throw new IllegalArgumentException("maxRows must be positive");
        }
        if (timeoutSeconds <= 0) {
            throw new IllegalArgumentException("timeoutSeconds must be positive");
        }
        ExchangeContentDigest.requireMatches(
                contentDigest,
                contentValues(
                        source,
                        processingMode,
                        templateFileCode,
                        queryVersionId,
                        importHandlerCode,
                        importCommitMode,
                        importExecutionMode,
                        definitionJson,
                        maxRows,
                        timeoutSeconds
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
    }

    public static ExchangeTemplateVersion draft(
            Long versionId,
            Long templateId,
            int versionNo,
            ExchangeConfigSource source,
            ExchangeProcessingMode processingMode,
            String templateFileCode,
            Long queryVersionId,
            String importHandlerCode,
            ImportCommitMode importCommitMode,
            ImportExecutionMode importExecutionMode,
            String definitionJson,
            int maxRows,
            int timeoutSeconds,
            Long creatorId,
            Instant createdAt
    ) {
        return new ExchangeTemplateVersion(
                versionId,
                templateId,
                versionNo,
                source,
                processingMode,
                templateFileCode,
                queryVersionId,
                importHandlerCode,
                importCommitMode,
                importExecutionMode,
                ExchangeJsonCanonicalizer.canonicalObject(definitionJson, "definitionJson"),
                maxRows,
                timeoutSeconds,
                calculateContentDigest(
                        source,
                        processingMode,
                        templateFileCode,
                        queryVersionId,
                        importHandlerCode,
                        importCommitMode,
                        importExecutionMode,
                        definitionJson,
                        maxRows,
                        timeoutSeconds
                ),
                ExchangeVersionStatus.DRAFT,
                VersionAudit.created(creatorId, createdAt),
                createdAt
        );
    }

    public static ExchangeTemplateVersion publishedCode(
            Long versionId,
            Long templateId,
            int versionNo,
            ExchangeProcessingMode processingMode,
            String templateFileCode,
            Long queryVersionId,
            String importHandlerCode,
            ImportCommitMode importCommitMode,
            ImportExecutionMode importExecutionMode,
            String definitionJson,
            int maxRows,
            int timeoutSeconds,
            Instant publishedAt,
            CodeVersionExecution execution
    ) {
        return new ExchangeTemplateVersion(
                versionId,
                templateId,
                versionNo,
                ExchangeConfigSource.CODE,
                processingMode,
                templateFileCode,
                queryVersionId,
                importHandlerCode,
                importCommitMode,
                importExecutionMode,
                definitionJson,
                maxRows,
                timeoutSeconds,
                calculateContentDigest(
                        ExchangeConfigSource.CODE,
                        processingMode,
                        templateFileCode,
                        queryVersionId,
                        importHandlerCode,
                        importCommitMode,
                        importExecutionMode,
                        definitionJson,
                        maxRows,
                        timeoutSeconds
                ),
                ExchangeVersionStatus.PUBLISHED,
                VersionAudit.publishedCode(execution, publishedAt),
                publishedAt
        );
    }

    public ExchangeTemplateVersion editDefinition(
            String definitionJson,
            Long editorId,
            Instant editedAt
    ) {
        requireDraft();
        requireEventTime(editedAt, "editedAt");
        return new ExchangeTemplateVersion(
                versionId,
                templateId,
                versionNo,
                source,
                processingMode,
                templateFileCode,
                queryVersionId,
                importHandlerCode,
                importCommitMode,
                importExecutionMode,
                definitionJson,
                maxRows,
                timeoutSeconds,
                calculateContentDigest(
                        source,
                        processingMode,
                        templateFileCode,
                        queryVersionId,
                        importHandlerCode,
                        importCommitMode,
                        importExecutionMode,
                        definitionJson,
                        maxRows,
                        timeoutSeconds
                ),
                status,
                audit.edit(editorId),
                createdAt
        );
    }

    public ExchangeTemplateVersion replaceTemplateFile(
            String templateFileCode,
            Long editorId,
            Instant editedAt
    ) {
        requireDraft();
        requireOptionalText(templateFileCode, "templateFileCode");
        requireEventTime(editedAt, "editedAt");
        return new ExchangeTemplateVersion(
                versionId,
                templateId,
                versionNo,
                source,
                processingMode,
                templateFileCode,
                queryVersionId,
                importHandlerCode,
                importCommitMode,
                importExecutionMode,
                definitionJson,
                maxRows,
                timeoutSeconds,
                calculateContentDigest(
                        source,
                        processingMode,
                        templateFileCode,
                        queryVersionId,
                        importHandlerCode,
                        importCommitMode,
                        importExecutionMode,
                        definitionJson,
                        maxRows,
                        timeoutSeconds
                ),
                status,
                audit.edit(editorId),
                createdAt
        );
    }

    /** Freezes installation content without submitting or publishing an author version. */
    public ExchangeTemplateVersion seal() {
        requireDraft();
        return withStatus(ExchangeVersionStatus.SEALED, audit);
    }

    /** Publishes this exact sealed version; the owned finalizer verifies the independent decision and targets. */
    public ExchangeTemplateVersion publishReviewed(VersionAudit reviewed) {
        if (status != ExchangeVersionStatus.SEALED)
            throw new IllegalStateException("EXCHANGE_INSTALLATION_VERSION_NOT_SEALED");
        return withStatus(ExchangeVersionStatus.PUBLISHED, audit.adoptPublishedReview(reviewed));
    }

    public ExchangeTemplateVersion submit(Long submitterId, Instant submittedAt) {
        requireDraft();
        return withStatus(
                ExchangeVersionStatus.PENDING_REVIEW,
                audit.submit(submitterId, submittedAt)
        );
    }

    public ExchangeTemplateVersion approve(Long approverId, Instant decidedAt) {
        requirePendingReview();
        return withStatus(
                ExchangeVersionStatus.PUBLISHED,
                audit.approve(approverId, decidedAt)
        );
    }

    public ExchangeTemplateVersion approveByPrivilegedReviewer(Long approverId, Instant decidedAt) {
        requirePendingReview();
        return withStatus(
                ExchangeVersionStatus.PUBLISHED,
                audit.approveByPrivilegedReviewer(approverId, decidedAt)
        );
    }

    public ExchangeTemplateVersion reject(Long reviewerId, Instant decidedAt) {
        requirePendingReview();
        return withStatus(
                ExchangeVersionStatus.REJECTED,
                audit.reject(reviewerId, decidedAt)
        );
    }

    public ExchangeTemplateVersion archive(Long actorId, Instant archivedAt) {
        if (audit.codeAudit() != null) throw new IllegalStateException("CODE retirement requires an explicit executor");
        requirePositive(actorId, "actorId");
        requireEventTime(archivedAt, "archivedAt");
        if (status != ExchangeVersionStatus.PUBLISHED) {
            throw new IllegalStateException("only published version can be archived");
        }
        if (archivedAt.isBefore(audit.publishedAt())) {
            throw new IllegalArgumentException("archivedAt cannot precede decidedAt");
        }
        return withStatus(ExchangeVersionStatus.ARCHIVED, audit);
    }

    public ExchangeTemplateVersion archive(CodeVersionExecution execution, Instant archivedAt) {
        requireEventTime(archivedAt, "archivedAt");
        if (audit.codeAudit() == null) {
            if (execution.actorId() == null) throw new IllegalStateException("system execution cannot retire human-governed metadata");
            return archive(execution.actorId(), archivedAt);
        }
        if (status != ExchangeVersionStatus.PUBLISHED)
            throw new IllegalStateException("only published CODE version can be retired");
        return withStatus(ExchangeVersionStatus.ARCHIVED, audit.retireCode(execution, archivedAt));
    }

    public ExchangeTemplateVersion restoreSuperseded(ExchangeVersionSupersession qualification) {
        Objects.requireNonNull(qualification);
        if (status != ExchangeVersionStatus.ARCHIVED || source != ExchangeConfigSource.ONLINE
                || !templateId.equals(qualification.resourceId()) || !versionId.equals(qualification.previousVersionId())
                || qualification.replacedAt().isBefore(audit.publishedAt())) {
            throw new IllegalStateException("TEMPLATE_NATIVE_RESTORE_UNAVAILABLE");
        }
        return withStatus(ExchangeVersionStatus.PUBLISHED, audit);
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

    private ExchangeTemplateVersion withStatus(
            ExchangeVersionStatus status,
            VersionAudit audit
    ) {
        return new ExchangeTemplateVersion(
                versionId,
                templateId,
                versionNo,
                source,
                processingMode,
                templateFileCode,
                queryVersionId,
                importHandlerCode,
                importCommitMode,
                importExecutionMode,
                definitionJson,
                maxRows,
                timeoutSeconds,
                contentDigest,
                status,
                audit,
                createdAt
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

    /** Workbook metadata must survive sealing, which replaces the physical file reference. */
    public String workbookDigest() {
        return calculateContentDigest(source, processingMode, null, queryVersionId, importHandlerCode,
                importCommitMode, importExecutionMode, definitionJson, maxRows, timeoutSeconds);
    }

    private static String calculateContentDigest(
            ExchangeConfigSource source,
            ExchangeProcessingMode processingMode,
            String templateFileCode,
            Long queryVersionId,
            String importHandlerCode,
            ImportCommitMode importCommitMode,
            ImportExecutionMode importExecutionMode,
            String definitionJson,
            int maxRows,
            int timeoutSeconds
    ) {
        return ExchangeContentDigest.sha256(contentValues(
                source,
                processingMode,
                templateFileCode,
                queryVersionId,
                importHandlerCode,
                importCommitMode,
                importExecutionMode,
                ExchangeJsonCanonicalizer.canonicalObject(
                        definitionJson,
                        "definitionJson"
                ),
                maxRows,
                timeoutSeconds
        ));
    }

    private static Object[] contentValues(
            ExchangeConfigSource source,
            ExchangeProcessingMode processingMode,
            String templateFileCode,
            Long queryVersionId,
            String importHandlerCode,
            ImportCommitMode importCommitMode,
            ImportExecutionMode importExecutionMode,
            String definitionJson,
            int maxRows,
            int timeoutSeconds
    ) {
        return new Object[]{
                source,
                processingMode,
                templateFileCode,
                queryVersionId,
                importHandlerCode,
                importCommitMode,
                importExecutionMode,
                definitionJson,
                maxRows,
                timeoutSeconds
        };
    }

    private static void requireText(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }

    private static void requireOptionalText(String value, String name) {
        if (value != null && value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }

    private static void requirePositive(Long value, String name) {
        Objects.requireNonNull(value, name);
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static void requireOptionalPositive(Long value, String name) {
        if (value != null && value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
