package io.saasforge.app.credential.mcp;

import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.mcp.AgentMcpAuthentication;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.session.AgentSessionConflictException;
import io.saasforge.agent.application.runtime.AgentRuntimePolicyException;
import io.saasforge.agent.port.mcp.AgentMcpCredentialManager;
import io.saasforge.agent.port.mcp.AgentMcpCredentialResolver;
import io.saasforge.agent.port.mcp.AgentMcpExecution;
import io.saasforge.app.agent.mcp.AgentMcpClientException;
import io.saasforge.app.agent.mcp.AgentMcpNetworkPolicy;
import io.saasforge.error.ErrorType;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.function.BiFunction;

import static io.saasforge.app.credential.mcp.AgentMcpCredentialPolicy.consumer;
import static io.saasforge.app.credential.mcp.AgentMcpCredentialPolicy.owns;
import static io.saasforge.app.credential.mcp.AgentMcpCredentialPolicy.policy;
import static io.saasforge.app.credential.mcp.AgentMcpCredentialPolicy.purpose;
import static io.saasforge.app.credential.mcp.AgentMcpCredentialPolicy.scheme;
import static io.saasforge.app.credential.mcp.AgentMcpCredentialPolicy.scope;

public final class ManagedAgentMcpCredentials implements AgentMcpCredentialResolver, AgentMcpCredentialManager {
    private final AgentMcpCredentialSlots slots;
    private final AgentMcpCredentialAuthority authority;
    private final CredentialRepository records;
    private final CredentialBindingRepository bindings;
    private final CredentialBindingService bindingService;
    private final CredentialAccessService access;
    private final TransactionOperations transactions;
    private final Clock clock;

    public ManagedAgentMcpCredentials(AgentMcpCredentialSlots slots, AgentMcpCredentialAuthority authority,
            CredentialRepository records, CredentialBindingRepository bindings, CredentialBindingService bindingService,
            CredentialAccessService access, TransactionOperations transactions, Clock clock) {
        this.slots = slots;
        this.authority = authority;
        this.records = records;
        this.bindings = bindings;
        this.bindingService = bindingService;
        this.access = access;
        this.transactions = transactions;
        this.clock = clock;
    }

    @Override
    public void replace(SecurityContext original, AgentMcpConnection previous, AgentMcpConnection current,
            List<AgentMcpAuthentication.Selection> selections) {
        boolean sameConfiguration = previous != null && previous.securityRevision() == current.securityRevision();
        if (selections == null && sameConfiguration) return;
        if (!sameConfiguration) {
            try {
                AgentMcpNetworkPolicy.validateConfiguration(current);
            } catch (AgentMcpClientException invalid) {
                throw new CredentialException(ErrorType.BAD_REQUEST, invalid.getMessage());
            }
        }
        var existing = previous == null ? List.<AgentMcpCredentialSlots.Slot>of() : slots.find(previous);
        if (existing.isEmpty() && (selections == null || selections.isEmpty())) return;
        var context = authority.require(original, AgentMcpCredentialAuthority.MANAGE);
        var owner = scope(current);
        Map<AgentMcpCredentialSlots.Slot, CredentialBinding> previousBindings = new LinkedHashMap<>();
        for (var slot : existing) {
            previousBindings.put(slot, bindings.find(owner, slot.bindingId()).filter(binding -> owns(previous, slot, binding))
                    .orElseThrow(AgentMcpCredentialAuthority::denied));
        }
        var previousSelections = previousBindings.entrySet().stream().map(entry -> new AgentMcpAuthentication.Selection(
                entry.getKey().header(), entry.getKey().scheme(), entry.getValue().credentialId())).toList();
        var next = selections == null ? previousSelections : selections.stream()
                .sorted(Comparator.comparing(AgentMcpAuthentication.Selection::header)).toList();
        if (sameConfiguration && previousSelections.equals(next)) return;
        // Connection is already locked by its service. Acquire all affected vault roots in stable order.
        var credentials = new TreeSet<Long>();
        previousBindings.values().forEach(binding -> credentials.add(binding.credentialId()));
        next.forEach(selection -> credentials.add(selection.credentialId()));
        credentials.forEach(id -> records.findForUpdate(owner, id).orElseThrow(AgentMcpCredentialAuthority::denied));
        for (var entry : previousBindings.entrySet()) {
            var binding = entry.getValue();
            bindingService.unbindScoped(context, owner, binding.id(), binding.versionNo());
            slots.remove(previous, entry.getKey());
        }
        for (var selection : next) {
            var slot = new AgentMcpCredentialSlots.Slot(selection.header(), selection.scheme(), null);
            slots.insert(current, slot);
            var binding = bindingService.bindScoped(context, new BindCredentialCommand(owner, selection.credentialId(), owner,
                    consumer(current), purpose(slot.header()), policy(current, slot.header(), slot.scheme()),
                    scheme(slot.scheme()), null));
            slots.attach(current, slot, binding.id());
        }
    }

