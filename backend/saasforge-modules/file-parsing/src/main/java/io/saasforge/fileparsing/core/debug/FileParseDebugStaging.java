package io.saasforge.fileparsing.core.debug;

import io.saasforge.security.SecurityContext;
import java.time.Instant;
import java.util.List;

/** Technical upload attempt, independent from immutable published owner facts. */
public record FileParseDebugStaging(Long id, FileParseDebugRecords.Scope scope, Long caseId, Long revisionId,
        List<Long> sourceRequestIds, long ownerVersion, Long runId, Long runCaseId, Long asyncJobId,
        Long generation, Integer attempt, String leaseToken, Instant leaseUntil,
        Role role, Long fileId, String fileCode, String digest, long sizeBytes,
        SecurityContext execution, Long requestedBy, Instant hardDeadline, Instant createdAt,
        State state, long version, Instant nextCleanupAt, Long flowAttemptId, tools.jackson.databind.JsonNode flowOutputSnapshot, String flowOutputDigest, Instant flowUploadAcknowledgedAt) {
    public enum Role { EXPECTED, OUTPUT, DIFF, OCR_RAW, INPUT_PNG, INPUT_JPEG, INPUT_TEXT, AI_RAW, EXTRACTED_JSON, EVIDENCE, INPUT_PDF, INPUT_WEBP, INPUT_JSON, INPUT_CSV }
    public enum State { RESERVED, UPLOADING, UPLOADED, PUBLISHED, RECONCILING, OWNED_RECONCILING }
    public FileParseDebugStaging(Long id,FileParseDebugRecords.Scope scope,Long caseId,Long revisionId,
            List<Long> sourceRequestIds,long ownerVersion,Long runId,Long runCaseId,Long asyncJobId,Long generation,Integer attempt,
            String leaseToken,Instant leaseUntil,Role role,Long fileId,String fileCode,String digest,long sizeBytes,
            SecurityContext execution,Long requestedBy,Instant hardDeadline,Instant createdAt,State state,long version,Instant nextCleanupAt) {
        this(id,scope,caseId,revisionId,sourceRequestIds,ownerVersion,runId,runCaseId,asyncJobId,generation,attempt,leaseToken,leaseUntil,
                role,fileId,fileCode,digest,sizeBytes,execution,requestedBy,hardDeadline,createdAt,state,version,nextCleanupAt,null);
    }
    public FileParseDebugStaging(Long id,FileParseDebugRecords.Scope scope,Long caseId,Long revisionId,
            List<Long> sourceRequestIds,long ownerVersion,Long runId,Long runCaseId,Long asyncJobId,Long generation,Integer attempt,
            String leaseToken,Instant leaseUntil,Role role,Long fileId,String fileCode,String digest,long sizeBytes,
            SecurityContext execution,Long requestedBy,Instant hardDeadline,Instant createdAt,State state,long version,Instant nextCleanupAt,Long flowAttemptId) {
        this(id,scope,caseId,revisionId,sourceRequestIds,ownerVersion,runId,runCaseId,asyncJobId,generation,attempt,leaseToken,leaseUntil,
                role,fileId,fileCode,digest,sizeBytes,execution,requestedBy,hardDeadline,createdAt,state,version,nextCleanupAt,flowAttemptId,null,null,null);
    }
    public FileParseDebugStaging {
        sourceRequestIds=List.copyOf(sourceRequestIds);
        if (flowUploadAcknowledgedAt!=null && (flowAttemptId==null || flowUploadAcknowledgedAt.isBefore(createdAt))
                || flowAttemptId!=null && (state==State.UPLOADED || state==State.PUBLISHED) && flowUploadAcknowledgedAt==null)
            throw new IllegalArgumentException("DEBUG_FLOW_UPLOAD_ACK_ORIGIN_INVALID");
        if ((flowOutputSnapshot==null)!=(flowOutputDigest==null)) throw new IllegalArgumentException("DEBUG_FLOW_FILE_SNAPSHOT_REQUIRED");
        if (flowOutputSnapshot!=null) {
            if (flowAttemptId==null || !flowOutputSnapshot.isObject()) throw new IllegalArgumentException("DEBUG_FLOW_FILE_SNAPSHOT_ORIGIN_REQUIRED");
            flowOutputSnapshot=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.json(flowOutputSnapshot,262144);
            if (!io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(flowOutputSnapshot).equals(flowOutputDigest))
                throw new IllegalArgumentException("DEBUG_FLOW_FILE_SNAPSHOT_DIGEST_INVALID");
        }
        if (flowAttemptId!=null && (flowAttemptId<1 || runId==null || runCaseId==null || asyncJobId==null || generation==null
                || attempt==null || leaseToken!=null || role==Role.EXPECTED || role==Role.OUTPUT || role==Role.DIFF))
            throw new IllegalArgumentException("DEBUG_FLOW_STAGING_ORIGIN_INVALID");
    }
    @Override public tools.jackson.databind.JsonNode flowOutputSnapshot() { return flowOutputSnapshot==null?null:flowOutputSnapshot.deepCopy(); }
    public String contentType() { return role==Role.EXPECTED ? "application/json" : io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role.valueOf(role.name()).contentType(); }
    public String bizType() { return role==Role.EXPECTED ? "FILE_PARSE_DEBUG_GOLDEN" : "FILE_PARSE_DEBUG_RUN"; }
    public String bizId() { return (role==Role.EXPECTED ? caseId : runId).toString(); }
    public String bizRole() { return role==Role.EXPECTED ? "REVISION_"+revisionId : "CASE_"+runCaseId+"_"+role; }
}
