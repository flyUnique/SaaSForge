package io.saasforge.workflow.core;

import io.saasforge.workflow.core.WorkflowFlowMode;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.instance.WorkflowInstanceEntityConverter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowInstanceBindingTest {
    private static final String HASH = "sha256:" + "a".repeat(64);
    private static final Instant START = Instant.parse("2026-08-30T01:00:00Z");
    private final WorkflowInstanceEntityConverter converter = new WorkflowInstanceEntityConverter();


    @ParameterizedTest
    @MethodSource("bindings")
    void exactBindingSurvivesPersistenceAndEveryDomainStateChange(Long id, String hash) {
        WorkflowInstance instance = bound(id, hash);
        assertThat(roundTrip(instance)).usingRecursiveComparison().isEqualTo(instance);
        instance.touch(START.plusSeconds(1));
        instance.touch(null);
        assertThat(instance.versionNo()).isEqualTo(9);
        assertThat(instance.updatedAt()).isEqualTo(START.plusSeconds(1));
        instance.cancel(START.plusSeconds(2));
        assertThat(roundTrip(instance)).usingRecursiveComparison().isEqualTo(instance);
        assertThat(instance.status()).isEqualTo(WorkflowInstanceStatus.CANCELLED);
        assertThat(instance.templateId()).isEqualTo(id);
        assertThat(instance.expectedContentHash()).isEqualTo(hash);
        WorkflowInstance cancelled = bound(id, hash);
        cancelled.cancel(START.plusSeconds(3));
        assertThat(roundTrip(cancelled)).usingRecursiveComparison().isEqualTo(cancelled);
        assertThat(cancelled.templateId()).isEqualTo(id);
        assertThat(cancelled.expectedContentHash()).isEqualTo(hash);
        assertThat(cancelled.cancelledAt()).isEqualTo(START.plusSeconds(3));
    }

    @ParameterizedTest
    @MethodSource("invalidBindings")
    void refusesInvalidOrPartialBindingWithoutNormalization(Long id, String hash) {
        assertThatThrownBy(() -> bound(id, hash)).isInstanceOf(IllegalArgumentException.class);
    }

    static Stream<Arguments> bindings() {
        return Stream.of(Arguments.of(31L, HASH));
    }

    static Stream<Arguments> invalidBindings() {
        return Stream.of(Arguments.of(null, null), Arguments.of(31L, null), Arguments.of(0L, null), Arguments.of(-1L, HASH), Arguments.of(null, HASH),
                Arguments.of(31L, ""), Arguments.of(31L, "a".repeat(64)),
                Arguments.of(31L, "sha256:" + "A".repeat(64)), Arguments.of(31L, "sha256:" + "a".repeat(63)),
                Arguments.of(31L, HASH + " "), Arguments.of(31L, " " + HASH), Arguments.of(31L, HASH + "\n"));
    }

    private WorkflowInstance roundTrip(WorkflowInstance instance) {
        return converter.toDomain(converter.toInstanceEntity(instance));
    }

    private static WorkflowInstance bound(Long templateId, String hash) {
        return new WorkflowInstance(21L, 11L, 81L, "flow", WorkflowFlowMode.GRAPH, 3, WorkflowInstanceStatus.ACTIVE, START, null, null, START, START, 7, templateId, hash);
    }
}