    @Override
    public List<AgentMcpAuthentication.View> view(SecurityContext original, AgentMcpConnection connection) {
        var configured = slots.find(connection);
        if (configured.isEmpty()) return List.of();
        boolean visible;
        try {
            var current = authority.require(original, AgentMcpCredentialAuthority.READ);
            visible = authority.allowed(current, "credential:record:read", "credential:record");
        } catch (ApplicationException denied) {
            visible = false;
        }
        final boolean reveal = visible;
        return configured.stream().map(slot -> new AgentMcpAuthentication.View(slot.header(), slot.scheme(),
                reveal ? bindings.find(scope(connection), slot.bindingId()).filter(binding -> owns(connection, slot, binding))
                        .map(CredentialBinding::credentialId).orElse(null) : null)).toList();
    }

    @Override
    public String credentialRevision(AgentMcpConnection connection) {
        return revision(facts(connection));
    }

    @Override
    public void requireDiscoveryAuthority(AgentMcpConnection connection, AgentMcpExecution.Discovery discovery) {
        authority.execution(new AgentMcpCredentialAuthority.Proof(connection, discovery, "none"));
    }

    @Override
    public Session admit(AgentMcpConnection connection, AgentMcpExecution source, Duration timeout) {
        var accepted = facts(connection);
        String actualRevision = revision(accepted);
        String expectedRevision = switch (source) {
            case AgentMcpExecution.Discovery discovery -> discovery.credentialRevision();
            case AgentMcpExecution.Installation installation -> installation.credentialRevision();
            case AgentMcpExecution.Tool tool -> tool.credentialRevision();
            case AgentMcpExecution.Skill skill -> skill.credentialRevision();
            case null -> null;
        };
        if (expectedRevision != null && !actualRevision.equals(expectedRevision)) throw stale();
        try {
            Instant deadline = clock.instant().plus(timeout);
            // Legacy standalone tools have neither a native invocation nor an external execution proof.
            if (accepted.isEmpty() && source instanceof AgentMcpExecution.Tool tool
                    && tool.command().invocation() == null && tool.command().externalAuthority() == null) {
                source = null;
            }
            var proof = new AgentMcpCredentialAuthority.Proof(connection, source, actualRevision);
            var execution = source != null || !accepted.isEmpty() ? authority.execution(proof) : null;
            return new ManagedSession(proof, execution, accepted, deadline);
        } catch (ApplicationException | SecurityException | AgentSessionConflictException | AgentRuntimePolicyException rejected) {
            throw new AgentMcpClientException("MCP_CREDENTIAL_AUTHORITY_DENIED");
        }
    }

    private List<Frozen> facts(AgentMcpConnection connection) {
        var owner = scope(connection);
        var configured = slots.find(connection);
        if (configured.size() > AgentMcpAuthentication.MAX_HEADERS) throw stale();
        return configured.stream().map(slot -> {
            if (slot.bindingId() == null) throw stale();
            var binding = bindings.find(owner, slot.bindingId()).filter(value -> owns(connection, slot, value)
                    && value.status() == CredentialBinding.Status.ACTIVE).orElseThrow(ManagedAgentMcpCredentials::stale);
            var credential = records.find(owner, binding.credentialId()).filter(root -> root.status() == CredentialStatus.ACTIVE
                    && root.kind() == binding.scheme().kind() && root.policyGeneration() == binding.policyGeneration()
                    && (root.expiresAt() == null || clock.instant().isBefore(root.expiresAt())))
                    .orElseThrow(ManagedAgentMcpCredentials::stale);
            return new Frozen(slot, binding.id(), binding.versionNo(), binding.bindingGeneration(),
                    credential.id(), credential.versionNo(), credential.policyGeneration(), credential.currentVersion());
        }).toList();
    }

