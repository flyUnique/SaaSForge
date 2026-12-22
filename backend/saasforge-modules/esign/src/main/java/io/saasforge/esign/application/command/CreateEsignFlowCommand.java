package io.saasforge.esign.application.command;

import io.saasforge.security.SecurityContext;
import io.saasforge.esign.domain.EsignSignMode;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record CreateEsignFlowCommand(SecurityContext context, String bizType, String bizId, String sourceFileCode,
                                     EsignSignMode signMode, List<EsignSignerCommand> signers,
                                     List<EsignSignFieldCommand> signFields, Instant expiresAt, String idempotencyKey,
                                     boolean providerSmsNoticeEnabled) {
    public CreateEsignFlowCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(signMode, "signMode must not be null");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        requireText(bizType, "bizType must not be blank"); requireText(bizId, "bizId must not be blank"); requireText(idempotencyKey, "idempotencyKey must not be blank");
        signers = List.copyOf(Objects.requireNonNull(signers, "signers must not be null"));
        signFields = List.copyOf(Objects.requireNonNull(signFields, "signFields must not be null"));
        if (signers.isEmpty()) throw new IllegalArgumentException("signers must not be empty");
        if (signFields.isEmpty()) throw new IllegalArgumentException("signFields must not be empty");
    }

    public CreateEsignFlowCommand(SecurityContext context, String bizType, String bizId, String sourceFileCode,
                                  EsignSignMode signMode, List<EsignSignerCommand> signers,
                                  List<EsignSignFieldCommand> signFields, Instant expiresAt, String idempotencyKey) {
        this(context, bizType, bizId, sourceFileCode, signMode, signers, signFields, expiresAt, idempotencyKey, true);
    }

    public CreateEsignFlowCommand withSourceFileCode(String sourceFileCode) {
        return new CreateEsignFlowCommand(context, bizType, bizId, sourceFileCode, signMode, signers, signFields,
                expiresAt, idempotencyKey, providerSmsNoticeEnabled);
    }
    private static void requireText(String value, String message) { if (value == null || value.isBlank()) throw new IllegalArgumentException(message); }
}
