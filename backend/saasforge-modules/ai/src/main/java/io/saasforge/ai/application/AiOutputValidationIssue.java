package io.saasforge.ai.application;

/** Schema-owned location only: instance paths and messages can contain sensitive model output. */
public record AiOutputValidationIssue(String schemaPath, String keyword) {
}
