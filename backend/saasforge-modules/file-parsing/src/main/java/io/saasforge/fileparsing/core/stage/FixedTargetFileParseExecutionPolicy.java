package io.saasforge.fileparsing.core.stage;

import io.saasforge.fileparsing.port.FileParseExecutionPolicy;

import java.util.Map;
import java.util.Objects;

public final class FixedTargetFileParseExecutionPolicy implements FileParseExecutionPolicy {

    private final String policyCode;
    private final FileParseExecutionTarget target;

    public FixedTargetFileParseExecutionPolicy(String policyCode, FileParseExecutionTarget target) {
        if (policyCode == null || policyCode.isBlank() || !policyCode.equals(policyCode.trim())) {
            throw new IllegalArgumentException("policyCode must not be blank");
        }
        this.policyCode = policyCode;
        this.target = Objects.requireNonNull(target, "target must not be null");
    }

    @Override
    public String policyCode() {
        return policyCode;
    }

    @Override public java.util.Set<FileParseExecutionTarget> targetsForDefinition(FileParseDefinitionRoutingContext definition) {
        Objects.requireNonNull(definition);
        return java.util.Set.of(target);
    }

    @Override
    public FileParseExecutionPlan resolve(FileParseProcessorContext context) {
        Objects.requireNonNull(context, "context must not be null");
        return new FileParseExecutionPlan(policyCode, target, context.safeParameters());
    }
}
