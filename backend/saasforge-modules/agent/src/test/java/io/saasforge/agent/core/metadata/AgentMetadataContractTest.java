package io.saasforge.agent.core.metadata;


import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.definition.AgentExecutionMode;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.definition.AgentReleaseContentHasher;
import io.saasforge.agent.core.definition.AgentReleaseSkillBinding;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.policy.AgentPolicyContent;
import io.saasforge.agent.core.policy.AgentPolicy;
import io.saasforge.agent.core.policy.AgentPolicyScope;
import io.saasforge.agent.core.policy.AgentPolicyStatus;
import io.saasforge.agent.core.policy.AgentPolicyTarget;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentMetadataContractTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    @Test
    void metadataScopeRequiresExplicitAppAndKeepsTenantScopeDistinct() {
        MetadataOwner appShared = MetadataOwner.app(101L);
        MetadataOwner tenantScoped = MetadataOwner.tenant(101L, 202L);

        assertThat(appShared.appId()).isEqualTo(101L);
        assertThat(appShared.tenantId()).isNull();
        assertThat((appShared.scope() == io.saasforge.metadata.MetadataScope.APP)).isTrue();
        assertThat(tenantScoped.tenantId()).isEqualTo(202L);
        assertThat((tenantScoped.scope() == io.saasforge.metadata.MetadataScope.TENANT)).isTrue();
        assertThat(tenantScoped).isNotEqualTo(appShared);

        assertThatThrownBy(() -> MetadataOwner.app(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("appId");
        assertThatThrownBy(() -> MetadataOwner.tenant(101L, 0L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tenantId");
    }

    @Test
    void capabilityRefRequiresStableCodeAndPositiveVersion() {
        AgentCapabilityRef ref = AgentCapabilityRef.of("file.parse", 3);

        assertThat(ref.capabilityCode()).isEqualTo("file.parse");
        assertThat(ref.capabilityVersion()).isEqualTo(3);

        assertThatThrownBy(() -> AgentCapabilityRef.of(" ", 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("capabilityCode");
        assertThatThrownBy(() -> AgentCapabilityRef.of("file.parse", 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("capabilityVersion");
    }

    @Test
    void releaseContentHashPinsCapabilityBindings() {
        AgentReleaseContent content = validContent();
        AgentReleaseCapabilityBinding first = new AgentReleaseCapabilityBinding(
                1001L, AgentCapabilityRef.of("knowledge.read", 1),
                AgentCapabilityRiskLevel.READ_ONLY, AgentApprovalMode.NONE
        );
        AgentReleaseCapabilityBinding second = new AgentReleaseCapabilityBinding(
                1002L, AgentCapabilityRef.of("knowledge.read", 2),
                AgentCapabilityRiskLevel.READ_ONLY, AgentApprovalMode.NONE
        );

        assertThat(AgentReleaseContentHasher.sha256Hex(content, List.of(first), List.of()))
                .isNotEqualTo(AgentReleaseContentHasher.sha256Hex(content, List.of(second), List.of()));
    }

    @Test
    void capabilityIdempotencyVocabularyMatchesPersistenceContract() {
        assertThat(AgentCapabilityIdempotencyMode.values())
                .containsExactly(
                        AgentCapabilityIdempotencyMode.IDEMPOTENT,
                        AgentCapabilityIdempotencyMode.IDEMPOTENCY_KEY_REQUIRED,
                        AgentCapabilityIdempotencyMode.NON_IDEMPOTENT
                );
    }

    @Test
    void capabilityVersionCarriesCompleteImmutableToolExecutionContract() {
        JsonNode inputSchema = OBJECT_MAPPER.createObjectNode().put("type", "object");
        JsonNode outputSchema = OBJECT_MAPPER.createObjectNode().put("type", "object");
        JsonNode retryPolicy = OBJECT_MAPPER.createObjectNode().put("maxAttempts", 1);
        JsonNode costModel = OBJECT_MAPPER.createObjectNode().put("unit", "TOOL_CALL");
        AgentCapabilityVersion version = new AgentCapabilityVersion(
                701L,
                MetadataOwner.tenant(101L, 202L),
                601L,
                AgentCapabilityRef.of("file.parse", 2),
                AgentCapabilityKind.TOOL,
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                AgentCapabilityVersionStatus.ACTIVE,
                inputSchema,
                outputSchema,
                AgentDataClassification.CONFIDENTIAL,
                Set.of("file:read"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                Set.of("admin-web"),
                AgentCapabilityRiskLevel.REVERSIBLE_WRITE,
                AgentApprovalMode.SINGLE,
                AgentCapabilityIdempotencyMode.IDEMPOTENCY_KEY_REQUIRED,
                retryPolicy,
                costModel,
                5_000L,
                8_192L,
                16_384L,
                null,
                "a".repeat(64),
                9_001L,
                Instant.parse("2026-08-26T08:00:00Z"),
                null,
                null,
                Instant.parse("2026-08-26T08:00:00Z"),
                Instant.parse("2026-08-26T08:00:00Z"),
                0L
        );

        assertThat(version.inputSchema()).isEqualTo(inputSchema);
        assertThat(version.outputSchema()).isEqualTo(outputSchema);
        assertThat(version.dataClassification()).isEqualTo(AgentDataClassification.CONFIDENTIAL);
        assertThat(version.requiredPermissions()).containsExactly("file:read");
        assertThat(version.audiences()).containsExactly("admin-web");
        assertThat(version.contentHash()).isEqualTo("a".repeat(64));
        assertThatThrownBy(() -> version.requiredPermissions().add("file:write"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void capabilityVersionRejectsInvalidJsonSchemaAndDigestContract() {
        assertThatThrownBy(() -> new AgentCapabilityVersion(
                701L,
                MetadataOwner.app(101L),
                601L,
                AgentCapabilityRef.of("file.parse", 2),
                AgentCapabilityKind.TOOL,
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                AgentCapabilityVersionStatus.ACTIVE,
                OBJECT_MAPPER.createArrayNode(),
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                AgentDataClassification.INTERNAL,
                Set.of("file:read"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                Set.of("admin-web"),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE,
                AgentCapabilityIdempotencyMode.IDEMPOTENT,
                OBJECT_MAPPER.createObjectNode(),
                OBJECT_MAPPER.createObjectNode(),
                1_000L,
                1_024L,
                1_024L,
                null,
                "not-hex",
                9_001L,
                Instant.parse("2026-08-26T08:00:00Z"),
                null,
                null,
                Instant.parse("2026-08-26T08:00:00Z"),
                Instant.parse("2026-08-26T08:00:00Z"),
                0L
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("inputSchema");
    }

    @Test
    void policyContentUsesClosedGovernanceFieldsOnly() {
        AgentPolicyContent content = new AgentPolicyContent(
                false,
                6,
                12,
                2,
                Duration.ofMinutes(5).toMillis(),
                64_000L,
                8_000L,
                512_000L,
                AgentCapabilityRiskLevel.REVERSIBLE_WRITE,
                AgentApprovalMode.SINGLE
        );

        assertThat(content.executionEnabled()).isFalse();
        assertThat(content.maxModelTurns()).isEqualTo(6);
        assertThat(content.minimumRiskLevel()).isEqualTo(AgentCapabilityRiskLevel.REVERSIBLE_WRITE);

        assertThatThrownBy(() -> new AgentPolicyContent(
                true,
                0,
                12,
                2,
                Duration.ofMinutes(5).toMillis(),
                64_000L,
                8_000L,
                512_000L,
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxModelTurns");
    }

    @Test
    void policyCarriesVersionAndContentHashForImmutableGovernanceRows() {
        AgentPolicy policy = new AgentPolicy(
                801L,
                MetadataOwner.app(101L),
                AgentPolicyTarget.forApp(),
                "runtime-limit",
                3,
                validPolicyContent(),
                "b".repeat(64),
                AgentPolicyStatus.ACTIVE,
                9_001L,
                Instant.parse("2026-08-26T08:00:00Z"),
                9_001L,
                Instant.parse("2026-08-26T08:00:00Z"),
                null,
                null,
                0L
        );

        assertThat(AgentPolicyStatus.values()).containsExactly(AgentPolicyStatus.ACTIVE, AgentPolicyStatus.RETIRED);
        var retired = policy.retire(9_002L, policy.createdAt().plusSeconds(4));
        assertThat(retired.status()).isEqualTo(AgentPolicyStatus.RETIRED);
        assertThat(retired.activatedBy()).isEqualTo(9_001L);
        assertThat(retired.retiredBy()).isEqualTo(9_002L);
        assertThat(retired.versionNo()).isOne();
        assertThatThrownBy(() -> retired.retire(9_003L, retired.retiredAt())).isInstanceOf(IllegalStateException.class);
        assertThat(policy.policyVersion()).isEqualTo(3);
        assertThat(policy.contentHash()).isEqualTo("b".repeat(64));

        assertThatThrownBy(() -> new AgentPolicy(
                801L,
                MetadataOwner.app(101L),
                AgentPolicyTarget.forApp(),
                "runtime-limit",
                0,
                validPolicyContent(),
                "not-hex",
                AgentPolicyStatus.ACTIVE,
                9_001L,
                Instant.parse("2026-08-26T08:00:00Z"),
                9_001L,
                Instant.parse("2026-08-26T08:00:00Z"),
                null,
                null,
                0L
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("policyVersion");
    }

    @Test
    void runtimeScopeRequiresTenantAndSourceAppInExactOrder() {
        AgentRuntimeScope scope = new AgentRuntimeScope(202L, 101L);

        assertThat(scope.tenantId()).isEqualTo(202L);
        assertThat(scope.sourceAppId()).isEqualTo(101L);

        assertThatThrownBy(() -> new AgentRuntimeScope(null, 101L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tenantId");
        assertThatThrownBy(() -> new AgentRuntimeScope(202L, 0L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sourceAppId");
    }

    @Test
    void releaseContentAndCapabilityBindingsAreImmutableAfterCreation() {
        AgentRelease release = AgentRelease.stage(
                1_001L,
                MetadataOwner.app(101L),
                501L,
                4,
                validContent(),
                List.of(new AgentReleaseCapabilityBinding(
                        701L,
                        AgentCapabilityRef.of("file.parse", 2),
                        AgentCapabilityRiskLevel.READ_ONLY,
                        AgentApprovalMode.NONE
                )),
                List.of(new AgentReleaseSkillBinding(
                        801L,
                        new AgentSkillRef("document-basics", 1),
                        "b".repeat(64)
                )),
                "release-idem-1",
                "request-hash-1",
                9_001L,
                Instant.parse("2026-08-26T08:00:00Z")
        );

        assertThat(release.status()).isEqualTo(AgentReleaseStatus.STAGED);
        assertThat(release.capabilityBindings()).hasSize(1);
        assertThat(release.skillBindings()).containsExactly(new AgentReleaseSkillBinding(
                801L,
                new AgentSkillRef("document-basics", 1),
                "b".repeat(64)
        ));
        assertThatThrownBy(() -> release.capabilityBindings().add(new AgentReleaseCapabilityBinding(
                702L,
                AgentCapabilityRef.of("net.fetch", 1),
                AgentCapabilityRiskLevel.REVERSIBLE_WRITE,
                AgentApprovalMode.SINGLE
        )))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> release.skillBindings().add(new AgentReleaseSkillBinding(
                802L,
                new AgentSkillRef("workflow-guidance", 1),
                "c".repeat(64)
        )))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> release.content().audiences().add("ops"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void releaseLifecycleKeepsCreatorPublisherAndRetirerSeparate() {
        Instant createdAt = Instant.parse("2026-08-26T08:00:00Z");
        AgentRelease staged = AgentRelease.stage(
                1_001L,
                MetadataOwner.app(101L),
                501L,
                4,
                validContent(),
                List.of(),
                "release-idem-1",
                "request-hash-1",
                9_001L,
                createdAt
        );

        AgentRelease active = staged.activate(9_002L, createdAt.plusSeconds(10));
        AgentRelease retired = active.retire(9_003L, createdAt.plusSeconds(20));

        assertThat(active.createdBy()).isEqualTo(9_001L);
        assertThat(active.publishedBy()).isEqualTo(9_002L);
        assertThat(active.publishedAt()).isEqualTo(createdAt.plusSeconds(10));
        assertThat(retired.retiredBy()).isEqualTo(9_003L);
        assertThat(retired.retiredAt()).isEqualTo(createdAt.plusSeconds(20));
        assertThatThrownBy(() -> retired.activate(9_004L, createdAt.plusSeconds(30)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("STAGED");
    }

    @Test
    void stagedReleaseCanBeAbandonedBySystemWithoutInventingAnActorId() {
        Instant abandonedAt = Instant.parse("2026-09-17T08:00:00Z");
        AgentRelease staged = AgentRelease.stage(
                1_002L,
                MetadataOwner.tenant(101L, 201L),
                501L,
                5,
                validContent(),
                List.of(),
                "release-abandon",
                "a".repeat(64),
                9_001L,
                abandonedAt.minusSeconds(60)
        );

        AgentRelease abandoned = staged.abandon(
                PrincipalType.SYSTEM,
                null,
                abandonedAt,
                "agent-staged-release-cleanup:1002"
        );

        assertThat(abandoned.status()).isEqualTo(AgentReleaseStatus.ABANDONED);
        assertThat(abandoned.abandonedByType()).isEqualTo(PrincipalType.SYSTEM);
        assertThat(abandoned.abandonedById()).isNull();
        assertThat(abandoned.abandonmentReference()).isEqualTo("agent-staged-release-cleanup:1002");
        assertThatThrownBy(() -> abandoned.activate(9_002L, abandonedAt.plusSeconds(10)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("STAGED");
    }

    @Test
    void policyTargetRequiresReferenceOnlyForReleaseOrCapabilityScope() {
        assertThat(AgentPolicyTarget.forApp()).isEqualTo(new AgentPolicyTarget(AgentPolicyScope.APP, null));
        assertThat(AgentPolicyTarget.forTenant()).isEqualTo(new AgentPolicyTarget(AgentPolicyScope.TENANT, null));
        assertThat(AgentPolicyTarget.forAgentRelease(88L).scopeRefId()).isEqualTo(88L);
        assertThat(AgentPolicyTarget.forCapability(99L).scopeRefId()).isEqualTo(99L);

        assertThatThrownBy(() -> new AgentPolicyTarget(AgentPolicyScope.APP, 1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("scopeRefId");
        assertThatThrownBy(() -> new AgentPolicyTarget(AgentPolicyScope.AGENT_RELEASE, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("scopeRefId");
    }

    private static AgentReleaseContent validContent() {
        return new AgentReleaseContent(
                AgentExecutionMode.AGENT_LOOP,
                "gpt-5.6-agent",
                Set.of(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT),
                "You are a workflow assistant.",
                AgentDataClassification.INTERNAL,
                AgentDataClassification.INTERNAL,
                outputSchema(),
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
                AgentApprovalMode.NONE
        );
    }

    private static AgentPolicyContent validPolicyContent() {
        return new AgentPolicyContent(
                true,
                6,
                12,
                1,
                Duration.ofMinutes(5).toMillis(),
                64_000L,
                8_000L,
                512_000L,
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE
        );
    }

    private static JsonNode outputSchema() {
        return OBJECT_MAPPER.createObjectNode()
                .put("type", "object");
    }
}