    private static String revision(List<Frozen> facts) {
        return facts.isEmpty() ? "none" : AgentCanonicalJson.sha256Value(facts);
    }

    private final class ManagedSession implements Session {
        private final AgentMcpCredentialAuthority.Proof proof;
        private final CredentialExecution.App execution;
        private final List<Frozen> accepted;
        private final Instant deadline;

        private ManagedSession(AgentMcpCredentialAuthority.Proof proof, CredentialExecution.App execution,
                List<Frozen> accepted, Instant deadline) {
            this.proof = proof;
            this.execution = execution;
            this.accepted = accepted;
            this.deadline = deadline;
        }

        @Override
        public <T> T dispatch(Duration remaining, BiFunction<Map<String, String>, Duration, T> wire) {
            Instant rpcDeadline = clock.instant().plus(remaining);
            if (deadline.isBefore(rpcDeadline)) rpcDeadline = deadline;
            if (accepted.isEmpty()) {
                Instant protocolDeadline = rpcDeadline;
                Instant expires;
                try {
                    expires = transactions.execute(status -> authority.withConnection(proof, protocolDeadline, (current, ownerDeadline) -> {
                        if (!slots.find(current).isEmpty()) throw stale();
                        return ownerDeadline;
                    }));
                } catch (ApplicationException | SecurityException | AgentSessionConflictException | AgentRuntimePolicyException rejected) {
                    throw new AgentMcpClientException("MCP_CREDENTIAL_AUTHORITY_DENIED");
                }
                return wire.apply(Map.of(), timeUntil(expires));
            }
            var connection = proof.expected();
            var owner = scope(connection);
            final Instant expires = rpcDeadline;
            var requests = accepted.stream().map(fact -> new CredentialAccessService.MaterialRequest(
                    new CredentialUseContext(owner, owner, consumer(connection), purpose(fact.slot().header()),
                            policy(connection, fact.slot().header(), fact.slot().scheme()), expires, execution,
                            fact.bindingGeneration()), fact.bindingId(), fact::requireCurrent)).toList();
            try (var bundle = access.openMaterials(requests)) {
                Map<String, String> headers = new LinkedHashMap<>();
                for (var fact : accepted) {
                    var material = bundle.entry(fact.bindingId()).material();
                    String value = switch (material) {
                        case CredentialMaterial.BearerToken token -> "Bearer " + token.token();
                        case CredentialMaterial.ApiKey key -> key.key();
                        default -> throw stale();
                    };
                    headers.put(fact.slot().header(), value);
                }
                bundle.permit().consume();
                return wire.apply(headers, timeUntil(bundle.permit().expiresAt()));
            } catch (ApplicationException | SecurityException | AgentSessionConflictException | AgentRuntimePolicyException rejected) {
                throw new AgentMcpClientException("MCP_CREDENTIAL_AUTHORITY_DENIED");
            }
        }
    }

    private Duration timeUntil(Instant expires) {
        var remaining = Duration.between(clock.instant(), expires);
        if (remaining.isZero() || remaining.isNegative()) throw new AgentMcpClientException("MCP_DEADLINE_EXCEEDED");
        return remaining;
    }

    private record Frozen(AgentMcpCredentialSlots.Slot slot, Long bindingId, long bindingCas, long bindingGeneration,
            Long credentialId, long credentialCas, long policyGeneration, long materialVersion) {
        void requireCurrent(CredentialRecord credential, CredentialBinding binding) {
            if (!Objects.equals(credentialId, credential.id()) || credentialCas != credential.versionNo()
                    || policyGeneration != credential.policyGeneration() || materialVersion != credential.currentVersion()
                    || !Objects.equals(bindingId, binding.id()) || bindingCas != binding.versionNo()
                    || bindingGeneration != binding.bindingGeneration()) {
                throw new CredentialException(ErrorType.CONFLICT, "MCP_CREDENTIAL_SESSION_STALE");
            }
        }
    }

    private static AgentMcpClientException stale() {
        return new AgentMcpClientException("MCP_CREDENTIAL_UNAVAILABLE");
    }
}
