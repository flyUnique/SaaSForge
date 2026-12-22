package io.saasforge.agent.adapter.persistence.mybatis.metadata;


import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapability;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityStatus;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.definition.AgentAlias;
import io.saasforge.agent.core.definition.AgentAliasStatus;
import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.agent.core.definition.AgentDefinitionStatus;
import io.saasforge.agent.core.definition.AgentExecutionMode;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.definition.AgentReleaseSkillBinding;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.policy.AgentPolicy;
import io.saasforge.agent.core.policy.AgentPolicyContent;
import io.saasforge.agent.core.policy.AgentPolicyStatus;
import io.saasforge.agent.core.policy.AgentPolicyTarget;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class AgentMetadataEntityConverterTest {

    private static final MetadataOwner TENANT_SCOPE = MetadataOwner.tenant(101L, 202L);
    private static final Instant NOW = Instant.parse("2026-08-26T08:00:00Z");
    private static final String HEX = "c".repeat(64);
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    @Test
    void everyMetadataEntityUsesAssignedLongIdsAndCarriesAppScopeColumns() throws Exception {
        List<Class<?>> entityTypes = List.of(
                AgentDefinitionEntity.class,
                AgentReleaseEntity.class,
                AgentReleaseCapabilityEntity.class,
                AgentReleaseSkillEntity.class,
                AgentAliasEntity.class,
                AgentCapabilityEntity.class,
                AgentCapabilityVersionEntity.class,
                AgentPolicyEntity.class
        );

        for (Class<?> entityType : entityTypes) {
            Field id = entityType.getDeclaredField("id");
            assertThat(id.getAnnotation(TableId.class).type())
                    .as("%s id must use MyBatis-Plus assigned ids", entityType.getSimpleName())
                    .isEqualTo(IdType.ASSIGN_ID);
            assertTableField(entityType, "appId", "app_id");
            assertTableField(entityType, "tenantId", "tenant_id");
        }
    }

    @Test
    void converterRoundTripsCompleteMetadataContractsWithoutLosingScopeActorsOrContentHashes() {
        AgentMetadataEntityConverter converter = new AgentMetadataEntityConverter();
        AgentDefinition definition = new AgentDefinition(
                1L,
                TENANT_SCOPE,
                "support",
                "Support",
                "Helps operators",
                AgentDefinitionStatus.ACTIVE,
                4,
                9001L,
                NOW,
                9002L,
                NOW.plusSeconds(1),
                7L
        );
        AgentCapability capability = new AgentCapability(
                2L,
                TENANT_SCOPE,
                "file.parse",
                "Parse file",
                AgentCapabilityKind.TOOL,
                AgentCapabilityStatus.ACTIVE,
                9001L,
                NOW,
                9002L,
                NOW.plusSeconds(1),
                3L
        );
        AgentCapabilityVersion capabilityVersion = validCapabilityVersion();
        AgentPolicy policy = validPolicy();
        AgentAlias alias = new AgentAlias(
                4L,
                TENANT_SCOPE,
                1L,
                "prod",
                11L,
                AgentAliasStatus.ACTIVE,
                9001L,
                NOW,
                9002L,
                NOW.plusSeconds(1),
                2L
        );

        AgentRelease release = AgentRelease.rehydrate(
                11L,
                TENANT_SCOPE,
                1L,
                4,
                AgentReleaseStatus.ACTIVE,
                validReleaseContent(),
                List.of(new AgentReleaseCapabilityBinding(
                        3L,
                        AgentCapabilityRef.of("file.parse", 2),
                        AgentCapabilityRiskLevel.REVERSIBLE_WRITE,
                        AgentApprovalMode.SINGLE
                )),
                List.of(new AgentReleaseSkillBinding(
                        31L,
                        new AgentSkillRef("document-basics", 2),
                        "f".repeat(64)
                )),
                "release-idem",
                "d".repeat(64),
                "e".repeat(64),
                9001L,
                NOW,
                9002L,
                NOW.plusSeconds(5),
                null,
                null,
                1L
        );

        assertThat(converter.toDefinition(converter.toDefinitionEntity(definition))).isEqualTo(definition);
        assertThat(converter.toCapability(converter.toCapabilityEntity(capability))).isEqualTo(capability);
        assertThat(converter.toCapabilityVersion(converter.toCapabilityVersionEntity(capabilityVersion))).isEqualTo(capabilityVersion);
        assertThat(converter.toPolicy(converter.toPolicyEntity(policy))).isEqualTo(policy);
        assertThat(converter.toAlias(converter.toAliasEntity(alias))).isEqualTo(alias);

        AgentReleaseEntity releaseEntity = converter.toReleaseEntity(release);
        AgentReleaseCapabilityEntity bindingEntity = converter.toReleaseCapabilityEntity(
                12L,
                release.scope(),
                release.id(),
                release.capabilityBindings().getFirst(),
                0,
                NOW
        );
        bindingEntity.capabilityCode = "file.parse";
        bindingEntity.capabilityVersion = 2;
        bindingEntity.riskLevel = AgentCapabilityRiskLevel.REVERSIBLE_WRITE.name();
        bindingEntity.minimumApprovalMode = AgentApprovalMode.SINGLE.name();
        AgentReleaseSkillEntity skillBindingEntity = converter.toReleaseSkillEntity(
                13L,
                release.scope(),
                release.id(),
                release.skillBindings().getFirst(),
                0,
                NOW
        );

        AgentRelease roundTripRelease = converter.toRelease(releaseEntity, List.of(bindingEntity), List.of(skillBindingEntity));
        assertThat(roundTripRelease.scope()).isEqualTo(TENANT_SCOPE);
        assertThat(roundTripRelease.contentHash()).isEqualTo("e".repeat(64));
        assertThat(roundTripRelease.capabilityBindings()).containsExactly(release.capabilityBindings().getFirst());
        assertThat(roundTripRelease.skillBindings()).containsExactly(release.skillBindings().getFirst());
        assertThat(roundTripRelease.content().requiredProviderCapabilities())
                .containsExactly("MULTI_MESSAGE", "STRUCTURED_OUTPUT");
    }

    @Test
    void converterPersistsCreatedMetadataRowsWithNonNullUpdatedAt() {
        AgentMetadataEntityConverter converter = new AgentMetadataEntityConverter();

        AgentDefinitionEntity definition = converter.toDefinitionEntity(AgentDefinition.create(
                1L,
                TENANT_SCOPE,
                "support",
                "Support",
                "Helps operators",
                9001L,
                NOW
        ));
        AgentCapabilityEntity capability = converter.toCapabilityEntity(new AgentCapability(
                2L,
                TENANT_SCOPE,
                "file.parse",
                "Parse file",
                AgentCapabilityKind.TOOL,
                AgentCapabilityStatus.ACTIVE,
                9001L,
                NOW,
                null,
                null,
                0L
        ));
        AgentAliasEntity alias = converter.toAliasEntity(new AgentAlias(
                4L,
                TENANT_SCOPE,
                1L,
                "prod",
                11L,
                AgentAliasStatus.ACTIVE,
                9001L,
                NOW,
                null,
                null,
                1L
        ));

        assertThat(definition.updatedBy).isNull();
        assertThat(definition.updatedAt).isEqualTo(NOW);
        assertThat(capability.updatedBy).isNull();
        assertThat(capability.updatedAt).isEqualTo(NOW);
        assertThat(alias.updatedBy).isNull();
        assertThat(alias.updatedAt).isEqualTo(NOW);
    }

    private static void assertTableField(Class<?> entityType, String fieldName, String columnName) throws Exception {
        Field field = entityType.getDeclaredField(fieldName);
        TableField tableField = field.getAnnotation(TableField.class);
        assertThat(tableField)
                .as("%s.%s must be a mapped table field", entityType.getSimpleName(), fieldName)
                .isNotNull();
        assertThat(tableField.value())
                .as("%s.%s column", entityType.getSimpleName(), fieldName)
                .isEqualTo(columnName);
    }

    private static AgentCapabilityVersion validCapabilityVersion() {
        JsonNode schema = OBJECT_MAPPER.createObjectNode().put("type", "object");
        return new AgentCapabilityVersion(
                3L,
                TENANT_SCOPE,
                2L,
                AgentCapabilityRef.of("file.parse", 2),
                AgentCapabilityKind.TOOL,
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                AgentCapabilityVersionStatus.ACTIVE,
                schema,
                schema,
                AgentDataClassification.CONFIDENTIAL,
                Set.of("file:read"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                Set.of("admin-web"),
                AgentCapabilityRiskLevel.REVERSIBLE_WRITE,
                AgentApprovalMode.SINGLE,
                AgentCapabilityIdempotencyMode.IDEMPOTENCY_KEY_REQUIRED,
                OBJECT_MAPPER.createObjectNode().put("maxAttempts", 1),
                OBJECT_MAPPER.createObjectNode().put("unit", "TOOL_CALL"),
                5_000L,
                8_192L,
                16_384L,
                null,
                HEX,
                9001L,
                NOW,
                null,
                null,
                NOW,
                NOW.plusSeconds(1),
                0L
        );
    }

    @Test
    void nativePersistencePreservesExactModelParametersAndRecomputedContentHash() {
        var converter = new AgentMetadataEntityConverter();
        var staged = AgentRelease.stage(101L, TENANT_SCOPE, 102L, 1, validReleaseContent(), List.of(), List.of(),
                "precise-native", HEX, 9001L, NOW);
        var roundTrip = converter.toRelease(converter.toReleaseEntity(staged), List.of(), List.of());
        assertThat(roundTrip.content().modelParameterOverrides()).isEqualTo(staged.content().modelParameterOverrides());
        assertThat(io.saasforge.agent.core.definition.AgentReleaseSnapshot.from(roundTrip).contentHash()).isEqualTo(staged.contentHash());
    }

    @Test
    void releaseRoundTripDoesNotPersistBuiltInKnowledgeOrMemoryConfiguration() {
        var converter = new AgentMetadataEntityConverter();
        var staged = AgentRelease.stage(101L, TENANT_SCOPE, 102L, 1, validReleaseContent(),
                List.of(), List.of(), "external-context", HEX, 9001L, NOW);
        var entity = converter.toReleaseEntity(staged);

        assertThat(entity.contentPayload).doesNotContain("knowledgePolicy", "memoryPolicy");
        var restored = converter.toRelease(entity, List.of(), List.of());
        assertThat(restored.scope()).isEqualTo(TENANT_SCOPE);
        assertThat(restored.content().systemInstruction()).isEqualTo("You are a workflow assistant.");
        assertThat(io.saasforge.agent.core.definition.AgentReleaseSnapshot.from(restored).contentHash())
                .isEqualTo(staged.contentHash());
    }

    @Test
    void nativeStoredReleaseRequiresAllCurrentContractFields() throws Exception {
        var converter = new AgentMetadataEntityConverter();
        var staged = AgentRelease.stage(101L, TENANT_SCOPE, 102L, 1, validReleaseContent(), List.of(), List.of(), "current-native", HEX, 9001L, NOW);
        for (String field : List.of("modelParameterOverrides", "conversationExperience")) {
            var entity = converter.toReleaseEntity(staged);
            var tree = (tools.jackson.databind.node.ObjectNode) OBJECT_MAPPER.readTree(entity.contentPayload);
            tree.remove(field); entity.contentPayload = tree.toString();
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> converter.toRelease(entity, List.of(), List.of()))
                    .as("Missing current field %s", field).isInstanceOf(RuntimeException.class);
        }
    }

    private static AgentReleaseContent validReleaseContent() {
        return new AgentReleaseContent(
                AgentExecutionMode.AGENT_LOOP,
                "gpt-5.6-agent",
                Set.of("MULTI_MESSAGE", "STRUCTURED_OUTPUT"),
                "You are a workflow assistant.",
                AgentDataClassification.INTERNAL,
                AgentDataClassification.CONFIDENTIAL,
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
                java.util.Map.of("temperature", new java.math.BigDecimal("0.123456789123456789"), "seed", 7),
                io.saasforge.agent.core.definition.AgentConversationExperience.empty()
        );
    }

    private static AgentPolicy validPolicy() {
        return new AgentPolicy(
                5L,
                TENANT_SCOPE,
                AgentPolicyTarget.forTenant(),
                "runtime-limit",
                3,
                new AgentPolicyContent(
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
                ),
                "f".repeat(64),
                AgentPolicyStatus.ACTIVE,
                9001L,
                NOW,
                9002L,
                NOW.plusSeconds(5),
                null,
                null,
                0L
        );
    }
}
