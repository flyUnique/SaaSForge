package io.saasforge.app.agent.adapter.agentscope;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.adapter.agentscope.AgentScopeHarnessConfiguration;
import io.saasforge.agent.adapter.agentscope.AgentScopeHarnessFactory;
import io.saasforge.agent.adapter.agentscope.skill.ReleasedAgentSkillRepository;
import io.saasforge.agent.adapter.agentscope.skill.ScopedAgentSkillContext;
import io.saasforge.agent.adapter.agentscope.state.AgentScopeStateCodec;
import io.saasforge.agent.adapter.agentscope.state.ScopedAgentStateStore;
import io.saasforge.agent.application.mcp.AgentMcpSkillContextService;
import io.saasforge.agent.application.runtime.AgentRuntimePolicyException;
import io.saasforge.agent.core.context.AgentSourceReference;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseSkillBinding;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.core.session.AgentSessionLease;
import io.saasforge.agent.core.skill.AgentSkillContent;
import io.saasforge.agent.core.skill.AgentSkillContextPayload;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.agent.port.context.AgentSessionSourcePolicy;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.util.JsonUtils;
import io.agentscope.harness.agent.filesystem.remote.RemoteFilesystem;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import reactor.core.publisher.Flux;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

class AgentScopeSkillContextTest extends AgentScopeRuntimeFixture {
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private static final String PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aN1sAAAAASUVORK5CYII=";
    private static final List<String> WORKSPACE = List.of("workspace");
    private final AgentMcpSkillContextService contexts = mock(AgentMcpSkillContextService.class);
    private final AgentSessionSourcePolicy sources = mock(AgentSessionSourcePolicy.class);
    @Autowired ApplicationContext application;
    @TempDir Path hostWorkspace;

    @Override
    io.saasforge.agent.adapter.agentscope.state.AgentScopeStoreOptions options() {
        // Match the production assembler's quotas; the generic persistence fixture uses 64 KiB.
        return new io.saasforge.agent.adapter.agentscope.state.AgentScopeStoreOptions(
                java.time.Clock.systemUTC(), IDS::incrementAndGet, Instant.now().plusSeconds(600),
                1024 * 1024, 16L * 1024 * 1024, 1000);
    }

    @Test
    void applicationProvidesTheMcpSkillContextService() {
        assertThat(application.getBeansOfType(AgentMcpSkillContextService.class)).hasSize(1);
    }

