package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.file.application.CreateInternalFileProcessingUrlCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.fileparsing.adapter.file.FileParseNativeFileExecution;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStorageProof;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.security.AppContextResolver;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Shared trusted page access. URLs and binding identity never come from editable candidate content. */
public final class FileParseOcrPageAccess {
    private static final Set<String> IMAGE_TYPES = Set.of("image/jpeg", "image/png", "image/webp");
    private final FileApplicationService files;
    private final AppContextResolver apps;

    public FileParseOcrPageAccess(FileApplicationService files, AppContextResolver apps) {
        this.files = Objects.requireNonNull(files);
        this.apps = Objects.requireNonNull(apps);
    }

    public InternalFileProcessingUrl access(FileParseProcessorContext context, FileParseArtifact page, String purpose) {
        requireScope(context, page);
        if (page.artifactRole() != FileParseArtifactRole.PREPROCESS_PAGE || !IMAGE_TYPES.contains(page.contentType())) {
            throw new IllegalArgumentException("OCR access requires a preprocessed image page");
        }
        return files.createInternalProcessingUrl(new CreateInternalFileProcessingUrlCommand(context.tenantId(), page.fileCode(),
                        purpose, Set.of(page.contentType()), new ExpectedFileBinding("FILE_PARSE_REQUEST", context.requestId().toString(),
                        page.artifactRole().name())), FileParseNativeFileExecution.of(apps.requireAppContext(context.sourceAppId()),
                        "FILE_PARSE_REQUEST:" + context.requestId() + ":" + purpose, context.storageProof(), page.fileCode(),
                        page.artifactRole().name(), FileParseStorageProof.Access.OCR_PAGE,
                        context.storageProof() != null && context.storageProof().unit() != null ? page.artifactId() : null));
    }

    public static List<FileParseArtifact> sourceEvidenceArtifacts(FileParseProcessorContext context) {
        var workspace = context.requireWorkspace();
        var evidence = workspace.sourceEvidenceArtifacts();
        return evidence == null ? workspace.artifacts() : evidence;
    }

    public static void requireScope(FileParseProcessorContext context, FileParseArtifact artifact) {
        if (!context.tenantId().equals(artifact.tenantId()) || !context.sourceAppId().equals(artifact.sourceAppId())
                || !context.requestId().equals(artifact.requestId())) {
            throw new IllegalArgumentException("OCR artifact belongs to another request scope");
        }
    }
}
