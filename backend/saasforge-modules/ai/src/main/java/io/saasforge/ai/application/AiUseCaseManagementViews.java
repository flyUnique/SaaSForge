package io.saasforge.ai.application;

import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiInputModality;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.core.AiUseCase;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

public final class AiUseCaseManagementViews {

    private AiUseCaseManagementViews() {
    }

    public enum Scope {
        APP_SHARED,
        TENANT_OVERRIDE
    }

    public record UseCaseSummary(
            String useCaseCode,
            AiExecutionMode executionMode,
            String modelProfileCode,
            int activeTemplateVersion,
            boolean enabled,
            Scope scope,
            boolean hasTenantOverride
    ) {

        public UseCaseSummary {
            useCaseCode = requireText(useCaseCode, "useCaseCode");
            Objects.requireNonNull(executionMode, "executionMode must not be null");
            modelProfileCode = requireText(modelProfileCode, "modelProfileCode");
            if (activeTemplateVersion < 1) {
                throw new IllegalArgumentException("activeTemplateVersion must be at least 1");
            }
            Objects.requireNonNull(scope, "scope must not be null");
        }
    }

    public record UseCaseDetail(
            String useCaseCode,
            UseCaseSnapshot sharedUseCase,
            UseCaseSnapshot tenantUseCase,
            List<TemplateSnapshot> sharedTemplates,
            List<TemplateSnapshot> tenantTemplates
    ) {

        public UseCaseDetail {
            useCaseCode = requireText(useCaseCode, "useCaseCode");
            sharedTemplates = sharedTemplates == null ? List.of() : List.copyOf(sharedTemplates);
            tenantTemplates = tenantTemplates == null ? List.of() : List.copyOf(tenantTemplates);
        }
    }

    public record UseCaseSnapshot(
            String useCaseCode,
            AiExecutionMode executionMode,
            boolean allowRawInput,
            String requiredSensitivePermission,
            String modelProfileCode,
            int activeTemplateVersion,
            boolean enabled,
            Long versionNo,
            Instant createdAt,
            Instant updatedAt
    ) {

        public static UseCaseSnapshot from(AiUseCase useCase) {
            Objects.requireNonNull(useCase, "useCase must not be null");
            return new UseCaseSnapshot(useCase.useCaseCode(),
                useCase.executionMode(),
                useCase.allowRawInput(),
                useCase.requiredSensitivePermission(),
                useCase.modelProfileCode(),
                useCase.activeTemplateVersion(),
                useCase.enabled(),
                useCase.versionNo(),
                useCase.createdAt(),
                useCase.updatedAt());
        }
    }

    public record TemplateSnapshot(
            int templateVersion,
            String systemPromptTemplate,
            String userPromptTemplate,
            String variableSchemaJson,
            String outputJsonSchema,
            BigDecimal temperature,
            int maxOutputTokens,
            AiPromptTemplate.Status status,
            Long versionNo,
            Instant createdAt,
            Instant updatedAt
    ) {

        public static TemplateSnapshot from(AiPromptTemplate template) {
            Objects.requireNonNull(template, "template must not be null");
            return new TemplateSnapshot(
                    template.templateVersion(),
                    template.systemPromptTemplate(),
                    template.userPromptTemplate(),
                    template.variableSchemaJson(),
                    template.outputJsonSchema(),
                    template.temperature(),
                    template.maxOutputTokens(),
                    template.status(),
                    template.versionNo(),
                    template.createdAt(),
                    template.updatedAt()
            );
        }
    }

    public record ModelProfileSnapshot(
            String code,
            String providerCode,
            String modelName,
            List<AiInputModality> inputModalities,
            int maxInputTokens,
            int maxOutputTokens
    ) {

        public ModelProfileSnapshot {
            code = requireText(code, "code");
            providerCode = requireText(providerCode, "providerCode");
            modelName = requireText(modelName, "modelName");
            inputModalities = List.copyOf(Objects.requireNonNull(inputModalities, "inputModalities must not be null"));
            if (!inputModalities.contains(AiInputModality.TEXT)) {
                throw new IllegalArgumentException("inputModalities must include TEXT");
            }
            if (maxInputTokens < 1) {
                throw new IllegalArgumentException("maxInputTokens must be at least 1");
            }
            if (maxOutputTokens < 1) {
                throw new IllegalArgumentException("maxOutputTokens must be at least 1");
            }
        }
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
