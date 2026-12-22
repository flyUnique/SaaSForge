package io.saasforge.fileparsing.adapter.ai;

import io.saasforge.ai.port.AiContentPart;
import io.saasforge.file.application.CreateInternalFileProcessingUrlCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileContent;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.ReadInternalFileContentCommand;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.stage.FileParseAiStorageProof;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.ExecuteFileParseMultimodalAiCommand;

import java.net.URI;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import static io.saasforge.fileparsing.core.stage.FileParseAiStorageProof.CONTENT_TYPES;
import static io.saasforge.fileparsing.core.stage.FileParseAiStorageProof.PURPOSE;

final class FileParseAiImageContentResolver {

    private final FileApplicationService files;
    private final FileParsingProperties.ImageTransferMode mode;
    private final int maximumImageBytes;
    private final int maximumTotalBytes;

    FileParseAiImageContentResolver(FileApplicationService files, FileParsingProperties.Ai settings) {
        this.files = Objects.requireNonNull(files, "files must not be null");
        Objects.requireNonNull(settings, "settings must not be null").validate();
        this.mode = settings.getImageTransferMode();
        this.maximumImageBytes = settings.getMaximumInlineImageBytes();
        this.maximumTotalBytes = settings.getMaximumInlineTotalBytes();
    }

    List<AiContentPart> resolve(ExecuteFileParseMultimodalAiCommand command) {
        return resolve(command, null);
    }
    List<AiContentPart> resolve(ExecuteFileParseMultimodalAiCommand command,
            io.saasforge.fileparsing.application.debug.FileParseDebugExecution debug) {
        long declaredTotal = 0;
        for (FileParseArtifact artifact : command.orderedArtifacts()) {
            if (artifact.artifactRole() != FileParseArtifactRole.PREPROCESS_PAGE) {
                throw new IllegalArgumentException("file parse multimodal AI only accepts preprocessed page artifacts");
            }
            if (mode == FileParsingProperties.ImageTransferMode.INLINE) {
                checkImageSize(artifact.sizeBytes());
                declaredTotal += artifact.sizeBytes();
                checkTotalSize(declaredTotal);
            }
        }
        ExpectedFileBinding binding = new ExpectedFileBinding(
                "FILE_PARSE_REQUEST", command.requestId().toString(), FileParseArtifactRole.PREPROCESS_PAGE.name());
        List<AiContentPart> parts = new ArrayList<>();
        long actualTotal = 0;
        for (FileParseArtifact artifact : command.orderedArtifacts()) {
            var owned = debug == null && command.storageProof() != null
                    ? FileParseAiStorageProof.forPage(command.storageProof(), command.groupId(), artifact,
                            mode == FileParsingProperties.ImageTransferMode.URL
                                    ? FileParseAiStorageProof.Transfer.URL : FileParseAiStorageProof.Transfer.INLINE)
                    : null;
            var execution = owned == null ? null : new InternalFileExecutionContext(
                    command.context().appContext(), owned.execution().reference(), owned);
            if (mode == FileParsingProperties.ImageTransferMode.URL) {
                parts.add(AiContentPart.imageUrl(files.createInternalProcessingUrl(
                        new CreateInternalFileProcessingUrlCommand(command.tenantId(), artifact.fileCode(),
                                PURPOSE, CONTENT_TYPES, binding),
                        execution == null ? new InternalFileExecutionContext(
                                command.context().appContext(),
                                debug == null ? "FILE_PARSE_REQUEST:" + command.requestId() + ":" + PURPOSE : debug.executionReference()
                        ) : execution
                ).url()));
                continue;
            }
            if (actualTotal >= maximumTotalBytes) {
                throw new IllegalStateException("FILE_PARSE_AI_IMAGES_TOO_LARGE");
            }
            int readLimit = (int) Math.min(maximumImageBytes, maximumTotalBytes - actualTotal);
            var read = new ReadInternalFileContentCommand(command.tenantId(), artifact.fileCode(), PURPOSE, CONTENT_TYPES, binding);
            InternalFileContent content = execution == null ? files.readInternalContentBounded(read, command.context(), readLimit)
                    : files.readOwnedInternalContentBounded(read, execution, readLimit);
            byte[] bytes = content.bytes();
            checkImageSize(bytes.length);
            actualTotal += bytes.length;
            checkTotalSize(actualTotal);
            if (!CONTENT_TYPES.contains(content.contentType())) {
                throw new IllegalArgumentException("file parse multimodal AI received an unsupported image content type");
            }
            if (owned != null && !owned.matchesContent(content.fileCode(), content.contentType(), (long) bytes.length,
                    io.saasforge.common.crypto.Sha256Digests.bytes(bytes))) {
                throw new IllegalStateException("FILE_PARSE_AI_IMAGE_CHANGED");
            }
            parts.add(AiContentPart.imageUrl(URI.create("data:" + content.contentType() + ";base64,"
                    + Base64.getEncoder().encodeToString(bytes))));
        }
        return List.copyOf(parts);
    }

    private void checkImageSize(long bytes) {
        if (bytes > maximumImageBytes) {
            throw new IllegalStateException("FILE_PARSE_AI_IMAGE_TOO_LARGE");
        }
    }

    private void checkTotalSize(long bytes) {
        if (bytes > maximumTotalBytes) {
            throw new IllegalStateException("FILE_PARSE_AI_IMAGES_TOO_LARGE");
        }
    }
}
