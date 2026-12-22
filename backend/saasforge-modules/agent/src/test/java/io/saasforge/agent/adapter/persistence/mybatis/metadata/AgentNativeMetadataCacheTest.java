package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class AgentNativeMetadataCacheTest {
    private static final MetadataOwner TENANT_SCOPE = MetadataOwner.tenant(101L, 202L);
    private static final Instant NOW = Instant.parse("2026-08-26T08:00:00Z");
    private static final String HEX = "c".repeat(64);
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private final NativeCacheFixture cacheFixture = new NativeCacheFixture();
    @org.junit.jupiter.api.AfterEach void closeCache() { cacheFixture.close(); }
    @Test void capabilityNativeReadReusesExactBody() {
        var mapper = mock(AgentCapabilityVersionMapper.class); var converter = new AgentMetadataEntityConverter();
        when(mapper.selectVisibleByIdDescriptor(anyLong(), anyLong(), anyLong())).thenAnswer(call -> converter.toCapabilityVersionEntity(validCapabilityVersion()));
        when(mapper.selectExactContent(any())).thenAnswer(call -> List.of(converter.toCapabilityVersionEntity(validCapabilityVersion())));
        var repo = new MybatisAgentCapabilityRepository(mock(AgentCapabilityMapper.class), mapper, converter, cacheFixture.cache);
        assertThat(repo.findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(TENANT_SCOPE), 3L).orElseThrow().inputSchema().path("type").asText()).isEqualTo("object");
        repo.findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(TENANT_SCOPE), 3L);
        verify(mapper, times(1)).selectExactContent(any());
        verify(mapper, times(2)).selectVisibleByIdDescriptor(anyLong(), anyLong(), anyLong());
    }
    @Test void policyNativeReadReusesExactBody() {
        var mapper = mock(AgentPolicyMapper.class); var converter = new AgentMetadataEntityConverter();
        when(mapper.selectVisibleByIdDescriptor(anyLong(), anyLong(), anyLong())).thenAnswer(call -> converter.toPolicyEntity(validPolicy()));
        when(mapper.selectExactContent(any())).thenAnswer(call -> List.of(converter.toPolicyEntity(validPolicy())));
        var repo = new MybatisAgentPolicyRepository(mapper, converter, cacheFixture.cache);
        assertThat(repo.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(TENANT_SCOPE), 20L).orElseThrow().content().executionEnabled()).isTrue();
        repo.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(TENANT_SCOPE), 20L);
        verify(mapper, times(1)).selectExactContent(any());
        verify(mapper, times(2)).selectVisibleByIdDescriptor(anyLong(), anyLong(), anyLong());
    }
    @Test void releaseNativeReadReusesExactBody() {
        var mapper = mock(AgentReleaseMapper.class); var converter = new AgentMetadataEntityConverter();
        var release = AgentRelease.stage(101L, TENANT_SCOPE, 102L, 1, validReleaseContent(), List.of(), List.of(), "current", HEX, 9001L, NOW);
        when(mapper.selectVisibleByIdDescriptor(anyLong(), anyLong(), anyLong())).thenAnswer(call -> nativeRelease(converter.toReleaseEntity(release)));
        when(mapper.selectExactContent(any())).thenAnswer(call -> List.of(nativeRelease(converter.toReleaseEntity(release))));
        var repo = new MybatisAgentReleaseRepository(mapper, mock(AgentReleaseCapabilityMapper.class), mock(AgentReleaseSkillMapper.class), converter, cacheFixture.cache);
        assertThat(repo.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(TENANT_SCOPE), 101L).orElseThrow().content().systemInstruction()).contains("workflow assistant");
        repo.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(TENANT_SCOPE), 101L);
        verify(mapper, times(1)).selectExactContent(any());
        verify(mapper, times(2)).selectVisibleByIdDescriptor(anyLong(), anyLong(), anyLong());
    }
    @Test void skillNativeReadReusesExactBody() {
        var mapper = mock(AgentSkillReleaseMapper.class); var converter = new AgentSkillEntityConverter();
        var release = io.saasforge.agent.core.skill.AgentSkillRelease.stage(101L, TENANT_SCOPE, 102L, 1,
                new io.saasforge.agent.core.skill.AgentSkillContent("Skill body", OBJECT_MAPPER.createArrayNode(), OBJECT_MAPPER.createObjectNode()),
                List.of(), List.of(), "current", HEX, PrincipalType.SYS_USER, 9001L, NOW);
        when(mapper.selectVisibleByIdDescriptor(anyLong(), anyLong(), anyLong())).thenAnswer(call -> nativeSkillRelease(converter.toReleaseEntity(release)));
        when(mapper.selectExactContent(any())).thenAnswer(call -> List.of(nativeSkillRelease(converter.toReleaseEntity(release))));
        var repo = new MybatisAgentSkillReleaseRepository(mock(AgentSkillDefinitionMapper.class), mapper, mock(AgentSkillReleaseSkillMapper.class), mock(AgentSkillReleaseCapabilityMapper.class), converter, cacheFixture.cache);
        assertThat(repo.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(TENANT_SCOPE), 101L).orElseThrow().content().body()).isEqualTo("Skill body");
        repo.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(TENANT_SCOPE), 101L);
        verify(mapper, times(1)).selectExactContent(any());
        verify(mapper, times(2)).selectVisibleByIdDescriptor(anyLong(), anyLong(), anyLong());
    }
    private static AgentReleaseEntity nativeRelease(AgentReleaseEntity row) { row.capabilityBindingsJson = "[]"; row.skillBindingsJson = "[]"; row.dependencyDigest = "d".repeat(64); return row; }
    private static AgentSkillReleaseEntity nativeSkillRelease(AgentSkillReleaseEntity row) { row.capabilityBindingsJson = "[]"; row.skillBindingsJson = "[]"; row.dependencyDigest = "d".repeat(64); return row; }
    static AgentCapabilityVersion validCapabilityVersion() {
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
    static AgentReleaseContent validReleaseContent() {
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
    static AgentPolicy validPolicy() {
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
