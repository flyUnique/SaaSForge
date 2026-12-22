package io.saasforge.agent.application.runtime;


import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.context.AgentSourceReference;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseContentHasher;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.core.skill.AgentSkillContentHasher;
import io.saasforge.agent.core.skill.AgentSkillReleaseStatus;
import io.saasforge.agent.port.context.AgentSessionSourceValidator;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.security.SecurityContext;

import java.util.Objects;
import java.util.Set;

/**
 * Revalidates frozen schema, instruction and Skill content before any derived context is reused.
 */
public final class AgentMetadataSourceValidator implements AgentSessionSourceValidator {
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
    private final AgentReleaseRepository releases;
    private final AgentCapabilityRepository capabilities;
    private final AgentSkillReleaseRepository skills;

    public AgentMetadataSourceValidator(
            AgentReleaseRepository releases,
            AgentCapabilityRepository capabilities,
            AgentSkillReleaseRepository skills) {
        this.releases = Objects.requireNonNull(releases);
        this.capabilities = Objects.requireNonNull(capabilities);
        this.skills = Objects.requireNonNull(skills);
    }

    @Override
    public boolean supports(String kind) {
        return Set.of("AGENT_RELEASE", "CAPABILITY", "SKILL").contains(kind);
    }

    @Override
    public void requireAccessible(
            SecurityContext context, AgentSessionKey key, AgentSourceReference source) {
        var scope =
                MetadataOwner.tenant(key.scope().sourceAppId(), key.scope().tenantId());
        switch (source.kind()) {
            case "AGENT_RELEASE" -> {
                var release =
                        releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), source.id())
                                .orElseThrow(AgentMetadataSourceValidator::unavailable);
                // STAGED preview authorization is checked by host/current release admission for its
                // execution purpose.
                require(
                        release.id().equals(key.agentReleaseId())
                                && (release.status() == AgentReleaseStatus.ACTIVE
                                        || release.status() == AgentReleaseStatus.STAGED)
                                && source.version().equals(releaseVersion(release))
                                && skills.runDependenciesAvailable(scope, release.id()));
            }
            case "CAPABILITY" -> {
                var capability =
                        capabilities
                                .findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), source.id())
                                .orElseThrow(AgentMetadataSourceValidator::unavailable);
                require(
                        capability.status() == AgentCapabilityVersionStatus.ACTIVE
                                && source.version().equals(capabilityVersion(capability))
                                && capability.requiredPermissions().stream()
                                        .allMatch(context::hasPermission)
                                && capability
                                        .allowedPrincipalTypes()
                                        .contains(context.actor().actorType())
                                && capability
                                        .allowedAuthenticationMethods()
                                        .contains(context.authMethod()));
            }
            case "SKILL" -> {
                var skill =
                        skills.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), source.id())
                                .orElseThrow(AgentMetadataSourceValidator::unavailable);
                require(
                        skill.status() == AgentSkillReleaseStatus.ACTIVE
                                && io.saasforge.agent.core.skill.AgentSkillApplicability.matches(
                                        skill.content().applicability(), context)
                                && source.version().equals(skill.contentHash())
                                && skill.contentHash()
                                        .equals(
                                                AgentSkillContentHasher.sha256Hex(
                                                        skill.content(),
                                                        skill.skillDependencies(),
                                                        skill.capabilityDependencies())));
            }
            default -> throw unavailable();
        }
    }

    public static String releaseVersion(AgentRelease release) {
        return release.contentHash()
                + ":"
                + AgentReleaseContentHasher.sha256Hex(
                        release.content(), release.capabilityBindings(), release.skillBindings());
    }

    public static String capabilityVersion(AgentCapabilityVersion capability) {
        tools.jackson.databind.node.ObjectNode node = JSON.valueToTree(capability);
        node.set(
                "requiredPermissions",
                JSON.valueToTree(capability.requiredPermissions().stream().sorted().toList()));
        node.set("audiences", JSON.valueToTree(capability.audiences().stream().sorted().toList()));
        node.set(
                "allowedPrincipalTypes",
                JSON.valueToTree(
                        capability.allowedPrincipalTypes().stream()
                                .map(Enum::name)
                                .sorted()
                                .toList()));
        node.set(
                "allowedAuthenticationMethods",
                JSON.valueToTree(
                        capability.allowedAuthenticationMethods().stream()
                                .map(Enum::name)
                                .sorted()
                                .toList()));
        return capability.contentHash() + ":" + AgentCanonicalJson.sha256Hex(node);
    }

    private static void require(boolean value) {
        if (!value) throw unavailable();
    }

    private static AgentRuntimePolicyException unavailable() {
        return new AgentRuntimePolicyException("AGENT_SESSION_SOURCE_UNAVAILABLE");
    }
}