    @Test
    void nativeLoadIsLazyAndLeaseTakeoverReusesTheStoredExternalSnapshot() throws Exception {
        var invocation = invocation(4);
        var skill = skill(invocation, IDS.incrementAndGet());
        var binding = binding(invocation, "External-private-marker-42");
        var capture = capture(invocation, () -> {});
        var catalog = catalog(invocation, skill, capture);
        assertThat(catalog.getAllSkillNames()).containsExactly("external-guide");
        assertThat(catalog.sourceDependencies(Instant.now().plusSeconds(60))).hasSize(1);
        assertThat(workspace(invocation.lease()).get(WORKSPACE, path(skill))).isNull();
        verifyNoInteractions(contexts);

        var requests = new ArrayList<List<Msg>>();
        var model = governed(invocation, loadingModel(catalog, requests)).withSourceGuard(capture::requireHealthy);
        try (var harness = new AgentScopeHarnessFactory().create(
                configuration(invocation, model, store(invocation.lease())), catalog)) {
            assertThat(harness.call("Use external-guide", runtime(invocation))
                    .block(Duration.ofSeconds(15)).getTextContent()).isEqualTo("done");
        }
        assertThat(requests).hasSize(2);
        assertThat(JsonUtils.getJsonCodec().toJson(requests.getLast()))
                .contains("External-private-marker-42", "External context snapshot");
        verify(contexts).readContent(invocation, invocation.securityContext(), binding);
        verify(sources).register(invocation, List.of(binding.source()));
        assertThat(jdbc.queryForList(
                "select payload from agent_scope_workspace_entry where session_id=?",
                String.class, invocation.lease().sessionId()))
                .isNotEmpty().allSatisfy(payload -> assertThat(payload)
                        .contains("External-private-marker-42"));

        leases.release(invocation.lease());
        var restoredLease = leases.claim(invocation.lease().key(), invocation.run().id(),
                invocation.run().asyncJobId(), TTL).orElseThrow();
        var restored = new AgentScopeInvocation(invocation.run(), restoredLease, invocation.securityContext());
        var unavailable = mock(AgentMcpSkillContextService.class);
        var reopened = new ScopedAgentSkillContext(restored, workspace(restoredLease), () -> unavailable,
                snapshot -> restored.securityContext(), sources, Instant.now().plusSeconds(600), () -> {});
        assertThat(reopened.body(skill)).contains("External-private-marker-42");
        verifyNoInteractions(unavailable);
        try (var files = Files.walk(hostWorkspace)) {
            assertThat(files.filter(Files::isRegularFile).toList()).isEmpty();
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void nativeSkillLoaderReturnsImageReferencesAndStoresBytesOnlyInStoredAttachments(boolean longText) throws Exception {
        var invocation = invocation(4);
        var skill = skill(invocation, IDS.incrementAndGet(), longText ? "B".repeat(30000) : "Use the external reference.");
        var binding = binding(invocation, "Picture source");
        String png = PNG;
        var resource = JSON.createArrayNode();
        resource.addObject().put("uri", "resource://guide").put("mimeType", "image/png").put("blob", png);
        var ref = io.saasforge.agent.core.skill.AgentSkillExternalReference.parse(skill.content().resourceRefs()).getFirst();
        var decoded = new io.saasforge.agent.application.mcp.AgentMcpContextDecoder().decode(ref, resource);
        var payload = new AgentSkillContextPayload((longText ? "E".repeat(60000) : "") + decoded.text(), decoded.attachments());
        when(contexts.readContent(invocation, invocation.securityContext(), binding)).thenReturn(payload);
        var capture = capture(invocation, () -> {});
        var catalog = catalog(invocation, skill, capture);
        var requests = new ArrayList<List<Msg>>();
        try (var harness = new AgentScopeHarnessFactory().create(
                configuration(invocation, loadingModel(catalog, requests), store(invocation.lease())), catalog)) {
            assertThat(harness.call("Use external-guide", runtime(invocation))
                    .block(Duration.ofSeconds(15)).getTextContent()).isEqualTo("done");
        }
        assertThat(requests.getLast().stream().flatMap(message -> message.getContent().stream())
                .filter(io.agentscope.core.message.ToolResultBlock.class::isInstance)
                .map(io.agentscope.core.message.ToolResultBlock.class::cast)
                .flatMap(result -> result.getOutput().stream())
                .filter(io.agentscope.core.message.ImageBlock.class::isInstance)).hasSize(1);
        assertThat(JsonUtils.getJsonCodec().toJson(requests.getLast()))
                .contains("agent-skill://", "image/png").doesNotContain(png);
        assertThat(jdbc.queryForObject("select count(*) from agent_scope_workspace_entry where session_id=?",
                Integer.class, invocation.lease().sessionId())).isEqualTo(2);
        assertThat(jdbc.queryForList("select payload from agent_scope_workspace_entry where session_id=?",
                String.class, invocation.lease().sessionId())).anySatisfy(value -> assertThat(value).contains(png));
        var key = invocation.lease().key();
        assertThat(JsonUtils.getJsonCodec().toJson(store(invocation.lease()).get(key.userKey(), key.sessionKey(),
                "agent_state", AgentState.class).orElseThrow())).contains("agent-skill://").doesNotContain(png);
        try (var files = Files.walk(hostWorkspace)) {
            assertThat(files.filter(Files::isRegularFile).toList()).isEmpty();
        }
    }

    @Test
    void attachmentRestoreRetainsImageAudioAndOpaqueBytesWithoutRereadingSources() {
        var invocation = invocation(4);
        var skill = skill(invocation, IDS.incrementAndGet());
        var image = AgentSkillContextPayload.Attachment.create("image/png", PNG);
        var audio = AgentSkillContextPayload.Attachment.create("audio/wav", java.util.Base64.getEncoder()
                .encodeToString("RIFF0000WAVEfmt ".getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        var binary = AgentSkillContextPayload.Attachment.create("application/octet-stream", "AQIDBA==");
        var binding = binding(invocation, "Media source");
        when(contexts.readContent(invocation, invocation.securityContext(), binding))
                .thenReturn(new AgentSkillContextPayload("Media source", List.of(image, audio, binary)));
        var capture = capture(invocation, () -> {});
        catalog(invocation, skill, capture);
        assertThat(capture.body(skill)).contains("agent-skill://", "BINARY").doesNotContain(PNG, "AQIDBA==");
        assertThat(capture.media(skill)).hasSize(2);
        String prefix = "agent-skill://" + invocation.lease().sessionId() + "/" + skill.id() + "/";
        assertThat(capture.readAttachment(prefix + binary.id())).isEqualTo(binary);
        assertThat(capture.resolveMedia(prefix + image.id()).getData()).isEqualTo(PNG);

        leases.release(invocation.lease());
        var lease = leases.claim(invocation.lease().key(), invocation.run().id(), invocation.run().asyncJobId(), TTL).orElseThrow();
        var restored = new AgentScopeInvocation(invocation.run(), lease, invocation.securityContext());
        var reopened = capture(restored, () -> {});
        catalog(restored, skill, reopened);
        assertThat(reopened.resolveMedia(prefix + image.id()).getData()).isEqualTo(PNG);
        assertThat(reopened.resolveMedia(prefix + audio.id()).getMediaType()).isEqualTo("audio/wav");
        assertThat(reopened.readAttachment(prefix + binary.id())).isEqualTo(binary);
        assertThat(reopened.body(skill)).contains("Media source");
        verify(contexts, times(1)).readContent(invocation, invocation.securityContext(), binding);
        assertThatThrownBy(() -> reopened.resolveMedia(prefix + binary.id())).hasMessage("AGENT_SKILL_CONTEXT_INVALID");
    }

    @Test
    void identicalMediaHasSeparateStoredSnapshotsAcrossTwoAppsAndTwoTenants() {
        long appOne = IDS.incrementAndGet(), appTwo = IDS.incrementAndGet();
        long tenantOne = IDS.incrementAndGet(), tenantTwo = IDS.incrementAndGet();
        long skillId = IDS.incrementAndGet();
        var image = AgentSkillContextPayload.Attachment.create("image/png", PNG);
        String firstReference = null;
        for (long app : List.of(appOne, appTwo)) {
            for (long tenant : List.of(tenantOne, tenantTwo)) {
                var invocation = invocationFor(session(scope(app, tenant)));
                var skill = skill(invocation, skillId);
                var binding = binding(invocation, "Scoped picture");
                when(contexts.readContent(invocation, invocation.securityContext(), binding))
                        .thenReturn(new AgentSkillContextPayload("Scoped picture", List.of(image)));
                var capture = capture(invocation, () -> {});
                catalog(invocation, skill, capture);
                capture.body(skill);
                String reference = "agent-skill://" + invocation.lease().sessionId() + "/" + skillId + "/" + image.id();
                assertThat(capture.resolveMedia(reference).getData()).isEqualTo(PNG);
                assertThat(jdbc.queryForObject("select count(*) from agent_scope_workspace_entry where session_id=?"
                                + " and tenant_id=? and source_app_id=? and payload is not null",
                        Integer.class, invocation.lease().sessionId(), tenant, app)).isEqualTo(2);
                if (firstReference == null) firstReference = reference;
                else {
                    String rejected = firstReference;
                    assertThatThrownBy(() -> capture.resolveMedia(rejected)).hasMessage("AGENT_SKILL_CONTEXT_INVALID");
                }
            }
        }
    }

    @Test
    void revokedSourceIsCheckedBeforeDecodingAttachmentAndMalformedSnapshotsNeverDispatch() {
        var invocation = invocation(4);
        var skill = skill(invocation, IDS.incrementAndGet());
        var image = AgentSkillContextPayload.Attachment.create("image/png", PNG);
        var binding = binding(invocation, "Stored picture");
        when(contexts.readContent(invocation, invocation.securityContext(), binding))
                .thenReturn(new AgentSkillContextPayload("Stored picture", List.of(image)));
        var capture = capture(invocation, () -> {});
        catalog(invocation, skill, capture);
        capture.body(skill);
        String reference = "agent-skill://" + invocation.lease().sessionId() + "/" + skill.id() + "/" + image.id();
        var scoped = workspace(invocation.lease());
        String attachmentPath = ".agentscope/skill-attachments/" + skill.id() + "/" + image.id() + ".json";
        var item = scoped.get(WORKSPACE, attachmentPath);
        var malformed = new java.util.LinkedHashMap<>(item.value());
        malformed.put("base64", "private-invalid-base64");
        scoped.putIfVersion(WORKSPACE, attachmentPath, malformed, item.version());
        var rejected = capture(invocation, () -> { throw new AgentRuntimePolicyException("AGENT_SOURCE_REVOKED"); });
        catalog(invocation, skill, rejected);
        assertThatThrownBy(() -> rejected.resolveMedia(reference)).hasMessage("AGENT_SOURCE_REVOKED");
        var damaged = capture(invocation, () -> {});
        catalog(invocation, skill, damaged);
        assertThatThrownBy(() -> damaged.resolveMedia(reference)).hasMessage("AGENT_SKILL_CONTEXT_UNAVAILABLE")
                .hasMessageNotContaining("private-invalid-base64");
        assertThatThrownBy(damaged::requireHealthy).hasMessage("AGENT_SKILL_CONTEXT_UNAVAILABLE");
    }

    @Test
    void unboundOrUnlistedAttachmentCannotBeResolvedEvenInTheSameSession() {
        var invocation = invocation(4);
        var skill = skill(invocation, IDS.incrementAndGet());
        var image = AgentSkillContextPayload.Attachment.create("image/png", PNG);
        var binding = binding(invocation, "Picture");
        when(contexts.readContent(invocation, invocation.securityContext(), binding))
                .thenReturn(new AgentSkillContextPayload("Picture", List.of(image)));
        var capture = capture(invocation, () -> {});
        capture.body(skill);
        String prefix = "agent-skill://" + invocation.lease().sessionId() + "/" + skill.id() + "/";
        var unbound = capture(invocation, () -> {});
        assertThatThrownBy(() -> unbound.resolveMedia(prefix + image.id())).hasMessage("AGENT_SKILL_CONTEXT_INVALID");
        var bound = capture(invocation, () -> {});
        catalog(invocation, skill, bound);
        assertThatThrownBy(() -> bound.resolveMedia(prefix + "0".repeat(64))).hasMessage("AGENT_SKILL_CONTEXT_INVALID");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void combinedAttachmentLimitsFailBeforeAnyWorkspaceWrite(boolean countLimit) {
        var invocation = invocation(4);
        var skill = skill(invocation, IDS.incrementAndGet());
        var binary = AgentSkillContextPayload.Attachment.create("application/octet-stream",
                java.util.Base64.getEncoder().encodeToString(new byte[countLimit ? 1 : 262144]));
        var binding = binding(invocation, "Large source");
        when(contexts.readContent(invocation, invocation.securityContext(), binding)).thenReturn(
                new AgentSkillContextPayload("Large source", java.util.Collections.nCopies(countLimit ? 17 : 5, binary)));
        var capture = capture(invocation, () -> {});
        assertThatThrownBy(() -> capture.body(skill)).hasMessage("AGENT_SKILL_CONTEXT_TOO_LARGE");
        assertThat(jdbc.queryForObject("select count(*) from agent_scope_workspace_entry where session_id=?",
                Integer.class, invocation.lease().sessionId())).isZero();
    }

    @Test
    void sameSkillIdentifierGetsIndependentSnapshotsInTwoAppsAndTwoTenants() {
        long appOne = IDS.incrementAndGet(), appTwo = IDS.incrementAndGet();
        long tenantOne = IDS.incrementAndGet(), tenantTwo = IDS.incrementAndGet();
        long skillId = IDS.incrementAndGet();
        var invocations = new ArrayList<AgentScopeInvocation>();
        for (long appId : List.of(appOne, appTwo)) {
            for (long tenantId : List.of(tenantOne, tenantTwo)) {
                var invocation = invocationFor(session(scope(appId, tenantId)));
                var skill = skill(invocation, skillId);
                String marker = "source-" + appId + "-" + tenantId;
                binding(invocation, marker);
                assertThat(workspace(invocation.lease()).get(WORKSPACE, path(skill))).isNull();
                assertThat(capture(invocation, () -> {}).body(skill)).contains(marker);
                invocations.add(invocation);
            }
        }
        for (var invocation : invocations) {
            var scoped = invocation.run().scope();
            var skill = skill(invocation, skillId);
            String marker = "source-" + scoped.sourceAppId() + "-" + scoped.tenantId();
            assertThat(workspace(invocation.lease()).get(WORKSPACE, path(skill)).value())
                    .containsEntry("text", marker + "\n");
            assertThat(jdbc.queryForObject(
                    "select count(*) from agent_scope_workspace_entry where session_id=?"
                            + " and tenant_id=? and source_app_id=? and payload is not null",
                    Integer.class, invocation.lease().sessionId(), scoped.tenantId(), scoped.sourceAppId()))
                    .isEqualTo(1);
        }
    }

    @Test
    void requiredSourceFailureRemainsFatalAfterNativeSkillLoaderCatchesTheError() {
        var invocation = invocation(4);
        var skill = skill(invocation, IDS.incrementAndGet());
        var binding = binding(invocation, "unused");
        when(contexts.readContent(invocation, invocation.securityContext(), binding))
                .thenThrow(new IllegalStateException("private transport failure detail"));
        var capture = capture(invocation, () -> {});
        var catalog = catalog(invocation, skill, capture);
        var lease = invocation.lease();
        var key = lease.key();
        var baseline = store(lease);
        long revision = baseline.saveIfVersion(key.userKey(), key.sessionKey(), "agent_state",
                state("Previously accepted state"), 0);
        var guardedStore = new ScopedAgentStateStore(lease, states, new AgentScopeStateCodec(payloadCodec),
                leases, options(), capture::requireHealthy);
        var requests = new ArrayList<List<Msg>>();
        var model = governed(invocation, loadingModel(catalog, requests)).withSourceGuard(capture::requireHealthy);
        try (var harness = new AgentScopeHarnessFactory().create(
                configuration(invocation, model, guardedStore), catalog)) {
            assertThatThrownBy(() -> harness.call("Use external-guide", runtime(invocation))
                    .block(Duration.ofSeconds(15)))
                    .hasMessageContaining("AGENT_SKILL_CONTEXT_UNAVAILABLE")
                    .hasMessageNotContaining("private transport failure detail");
        }
        assertThat(requests).hasSize(1);
        verify(contexts).readContent(invocation, invocation.securityContext(), binding);
        assertThatThrownBy(capture::requireHealthy).hasMessage("AGENT_SKILL_CONTEXT_UNAVAILABLE");
        assertThatThrownBy(() -> guardedStore.save(key.userKey(), key.sessionKey(), "agent_state",
                state("Invalid success after source failure")))
                .hasMessage("AGENT_SKILL_CONTEXT_UNAVAILABLE");
        assertThat(store(lease).getVersioned(key.userKey(), key.sessionKey(), "agent_state", AgentState.class).version())
                .isEqualTo(revision);
        assertThat(text(store(lease).get(key.userKey(), key.sessionKey(), "agent_state", AgentState.class).orElseThrow()))
                .isEqualTo("Previously accepted state");
        assertThat(workspace(lease).get(WORKSPACE, path(skill))).isNull();
        assertThat(count("ai_invocation", invocation, "1=1")).isEqualTo(1);
    }

    @Test
    void currentSourceAuthorizationRunsBeforeDecodingARestoredSnapshot() {
        var invocation = invocation(4);
        var skill = skill(invocation, IDS.incrementAndGet());
        binding(invocation, "Stored source body");
        assertThat(capture(invocation, () -> {}).body(skill)).contains("Stored source body");
        jdbc.update("update agent_scope_workspace_entry set payload=jsonb_set(payload::jsonb,'{value,changed}', '\"tampered\"'::jsonb)::text"
                + " where session_id=?", invocation.lease().sessionId());
        var rejected = new AtomicBoolean();
        var reopened = capture(invocation, () -> {
            rejected.set(true);
            throw new AgentRuntimePolicyException("AGENT_SOURCE_REVOKED");
        });
        assertThatThrownBy(() -> reopened.body(skill)).hasMessage("AGENT_SOURCE_REVOKED");
        assertThat(rejected).isTrue();
        assertThatThrownBy(reopened::requireHealthy).hasMessage("AGENT_SOURCE_REVOKED");
    }

    private AgentMcpSkillContextService.Binding binding(AgentScopeInvocation invocation, String text) {
        var binding = mock(AgentMcpSkillContextService.Binding.class);
        when(binding.source()).thenReturn(new AgentSourceReference("MCP_CONTEXT", IDS.incrementAndGet(), HASH,
                Instant.now().plusSeconds(600)));
        when(contexts.bind(eq(invocation), eq(invocation.securityContext()), any(), any())).thenReturn(binding);
        when(contexts.readContent(invocation, invocation.securityContext(), binding))
                .thenReturn(new AgentSkillContextPayload(text, List.of()));
        return binding;
    }

    private ScopedAgentSkillContext capture(AgentScopeInvocation invocation, Runnable guard) {
        return new ScopedAgentSkillContext(invocation, workspace(invocation.lease()), () -> contexts,
                snapshot -> invocation.securityContext(), sources, Instant.now().plusSeconds(600), guard);
    }

    private AgentSkillRelease skill(AgentScopeInvocation invocation, long id) {
        return skill(invocation, id, "Use the external reference.");
    }

    private AgentSkillRelease skill(AgentScopeInvocation invocation, long id, String body) {
        var refs = JSON.createArrayNode();
        refs.addObject().put("type", "MCP_RESOURCE").put("connectionCode", "registry")
                .put("uri", "resource://guide").put("required", true);
        var now = Instant.now();
        return AgentSkillRelease.stage(id, MetadataOwner.app(invocation.run().scope().sourceAppId()),
                id + 1, 1, new AgentSkillContent(body, refs, JSON.createObjectNode()),
                List.of(), List.of(), "skill-context-" + id, HASH, PrincipalType.SYS_USER, 9001L, now)
                .activate(PrincipalType.SYS_USER, 9001L, now);
    }

    private ReleasedAgentSkillRepository catalog(AgentScopeInvocation invocation, AgentSkillRelease skill,
            ScopedAgentSkillContext capture) {
        var scoped = invocation.run().scope();
        var access = MetadataOwner.tenant(scoped.sourceAppId(), scoped.tenantId());
        var release = mock(AgentRelease.class);
        when(release.scope()).thenReturn(MetadataOwner.app(scoped.sourceAppId()));
        when(release.id()).thenReturn(invocation.run().agentReleaseId());
        when(release.skillBindings()).thenReturn(List.of(new AgentReleaseSkillBinding(skill.id(),
                new AgentSkillRef("external-guide", 1), skill.contentHash())));
        var repository = mock(AgentSkillReleaseRepository.class);
        when(repository.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(access), skill.id())).thenReturn(Optional.of(skill));
        when(repository.findVisibleByDefinitionCodeAndReleaseNo(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(skill.scope()), "external-guide", 1))
                .thenReturn(Optional.of(skill));
        var catalog = new ReleasedAgentSkillRepository(access, release, repository)
                .withContext(invocation::securityContext, capture::body).withMedia(capture::media);
        capture.bindSkills(catalog.sourceDependencies(Instant.now().plusSeconds(600)));
        return catalog;
    }

    private AgentScopeHarnessConfiguration configuration(AgentScopeInvocation invocation, Model model,
            ScopedAgentStateStore stateStore) {
        return new AgentScopeHarnessConfiguration("skill-context-fixture", "Use the declared skill.", model,
                new Toolkit(), stateStore, new RemoteFilesystem(workspace(invocation.lease()), WORKSPACE),
                hostWorkspace, 4);
    }

    private static Model loadingModel(ReleasedAgentSkillRepository catalog, List<List<Msg>> requests) {
        return new Model() {
            public String getModelName() { return "fixture-model"; }
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                requests.add(List.copyOf(messages));
                if (requests.size() == 1) {
                    Map<String, Object> arguments = Map.of("skillId", catalog.getSkill("external-guide").getSkillId(),
                            "path", "SKILL.md");
                    return Flux.just(ChatResponse.builder().content(List.of(ToolUseBlock.builder()
                            .id("load-external").name("load_skill_through_path").input(arguments)
                            .content(JsonUtils.getJsonCodec().toJson(arguments)).build()))
                            .usage(new ChatUsage(5, 3, 0)).build());
                }
                return Flux.just(ChatResponse.builder().content(List.of(TextBlock.builder().text("done").build()))
                        .usage(new ChatUsage(5, 3, 0)).build());
            }
        };
    }

    private AgentScopeInvocation invocationFor(AgentSessionLease lease) {
        var scoped = lease.key().scope();
        var current = new SecurityContext(new TenantContext(scoped.tenantId(), "test", "ORGANIZATION", "Test", 1),
                new AppContext(scoped.sourceAppId(), "test", "Test", 1),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 9001L, "Fixture", "INTERNAL"), Set.of(), Set.of("fixture.write"),
                List.of(), "test-trace").withSessionId(9002L);
        return new AgentScopeInvocation(runs.findById(scoped, lease.runId()).orElseThrow(), lease, current);
    }

    private static RuntimeContext runtime(AgentScopeInvocation invocation) {
        return RuntimeContext.builder().userId(invocation.lease().key().userKey())
                .sessionId(invocation.lease().key().sessionKey()).build();
    }

    private static String path(AgentSkillRelease skill) {
        return ".agentscope/skill-context/" + skill.id() + ".json";
    }
}
