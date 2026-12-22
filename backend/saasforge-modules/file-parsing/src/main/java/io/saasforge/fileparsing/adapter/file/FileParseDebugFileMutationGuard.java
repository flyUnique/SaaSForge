package io.saasforge.fileparsing.adapter.file;

import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileValidationException;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.port.FileMutationGuard;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import java.util.Objects;

/** A pin preserves source material; it neither authorizes reads nor overrides another mutation guard. */
public final class FileParseDebugFileMutationGuard implements FileMutationGuard {
    private final FileParseDebugRepository repository;
    public FileParseDebugFileMutationGuard(FileParseDebugRepository repository) { this.repository = Objects.requireNonNull(repository); }
    @Override public void requireUnbind(FileAsset asset,FileBinding binding) {
        if (!asset.tenantId().equals(binding.tenantId())) throw new FileValidationException("debug source binding scope mismatch");
        if (repository.hasRequiredBindingPins(new Scope(asset.tenantId(),binding.sourceAppId()),asset.fileCode(),binding.bizType(),binding.bizId(),binding.bizRole()))
            throw new FileValidationException("File binding is retained by an active Golden revision or debug run");
    }
    @Override public void requireMutable(FileAsset asset, FileBinding binding, FileAccessAction action) {
        if (action != FileAccessAction.DELETE && action != FileAccessAction.REPLACE) return;
        if (!asset.tenantId().equals(binding.tenantId())) throw new FileValidationException("debug source binding scope mismatch");
        if (repository.hasFilePins(new Scope(asset.tenantId(), binding.sourceAppId()), asset.fileCode()))
            throw new FileValidationException("File is retained by an active Golden revision or debug run");
    }
}
