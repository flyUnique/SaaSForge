package io.saasforge.fileparsing.adapter.managedfunction;

import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ManagedFunctionFileParseExecutionPolicyTest {

    private final ManagedFunctionFileParseExecutionPolicy policy = new ManagedFunctionFileParseExecutionPolicy();

    @Test
    void preprocessPdfAlwaysRoutesToManagedFunctionWithFixedFunctionCode() {
        var plan = policy.resolve(new FileParseProcessorContext(
                7L,
                42L,
                8001L,
                FileParseStageCode.PREPROCESS,
                Map.of(
                        "inputContentType", "application/pdf",
                        "inputLocallyProcessable", true,
                        "functionCode", "attacker.override"
                )
        ));

        assertThat(plan.target()).isEqualTo(FileParseExecutionTarget.MANAGED_FUNCTION);
        assertThat(plan.safeParameters()).containsEntry("functionCode", "file-parse.document-preprocess-v1");
        assertThat(plan.safeParameters()).doesNotContainEntry("functionCode", "attacker.override");
    }

    @Test
    void preprocessLocalImageUsesInProcessWhenInputIsLocallyProcessable() {
        var plan = policy.resolve(new FileParseProcessorContext(
                7L,
                42L,
                8001L,
                FileParseStageCode.PREPROCESS,
                Map.of(
                        "inputContentType", "image/png",
                        "inputLocallyProcessable", true
                )
        ));

        assertThat(plan.target()).isEqualTo(FileParseExecutionTarget.IN_PROCESS);
        assertThat(plan.safeParameters()).containsEntry("functionCode", "file-parse.document-preprocess-v1");
    }

    @Test
    void extractStageRoutesToManagedFunctionWithFixedFunctionCodeWhenRequested() {
        var plan = policy.resolve(new FileParseProcessorContext(
                7L,
                42L,
                8001L,
                FileParseStageCode.EXTRACT,
                Map.of("inputContentType", "image/png")
        ));

        assertThat(plan.target()).isEqualTo(FileParseExecutionTarget.MANAGED_FUNCTION);
        assertThat(plan.safeParameters()).containsEntry("functionCode", "file-parse.document-extract-v1");
    }

    @Test
    void inputPolicyLimitsBecomeManagedFunctionResourceDefaults() {
        var plan = policy.resolve(new FileParseProcessorContext(
                7L,
                42L,
                8001L,
                FileParseStageCode.EXTRACT,
                Map.of(
                        "inputContentType", "image/png",
                        "maxPages", 4,
                        "maxBytes", 2_097_152L
                ),
                Map.of()
        ));

        assertThat(plan.target()).isEqualTo(FileParseExecutionTarget.MANAGED_FUNCTION);
        assertThat(plan.safeParameters()).containsEntry("maximumPages", 4);
        assertThat(plan.safeParameters()).containsEntry("maximumBytes", 2_097_152L);
    }

    @Test
    void asyncInvocationModeIsConfigurableWithoutAllowingFunctionOverride() {
        var plan = policy.resolve(new FileParseProcessorContext(
                7L,
                42L,
                8001L,
                FileParseStageCode.EXTRACT,
                Map.of("inputContentType", "image/png"),
                Map.of(
                        "invocationMode", "ASYNC",
                        "functionCode", "attacker.override",
                        "maximumPages", 8,
                        "maximumArtifacts", 9,
                        "maximumBytes", 2_097_152L,
                        "timeoutSeconds", 120,
                        "maxImageWidth", 640
                )
        ));

        assertThat(plan.target()).isEqualTo(FileParseExecutionTarget.MANAGED_FUNCTION);
        assertThat(plan.safeParameters()).containsEntry("functionCode", "file-parse.document-extract-v1");
        assertThat(plan.safeParameters()).containsEntry("invocationMode", "ASYNC");
        assertThat(plan.safeParameters()).containsEntry("maximumPages", 8);
        assertThat(plan.safeParameters()).containsEntry("maximumArtifacts", 9);
        assertThat(plan.safeParameters()).containsEntry("maximumBytes", 2_097_152L);
        assertThat(plan.safeParameters()).containsEntry("timeoutSeconds", 120L);
        assertThat(plan.safeParameters()).containsEntry("maxImageWidth", 640);
        assertThat(plan.safeParameters()).doesNotContainEntry("functionCode", "attacker.override");
    }
}
