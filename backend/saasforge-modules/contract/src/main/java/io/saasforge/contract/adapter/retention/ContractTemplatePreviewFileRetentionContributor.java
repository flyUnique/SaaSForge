package io.saasforge.contract.adapter.retention;

import io.saasforge.contract.adapter.file.FileModuleContractFilePort;
import io.saasforge.file.application.TemporaryFileBindingCandidate;
import io.saasforge.file.application.TemporaryFileLifecycleApplicationService;
import io.saasforge.file.port.FileRepository;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.port.RetentionCleanupContributor;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

public final class ContractTemplatePreviewFileRetentionContributor implements RetentionCleanupContributor {

    public static final String TARGET_CODE = "contract-template-preview-file";

    private static final RetentionPolicyView POLICY = new RetentionPolicyView(
            TARGET_CODE,
            250,
            RetentionAction.DELETE,
            Duration.ofDays(1),
            Duration.ofDays(1),
            false
    );

    private final FileRepository fileRepository;
    private final TemporaryFileLifecycleApplicationService lifecycle;

    public ContractTemplatePreviewFileRetentionContributor(
            FileRepository fileRepository,
            TemporaryFileLifecycleApplicationService lifecycle
    ) {
        this.fileRepository = Objects.requireNonNull(fileRepository, "fileRepository must not be null");
        this.lifecycle = Objects.requireNonNull(lifecycle, "lifecycle must not be null");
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
        RetentionCleanupContext requiredContext = Objects.requireNonNull(
                context,
                "context must not be null"
        );
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive");
        }
        List<TemporaryFileBindingCandidate> rows = fileRepository.findExpiredActiveBindings(
                requiredContext.tenantId(), requiredContext.sourceAppId(),
                FileModuleContractFilePort.CONTRACT_TEMPLATE_PREVIEW_BIZ_TYPE,
                FileModuleContractFilePort.CONTRACT_TEMPLATE_PREVIEW_BIZ_ROLE,
                requiredContext.cutoff(),
                cursor == null ? null : cursor.eligibleAt(),
                cursor == null ? null : cursor.resourceId(),
                limit
        );
        if (rows.isEmpty()) {
            return RetentionCandidateBatch.empty();
        }
        List<RetentionCandidate> candidates = rows.stream()
                .map(row -> new RetentionCandidate(
                        row.bindingId(),
                        RetentionAction.DELETE,
                        row.boundAt()
                ))
                .toList();
        TemporaryFileBindingCandidate last = rows.getLast();
        return new RetentionCandidateBatch(
                candidates,
                new RetentionCursor(last.boundAt(), last.bindingId()),
                rows.size() == limit
        );
    }

    @Override
    public RetentionMutationResult apply(
            RetentionCleanupContext context,
            RetentionAction action,
            List<Long> resourceIds
    ) {
        RetentionCleanupContext requiredContext = Objects.requireNonNull(
                context,
                "context must not be null"
        );
        List<Long> requiredResourceIds = List.copyOf(
                Objects.requireNonNull(resourceIds, "resourceIds must not be null")
        );
        if (action != RetentionAction.DELETE) {
            throw new IllegalArgumentException("retention action does not match preview-file target");
        }
        if (requiredResourceIds.isEmpty()) {
            throw new IllegalArgumentException("resourceIds must not be empty");
        }
        return RetentionMutationResult.deleted(lifecycle.expireActiveBindings(requiredContext.tenantId(), requiredContext.sourceAppId(), FileModuleContractFilePort.CONTRACT_TEMPLATE_PREVIEW_BIZ_TYPE, FileModuleContractFilePort.CONTRACT_TEMPLATE_PREVIEW_BIZ_ROLE, requiredContext.cutoff(), requiredResourceIds, "async-job:" + Objects.requireNonNull(context.currentJobId(), "retention job id"), requiredContext.now()));
    }
}
