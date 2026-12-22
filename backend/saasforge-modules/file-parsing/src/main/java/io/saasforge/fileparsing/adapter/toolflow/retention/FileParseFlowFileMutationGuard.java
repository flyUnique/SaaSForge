package io.saasforge.fileparsing.adapter.toolflow.retention;

import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.port.FileMutationGuard;
import java.util.Objects;

/** File owns its mutation transaction/row lock. Provenance is independent of current caller read permissions. */
public final class FileParseFlowFileMutationGuard implements FileMutationGuard {
    private final FileParseFlowDependencyGuard references;
    public FileParseFlowFileMutationGuard(FileParseFlowDependencyGuard references) { this.references=Objects.requireNonNull(references); }
    @Override public void requireMutable(FileAsset asset, FileBinding binding, FileAccessAction action) {
        if (action!=FileAccessAction.DELETE && action!=FileAccessAction.REPLACE) return;
        Objects.requireNonNull(asset);
        if (binding!=null && (!binding.tenantId().equals(asset.tenantId()) || !binding.fileId().equals(asset.fileId())))
            throw new IllegalArgumentException("FLOW_FILE_SCOPE_MISMATCH");
        references.requireTenantFileUnreferenced(asset.tenantId(),asset.fileId());
    }
}
