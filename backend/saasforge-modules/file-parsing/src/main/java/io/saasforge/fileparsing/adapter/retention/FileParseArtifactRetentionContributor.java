package io.saasforge.fileparsing.adapter.retention;

import io.saasforge.file.application.DeleteExclusiveInternalArtifactsCommand;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseStageReceiptMapper;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.port.RetentionCleanupContributor;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public class FileParseArtifactRetentionContributor implements RetentionCleanupContributor {

    public static final String TARGET_CODE = "file-parse-artifact";
    private static final String FILE_PARSE_REQUEST = "FILE_PARSE_REQUEST";
    private static final Set<String> DERIVED_ARTIFACT_ROLES = Set.of(
            "ARCHIVE_MEMBER",
            "PREPROCESS_PAGE",
            "NATIVE_TEXT",
            "OCR_RAW",
            "AI_RAW",
            "EXTRACTED_JSON",
            "EVIDENCE"
    );

    private static final RetentionPolicyView POLICY = new RetentionPolicyView(
            TARGET_CODE,
            270,
            RetentionAction.DELETE,
            Duration.ofDays(7),
            Duration.ofDays(1),
            true
    );

    private final FileParseStageReceiptMapper receiptMapper;
    private final InternalArtifactApplicationService internalArtifacts;

    public FileParseArtifactRetentionContributor(
            FileParseStageReceiptMapper receiptMapper,
            InternalArtifactApplicationService internalArtifacts
    ) {
        this.receiptMapper = Objects.requireNonNull(receiptMapper, "receiptMapper must not be null");
        this.internalArtifacts = Objects.requireNonNull(internalArtifacts, "internalArtifacts must not be null");
    }

    @Override
    public String resourceTargetCode() {
        return "file-parse-request";
    }

    @Override
    public io.saasforge.retention.core.RetentionResourceScope resourceScope() {
        return io.saasforge.retention.core.RetentionResourceScope.APP;
    }

    @Override
    public String targetCode() {
        return TARGET_CODE;
    }

    @Override
    public int order() {
        return POLICY.order();
    }

    @Override
    public RetentionPolicyView policy() {
        return POLICY;
    }

    @Override
    public RetentionCandidateBatch findCandidates(
            RetentionCleanupContext context,
            RetentionCursor cursor,
            int limit
    ) {
        RetentionCleanupContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        return FileParseRetentionSupport.batch(receiptMapper.findArtifactRetentionCandidates(
                requiredContext.tenantId(), requiredContext.sourceAppId(),
                requiredContext.cutoff(),
                cursor == null ? null : cursor.eligibleAt(),
                cursor == null ? null : cursor.resourceId(),
                limit
        ), RetentionAction.DELETE, limit);
    }

    @Override
    @Transactional
    public RetentionMutationResult apply(
            RetentionCleanupContext context,
            RetentionAction action,
            List<Long> resourceIds
    ) {
        RetentionCleanupContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        List<Long> ids = FileParseRetentionSupport.requireResourceIds(
                action,
                RetentionAction.DELETE,
                resourceIds,
                TARGET_CODE
        );
        if (requiredContext.dryRun()) {
            return RetentionMutationResult.deleted(0);
        }
        List<Long> eligibleIds = receiptMapper.lockArtifactRetentionRequests(
                requiredContext.tenantId(), requiredContext.sourceAppId(), requiredContext.cutoff(), ids).stream()
                .filter(requestId -> receiptMapper.countActiveDebugPins(requiredContext.tenantId(),
                        requiredContext.sourceAppId(), requestId) == 0).toList();
        if (eligibleIds.isEmpty()) {
            return RetentionMutationResult.deleted(0);
        }
        for (Long requestId : eligibleIds) {
            internalArtifacts.deleteExclusive(new DeleteExclusiveInternalArtifactsCommand(
                    requiredContext.tenantId(),
                    FILE_PARSE_REQUEST,
                    requestId.toString(),
                    DERIVED_ARTIFACT_ROLES,
                    requiredContext.sourceAppId(),
                    "file-parse-retention:" + requestId
            ));
        }
        int cleared = receiptMapper.clearOutputArtifactRefs(
                requiredContext.tenantId(), requiredContext.sourceAppId(),
                requiredContext.cutoff(),
                eligibleIds
        );
        int diagnosticRows = receiptMapper.clearFailedDiagnosticRefs(requiredContext.tenantId(), requiredContext.sourceAppId(), eligibleIds);
        receiptMapper.clearDiagnosticRelations(requiredContext.tenantId(), requiredContext.sourceAppId(), eligibleIds);
        diagnosticRows += receiptMapper.clearDiagnosticArtifacts(requiredContext.tenantId(), requiredContext.sourceAppId(), eligibleIds);
        return RetentionMutationResult.deleted(FileParseRetentionSupport.cappedRequestCount(eligibleIds, cleared + diagnosticRows));
    }
}
