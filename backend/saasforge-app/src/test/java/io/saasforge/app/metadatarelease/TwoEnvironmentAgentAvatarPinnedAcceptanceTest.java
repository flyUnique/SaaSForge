package io.saasforge.app.metadatarelease;


import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.agent.application.definition.AgentDefinitionCommands;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallationState;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Ordinary avatar uploads and releases cross real HTTP and the complete native atomic application. */
@Testcontainers
class TwoEnvironmentAgentAvatarPinnedAcceptanceTest {
    @Container static final PostgreSQLContainer SOURCE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final PostgreSQLContainer TARGET = new PostgreSQLContainer("postgres:16-alpine");
    private static final byte[] IMAGE = java.util.Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/l9sAAAAASUVORK5CYII=");

    @Test void currentAndPinnedAvatarsBindTheirExactVersionsAndWithdrawTogetherInTwoAppsAndOwners() {
        try (var fixture = new TwoEnvironmentMetadataReleaseFixture(SOURCE, TARGET)) {
            for (int appIndex : List.of(0, 1)) {
                long sourceApp = appIndex == 0 ? fixture.source.appId : fixture.source.otherAppId;
                long targetApp = appIndex == 0 ? fixture.target.appId : fixture.target.otherAppId;
                for (boolean tenant : List.of(false, true)) {
                    String code = "ordinary_avatar_pins_" + (tenant ? "tenant" : "app");
                    var sourceScope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(sourceApp, tenant ? fixture.source.tenantA : null);
                    var sourceCaller = fixture.source.caller(sourceApp, tenant ? fixture.source.tenantA : 1L);
                    var authors = fixture.source.bean(AgentDefinitionService.class);
                    var ownerScope = io.saasforge.metadata.MetadataScope.valueOf(tenant ? "TENANT" : "APP");
                    Long parent = authors.create(sourceCaller, new AgentDefinitionCommands.CreateDefinition(ownerScope,
                            code, "Avatar versions", "Exact current and pinned avatar publication")).definition().definitionId();
                    var sourceIds = new ArrayList<Long>();
                    for (int ordinal : List.of(1, 2)) {
                        var file = fixture.source.bean(FileApplicationService.class).directUpload(new DirectFileUploadCommand(
                                sourceCaller, "avatar.png", "image/png", (long) IMAGE.length, Sha256Digests.bytes(IMAGE),
                                "AGENT_AVATAR", "AGENT_DEFINITION", parent.toString(), "AVATAR", FileVisibility.INTERNAL,
                                FileSensitivityLevel.NORMAL, "source-avatar:" + sourceApp + ":" + parent + ":" + ordinal, new ByteArrayInputStream(IMAGE)));
                        var mapper = io.saasforge.agent.core.crypto.AgentCanonicalJson.nativeMapper();
                        var body = (tools.jackson.databind.node.ObjectNode) mapper.valueToTree(AgentReleaseOwnedApplicationPostgresTest.content());
                        ((tools.jackson.databind.node.ObjectNode) body.get("conversationExperience"))
                                .put("avatarFileId", file.fileId()).put("prologue", "Avatar version " + ordinal);
                        AgentReleaseContent content;
                        try { content = mapper.treeToValue(body, AgentReleaseContent.class); }
                        catch (tools.jackson.core.JacksonException invalid) { throw new AssertionError(invalid); }
                        var draft = authors.createRelease(sourceCaller, draft(ownerScope, parent, content, code + ":" + ordinal));
                        sourceIds.add(authors.publish(sourceCaller, new AgentDefinitionCommands.PublishRelease(
                                ownerScope, parent, draft.releaseId(), draft.versionNo())).releaseId());
                    }
                    var sourceRows = fixture.source.bean(AgentReleaseRepository.class);
                    var beforeSource = sourceIds.stream().map(id -> sourceRows.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(sourceScope), id).orElseThrow()).toList();
                    String operation = "avatar-pins:" + appIndex + ":" + ownerScope;
                    var key = new ArtifactKey("AGENT_RELEASE", ownerScope.name(), sourceCaller.appCode(), tenant ? "tenant-a" : null, code);
                    var promotion = fixture.promote(sourceIds.stream().map(id -> new ExportRequest(key, id, "agent")).toList(),
                            operation, sourceApp, targetApp);
                    Long installation = fixture.bindAll(promotion, sourceApp, targetApp);
                    assertThat(fixture.target.prepare(installation, targetApp)).isEqualTo(InstallationState.READY);
                    var applied = fixture.target.apply(installation, operation + ":apply", targetApp);
                    assertThat(applied.items()).extracting(item -> item.plan().action()).containsExactly(Action.PUBLISH, Action.PUBLISH_PINNED);
                    var targetOwner = new NativeMetadataOwner(io.saasforge.metadata.MetadataScope.valueOf(ownerScope.name()), targetApp, tenant ? fixture.target.tenantA : null);
                    var targetScope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(targetApp, targetOwner.tenantId());
                    var targetRows = fixture.target.bean(AgentReleaseRepository.class);
                    var current = targetRows.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(targetScope), applied.items().get(0).nativeVersion().versionId()).orElseThrow();
                    var pinned = targetRows.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(targetScope), applied.items().get(1).nativeVersion().versionId()).orElseThrow();
                    assertThat(current.definitionId()).isEqualTo(pinned.definitionId());
                    assertThat(current.status()).isEqualTo(AgentReleaseStatus.ACTIVE);
                    assertThat(pinned.status()).isEqualTo(AgentReleaseStatus.ACTIVE);
                    var original = fixture.target.caller(targetApp, 1L);
                    assertThat(fixture.target.bean(AgentReleaseInstallationService.class).inspect(original, targetOwner, code).selected().id())
                            .isEqualTo(current.id());
                    var expected = new ExpectedFileBinding("AGENT_DEFINITION", current.definitionId().toString(), "AVATAR");
                    var files = fixture.target.bean(FileApplicationService.class);
                    for (var release : List.of(current, pinned)) {
                        Long avatar = release.content().conversationExperience().avatarFileId();
                        assertThat(files.describeOwnedContentSource(original, avatar, expected).metadata().checksumSha256()).isEqualTo(Sha256Digests.bytes(IMAGE));
                        long otherApp = targetApp == fixture.target.appId ? fixture.target.otherAppId : fixture.target.appId;
                        assertThatThrownBy(() -> files.describeOwnedContentSource(fixture.target.caller(otherApp, 1L), avatar, expected))
                                .isInstanceOf(RuntimeException.class);
                    }
                    fixture.target.restore(applied, operation + ":restore", targetApp);
                    assertThat(fixture.target.bean(AgentReleaseInstallationService.class).inspect(original, targetOwner, code).selected()).isNull();
                    for (var release : List.of(current, pinned))
                        assertThat(targetRows.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(targetScope), release.id()).orElseThrow().status()).isEqualTo(AgentReleaseStatus.RETIRED);
                    var afterSource = sourceIds.stream().map(id -> sourceRows.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(sourceScope), id).orElseThrow()).toList();
                    assertThat(afterSource).usingRecursiveFieldByFieldElementComparator().containsExactlyElementsOf(beforeSource);
                }
            }
        }
    }

    static AgentDefinitionCommands.CreateRelease draft(io.saasforge.metadata.MetadataScope scope, Long parent,
            AgentReleaseContent content, String origin) {
        return new AgentDefinitionCommands.CreateRelease(scope, parent, content.systemInstruction(), content.modelProfileCode(),
                content.inputMessageClassification(), content.outputMessageClassification(), content.outputSchema(), content.retentionPolicy(),
                content.timingPolicy(), Set.of(), Set.of(), content.audiences(), content.allowedPrincipalTypes(), content.allowedAuthenticationMethods(),
                content.maxModelTurns(), content.maxToolCalls(), content.maxWriteActions(), content.maxWallClockMillis(), content.maxInputTokens(),
                content.maxOutputTokens(), content.maxOutputBytes(), content.minimumRiskLevel(), content.minimumApprovalMode(), origin,
                content.modelParameterOverrides(), content.conversationExperience());
    }
}
