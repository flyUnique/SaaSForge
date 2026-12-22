package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseFailedDiagnosticEvidence;
import io.saasforge.fileparsing.core.flow.FileParseUnitFailure;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.common.json.LongValueContract;
import tools.jackson.databind.ObjectMapper;
import java.time.Instant;

/** Metadata-only validation inside the existing request/unit fence; all File I/O precedes this transaction. */
final class FileParseFailedDiagnosticPersistence {
    private FileParseFailedDiagnosticPersistence() { }
    static FileParseFailedDiagnosticEvidence capture(FileParseExecutionUnitMapper mapper, ObjectMapper json, Long id,
            FileParseUnitSnapshot lease, FileParseUnitFailure failure, Long evidenceId, Instant now) {
        var scope = lease.scope();
        var evidence = mapper.diagnosticArtifact(scope, evidenceId);
        if (evidence == null || !"EVIDENCE".equals(evidence.artifactRole) || !Boolean.TRUE.equals(evidence.restricted)
                || !"SYSTEM".equals(evidence.producedByType) || evidence.producedById != null || evidence.stageReceiptId == null
                || !mapper.diagnosticReceipt(scope, evidence.stageReceiptId,lease.generation())) throw invalid();
        var summary = json.readTree(evidence.safeSummary);
        String planDigest = CanonicalJson.sha256Hex(json.valueToTree(lease.plan()));
        if (!"layout-diagnostics-v2".equals(summary.path("schema").asText())
                || !lease.unitId().toString().equals(summary.path("_fileParseUnitId").asText())
                || !lease.plan().unitCode().equals(summary.path("executionUnitCode").asText())
                || !summary.path("_fileParseUnitAttempt").isIntegralNumber() || summary.path("_fileParseUnitAttempt").intValue() != lease.attempt()
                || !Long.toString(lease.generation()).equals(summary.path("_fileParseUnitGeneration").asText())
                || !planDigest.equals(summary.path("_fileParseUnitPlanDigest").asText())) throw invalid();
        if(!summary.path("sourceArtifactId").isString() || !summary.path("rawArtifactId").isString()
                || !summary.path("_fileParseUnitId").isString() || !summary.path("_fileParseUnitGeneration").isString()) throw invalid();
        Long sourceId = LongValueContract.positiveString(summary.path("sourceArtifactId").asText(), "sourceArtifactId");
        Long rawId = LongValueContract.positiveString(summary.path("rawArtifactId").asText(), "rawArtifactId");
        if (!lease.plan().artifactIds().contains(sourceId)) throw invalid();
        var source = mapper.diagnosticArtifact(scope, sourceId);
        var raw = mapper.diagnosticArtifact(scope, rawId);
        if (source == null || raw == null || !"OCR_RAW".equals(raw.artifactRole) || !Boolean.TRUE.equals(raw.restricted)
                || !"SYSTEM".equals(raw.producedByType) || raw.producedById != null
                || raw.stageReceiptId==null || !mapper.diagnosticRawReceipt(scope,raw.stageReceiptId,lease.generation())
                || !sourceId.toString().equals(json.readTree(raw.safeSummary).path("sourceArtifactId").asText())
                || !mapper.diagnosticRelation(scope, sourceId, rawId) || !mapper.diagnosticRelation(scope, rawId, evidenceId)) throw invalid();
        var parameters=json.valueToTree(lease.plan().parameters());
        if(parameters.path("delegate").isObject()) parameters=parameters.path("delegate").path("parameters");
        String call="ocr:"+io.saasforge.common.crypto.Sha256Digests.framed(sourceId.toString(),source.checksumSha256,
                parameters.path("ocrRecognitionType").asText("GENERAL_TEXT"),lease.plan().unitCode(),lease.plan().profileVersionId().toString(),CanonicalJson.sha256Hex(parameters));
        if(!call.equals(json.readTree(raw.safeSummary).path("callIdentity").asText())) throw invalid();
        if(failure.evidence()!=null && failure.evidence().evidence().stream().noneMatch(value -> value.artifactId().equals(evidenceId)
                && value.checksumSha256().equals(evidence.checksumSha256))) throw invalid();
        return new FileParseFailedDiagnosticEvidence(id, scope.tenantId(), scope.sourceAppId(), scope.requestId(), lease.unitId(),
                lease.plan().parentUnitCode() == null ? lease.plan().unitCode() : lease.plan().parentUnitCode(), lease.generation(), lease.attempt(),
                planDigest, evidence.stageReceiptId, raw.stageReceiptId, sourceId, rawId, evidenceId,
                source.checksumSha256, raw.checksumSha256, evidence.checksumSha256, now, failure.errorCode(), failure.retryable(),
                failure.evidence() == null ? "STANDARD" : "CONTENT", "file-parse-unit:" + lease.unitId() + ":" + lease.generation() + ":" + lease.attempt());
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("invalid failed diagnostic evidence association"); }
}
