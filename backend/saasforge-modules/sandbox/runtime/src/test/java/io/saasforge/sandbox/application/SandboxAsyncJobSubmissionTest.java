package io.saasforge.sandbox.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SandboxAsyncJobSubmissionTest {
    @ParameterizedTest
    @MethodSource("invalidIds")
    void rejectsNoncanonicalOperationIdWithoutTruncation(Object value) {
        assertThatThrownBy(() -> SandboxAsyncJobSubmission.parseOnlyOperationId(Map.of("operationId", value)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsProducerPayloadAndPreservesExplicitReconciliation() {
        assertThat(SandboxAsyncJobSubmission.parseOnlyOperationId(SandboxAsyncJobSubmission.payloadFor(Long.MAX_VALUE)))
                .isEqualTo(Long.MAX_VALUE);
        var payload = SandboxAsyncJobSubmission.reconciliationPayloadFor(7L);
        assertThat(payload).containsEntry("reconcile", true);
        assertThat(SandboxAsyncJobSubmission.parseOnlyOperationId(payload)).isEqualTo(7L);
        assertThatThrownBy(() -> SandboxAsyncJobSubmission.parseOnlyOperationId(Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SandboxAsyncJobSubmission.parseOnlyOperationId(Map.of("operationId", "7", "reconcile", "true")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static java.util.stream.Stream<Object> invalidIds() {
        return java.util.stream.Stream.of(1, 1L, 1.9d, new java.math.BigDecimal("1.9"),
                new java.math.BigInteger("18446744073709551617"), "01", "+1", " 1", "1 ", "0", "-1",
                "9223372036854775808", true, "");
    }
}
