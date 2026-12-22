package io.saasforge.agent.application.studio;

import io.saasforge.common.crypto.Sha256Digests;

import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.definition.AgentDefinitionViews;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.definition.AgentAlias;
import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.security.SecurityContext;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

public final class AgentStudioVersionQueryService {

    public record VersionHistory(
            Long definitionId,
            List<AgentDefinitionViews.ReleaseDetail> releases,
            List<AgentDefinitionViews.AliasView> aliases
    ) {
    }

    private final AgentDefinitionRepository definitions;
    private final AgentReleaseRepository releases;
    private final AgentAliasRepository aliases;

    public AgentStudioVersionQueryService(
            AgentDefinitionRepository definitions,
            AgentReleaseRepository releases,
            AgentAliasRepository aliases
    ) {
        this.definitions = Objects.requireNonNull(definitions, "definitions must not be null");
        this.releases = Objects.requireNonNull(releases, "releases must not be null");
        this.aliases = Objects.requireNonNull(aliases, "aliases must not be null");
    }

    public VersionHistory history(SecurityContext context, Long definitionId) {
        MetadataOwner accessScope = MetadataOwner.tenant(context.appId(), context.tenantId());
        AgentDefinition definition = definitions.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), definitionId)
                .orElseThrow(() -> new AgentMetadataNotFoundException("agent definition not found"));
        return new VersionHistory(
                definition.id(),
                releases.listVisibleByDefinition(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), definition.id(), null, 500).stream()
                        .map(AgentStudioVersionQueryService::releaseDetail)
                        .toList(),
                aliases.listVisibleByDefinition(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), definition.id(), 0L, 500).stream()
                        .map(AgentStudioVersionQueryService::aliasView)
                        .toList()
        );
    }

    static AgentDefinitionViews.ReleaseDetail releaseDetail(AgentRelease release) {
        AgentReleaseContent content = release.content();
        return new AgentDefinitionViews.ReleaseDetail(
                release.id(), release.definitionId(), AgentDefinitionService.scopeName(release.scope()),
                release.releaseNo(), release.status(),
                new AgentDefinitionViews.ReleaseContentView(
                        content.modelProfileCode(), content.requiredProviderCapabilities(),
                        content.inputMessageClassification(), content.outputMessageClassification(),
                        AgentCanonicalJson.sha256Hex(content.outputSchema()),
                        new AgentDefinitionViews.RetentionPolicyView(
                                content.retentionPolicy().messageContent().toString(),
                                content.retentionPolicy().toolArguments().toString(),
                                content.retentionPolicy().toolResult().toString(),
                                content.retentionPolicy().approvalFrozenArguments().toString()
                        ),
                        new AgentDefinitionViews.TimingPolicyView(content.timingPolicy().approvalTtl().toString()),
                        content.audiences(), content.allowedPrincipalTypes(), content.allowedAuthenticationMethods(),
                        content.maxModelTurns(), content.maxToolCalls(), content.maxWriteActions(),
                        content.maxWallClockMillis(), content.maxInputTokens(), content.maxOutputTokens(),
                        content.maxOutputBytes(), content.minimumRiskLevel(), content.minimumApprovalMode(), true,
                        content.systemInstruction().getBytes(StandardCharsets.UTF_8).length,
                        sha256Hex(content.systemInstruction())
                ),
                release.capabilityBindings().stream().map(binding ->
                        new AgentDefinitionViews.CapabilityBindingView(
                                binding.capabilityVersionId(), binding.capabilityRef().capabilityCode(),
                                binding.capabilityRef().capabilityVersion(), binding.riskLevel(),
                                binding.minimumApprovalMode()
                        )).toList(),
                release.skillBindings().stream().map(binding -> new AgentDefinitionViews.SkillBindingView(
                        binding.skillReleaseId(), binding.skillRef().skillCode(), binding.skillRef().releaseNo(),
                        binding.contentHash()
                )).toList(),
                release.idempotencyKey(), release.requestHash(), release.contentHash(), release.createdBy(),
                release.createdAt(), release.publishedBy(), release.publishedAt(), release.retiredBy(),
                release.retiredAt(), release.versionNo()
        );
    }

    static AgentDefinitionViews.AliasView aliasView(AgentAlias alias) {
        return new AgentDefinitionViews.AliasView(
                alias.id(), alias.definitionId(), alias.code(), alias.releaseId(), alias.status(), alias.createdBy(),
                alias.createdAt(), alias.updatedBy(), alias.updatedAt(), alias.versionNo()
        );
    }

    private static String sha256Hex(String value) {
        return Sha256Digests.bytes(value.getBytes(StandardCharsets.UTF_8));
    }
}
