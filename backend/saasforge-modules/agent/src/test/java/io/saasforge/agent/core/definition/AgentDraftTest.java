package io.saasforge.agent.core.definition;


import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentDraftTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Instant CREATED_AT = Instant.parse("2026-09-17T08:00:00Z");
    private static final String HASH_A = "a".repeat(64);
    private static final String HASH_B = "b".repeat(64);

    @Test
    void repeatedMutationWithSameDigestReturnsTheCommittedDraftButDifferentDigestConflicts() {
        AgentDraft draft = draftAtVersion(3L);

        AgentDraft updated = draft.update(content("updated"), "mutation-1", HASH_A, 9L, CREATED_AT.plusSeconds(1));

        assertThat(updated.versionNo()).isEqualTo(4L);
        assertThat(updated.replayOf("mutation-1", HASH_A)).isTrue();
        updated.requireReplayCompatible("mutation-1", HASH_A);
        assertThatThrownBy(() -> updated.requireReplayCompatible("mutation-1", HASH_B))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("AGENT_DRAFT_IDEMPOTENCY_CONFLICT");
    }

    @Test
    void editingMaterializedDraftClearsStaleCandidateMetadata() {
        AgentDraft materialized = draftAtVersion(3L)
                .markMaterialized(88L, 3L, HASH_A, CREATED_AT.plusSeconds(1));

        AgentDraft updated = materialized.update(
                content("changed"),
                "mutation-2",
                HASH_B,
                10L,
                CREATED_AT.plusSeconds(2)
        );

        assertThat(updated.materializedReleaseId()).isNull();
        assertThat(updated.materializedDraftVersionNo()).isNull();
        assertThat(updated.materializedContentHash()).isNull();
        assertThat(updated.createdBy()).isEqualTo(7L);
        assertThat(updated.updatedBy()).isEqualTo(10L);
    }

    @Test
    void draftAllowsIncompleteEditingButBoundsConversationAndModelOverrides() {
        AgentDraftContent incomplete = AgentDraftContent.empty();
        assertThat(incomplete.modelProfileCode()).isNull();
        assertThat(incomplete.systemInstruction()).isEmpty();

        assertThatThrownBy(() -> new AgentConversationExperience(
                null,
                "hello",
                List.of("1", "2", "3", "4", "5", "6", "7", "8", "9"),
                true
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("suggestedQuestions");

        Map<String, Object> tooManyOverrides = new LinkedHashMap<>();
        for (int index = 0; index < 17; index++) {
            tooManyOverrides.put("parameter" + index, index);
        }
        assertThatThrownBy(() -> AgentDraftContent.empty().withModelParameterOverrides(tooManyOverrides))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("modelParameterOverrides");
    }

    @Test
    void materializationMustDescribeTheCurrentDraftVersion() {
        AgentDraft draft = draftAtVersion(3L);

        assertThatThrownBy(() -> draft.markMaterialized(88L, 2L, HASH_A, CREATED_AT.plusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("current draft version");
    }

    private static AgentDraft draftAtVersion(long versionNo) {
        return AgentDraft.rehydrate(
                100L,
                MetadataOwner.tenant(1L, 2L),
                20L,
                30L,
                content("initial"),
                null,
                null,
                null,
                null,
                null,
                7L,
                7L,
                CREATED_AT,
                CREATED_AT,
                versionNo
        );
    }

    private static AgentDraftContent content(String instruction) {
        return new AgentDraftContent(
                "gpt-5.6-agent",
                Map.of("temperature", 0.2),
                instruction,
                AgentDataClassification.INTERNAL,
                AgentDataClassification.INTERNAL,
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                new AgentRetentionPolicy(
                        Duration.ofDays(7),
                        Duration.ofDays(3),
                        Duration.ofDays(3),
                        Duration.ofDays(1)
                ),
                new AgentTimingPolicy(Duration.ofMinutes(2)),
                Set.of("admin-web"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                6,
                12,
                1,
                Duration.ofMinutes(5).toMillis(),
                64_000L,
                8_000L,
                512_000L,
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE,
                new AgentConversationExperience(null, "Welcome", List.of("Help me"), true),
                List.of(),
                List.of()
        );
    }
}
