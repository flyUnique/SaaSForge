package io.saasforge.fileparsing.core.debug;

import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role;
import java.time.Instant;
import java.util.Objects;

/** Immutable debug-owned technical fact. IDs never identify production artifacts, units or receipts. */
public record FileParseDebugTechnicalFile(Long id, FileParseDebugRecords.Scope scope, Long runId, Long runCaseId,
        FileParseDebugPlan.Side side, String planDigest, String rootCode, String location, String callDigest,
        String logicalKey, Long sourceRequestId, Long sourceArtifactId, String sourceDigest, String inputDigest,
        Role role, Long parentTechnicalFileId, Long fileId, String fileCode, String digest, long sizeBytes,
        FileParseAffineGeometry geometry, String executionReference, Instant completedAt, Integer pageIndex, Long aiInvocationId, Long flowAttemptId, FileParseDebugMedia media) {
    public FileParseDebugTechnicalFile(Long id, FileParseDebugRecords.Scope scope, Long runId, Long runCaseId,
        FileParseDebugPlan.Side side, String planDigest, String rootCode, String location, String callDigest,
        String logicalKey, Long sourceRequestId, Long sourceArtifactId, String sourceDigest, String inputDigest,
        Role role, Long parentTechnicalFileId, Long fileId, String fileCode, String digest, long sizeBytes,
        FileParseAffineGeometry geometry, String executionReference, Instant completedAt, Integer pageIndex, Long aiInvocationId) {
        this(id, scope, runId, runCaseId, side, planDigest, rootCode, location, callDigest, logicalKey, sourceRequestId, sourceArtifactId, sourceDigest, inputDigest, role, parentTechnicalFileId, fileId, fileCode, digest, sizeBytes, geometry, executionReference, completedAt, pageIndex, aiInvocationId, null);
    }
    public FileParseDebugTechnicalFile(Long id, FileParseDebugRecords.Scope scope, Long runId, Long runCaseId,
        FileParseDebugPlan.Side side, String planDigest, String rootCode, String location, String callDigest,
        String logicalKey, Long sourceRequestId, Long sourceArtifactId, String sourceDigest, String inputDigest,
        Role role, Long parentTechnicalFileId, Long fileId, String fileCode, String digest, long sizeBytes,
        FileParseAffineGeometry geometry, String executionReference, Instant completedAt, Integer pageIndex, Long aiInvocationId, Long flowAttemptId) {
        this(id,scope,runId,runCaseId,side,planDigest,rootCode,location,callDigest,logicalKey,sourceRequestId,sourceArtifactId,sourceDigest,inputDigest,
                role,parentTechnicalFileId,fileId,fileCode,digest,sizeBytes,geometry,executionReference,completedAt,pageIndex,aiInvocationId,flowAttemptId,null);
    }
    public FileParseDebugTechnicalFile {
        for (Long value : new Long[]{id,runId,runCaseId,sourceRequestId,sourceArtifactId,fileId})
            if (value==null || value<1) throw new IllegalArgumentException("DEBUG_TECHNICAL_ID_REQUIRED");
        if (pageIndex!=null && (pageIndex<0 || pageIndex>=10000) || (role==Role.AI_RAW)!=(aiInvocationId!=null) || aiInvocationId!=null && aiInvocationId<1) throw new IllegalArgumentException("DEBUG_TECHNICAL_FACT_INVALID");
        if (flowAttemptId!=null && flowAttemptId<1 || (role==Role.EXTRACTED_JSON || role==Role.EVIDENCE) && flowAttemptId==null)
            throw new IllegalArgumentException("DEBUG_TECHNICAL_FLOW_ORIGIN_REQUIRED");
        Objects.requireNonNull(scope); Objects.requireNonNull(side); Objects.requireNonNull(completedAt);
        for (String value : new String[]{planDigest,callDigest,logicalKey,sourceDigest,inputDigest,digest}) FileParseDebugRecords.digest(value);
        if (role!=Role.OCR_RAW && role!=Role.AI_RAW && !role.nativeContent() && role!=Role.INPUT_PDF && role!=Role.EXTRACTED_JSON && role!=Role.EVIDENCE && !role.image() || sizeBytes<0 || sizeBytes>FileParseDebugRecords.MAXIMUM_OUTPUT_BYTES
                || fileCode==null || executionReference==null || executionReference.isBlank()) throw new IllegalArgumentException("DEBUG_TECHNICAL_FACT_INVALID");
        media=media==null?FileParseDebugMedia.from(role,geometry):media;
        media.requireCompatible(role,geometry);
        if(flowAttemptId==null && (role==Role.INPUT_PDF || role==Role.INPUT_WEBP || role==Role.INPUT_JSON || role==Role.INPUT_CSV
                || parentTechnicalFileId==null && media.frame()!=null && media.frame().kind()!=FileParseDebugMedia.FrameKind.SOURCE_ARTIFACT))
            throw new IllegalArgumentException("DEBUG_TECHNICAL_FLOW_ORIGIN_REQUIRED");
    }
    public java.util.List<FileParseDebugRecords.Dependency> dependencies() {
        return aiInvocationId==null?java.util.List.of(dependency()):java.util.List.of(dependency(),new FileParseDebugRecords.Dependency(
                sourceRequestId,null,null,FileParseDebugRecords.DependencyKind.AI_INVOCATION,aiInvocationId,digest,null,null));
    }
    public FileParseDebugRecords.Dependency dependency() {
        return new FileParseDebugRecords.Dependency(sourceRequestId,null,null,FileParseDebugRecords.DependencyKind.FILE,fileId,digest,fileCode,null);
    }
}
