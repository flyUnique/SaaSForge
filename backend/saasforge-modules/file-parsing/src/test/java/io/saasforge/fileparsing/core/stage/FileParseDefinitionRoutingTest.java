package io.saasforge.fileparsing.core.stage;

import io.saasforge.fileparsing.adapter.managedfunction.ManagedFunctionFileParseExecutionPolicy;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseDefinitionRoutingTest {
    @Test void definitionAndRoutingParametersFreezeNestedJsonBeforeValidationOrPublication() {
        var nested = new java.util.LinkedHashMap<String, Object>();
        var values = new java.util.ArrayList<Object>(); values.add("original"); nested.put("values", values);
        var parameters = Map.<String, Object>of("nested", nested);
        var stage = new FileParseProfileDefinition.StageDefinition(FileParseStageCode.NORMALIZE, "processor", "1", "policy", 10, false, parameters);
        var routing = new FileParseDefinitionRoutingContext(22L, FileParseStageCode.NORMALIZE,
                new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 1024, 1, 1000), parameters);
        values.add("mutated"); nested.put("extra", true);
        assertThat(stage.safeParameters()).isEqualTo(Map.of("nested", Map.of("values", java.util.List.of("original"))));
        assertThat(routing.safeParameters()).isEqualTo(stage.safeParameters());
        assertThatThrownBy(() -> ((Map<?, ?>) stage.safeParameters().get("nested")).clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> ((java.util.List<?>) ((Map<?, ?>) routing.safeParameters().get("nested")).get("values")).clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }
    @Test void dynamicPreprocessDeclaresEveryPossibleTargetWithoutAReservedTenantOrRequestId() {
        var policy = new ManagedFunctionFileParseExecutionPolicy();
        var context = new FileParseDefinitionRoutingContext(22L, FileParseStageCode.PREPROCESS,
                new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 1024, 1, 1000), Map.of());
        assertThat(policy.targetsForDefinition(context)).containsExactlyInAnyOrder(FileParseExecutionTarget.IN_PROCESS, FileParseExecutionTarget.MANAGED_FUNCTION);
        var pdf = new FileParseDefinitionRoutingContext(23L, FileParseStageCode.PREPROCESS,
                new FileParseProfileDefinition.InputPolicy(Set.of("application/pdf"), 1024, 1, 1000), Map.of());
        assertThat(policy.targetsForDefinition(pdf)).containsExactly(FileParseExecutionTarget.MANAGED_FUNCTION);
    }
    @Test void fixedDefinitionRoutingDoesNotInvokeRuntimeExecutionAndRejectsMissingAppOwnership() {
        var policy = new FixedTargetFileParseExecutionPolicy("local", FileParseExecutionTarget.IN_PROCESS);
        var input = new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 1024, 1, 1000);
        assertThat(policy.targetsForDefinition(new FileParseDefinitionRoutingContext(22L, FileParseStageCode.NORMALIZE, input, Map.of())))
                .containsExactly(FileParseExecutionTarget.IN_PROCESS);
        assertThatThrownBy(() -> new FileParseDefinitionRoutingContext(0L, FileParseStageCode.NORMALIZE, input, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void runtimeRoutingRejectsReservedScopeAndRequestIdentities() {
        assertThatThrownBy(() -> new FileParseProcessorContext(0L, 22L, 301L, FileParseStageCode.EXTRACT, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FileParseProcessorContext(7L, 0L, 301L, FileParseStageCode.EXTRACT, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FileParseProcessorContext(7L, 22L, 0L, FileParseStageCode.EXTRACT, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
