package io.saasforge.esign.port;

import io.saasforge.esign.domain.EsignProviderSmsNoticeStatus;
import io.saasforge.esign.domain.EsignSigner;

import java.util.List;
import java.util.Objects;

public record EsignProviderCreatedFlow(
        String providerFlowId,
        String providerFileId,
        EsignProviderSmsNoticeStatus providerSmsNoticeStatus,
        String providerSmsNoticeFailureReason,
        List<EsignSigner> signers
) {

    public EsignProviderCreatedFlow {
        requireText(providerFlowId, "providerFlowId must not be blank");
        requireText(providerFileId, "providerFileId must not be blank");
        signers = List.copyOf(Objects.requireNonNull(signers, "signers must not be null"));
    }

    public EsignProviderCreatedFlow(String providerFlowId, String providerFileId) {
        this(providerFlowId, providerFileId, null, null, List.of());
    }

    public EsignProviderCreatedFlow(
            String providerFlowId,
            String providerFileId,
            EsignProviderSmsNoticeStatus providerSmsNoticeStatus,
            String providerSmsNoticeFailureReason
    ) {
        this(providerFlowId, providerFileId, providerSmsNoticeStatus, providerSmsNoticeFailureReason, List.of());
    }

    public EsignProviderCreatedFlow withSigners(List<EsignSigner> signers) {
        return new EsignProviderCreatedFlow(
                providerFlowId,
                providerFileId,
                providerSmsNoticeStatus,
                providerSmsNoticeFailureReason,
                signers
        );
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
