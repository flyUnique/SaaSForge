package io.saasforge.esign.adapter.provider.esignbao;

public record EsignbaoCreateFlowResult(String providerFlowId) {
    public EsignbaoCreateFlowResult {
        requireText(providerFlowId, "providerFlowId must not be blank");
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
