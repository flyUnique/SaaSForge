package io.saasforge.agent.core.skill;


import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentSkillContractTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Instant NOW = Instant.parse("2026-08-27T15:00:00Z");

    @Test
    void definitionSupportsAppAndTenantScopeWithTypedAuditActor() {
        AgentSkillDefinition appSkill = AgentSkillDefinition.create(
                1001L,
                MetadataOwner.app(22L),
                "document-basics",
                "Workflow Basics",
                "Shared instructions",
                PrincipalType.SYS_USER,
                501L,
                NOW
        );
        AgentSkillDefinition tenantSkill = AgentSkillDefinition.create(
                1002L,
                MetadataOwner.tenant(22L, 11L),
                "tenant-style-guide",
                "Tenant Style Guide",
                null,
                PrincipalType.SYS_USER,
                501L,
                NOW
        );

        assertThat((appSkill.scope().scope() == io.saasforge.metadata.MetadataScope.APP)).isTrue();
        assertThat(tenantSkill.scope().tenantId()).isEqualTo(11L);
        assertThat(appSkill.status()).isEqualTo(AgentSkillDefinitionStatus.ACTIVE);
        assertThat(appSkill.createdByType()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(appSkill.updatedByType()).isNull();
        assertThat(appSkill.updatedAt()).isEqualTo(NOW);
    }

    @Test
    void contentDeepCopiesPayloadsAndRejectsInvalidShapes() {
        ObjectNode applicability = object().put("task", "company-incorporation");
        ArrayNode resources = array(object().put("uri", "doc://hk/tcsp-guide"));
        AgentSkillContent content = new AgentSkillContent("Use HK TCSP checklist", resources, applicability);

        resources.add(object().put("uri", "doc://mutated"));
        applicability.put("task", "mutated");

        assertThat(content.resourceRefs()).hasSize(1);
        assertThat(content.applicability().get("task").asText()).isEqualTo("company-incorporation");
        assertThatThrownBy(() -> new AgentSkillContent("", array(), object()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("body");
        assertThatThrownBy(() -> new AgentSkillContent("body", object(), object()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("resourceRefs");
        assertThatThrownBy(() -> new AgentSkillContent("body", array(), array()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("applicability");
    }

    @Test
    void releaseStagesImmutableContentDependenciesAndDigest() {
        AgentSkillContent content = new AgentSkillContent("Follow this checklist", array(), object());
        AgentSkillCapabilityDependency capability = new AgentSkillCapabilityDependency(
                3001L,
                new AgentCapabilityRef("todo.read", 1)
        );
        AgentSkillDependency skill = new AgentSkillDependency(
                2001L,
                new AgentSkillRef("document-basics", 2)
        );

        AgentSkillRelease release = AgentSkillRelease.stage(
                4001L,
                MetadataOwner.tenant(22L, 11L),
                1001L,
                3,
                content,
                List.of(skill),
                List.of(capability),
                "idem-1",
                "a".repeat(64),
                PrincipalType.SYS_USER,
                501L,
                NOW
        );

        assertThat(release.status()).isEqualTo(AgentSkillReleaseStatus.STAGED);
        assertThat(release.contentHash()).matches("[0-9a-f]{64}");
        assertThat(release.skillDependencies()).containsExactly(skill);
        assertThat(release.capabilityDependencies()).containsExactly(capability);

        AgentSkillRelease active = release.activate(PrincipalType.SYS_USER, 502L, NOW.plusSeconds(60));
        assertThat(active.status()).isEqualTo(AgentSkillReleaseStatus.ACTIVE);
        assertThat(active.publishedByType()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(active.publishedById()).isEqualTo(502L);
        assertThat(active.versionNo()).isEqualTo(1L);

        AgentSkillRelease retired = active.retire(PrincipalType.SYS_USER, 503L, NOW.plusSeconds(120));
        assertThat(retired.status()).isEqualTo(AgentSkillReleaseStatus.RETIRED);
        assertThat(retired.retiredById()).isEqualTo(503L);
        assertThat(retired.versionNo()).isEqualTo(2L);
    }

    @Test
    void dependencyBindingsAreExactReferencesNotExecutionAuthority() {
        AgentSkillCapabilityDependency capability = new AgentSkillCapabilityDependency(
                3001L,
                new AgentCapabilityRef("todo.create", 7)
        );
        AgentSkillDependency skill = new AgentSkillDependency(
                2001L,
                new AgentSkillRef("kyc-document-review", 4)
        );

        String withoutDependency = AgentSkillContentHasher.sha256Hex(
                new AgentSkillContent("Review safely", array(), object()),
                List.of(),
                List.of()
        );
        String withDependency = AgentSkillContentHasher.sha256Hex(
                new AgentSkillContent("Review safely", array(), object()),
                List.of(skill),
                List.of(capability)
        );

        assertThat(capability.capabilityVersionId()).isEqualTo(3001L);
        assertThat(capability.capabilityRef().capabilityVersion()).isEqualTo(7);
        assertThat(skill.skillRef().releaseNo()).isEqualTo(4);
        assertThat(withDependency).isNotEqualTo(withoutDependency);
    }

    private static ObjectNode object() {
        return OBJECT_MAPPER.createObjectNode();
    }

    private static ArrayNode array() {
        return OBJECT_MAPPER.createArrayNode();
    }

    private static ArrayNode array(ObjectNode first) {
        return OBJECT_MAPPER.createArrayNode().add(first);
    }
}
