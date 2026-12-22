package io.saasforge.fileparsing.port;

import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Dependency;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.security.SecurityContext;
import java.util.List;

/** Internal File adapter contract; the output application service supplies verified persisted owners. */
public interface FileParseDebugOutputFilePort {
    enum Role { OUTPUT, DIFF, OCR_RAW, INPUT_PNG, INPUT_JPEG, INPUT_TEXT, AI_RAW, EXTRACTED_JSON, EVIDENCE,
        INPUT_PDF, INPUT_WEBP, INPUT_JSON, INPUT_CSV;
        public boolean image() {return this==INPUT_PNG || this==INPUT_JPEG || this==INPUT_WEBP;}
        public boolean nativeContent() {return this==INPUT_TEXT || this==INPUT_JSON || this==INPUT_CSV;}
        public String contentType() {
            return switch(this) {
                case INPUT_PNG -> "image/png";case INPUT_JPEG -> "image/jpeg";case INPUT_WEBP -> "image/webp";
                case INPUT_PDF -> "application/pdf";case INPUT_TEXT -> "text/plain";case INPUT_CSV -> "text/csv";
                default -> "application/json";
            };
        }
        public String extension() {
            return switch(this) {
                case INPUT_PNG -> ".png";case INPUT_JPEG -> ".jpg";case INPUT_WEBP -> ".webp";case INPUT_PDF -> ".pdf";
                case INPUT_TEXT -> ".txt";case INPUT_CSV -> ".csv";default -> ".json";
            };
        }
        public static Role input(String contentType) {
            return switch(contentType) {
                case "application/pdf" -> INPUT_PDF;case "image/jpeg" -> INPUT_JPEG;case "image/png" -> INPUT_PNG;case "image/webp" -> INPUT_WEBP;
                case "text/plain" -> INPUT_TEXT;case "application/json" -> INPUT_JSON;case "text/csv" -> INPUT_CSV;
                default -> throw new IllegalArgumentException("DEBUG_INPUT_MIME_UNSUPPORTED");
            };
        }
    }
    record Staged(SecurityContext execution, Long runId, Long runCaseId, Role role,
            Long fileId, String fileCode, String digest, long sizeBytes) { }
    Staged reserve(SecurityContext execution, Long runId, Long runCaseId, Role role, byte[] bytes, int maximumBytes);
    default Staged reserveOcrResult(SecurityContext execution, Long runId, Long runCaseId, byte[] bytes,
            int maximumBytes, String logicalKey) {
        return reserve(execution, runId, runCaseId, Role.OCR_RAW, bytes, maximumBytes);
    }
    default void uploadOcrResult(Staged staged, byte[] bytes) { upload(staged, bytes); }
    default Staged reserveFlow(SecurityContext execution,
            io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowOwner owner,Role role,byte[] bytes,int maximumBytes,String nativeCallIdentity) {
        throw new UnsupportedOperationException("debug Flow File reservation unavailable");
    }
    void upload(Staged staged, byte[] bytes);
    java.net.URI processingUrl(SecurityContext execution, Long runId, Long runCaseId, Role role, String fileCode);
    java.net.URI sourceProcessingUrl(SecurityContext execution, io.saasforge.fileparsing.core.workspace.FileParseArtifact source);
    default InternalFileProcessingUrl processingAccess(SecurityContext execution, Long runId, Long runCaseId, Role role, String code) {
        return new InternalFileProcessingUrl(processingUrl(execution, runId, runCaseId, role, code), null, role.contentType(), null, null);
    }
    default InternalFileProcessingUrl sourceProcessingAccess(SecurityContext execution, FileParseArtifact source) {
        return new InternalFileProcessingUrl(sourceProcessingUrl(execution, source), null, source.contentType(), null, null);
    }
    default void requireTechnicalAvailable(SecurityContext current, io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile value) {
        throw new UnsupportedOperationException("technical HTTP read authorization unavailable");
    }
    Dependency lockTechnical(SecurityContext current, io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile value);
    List<Dependency> complete(List<Staged> staged, Long sourceRequestId);
    default Dependency completeFlow(io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowOwner owner,
            io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference reference) {
        throw new UnsupportedOperationException("debug Flow native File publication unavailable");
    }
    void discard(Staged staged);
    /** Caller has locked every physical File in ascending order; no storage IO. */
    List<Dependency> lockResults(SecurityContext current, io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunCase owner, Long sourceRequestId);
    byte[] read(SecurityContext current, Long runId, Long runCaseId, Role role, String fileCode, String digest, int maximumBytes);
}
