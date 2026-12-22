package io.saasforge.file.application;

import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileRepository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

public class InternalProcessingBindingService {

    private static final String PROCESSING_BIZ_TYPE = "FILE_PARSE_REQUEST";
    private static final String INPUT_ROLE = "INPUT";

    private final FileRepository repository;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final java.util.List<io.saasforge.file.port.FileMutationGuard> mutationGuards;

    public InternalProcessingBindingService(
            FileRepository repository,
            Supplier<Long> idSupplier,
            Clock clock,
            java.util.List<io.saasforge.file.port.FileMutationGuard> mutationGuards
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.mutationGuards = java.util.List.copyOf(mutationGuards);
    }

    @Transactional
    public FileBinding attach(AttachExistingForProcessingCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        requireProcessingInput(command.processingBinding());
        FileAsset asset = repository.findAssetByIdForUpdate(command.tenantId(), findFileId(command))
                .orElseThrow(() -> new FileNotFoundException(command.fileCode()));
        requireAvailable(asset, command.fileCode());
        requireExactSourceBinding(command, asset);

        Optional<FileBinding> existing = repository.findActiveBinding(command.tenantId(), command.appContext().appId(), asset.fileId(), command.processingBinding().bizType(), command.processingBinding().bizId(), command.processingBinding().bizRole());
        if (existing.isPresent()) {
            return existing.get();
        }

        Instant now = clock.instant();
        FileBinding binding = new FileBinding(idSupplier.get(), command.tenantId(), command.appContext().appId(), asset.fileId(), command.processingBinding().bizType(), command.processingBinding().bizId(), command.processingBinding().bizRole(), FileVisibility.COMPLIANCE, 0, FileActorType.SYSTEM, null, now, null, command.executionReference(), null, null, null);
        repository.saveBinding(binding);
        return binding;
    }

    @Transactional
    public void detach(DetachProcessingBindingCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        requireProcessingInput(command.processingBinding());
        FileAsset asset = repository.findAssetByIdForUpdate(command.tenantId(), findFileId(command))
                .orElse(null);
        if (asset == null) {
            return;
        }
        repository.findActiveBinding(command.tenantId(), command.appContext().appId(), asset.fileId(), command.processingBinding().bizType(), command.processingBinding().bizId(), command.processingBinding().bizRole())
                .filter(binding -> binding.sourceAppId().equals(command.appContext().appId()))
                .ifPresent(binding -> {
                    var locked=repository.findBindingByIdForUpdate(command.tenantId(),command.appContext().appId(),binding.bindingId()).orElseThrow();
                    if (!locked.equals(binding)) throw new FileAccessDeniedException("Processing binding changed");
                    mutationGuards.forEach(guard -> guard.requireUnbind(asset,locked));
                    repository.saveBinding(locked.unbind(FileActorType.SYSTEM,null,command.executionReference(),clock.instant()));
                });
    }

    private void requireExactSourceBinding(AttachExistingForProcessingCommand command, FileAsset asset) {
        boolean hasSource = repository.hasActiveBinding(command.tenantId(), command.appContext().appId(), asset.fileId(), command.sourceBinding().bizType(), command.sourceBinding().bizId(), command.sourceBinding().bizRole());
        if (!hasSource) {
            throw new FileAccessDeniedException("file is not bound to expected source business object");
        }
    }

    private static void requireProcessingInput(ExpectedFileBinding binding) {
        if (!PROCESSING_BIZ_TYPE.equals(binding.bizType()) || !INPUT_ROLE.equals(binding.bizRole())) {
            throw new FileValidationException("processing binding must target FILE_PARSE_REQUEST/INPUT");
        }
    }

    private static void requireAvailable(FileAsset asset, String fileCode) {
        if (!asset.isAvailable()) {
            throw new FileValidationException("file is not available: " + fileCode);
        }
    }

    private Long findFileId(AttachExistingForProcessingCommand command) {
        return repository.findAssetByCode(command.tenantId(), command.fileCode())
                .map(FileAsset::fileId)
                .orElseThrow(() -> new FileNotFoundException(command.fileCode()));
    }

    private Long findFileId(DetachProcessingBindingCommand command) {
        return repository.findAssetByCode(command.tenantId(), command.fileCode())
                .map(FileAsset::fileId)
                .orElse(null);
    }
}
