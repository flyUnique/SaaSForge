package io.saasforge.agent.adapter.persistence.mybatis.metadata;


import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillCapabilityDependency;
import io.saasforge.agent.core.skill.AgentSkillContent;
import io.saasforge.agent.core.skill.AgentSkillDefinition;
import io.saasforge.agent.core.skill.AgentSkillDependency;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AgentSkillEntityConverterTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Instant NOW = Instant.parse("2026-08-27T17:00:00Z");

    @Test
    void convertsDefinitionWithTypedActorScope() {
        AgentSkillEntityConverter converter = new AgentSkillEntityConverter();
        AgentSkillDefinition definition = AgentSkillDefinition.create(
                1001L,
                MetadataOwner.tenant(22L, 11L),
                "tenant-style-guide",
                "Tenant Style Guide",
                "Style",
                PrincipalType.SYS_USER,
                501L,
                NOW
        );

        AgentSkillDefinitionEntity entity = converter.toDefinitionEntity(definition);
        AgentSkillDefinition restored = converter.toDefinition(entity);

        assertThat(entity.appId).isEqualTo(22L);
        assertThat(entity.tenantId).isEqualTo(11L);
        assertThat(entity.skillCode).isEqualTo("tenant-style-guide");
        assertThat(entity.createdByType).isEqualTo("SYS_USER");
        assertThat(restored).isEqualTo(definition);
    }

    @Test
    void convertsReleaseContentAndDependenciesRoundTrip() {
        AgentSkillEntityConverter converter = new AgentSkillEntityConverter();
        AgentSkillRelease release = AgentSkillRelease.stage(
                2001L,
                MetadataOwner.tenant(22L, 11L),
                1001L,
                1,
                new AgentSkillContent(
                        "Use strict tenant wording.",
                        OBJECT_MAPPER.createArrayNode().add(OBJECT_MAPPER.createObjectNode().put("uri", "doc://style")),
                        OBJECT_MAPPER.createObjectNode().put("task", "document-support")
                ),
                List.of(new AgentSkillDependency(3001L, new AgentSkillRef("base-guide", 2))),
                List.of(new AgentSkillCapabilityDependency(4001L, new AgentCapabilityRef("todo.read", 1))),
                "idem-1",
                "a".repeat(64),
                PrincipalType.SYS_USER,
                501L,
                NOW
        ).activate(PrincipalType.SYS_USER, 502L, NOW.plusSeconds(60));

        AgentSkillReleaseEntity entity = converter.toReleaseEntity(release);
        List<AgentSkillReleaseSkillEntity> skillEntities = converter.toReleaseSkillDependencyEntities(
                5001L,
                release.scope(),
                release.id(),
                release.skillDependencies(),
                NOW
        );
        List<AgentSkillReleaseCapabilityEntity> capabilityEntities = converter.toReleaseCapabilityDependencyEntities(
                6001L,
                release.scope(),
                release.id(),
                release.capabilityDependencies(),
                NOW
        );

        AgentSkillRelease restored = converter.toRelease(entity, skillEntities, capabilityEntities);

        assertThat(entity.contentPayload).contains("Use strict tenant wording");
        assertThat(skillEntities).singleElement().satisfies(skill -> {
            assertThat(skill.skillReleaseId).isEqualTo(2001L);
            assertThat(skill.dependencyReleaseId).isEqualTo(3001L);
            assertThat(skill.dependencySkillCode).isEqualTo("base-guide");
            assertThat(skill.dependencyReleaseNo).isEqualTo(2);
        });
        assertThat(capabilityEntities).singleElement().satisfies(capability -> {
            assertThat(capability.skillReleaseId).isEqualTo(2001L);
            assertThat(capability.capabilityVersionId).isEqualTo(4001L);
            assertThat(capability.capabilityCode).isEqualTo("todo.read");
            assertThat(capability.capabilityVersion).isEqualTo(1);
        });
        assertThat(restored.id()).isEqualTo(release.id());
        assertThat(restored.status()).isEqualTo(release.status());
        assertThat(restored.content().body()).isEqualTo(release.content().body());
        assertThat(restored.skillDependencies()).containsExactlyElementsOf(release.skillDependencies());
        assertThat(restored.capabilityDependencies()).containsExactlyElementsOf(release.capabilityDependencies());
    }
}
