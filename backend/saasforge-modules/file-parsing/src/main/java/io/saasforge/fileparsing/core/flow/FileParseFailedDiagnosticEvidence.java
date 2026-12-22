package io.saasforge.fileparsing.core.flow;

import java.time.Instant;

/** Immutable association accepted under the actual failed unit fence; never a replay or adoption proof. */
public record FileParseFailedDiagnosticEvidence(Long id, Long tenantId, Long sourceAppId, Long requestId, Long unitId,
        String rootUnitCode, long generation, int attempt, String planDigest, Long stageReceiptId, Long rawStageReceiptId,
        Long sourceArtifactId, Long rawArtifactId, Long evidenceArtifactId, String sourceDigest, String rawDigest,
        String evidenceDigest, Instant failedAt, String errorCode, boolean retryable, String failureKind,
        String executionReference) { }
