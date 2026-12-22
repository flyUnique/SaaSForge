package io.saasforge.esign.port;

import io.saasforge.esign.domain.EsignSignField;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSigner;

import java.util.List;
import java.util.Objects;

public record EsignProviderPrepareFlowCommand(
        Long tenantId,
        String flowNo,
        String sourceFileCode,
        String filename,
        String contentType,
        byte[] content,
        EsignSignMode signMode,
        boolean providerSmsNoticeEnabled,
        List<EsignSigner> signers,
        List<EsignSignField> signFields
) {

    public EsignProviderPrepareFlowCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        requireText(flowNo, "flowNo must not be blank");
        requireText(sourceFileCode, "sourceFileCode must not be blank");
        requireText(filename, "filename must not be blank");
        requireText(contentType, "contentType must not be blank");
        content = Objects.requireNonNull(content, "content must not be null").clone();
        if (content.length == 0) {
            throw new IllegalArgumentException("content must not be empty");
        }
        signMode = Objects.requireNonNull(signMode, "signMode must not be null");
        signers = List.copyOf(Objects.requireNonNull(signers, "signers must not be null"));
        signFields = List.copyOf(Objects.requireNonNull(signFields, "signFields must not be null"));
    }

    public EsignProviderPrepareFlowCommand(
            Long tenantId,
            String flowNo,
            String sourceFileCode,
            String filename,
            String contentType,
            byte[] content,
            EsignSignMode signMode,
            List<EsignSigner> signers,
            List<EsignSignField> signFields
    ) {
        this(tenantId, flowNo, sourceFileCode, filename, contentType, content, signMode, true, signers, signFields);
    }

    @Override
    public byte[] content() {
        return content.clone();
    }

    @Override
    public String toString() {
        return "EsignProviderPrepareFlowCommand[tenantId=" + tenantId
                + ", flowNo=" + flowNo
                + ", sourceFileCode=" + sourceFileCode
                + ", filename=" + filename
                + ", contentType=" + contentType
                + ", content=<redacted>, signMode=" + signMode
                + ", providerSmsNoticeEnabled=" + providerSmsNoticeEnabled
                + ", signers=" + signers + ", signFields=" + signFields + "]";
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
