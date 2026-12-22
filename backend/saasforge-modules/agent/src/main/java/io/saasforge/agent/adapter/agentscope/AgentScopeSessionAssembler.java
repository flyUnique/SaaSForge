package io.saasforge.agent.adapter.agentscope;


import io.saasforge.agent.adapter.agentscope.context.AgentScopeContextMiddleware;
import io.saasforge.agent.adapter.agentscope.context.AgentScopeSourceGuard;
import io.saasforge.agent.adapter.agentscope.skill.ReleasedAgentSkillRepository;
import io.saasforge.agent.adapter.agentscope.skill.ScopedAgentSkillContext;
import io.saasforge.agent.adapter.agentscope.model.GovernedAgentScopeModel;
import io.saasforge.agent.adapter.agentscope.tool.AgentScopeCapabilityTool;
import io.saasforge.agent.application.mcp.AgentMcpSkillContextService;
import io.saasforge.agent.adapter.agentscope.state.AgentScopeStateCodec;
import io.saasforge.agent.adapter.agentscope.state.AgentScopeStoreOptions;
import io.saasforge.agent.adapter.agentscope.state.ScopedAgentStateStore;
import io.saasforge.agent.adapter.agentscope.stream.AgentScopeEventProjector;
import io.saasforge.agent.adapter.agentscope.stream.AgentScopeOutputMiddleware;
import io.saasforge.agent.adapter.agentscope.stream.ScopedAgentOutputEventSink;
import io.saasforge.agent.adapter.agentscope.workspace.ScopedWorkspaceStore;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentNativeOutputMapper;
import io.saasforge.agent.adapter.persistence.mybatis.session.AgentScopeStateMapper;
import io.saasforge.agent.adapter.persistence.mybatis.session.AgentScopeWorkspaceMapper;
import io.saasforge.agent.application.runtime.AgentMetadataSourceValidator;
import io.saasforge.agent.application.runtime.AgentNativeInputService;
import io.saasforge.agent.application.runtime.AgentRuntimePolicyException;
import io.saasforge.agent.core.context.AgentSourceReference;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.run.AgentExecutionPurpose;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.port.context.AgentSessionSourcePolicy;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentRunEventRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Base64Source;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.ImageBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.URLSource;
import io.agentscope.core.model.Model;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.filesystem.remote.RemoteFilesystem;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

/** All SDK objects are built from trusted frozen release metadata and the current session lease. */
public final class AgentScopeSessionAssembler implements AgentScopeExecutionSession.Factory {
    private final AgentReleaseRepository releases;
    private final AgentSkillReleaseRepository skills;
    private final AgentScopeStateMapper states;
    private final AgentScopeWorkspaceMapper workspaces;
    private final AgentSessionLeaseRepository leases;
    private final AgentSessionSourcePolicy sources;
    private final AgentCurrentSecurityContextResolver identities;
    private final AgentPayloadCodec payloadCodec;
    private final AgentNativeInputService inputs;
    private final Function<AgentScopeInvocation, Model> models;
    private final Function<AgentScopeInvocation, Toolkit> toolkits;
    private final AgentScopeHarnessFactory harnesses;
    private final AgentNativeOutputMapper receipts;
    private final AgentRunRepository runs;
    private final AgentRunEventRepository events;
    private final Supplier<Long> ids;
    private final Clock clock;
    private Supplier<List<io.saasforge.agent.port.runtime.AgentProvisionalOutputObserver>>
            observers = List::of;

    public AgentScopeSessionAssembler(
            AgentReleaseRepository releases,
            AgentSkillReleaseRepository skills,
            AgentScopeStateMapper states,
            AgentScopeWorkspaceMapper workspaces,
            AgentSessionLeaseRepository leases,
            AgentSessionSourcePolicy sources,
            AgentCurrentSecurityContextResolver identities,
            AgentPayloadCodec payloadCodec,
            AgentNativeInputService inputs,
            Function<AgentScopeInvocation, Model> models,
            Function<AgentScopeInvocation, Toolkit> toolkits,
            AgentScopeHarnessFactory harnesses,
            AgentNativeOutputMapper receipts,
            AgentRunRepository runs,
            AgentRunEventRepository events,
            Supplier<Long> ids,
            Clock clock) {
        this.releases = releases;
        this.skills = skills;
        this.states = states;
        this.workspaces = workspaces;
        this.leases = leases;
        this.sources = sources;
        this.identities = identities;
        this.payloadCodec = payloadCodec;
        this.inputs = inputs;
        this.models = models;
        this.toolkits = toolkits;
        this.harnesses = harnesses;
        this.receipts = receipts;
        this.runs = runs;
        this.events = events;
        this.ids = ids;
        this.clock = clock;
    }

    private Supplier<AgentMcpSkillContextService> mcpContexts = () -> null;

    public AgentScopeSessionAssembler withMcpContexts(Supplier<AgentMcpSkillContextService> contexts) {
        this.mcpContexts = java.util.Objects.requireNonNull(contexts);
        return this;
    }

    public AgentScopeSessionAssembler withOutputObservers(
            Supplier<List<io.saasforge.agent.port.runtime.AgentProvisionalOutputObserver>>
                    observers) {
        this.observers = java.util.Objects.requireNonNull(observers);
        return this;
    }

