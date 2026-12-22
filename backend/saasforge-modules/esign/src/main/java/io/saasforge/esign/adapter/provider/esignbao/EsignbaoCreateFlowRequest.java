package io.saasforge.esign.adapter.provider.esignbao;

import io.saasforge.esign.domain.EsignSignField;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSigner;

import java.util.List;
import java.util.Objects;

public record EsignbaoCreateFlowRequest(
        String flowName,
        String providerFileId,
        EsignSignMode signMode,
        boolean smsNoticeEnabled,
        List<EsignSigner> signers,
        List<EsignSignField> signFields
) {
    public EsignbaoCreateFlowRequest {
        requireText(flowName, "flowName must not be blank");
        requireText(providerFileId, "providerFileId must not be blank");
        signMode = Objects.requireNonNull(signMode, "signMode must not be null");
        signers = List.copyOf(Objects.requireNonNull(signers, "signers must not be null"));
        signFields = List.copyOf(Objects.requireNonNull(signFields, "signFields must not be null"));
    }

    public EsignbaoCreateFlowRequest(
            String flowName,
            String providerFileId,
            EsignSignMode signMode,
            List<EsignSigner> signers,
            List<EsignSignField> signFields
    ) {
        this(flowName, providerFileId, signMode, false, signers, signFields);
    }

    @Override
    public String toString() {
        return "EsignbaoCreateFlowRequest[flowName=" + flowName + ", providerFileId=<redacted>"
                + ", signMode=" + signMode + ", smsNoticeEnabled=" + smsNoticeEnabled
                + ", signers=<redacted>, signFields=<redacted>]";
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
