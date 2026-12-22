package io.saasforge.agent.application.runtime;

import io.saasforge.agent.core.context.AgentSourceReference;
import io.saasforge.agent.core.payload.AgentPayloadContexts;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.run.AgentRunStep;
import io.saasforge.agent.core.run.AgentRunStepType;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.core.thread.AgentMessage;
import io.saasforge.agent.port.context.AgentContextSupplementPort;
import io.saasforge.agent.port.context.AgentInputAttachmentPort;
import io.saasforge.agent.port.context.AgentContextSupplementRequest;
import io.saasforge.agent.port.context.AgentSessionSourcePolicy;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import io.saasforge.ai.port.AiMessage;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Captures only the new input and authorized sources; conversation history belongs to AgentScope.
 */
public final class AgentNativeInputService {
    public record PreparedInput(String input, List<String> supplements) {
        public PreparedInput {
            supplements = List.copyOf(supplements);
        }
    }

    private final AgentRunRepository runs;
    private final AgentMessageRepository messages;
    private final AgentRunStepRepository steps;
    private final AgentSessionLeaseRepository leases;
    private final AgentSessionSourcePolicy sources;
    private final AgentCurrentSecurityContextResolver identities;
    private final AgentPayloadCodec payloadCodec;
    private final List<AgentContextSupplementPort> supplements;
    private final List<AgentInputAttachmentPort> attachments;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final long maxBytes;

    public AgentNativeInputService(AgentRunRepository runs, AgentMessageRepository messages, AgentRunStepRepository steps,
            AgentSessionLeaseRepository leases, AgentSessionSourcePolicy sources, AgentCurrentSecurityContextResolver identities,
            AgentPayloadCodec payloadCodec, List<AgentContextSupplementPort> supplements, Supplier<Long> ids,
            Clock clock, long maxBytes) {
        this(runs, messages, steps, leases, sources, identities, payloadCodec, supplements, List.of(), ids, clock, maxBytes);
    }

    public AgentNativeInputService(
            AgentRunRepository runs,
            AgentMessageRepository messages,
            AgentRunStepRepository steps,
            AgentSessionLeaseRepository leases,
            AgentSessionSourcePolicy sources,
            AgentCurrentSecurityContextResolver identities,
            AgentPayloadCodec payloadCodec,
            List<AgentContextSupplementPort> supplements,
            List<AgentInputAttachmentPort> attachments,
            Supplier<Long> ids,
            Clock clock,
            long maxBytes) {
        this.runs = runs;
        this.messages = messages;
        this.steps = steps;
        this.leases = leases;
        this.sources = sources;
        this.identities = identities;
        this.payloadCodec = payloadCodec;
        this.supplements = List.copyOf(supplements);
        this.attachments = List.copyOf(attachments);
        this.ids = ids;
        this.clock = clock;
        if (maxBytes <= 0) throw new IllegalArgumentException("AGENT_CONTEXT_LIMIT_INVALID");
        this.maxBytes = maxBytes;
    }

    public List<AgentInputAttachmentPort.Attachment> attachments(AgentScopeInvocation invocation, PreparedInput input,
            boolean imagesSupported) {
        if (attachments.isEmpty()) { return List.of(); }
        var current = identities.resolve(invocation.run().identitySnapshot());
        invocation.requireCurrentIdentity(current);
        sources.requireAccessible(current, invocation.lease().key());
        var projection = attachments.stream().flatMap(port ->
                port.list(invocation.run(), current, invocation.lease().sessionId(), imagesSupported).stream()).toList();
        if (projection.isEmpty()) { return projection; }
        long used = input.input().getBytes(StandardCharsets.UTF_8).length
                + input.supplements().stream().mapToLong(text -> text.getBytes(StandardCharsets.UTF_8).length).sum()
                + projection.stream().mapToLong(file -> file.text().getBytes(StandardCharsets.UTF_8).length).sum();
        if (used > maxBytes) { throw new AgentRuntimePolicyException("AGENT_CONTEXT_TOO_LARGE"); }
        return projection;
    }

    public AgentInputAttachmentPort.Image resolveImage(AgentScopeInvocation invocation, String reference) {
        var current = identities.resolve(invocation.run().identitySnapshot());
        invocation.requireCurrentIdentity(current);
        sources.requireAccessible(current, invocation.lease().key());
        return attachments.stream()
                .map(port -> port.resolveImage(invocation.run(), current, invocation.lease().sessionId(), reference))
                .filter(java.util.Objects::nonNull).findFirst()
                .orElseThrow(() -> new AgentRuntimePolicyException("AGENT_MEDIA_SOURCE_INVALID"));
    }

