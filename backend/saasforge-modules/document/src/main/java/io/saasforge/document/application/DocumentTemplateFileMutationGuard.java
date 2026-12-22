package io.saasforge.document.application;

import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.port.FileMutationGuard;
import java.util.Objects;

/** Published document sources remain immutable regardless of who reads the file. */
public final class DocumentTemplateFileMutationGuard implements FileMutationGuard {
    private final DocumentTemplateRevisionRepository revisions;
    public DocumentTemplateFileMutationGuard(DocumentTemplateRevisionRepository revisions) {
        this.revisions = Objects.requireNonNull(revisions);
    }
    @Override public void requireMutable(FileAsset asset, FileBinding binding, FileAccessAction action) {
        if (!DocumentTemplateFiles.BIZ_TYPE.equals(binding.bizType())
                || !DocumentTemplateFiles.BIZ_ROLE_SOURCE_FILE.equals(binding.bizRole())) return;
        Long templateId;
        try { templateId = Long.valueOf(binding.bizId()); }
        catch (NumberFormatException invalid) { throw new IllegalStateException("Invalid document source reference", invalid); }
        if (revisions.count(binding.sourceAppId(), templateId) > 0) {
            throw new IllegalStateException("document revision source files must be retained");
        }
    }
}
