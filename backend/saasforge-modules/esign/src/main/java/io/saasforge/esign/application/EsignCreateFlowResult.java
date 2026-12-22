package io.saasforge.esign.application;

import io.saasforge.esign.domain.EsignFlowStatus;

public record EsignCreateFlowResult(Long flowId, String flowNo, EsignFlowStatus status, Long jobId) {
}
