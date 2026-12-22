package io.saasforge.agent.application.definition;


import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.definition.AgentDependencyFacts;
import io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillDependencyTraversal;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class AgentDependencyBoundsTest {
    @Test void publicationRejectsOversizedClosureBeforeRepositoryReads() {
        var capabilities = mock(AgentCapabilityRepository.class);
        var skills = mock(AgentSkillReleaseRepository.class);
        var validator = new AgentReleaseDependencyValidator(capabilities, skills, List.of());
        var bindings = new ArrayList<AgentReleaseCapabilityBinding>();
        for (int i = 0; i <= AgentSkillDependencyTraversal.MAX_SKILLS; i++) bindings.add(new AgentReleaseCapabilityBinding(1001L + i,
                AgentCapabilityRef.of("cap_" + i, 1), AgentCapabilityRiskLevel.READ_ONLY, AgentApprovalMode.NONE));
        assertThatThrownBy(() -> validator.validateContent(mock(io.saasforge.security.SecurityContext.class), MetadataOwner.tenant(21L, 12L),
                mock(io.saasforge.agent.core.definition.AgentReleaseContent.class), bindings, List.of(), (context, code, required) -> {}))
                .hasMessageContaining("AGENT_SKILL_DEPENDENCY_LIMIT");
        verifyNoInteractions(capabilities, skills);
    }
    @Test void fullNativeClosureProofDoesNotSerializeAllBodiesIntoOneUnboundedFrame() {
        var rows = new ArrayList<io.saasforge.agent.core.capability.AgentCapabilityVersion>();
        var mapper = new tools.jackson.databind.json.JsonMapper(); var schema = mapper.createObjectNode().put("type", "object").put("description", "x".repeat(30000));
        for (int i = 0; i < 40; i++) rows.add(new io.saasforge.agent.core.capability.AgentCapabilityVersion(1001L+i,
                MetadataOwner.tenant(21L, 12L), 2001L+i, AgentCapabilityRef.of("cap_"+i,1),
                io.saasforge.agent.core.capability.AgentCapabilityKind.TOOL, io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                io.saasforge.agent.core.capability.AgentCapabilityVersionStatus.ACTIVE, schema, mapper.createObjectNode(),
                io.saasforge.agent.core.thread.AgentDataClassification.INTERNAL, java.util.Set.of("native:permission"), java.util.Set.of(io.saasforge.security.PrincipalType.SYS_USER),
                java.util.Set.of(io.saasforge.security.AuthenticationMethod.BEARER), java.util.Set.of("agent"), AgentCapabilityRiskLevel.READ_ONLY, AgentApprovalMode.NONE,
                io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode.IDEMPOTENT, mapper.createObjectNode(), mapper.createObjectNode(), 1000, 65536, 131072,
                null, "a".repeat(64), 1L, java.time.Instant.EPOCH, null, null, java.time.Instant.EPOCH, java.time.Instant.EPOCH, 0));
        assertThat(AgentCanonicalJson.canonicalValue(AgentDependencyFacts.from(rows, List.of())).length()).isLessThan(16000);
    }
}
