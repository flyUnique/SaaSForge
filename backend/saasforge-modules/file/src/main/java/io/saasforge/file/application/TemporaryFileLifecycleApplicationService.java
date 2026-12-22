package io.saasforge.file.application;

import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.FileMutationGuard;
import io.saasforge.file.port.ObjectStoragePort;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public class TemporaryFileLifecycleApplicationService {

    private final FileStorageOwner storageOwner;
    private final FileRepository repository;
    private final ObjectStoragePort storage;
    private final TransactionTemplate transactions;
    private final List<FileMutationGuard> mutationGuards;

    public TemporaryFileLifecycleApplicationService(
            FileRepository repository,
            ObjectStoragePort storage,
            PlatformTransactionManager transactionManager,
            List<FileMutationGuard> mutationGuards
    ) {
        this(repository, storage, transactionManager, mutationGuards, null);
    }

    public TemporaryFileLifecycleApplicationService(FileRepository repository, ObjectStoragePort storage,
            PlatformTransactionManager transactionManager, List<FileMutationGuard> mutationGuards, FileStorageOwner storageOwner) {
        this.storageOwner = storageOwner;
        this.mutationGuards = List.copyOf(mutationGuards);
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.storage = Objects.requireNonNull(storage, "storage must not be null");
        this.transactions = new TransactionTemplate(Objects.requireNonNull(
                transactionManager,
                "transactionManager must not be null"
        ));
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public int expireActiveBindings(
            Long tenantId,
            Long sourceAppId,
            String bizType,
            String bizRole,
            Instant cutoff,
            List<Long> bindingIds,
            String executionReference,
            Instant now
    ) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        if (sourceAppId == null || sourceAppId <= 0) { throw new IllegalArgumentException("sourceAppId must be positive"); }
        requireText(bizType, "bizType must not be blank");
        requireText(bizRole, "bizRole must not be blank");
        Objects.requireNonNull(cutoff, "cutoff must not be null");
        Objects.requireNonNull(bindingIds, "bindingIds must not be null");
        requireText(executionReference, "executionReference must not be blank");
        Objects.requireNonNull(now, "now must not be null");
        Set<Long> distinctBindingIds = new LinkedHashSet<>();
        for (Long bindingId : bindingIds) {
            distinctBindingIds.add(Objects.requireNonNull(bindingId, "bindingId must not be null"));
        }
        if (distinctBindingIds.isEmpty()) {
            return 0;
        }
        int expired = 0;
        for (Long bindingId : distinctBindingIds) {
            Integer targetResult = transactions.execute(status -> expireWithinTransaction(
                    tenantId,
                    sourceAppId,
                    bizType,
                    bizRole,
                    cutoff,
                    bindingId,
                    executionReference,
                    now
            ));
            expired += Objects.requireNonNull(targetResult, "transaction result must not be null");
        }
        return expired;
    }

    private int expireWithinTransaction(
            Long tenantId,
            Long sourceAppId,
            String bizType,
            String bizRole,
            Instant cutoff,
            Long bindingId,
            String executionReference,
            Instant now
    ) {
        var before=repository.findBindingsByIds(tenantId,sourceAppId,Set.of(bindingId)).stream().findFirst().orElse(null);
        if (!isExpiredTarget(before,tenantId,sourceAppId,bizType,bizRole,cutoff)) return 0;
        if (storageOwner != null) repository.findAssetById(tenantId, before.fileId()).ifPresent(storageOwner::lockOwner);
        // Obligation before physical file before binding matches managed publication and cleanup.
        FileAsset asset=repository.findAssetByIdForUpdate(tenantId,before.fileId())
                .filter(candidate -> candidate.tenantId().equals(tenantId) && candidate.fileId().equals(before.fileId())).orElse(null);
        FileBinding binding=repository.findBindingByIdForUpdate(tenantId,sourceAppId,bindingId).orElse(null);
        if (!isExpiredTarget(binding,tenantId,sourceAppId,bizType,bizRole,cutoff) || !binding.fileId().equals(before.fileId())) return 0;
        List<FileBinding> activeBindings = asset == null
                ? List.of()
                : repository.findAllActiveBindingsByFileIdForInternalExecution(tenantId, binding.fileId());

        if (asset != null) mutationGuards.forEach(guard -> {
            boolean other=activeBindings.stream().anyMatch(value -> value.unboundAt()==null && !value.bindingId().equals(binding.bindingId()));
            if (other) guard.requireUnbind(asset,binding); else guard.requireMutable(asset,binding,FileAccessAction.DELETE);
        });
        repository.saveBinding(binding.unbind(io.saasforge.file.domain.FileActorType.SYSTEM, null, executionReference, now));

        if (asset == null || asset.status() == FileAssetStatus.DELETED) {
            return 1;
        }
        List<FileBinding> currentlyActiveBindings = activeBindings.stream()
                .filter(candidate -> candidate.unboundAt() == null)
                .toList();
        boolean targetIsSoleActiveBinding = currentlyActiveBindings.size() == 1
                && currentlyActiveBindings.getFirst().bindingId().equals(binding.bindingId())
                && currentlyActiveBindings.getFirst().tenantId().equals(tenantId)
                && currentlyActiveBindings.getFirst().fileId().equals(binding.fileId());
        if (!targetIsSoleActiveBinding) {
            return 1;
        }

        if (storageOwner == null) {
            storage.deleteObject(asset.objectKey());
            repository.saveAsset(asset.delete(now));
        } else repository.saveAssetForObjectDeletion(asset.delete(now), sourceAppId);
        return 1;
    }

    private static boolean isExpiredTarget(
            FileBinding binding,
            Long tenantId,
            Long sourceAppId,
            String bizType,
            String bizRole,
            Instant cutoff
    ) {
        return binding != null
                && binding.tenantId().equals(tenantId)
                && binding.sourceAppId().equals(sourceAppId)
                && binding.bizType().equals(bizType)
                && binding.bizRole().equals(bizRole)
                && binding.unboundAt() == null
                && !binding.boundAt().isAfter(cutoff);
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