    public PreparedInput prepare(AgentScopeInvocation invocation) {
        var current = identities.resolve(invocation.run().identitySnapshot());
        invocation.requireCurrentIdentity(current);
        sources.requireAccessible(current, invocation.lease().key());
        AgentMessage message =
                leases.withActiveLease(
                        invocation.lease(),
                        () -> {
                            requireRunning(invocation);
                            var input =
                                    messages.findById(
                                                    invocation.run().scope(),
                                                    invocation.run().inputMessageId())
                                            .orElseThrow();
                            new AgentMessageSourceValidator(messages, clock)
                                    .requireAccessible(
                                            current, invocation.lease().key(), reference(input));
                            return input;
                        });
        sources.register(invocation, List.of(reference(message)));
        var plain =
                payloadCodec.decode(
                        AgentPayloadContexts.messageContent(message.scope(), message.id()),
                        message.storedContent());
        String query =
                plain.isTextual()
                        ? plain.asText()
                        : plain.path("text").isTextual()
                                ? plain.path("text").asText()
                                : plain.toString();
        long used = query.getBytes(StandardCharsets.UTF_8).length;
        if (used > maxBytes) throw new AgentRuntimePolicyException("AGENT_CONTEXT_TOO_LARGE");
        if (supplements.isEmpty()) return new PreparedInput(query, List.of());
        var observation =
                leases.withActiveLease(
                        invocation.lease(),
                        () -> {
                            requireRunning(invocation);
                            var step =
                                    AgentRunStep.pending(
                                                    ids.get(),
                                                    invocation.run().scope(),
                                                    invocation.run().id(),
                                                    steps.nextObservationNumber(
                                                            invocation.run().scope(),
                                                            invocation.run().id()),
                                                    AgentRunStepType.CONTEXT,
                                                    "native-context:" + invocation.run().id(),
                                                    clock.instant())
                                            .start(clock.instant());
                            steps.insert(step);
                            return step;
                        });
        var request =
                new AgentContextSupplementRequest(
                        invocation.run().scope(),
                        invocation.run().threadId(),
                        invocation.run().id(),
                        invocation.run().agentReleaseId(),
                        observation.id(),
                        current,
                        query,
                        maxBytes - used);
        var content = new ArrayList<String>();
        try {
            for (var supplement : supplements) {
                var items = List.copyOf(supplement.supplement(request));
                for (var item : items) {
                    used += item.content().getBytes(StandardCharsets.UTF_8).length;
                    if (used > maxBytes)
                        throw new AgentRuntimePolicyException("AGENT_CONTEXT_TOO_LARGE");
                    content.add(item.content());
                }
                supplement.retain(
                        request.scope(),
                        request.runId(),
                        request.modelObservationId(),
                        current,
                        items.stream().map(item -> AiMessage.userText(item.content())).toList());
                var dependencies = supplement.sourceDependencies(request);
                if (!items.isEmpty() && dependencies.isEmpty())
                    throw new AgentRuntimePolicyException("AGENT_CONTEXT_LINEAGE_REQUIRED");
                sources.register(invocation, dependencies);
            }
            sources.requireAccessible(
                    identities.resolve(invocation.run().identitySnapshot()),
                    invocation.lease().key());
            finish(invocation, observation, true);
            return new PreparedInput(query, content);
        } catch (RuntimeException failure) {
            try {
                finish(invocation, observation, false);
            } catch (RuntimeException secondary) {
                failure.addSuppressed(secondary);
            }
            throw failure;
        }
    }

    private AgentSourceReference reference(AgentMessage message) {
        return new AgentSourceReference(
                "AGENT_MESSAGE",
                message.id(),
                message.contentFingerprint().digest(),
                message.retentionExpiresAt());
    }

    private void requireRunning(AgentScopeInvocation invocation) {
        invocation.requireCurrentIdentity(identities.resolve(invocation.run().identitySnapshot()));
        var run =
                runs.findByIdForUpdate(invocation.run().scope(), invocation.run().id())
                        .orElseThrow();
        if (run.status() != AgentRunStatus.RUNNING || !run.deadlineAt().isAfter(clock.instant()))
            throw new AgentRuntimePolicyException("AGENT_RUN_NOT_ACTIVE");
    }

    private void finish(
            AgentScopeInvocation invocation, AgentRunStep observation, boolean succeeded) {
        leases.withActiveLease(
                invocation.lease(),
                () -> {
                    requireRunning(invocation);
                    var next =
                            succeeded
                                    ? observation.succeed(clock.instant())
                                    : observation.fail(
                                            "AGENT_CONTEXT_CAPTURE_FAILED", clock.instant());
                    if (!steps.updateIfVersionMatches(next, observation.versionNo()))
                        throw new AgentRuntimePolicyException("AGENT_CONTEXT_STATE_CONFLICT");
                    return null;
                });
    }
}
