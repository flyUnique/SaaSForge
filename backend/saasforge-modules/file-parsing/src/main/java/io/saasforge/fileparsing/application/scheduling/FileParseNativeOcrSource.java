package io.saasforge.fileparsing.application.scheduling;

import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.CallSelection;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStorageProof;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.ocr.port.OcrNativeCredentials;

import java.time.Instant;
import java.util.List;

/** Exact source selected by the owning adapter. Only the transient digest crosses into credential authorization. */
public sealed interface FileParseNativeOcrSource {
    Long requestId();
    Long artifactId();
    String fileCode();
    String sourceDigest();
    Long bindingId();
    String sourceUrlDigest();
    Instant expiresAt();

    record Formal(Long requestId, Long artifactId, String fileCode, String sourceDigest, Long bindingId,
            String sourceUrlDigest, Instant expiresAt, FileParseStageCode stageCode, FileParseStorageProof execution)
            implements FileParseNativeOcrSource { }

    record Debug(Long requestId, Long artifactId, String fileCode, String sourceDigest, Long bindingId,
            String sourceUrlDigest, Instant expiresAt, CallSelection selection, List<Long> exactInputIds,
            Long technicalFileId, String inputDigest) implements FileParseNativeOcrSource {
        public Debug { exactInputIds = List.copyOf(exactInputIds); }
    }

    static Formal formal(FileParseProcessorContext context, FileParseArtifact page, InternalFileProcessingUrl access) {
        var execution = context.storageProof();
        if (execution == null || execution.stage() == null || access.bindingId() == null) return null;
        return new Formal(page.requestId(), page.artifactId(), page.fileCode(), page.checksumSha256(), access.bindingId(),
                OcrNativeCredentials.sourceUrlDigest(access.url()), access.expiresAt(), context.stageCode(), execution);
    }

    static Debug debug(CallSelection selection, List<Long> exactInputIds, FileParseArtifact source,
            FileParseDebugTechnicalFile input, String inputDigest, InternalFileProcessingUrl access) {
        if (access.bindingId() == null) return null;
        return new Debug(source.requestId(), source.artifactId(), source.fileCode(), source.checksumSha256(), access.bindingId(),
                OcrNativeCredentials.sourceUrlDigest(access.url()), access.expiresAt(), selection, exactInputIds,
                input == null ? null : input.id(), inputDigest);
    }
}
