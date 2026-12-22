package io.saasforge.esign.application;

import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.domain.EsignFlowStatus;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignSignField;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSigner;

import java.time.Instant;
import java.util.List;

public record EsignFlowView(
        Long flowId,
        String flowNo,
        EsignProvider provider,
        String bizType,
        String bizId,
        String sourceFileCode,
        String signedFileCode,
        EsignFlowStatus status,
        EsignSignMode signMode,
        List<EsignSigner> signerRecords,
        List<EsignSignField> signFieldRecords,
        Instant expiresAt,
        Instant completedAt,
        Instant rejectedAt,
        Instant cancelledAt,
        Instant archivedAt,
        String lastError
) {
    static EsignFlowView from(EsignFlow flow, List<EsignSigner> signers, List<EsignSignField> signFields) {
        return new EsignFlowView(
                flow.id(), flow.flowNo(), flow.provider(), flow.bizType(), flow.bizId(), flow.sourceFileCode(),
                flow.signedFileCode(), flow.status(), flow.signMode(), List.copyOf(signers), List.copyOf(signFields),
                flow.expiresAt(), flow.completedAt(), flow.rejectedAt(), flow.cancelledAt(),
                flow.archivedAt(), flow.lastError()
        );
    }

}
