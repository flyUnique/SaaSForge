package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.port.approval.WorkflowApprovalCandidateSet;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowApprovalPolicyTest {
    private static final Instant NOW = Instant.parse("2026-09-08T00:00:00Z");

    @Test
    void allApproveCompletesImmediatelyOnRejection() {
        WorkflowApprovalTask task = task("ALL_APPROVE", 2, List.of("1", "2"));
        assertThat(WorkflowApprovalPolicy.completed(task, List.of(vote(1L, "1", "rejected")))).isTrue();
    }

    @Test
    void quorumCountsApprovalVotesRatherThanAllDecisions() {
        WorkflowApprovalTask task = task("APPROVE_QUORUM", 2, List.of("1", "2", "3"));
        assertThat(WorkflowApprovalPolicy.completed(task, List.of(
                vote(1L, "1", "rejected"), vote(2L, "2", "approved")))).isFalse();
        assertThat(WorkflowApprovalPolicy.completed(task, List.of(
                vote(1L, "1", "rejected"), vote(2L, "2", "approved"), vote(3L, "3", "approved")))).isTrue();
    }

    @Test
    void impossibleQuorumCompletesAsSoonAsEnoughCandidatesReject() {
        WorkflowApprovalTask task = task("APPROVE_QUORUM", 2, List.of("1", "2", "3"));
        assertThat(WorkflowApprovalPolicy.completed(task, List.of(
                vote(1L, "1", "rejected"), vote(2L, "2", "rejected")))).isTrue();
    }

    @Test
    void duplicateDecisionDoesNotCountTwice() {
        WorkflowApprovalTask task = task("APPROVE_QUORUM", 2, List.of("1", "2", "3"));
        assertThat(WorkflowApprovalPolicy.completed(task, List.of(
                vote(1L, "1", "approved"), vote(2L, "1", "approved")))).isFalse();
    }

    @Test
    void acceptsExactLongStringCandidateIdsAndRejectsImplicitCandidates() {
        assertThat(WorkflowApprovalPolicy.resolve(Map.of("mode", "FIRST_DECISION"),
                Map.of("userIds", List.of("9223372036854775807")))).satisfies(settings ->
                assertThat(settings.candidateKeys()).containsExactly("SYS_USER:9223372036854775807"));
        assertThatThrownBy(() -> WorkflowApprovalPolicy.resolve(Map.of("mode", "FIRST_DECISION"), Map.of()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("candidate");
        assertThat(new WorkflowApprovalCandidateSet(List.of()).allowsAny(List.of("SYS_USER:1"))).isFalse();
    }

    @Test
    void rejectsNonCanonicalAndOutOfRangeCandidateIds() {
        for (Object invalid : List.of("0", "-1", "9223372036854775808", "01", 1L)) {
            assertThatThrownBy(() -> WorkflowApprovalPolicy.resolve(Map.of("mode", "FIRST_DECISION"),
                    Map.of("userIds", List.of(invalid)))).isInstanceOf(IllegalStateException.class);
        }
        assertThatThrownBy(() -> WorkflowApprovalPolicy.resolve(Map.of("mode", "ANY"), Map.of("userIds", List.of("1"))))
                .isInstanceOf(IllegalStateException.class);
    }

    private WorkflowApprovalTask task(String mode, int threshold, List<String> candidates) {
        Map<String, Object> policy = mode.equals("APPROVE_QUORUM")
                ? Map.of("mode", mode, "requiredApprovals", threshold) : Map.of("mode", mode);
        Map<String, Object> assignee = Map.of("userIds", candidates);
        WorkflowApprovalPolicy.Settings settings = WorkflowApprovalPolicy.resolve(policy, assignee);
        return new WorkflowApprovalTask(10L, 2L, 3L, 4L, 5L, WorkflowApprovalTaskStatus.ACTIVE,
                settings.mode(), settings.requiredApprovals(), settings.candidateKeys(), policy, assignee,
                Map.of("ports", List.of("approved", "rejected")), NOW.plusSeconds(3600), NOW, null, NOW, 0);
    }

    private WorkflowApprovalDecision vote(Long id, String userId, String port) {
        return new WorkflowApprovalDecision(id, 2L, 3L, 10L, 4L, 5L, "SYS_USER", userId,
                port, Map.of(), List.of(port), NOW.plusSeconds(id), NOW.plusSeconds(id));
    }
}