    @Override
    public AgentScopeExecutionSession open(
            AgentScopeInvocation invocation, boolean firstExecution) {
        var current = identities.resolve(invocation.run().identitySnapshot());
        invocation.requireCurrentIdentity(current);
        var scope = invocation.run().scope();
        var metadata = MetadataOwner.tenant(scope.sourceAppId(), scope.tenantId());
        var release = releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(metadata), invocation.run().agentReleaseId()).orElseThrow();
        if ((release.status() != AgentReleaseStatus.ACTIVE
                        && !(release.status() == AgentReleaseStatus.STAGED
                                && invocation.run().executionPurpose()
                                        != AgentExecutionPurpose.PRODUCTION))
                || !release.content()
                        .allowedPrincipalTypes()
                        .contains(current.actor().actorType())
                || !release.content().allowedAuthenticationMethods().contains(current.authMethod()))
            throw new AgentRuntimePolicyException("AGENT_RELEASE_NOT_EXECUTABLE");
        // A conservative session bound also covers retained tool arguments/results and approval
        // data.
        var retention = release.content().retentionPolicy();
        var ttl =
                List.of(
                                Duration.ofDays(1),
                                retention.messageContent(),
                                retention.toolArguments(),
                                retention.toolResult(),
                                retention.approvalFrozenArguments())
                        .stream()
                        .min(Comparator.naturalOrder())
                        .orElseThrow();
        var expires = invocation.run().createdAt().plus(ttl);
        var sourceGuard = new AgentScopeSourceGuard(invocation, sources, identities);
        var contextRef = new java.util.concurrent.atomic.AtomicReference<ScopedAgentSkillContext>();
        Runnable guard = () -> {
            var capture = contextRef.get();
            if (capture == null) sourceGuard.run();
            else capture.requireHealthy();
        };
        var options =
                new AgentScopeStoreOptions(
                        clock,
                        ids,
                        expires,
                        AgentScopeStateCodec.MAX_STATE_BYTES,
                        16 * 1024 * 1024L,
                        1000);
        var codec = new AgentScopeStateCodec(payloadCodec);
        var store =
                new ScopedAgentStateStore(
                        invocation.lease(), states, codec, leases, options, guard);
        var workspace =
                new ScopedWorkspaceStore(
                        invocation.lease(), workspaces, codec, leases, options, guard);
        var capture = new ScopedAgentSkillContext(invocation, workspace, mcpContexts,
                identities, sources, expires, sourceGuard);
        contextRef.set(capture);
        var skillCatalog = new ReleasedAgentSkillRepository(metadata, release, skills)
                .withContext(() -> {
                    var identity = identities.resolve(invocation.run().identitySnapshot());
                    invocation.requireCurrentIdentity(identity);
                    return identity;
                }, capture::body).withMedia(capture::media);
        var dependencies = new ArrayList<>(skillCatalog.sourceDependencies(expires));
        capture.bindSkills(dependencies);
        dependencies.add(
                new AgentSourceReference(
                        "AGENT_RELEASE",
                        release.id(),
                        AgentMetadataSourceValidator.releaseVersion(release),
                        expires));
        sources.register(invocation, dependencies);
        guard.run();
        Model model = models.apply(invocation);
        boolean imagesSupported = model instanceof GovernedAgentScopeModel governed && governed.supportsImageInput();
        if (model instanceof GovernedAgentScopeModel governed) {
            model = governed.withSourceGuard(guard).withMediaResolver(reference -> {
                if (!reference.startsWith("agent-input://")) { return capture.resolveMedia(reference); }
                var image = inputs.resolveImage(invocation, reference);
                return new Base64Source(image.contentType(), Base64.getEncoder().encodeToString(image.bytes()));
            });
        }
        Toolkit toolkit = toolkits.apply(invocation);
        for (var name : toolkit.getToolNames()) {
            if (toolkit.getTool(name) instanceof AgentScopeCapabilityTool capability)
                capability.withSourceGuard(guard);
        }
        var input = new ArrayList<Msg>();
        if (firstExecution) {
            var prepared = inputs.prepare(invocation);
            prepared.supplements()
                    .forEach(
                            text ->
                                    input.add(
                                            Msg.builder()
                                                    .role(MsgRole.USER)
                                                    .textContent(text)
                                                    .build()));
            var content = new ArrayList<ContentBlock>();
            content.add(TextBlock.builder().text(prepared.input()).build());
            for (var attachment : inputs.attachments(invocation, prepared, imagesSupported)) {
                content.add(TextBlock.builder().text(attachment.text()).build());
                if (attachment.imageReference() != null) {
                    content.add(new ImageBlock(new URLSource(attachment.imageReference())));
                }
            }
            input.add(Msg.builder().role(MsgRole.USER).content(content).build());
        }
        var sink =
                new ScopedAgentOutputEventSink(
                        invocation,
                        guard,
                        leases,
                        receipts,
                        runs,
                        events,
                        payloadCodec,
                        ids,
                        clock,
                        observers.get());
        var projector =
                new AgentScopeEventProjector(
                        invocation.run().id(),
                        guard,
                        event -> sink.append(scope, event),
                        AgentScopeStructuredOutput::display);
        var output = new AgentScopeOutputMiddleware(invocation, receipts, projector);
        var context = new AgentScopeContextMiddleware(invocation, sources, guard, List.of(), null);
        var harness =
                harnesses.create(
                        new AgentScopeHarnessConfiguration(
                                "agent_" + release.id(),
                                release.content().systemInstruction(),
                                model,
                                toolkit,
                                store,
                                new RemoteFilesystem(workspace, List.of("workspace")),
                                Path.of("/workspace"),
                                // Native resumption starts at acting and consumes one SDK
                                // iteration before its first model call. The platform still
                                // meters model turns across the entire run.
                                release.content().maxModelTurns() + (firstExecution ? 0 : 1)),
                        skillCatalog.getAllSkillNames().isEmpty() ? null : skillCatalog,
                        context,
                        List.of(output));
        return new AgentScopeExecutionSession(
                harness,
                store,
                RuntimeContext.builder()
                        .userId(invocation.lease().key().userKey())
                        .sessionId(invocation.lease().key().sessionKey())
                        .build(),
                input,
                true);
    }
}
