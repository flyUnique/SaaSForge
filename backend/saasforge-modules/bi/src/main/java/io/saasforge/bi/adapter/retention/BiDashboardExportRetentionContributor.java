package io.saasforge.bi.adapter.retention;

import io.saasforge.bi.application.export.BiCsvExportService;
import io.saasforge.file.application.DeleteInternalFilesCommand;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.file.domain.FileBinding;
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
import java.util.Set;
import java.util.stream.Collectors;

public final class BiDashboardExportRetentionContributor implements RetentionCleanupContributor {

    private static final RetentionPolicyView POLICY = new RetentionPolicyView(
            "bi-dashboard-export",
            875,
            RetentionAction.DELETE,
            Duration.ofHours(1),
            Duration.ofHours(1),
            false);

    private final FileRepository repository;
    private final FileApplicationService files;
    private final AppContextResolver appContextResolver;

    public BiDashboardExportRetentionContributor(
            FileRepository repository,
            FileApplicationService files,
            AppContextResolver appContextResolver
    ) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.files = Objects.requireNonNull(files, "files");
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver");
    }

    @Override
    public io.saasforge.retention.core.RetentionResourceScope resourceScope() {
        return io.saasforge.retention.core.RetentionResourceScope.APP;
    }

    @Override
    public String targetCode() {
        return POLICY.targetCode();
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
        Objects.requireNonNull(context, "context");
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive");
        }
        List<FileBinding> rows = repository.findActiveBindingsByBizTypeBefore(
                context.tenantId(), context.sourceAppId(), BiCsvExportService.BIZ_TYPE, context.cutoff(),
                cursor == null ? null : cursor.resourceId(), limit);
        if (rows.isEmpty()) {
            return RetentionCandidateBatch.empty();
        }
        List<RetentionCandidate> candidates = rows.stream()
                .map(binding -> new RetentionCandidate(
                        binding.bindingId(), RetentionAction.DELETE, binding.boundAt()))
                .toList();
        FileBinding last = rows.getLast();
        return new RetentionCandidateBatch(
                candidates,
                new RetentionCursor(last.boundAt(), last.bindingId()),
                rows.size() == limit);
    }

    @Override
    public RetentionMutationResult apply(
            RetentionCleanupContext context,
            RetentionAction action,
            List<Long> resourceIds
    ) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(resourceIds, "resourceIds");
        if (action != RetentionAction.DELETE) {
            throw new IllegalArgumentException("BI dashboard export only supports DELETE");
        }
        Set<Long> ids = resourceIds.stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        List<FileBinding> bindings = repository.findBindingsByIds(context.tenantId(), context.sourceAppId(), ids)
                .stream()
                .filter(binding -> context.sourceAppId().equals(binding.sourceAppId()))
                .filter(binding -> BiCsvExportService.BIZ_TYPE.equals(binding.bizType()))
                .filter(binding -> !binding.boundAt().isAfter(context.cutoff()))
                .toList();
        bindings.forEach(binding -> files.deleteInternal(
                new DeleteInternalFilesCommand(
                        context.tenantId(),
                        BiCsvExportService.BIZ_TYPE,
                        binding.bizId(),
                        Set.of(BiCsvExportService.BIZ_ROLE),
                        "bi_dashboard_export_retention"
                ),
                new InternalFileExecutionContext(
                        appContextResolver.requireAppContext(context.sourceAppId()),
                        "bi-dashboard-export:" + binding.bizId()
                )
        ));
        return RetentionMutationResult.deleted(bindings.size());
    }
}
