package io.saasforge.app.credential.sandbox;

import io.saasforge.app.credential.sandbox.SandboxControlRoutes.Route;
import io.saasforge.app.credential.sandbox.SandboxControlRoutes.Selection;
import io.saasforge.app.credential.sandbox.SandboxControlRoutes.Slot;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.app.credential.web.CredentialBindingReferenceReader;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.application.SandboxAsyncJobSubmission;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.ProviderRouteDefinition;
import io.saasforge.sandbox.application.config.SandboxRouteCredentialMaintenance;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxConfigurationRepository.SandboxProviderRouteRow;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort;
import io.saasforge.sandbox.port.SandboxProviderCredentialReference;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;

import static io.saasforge.app.credential.sandbox.SandboxControlRoutes.PURPOSE;
import static io.saasforge.app.credential.sandbox.SandboxControlRoutes.TYPE;
import static io.saasforge.app.credential.sandbox.SandboxControlRoutes.owner;

final class ManagedSandboxControlCredentials implements SandboxProviderCredentialPort, SandboxRouteCredentialMaintenance,
        ScopedCredentialConsumerPort, CredentialBindingReferenceReader {
    private static final Pattern E2B_RECONNECT_PATH = Pattern.compile("/sandboxes/([A-Za-z0-9_-]+)/connect");
    private static final String CONFIG_RESOURCE = "sandbox:config";
    private static final String MANAGE = "sandbox:config:manage";
    private static final String READ = "sandbox:config:read";

    private final SandboxControlRoutes routes;
    private final SandboxCredentialExecution sandboxExecution;
    private final ObjectProvider<CloudFunctionCredentialMaintenance> cloudMaintenance;
    private final CurrentCredentialUser users;
    private final CredentialRepository records;
    private final CredentialBindingRepository bindings;
    private final ObjectProvider<CredentialBindingService> bindingService;
    private final ObjectProvider<CredentialAccessService> access;
    private final ObjectProvider<CredentialUnitOfWork> transactions;
    private final ObjectProvider<AsyncJobRepository> jobs;
    private final ObjectProvider<SandboxOperationRepository> operations;
    private final Clock clock;

    ManagedSandboxControlCredentials(SandboxControlRoutes routes,
            CurrentCredentialUser users, CredentialRepository records, CredentialBindingRepository bindings,
            ObjectProvider<CredentialBindingService> bindingService, ObjectProvider<CredentialAccessService> access,
            ObjectProvider<CredentialUnitOfWork> transactions, ObjectProvider<AsyncJobRepository> jobs,
            ObjectProvider<SandboxOperationRepository> operations, ObjectProvider<SandboxInstanceRepository> instances,
            IamTenantService tenants, IamAppClientRepository appClients, AppContextResolver apps, Clock clock,
            ObjectProvider<CloudFunctionCredentialMaintenance> cloudMaintenance) {
        this.routes = routes;
        this.cloudMaintenance = cloudMaintenance;
        this.sandboxExecution = new SandboxCredentialExecution(routes, jobs, operations, instances, tenants, appClients, apps, clock);
        this.users = users;
        this.records = records;
        this.bindings = bindings;
        this.bindingService = bindingService;
        this.access = access;
        this.transactions = transactions;
        this.jobs = jobs;
        this.operations = operations;
        this.clock = clock;
    }

    @Override public String consumerType() { return TYPE; }

    @Override
    public void validateReference(MetadataScope scope, Long appId, String provider,
            SandboxProviderCredentialReference reference, String purpose) {
        requireControlPurpose(provider, purpose);
        owner(scope, appId);
    }

    @Override
    public <T> T use(SandboxRuntimeScope scope, String provider, SandboxProviderCredentialReference reference,
            String purpose, Function<byte[], T> action) {
        throw denied();
    }

    @Override
    public void validate(ProviderRouteDefinition definition, SandboxProviderRouteRow existing,
            SecurityContext manager, Long credentialId) {
        if (CloudFunctionCredentialSlots.PROVIDER.equals(definition.providerCode())) {
            cloudMaintenance.getObject().validate(definition, existing, manager, credentialId);
            return;
        }
        if (!SandboxControlRoutes.managed(definition.providerCode())) {
            if (credentialId != null) throw denied();
            return;
        }
        var scope = owner(definition.scope(), definition.appId());
        requireManager(manager, scope, MANAGE, false);
        var selection = routes.selection(definition.providerCode(), definition.routeSnapshot());
        if (selection.reference() == null || existing != null && !definition.enabled() && credentialId == null) {
            if (credentialId != null) throw denied();
            return;
        }
        var selected = existing == null ? java.util.Optional.<Slot>empty() : routes.slot(scope, existing.id(), false);
        if (selected.isPresent()) {
            var slot = selected.get();
            if (!slot.matches(route(existing), selection) || credentialId != null && !slot.credentialId().equals(credentialId)) throw denied();
            return;
        }
        requireManager(manager, scope, MANAGE, true);
        requireCredential(scope, credentialId, false);
    }

    @Override
    public void attach(SandboxProviderRouteRow saved, SecurityContext manager, Long credentialId) {
        if (CloudFunctionCredentialSlots.PROVIDER.equals(saved.providerCode())) {
            cloudMaintenance.getObject().attach(saved, manager, credentialId);
            return;
        }
        if (!SandboxControlRoutes.managed(saved.providerCode())) return;
        var route = route(saved);
        var selection = routes.selection(route.provider(), route.snapshot());
        if (selection.reference() == null || !route.enabled() && credentialId == null) return;
        var current = routes.route(route.owner(), route.id(), true).filter(route::equals).orElseThrow(ManagedSandboxControlCredentials::denied);
        var existing = routes.slot(route.owner(), route.id(), true);
        if (existing.isPresent()) {
            var slot = existing.get();
            if (!slot.matches(route, selection) || credentialId != null && !credentialId.equals(slot.credentialId())) throw denied();
            if (route.enabled()) requireUsable(slot);
            return;
        }
        requireManager(manager, route.owner(), MANAGE, true);
        stage(manager, current.newSlot(selection, credentialId));
    }

    @Override
    public Long selectFromPublishedRoute(SecurityContext manager, MetadataScope metadataScope, Long routeId,
            String provider, String protocol, String snapshot, boolean lock) {
        if (CloudFunctionCredentialSlots.PROVIDER.equals(provider)) {
            return cloudMaintenance.getObject().selectFromPublishedRoute(manager, metadataScope, routeId, provider, protocol, snapshot, lock);
        }
        if (!SandboxControlRoutes.managed(provider) || routeId == null) return null;
        var scope = owner(metadataScope, metadataScope == MetadataScope.APP ? manager.appId() : null);
        var selection = routes.selection(provider, snapshot);
        requireManager(manager, scope, MANAGE, lock && selection.reference() != null);
        var source = routes.route(scope, routeId, lock).filter(route -> route.enabled() && route.provider().equals(provider)
                && route.protocol().equals(protocol) && route.snapshot().equals(snapshot)).orElseThrow(ManagedSandboxControlCredentials::denied);
        if (selection.reference() == null) return null;
        var slot = requireSlot(source, selection, lock);
        if (lock) requireUsable(slot);
        else requireActive(slot);
        return slot.credentialId();
    }

    @Override
    public void validateCandidate(String provider, String protocol, Candidate candidate) {
        if (CloudFunctionCredentialSlots.PROVIDER.equals(provider)) {
            cloudMaintenance.getObject().validateCandidate(provider, protocol, candidate);
            return;
        }
        if (!SandboxControlRoutes.managed(provider)) {
            if (candidate.credentialId() != null || candidate.routeId() != null) throw denied();
            return;
        }
        candidate(provider, protocol, candidate, routes.selection(provider, candidate.snapshot()), false);
    }

    @Override
    public <T> T probeControl(Candidate candidate, String provider, SandboxProviderCredentialReference reference,
            String purpose, Target target, WireRequest wire, Function<byte[], T> action) {
        requireControlPurpose(provider, purpose);
        requireProbeWire(provider, target, wire);
        var selection = new Selection(reference.code(), target);
        var protocol = candidate.protocol();
        var scope = candidate(provider, protocol, candidate, selection, true);
        var owner = candidate.manager();
        var unit = transactions.getObject();
        unit.requireNoTransaction();
        var slot = unit.required(() -> {
            if (candidate.routeId() != null) return requireSlot(requireCandidateRoute(scope, provider, protocol, candidate, true), selection, true);
            long id = MybatisPlusIdGenerator.nextId();
            var digest = candidateDigest(provider, protocol, candidate, selection);
            return stage(owner, new Slot(id, null, scope, provider, protocol, digest, candidate.templateDigest(),
                    selection, candidate.credentialId(), null, owner.tenantId(), owner.actor().actorId(), owner.sessionId(),
                    candidate.deadline()));
        });
        try {
            return withMaterial(slot, new Probe(candidate, slot.id(), selection, wire), candidate.manager(), candidate.deadline(), action);
        } finally {
            if (slot.routeId() == null) retireCandidate(owner, slot);
        }
    }

    @Override
    public void authorizeAnonymousProbe(Candidate candidate, String provider, Target target, WireRequest wire) {
        requireProbeWire(provider, target, wire);
        candidate(provider, candidate.protocol(), candidate, new Selection(null, target), true);
    }

    @Override
    public <T> T useControl(SandboxProviderRequestContext request, String provider, SandboxProviderCredentialReference reference,
            String purpose, Target target, WireRequest wire, Instant deadline, Function<byte[], T> action) {
        requireControlPurpose(provider, purpose);
        var proof = new RuntimeUse(request, provider, new Selection(reference.code(), target), wire);
        var origin = runtime(proof, false);
        var slot = requireSlot(origin.route(), proof.selection(), false);
        return withMaterial(slot, proof, origin.context(), earlier(deadline, origin.deadline()), action);
    }

    @Override
    public void authorizeAnonymousControl(SandboxProviderRequestContext request, String provider, Target target, WireRequest wire) {
        if (!"opensandbox".equals(provider)) throw denied();
        var proof = new RuntimeUse(request, provider, new Selection(null, target), wire);
        var unit = transactions.getObject();
        unit.requireNoTransaction();
        unit.required(() -> {
            runtime(proof, true);
            claimMutation(proof);
            return null;
        });
    }

    @Override
    public void confirmAppDispatch(CredentialUseContext context, CredentialBinding binding, CredentialExecution.App execution) {
        if (execution.proof() instanceof RuntimeUse runtime) claimMutation(runtime);
    }

    @Override
    public CredentialConsumerPolicy lockForBinding(SecurityContext manager, BindCredentialCommand command) {
        var slot = lockOwnedSlot(command.consumerScope(), command.consumer().id());
        requireManager(manager, slot.owner(), MANAGE, true);
        if (!command.consumer().equals(slot.consumer()) || !command.scope().equals(slot.owner())
                || !slot.credentialId().equals(command.credentialId()) || !PURPOSE.equals(command.purpose())
                || command.scheme() != CredentialAuthenticationScheme.API_KEY || slot.bindingId() != null) throw denied();
        requireCandidateOwner(slot, manager);
        var root = requireCredential(slot.owner(), slot.credentialId(), true);
        Long version = slot.routeId() == null ? null : root.currentVersion();
        if (!Objects.equals(version, command.fixedMaterialVersion())) throw denied();
        return slot.policy();
    }

    @Override
    public void lockForUnbinding(SecurityContext manager, CredentialBinding binding) {
        var slot = lockOwnedSlot(binding.consumerScope(), binding.consumer().id());
        requireManager(manager, slot.owner(), MANAGE, true);
        if (!slot.matches(binding) || !binding.id().equals(slot.bindingId())) throw denied();
        if (slot.routeId() == null) {
            if (clock.instant().isBefore(slot.candidateDeadline())) requireCandidateOwner(slot, manager);
        } else {
            boolean executable = routes.eligible().stream().anyMatch(route -> route.id().equals(slot.routeId()));
            if (executable) throw denied();
        }
    }

    @Override
    public CredentialConsumerPolicy lockForAppUse(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) {
        return lockForAppAdmission(context, binding, execution).policy();
    }

    @Override
    public AppAdmission lockForAppAdmission(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) {
        if (!(execution.proof() instanceof Proof proof) || !execution.reference().equals(proof.reference())) throw denied();
        Slot slot;
        Instant deadline;
        switch (proof) {
            case RuntimeUse runtime -> {
                var origin = runtime(runtime, true);
                slot = requireSlot(origin.route(), runtime.selection(), true);
                if (execution.securityContext().actor().actorType() != PrincipalType.SYSTEM
                        || !origin.job().sourceAppId().equals(execution.sourceAppId())
                        || !origin.job().tenantId().equals(execution.tenantId())) throw denied();
                deadline = origin.deadline();
            }
            case Probe probe -> {
                slot = lockOwnedSlot(binding.consumerScope(), probe.slotId());
                var candidate = probe.candidate();
                requireProbeWire(slot.provider(), probe.selection().target(), probe.wire());
                var scope = candidate(slot.provider(), slot.protocol(), candidate, probe.selection(), true);
                var manager = candidate.manager();
                if (!scope.equals(slot.owner()) || !slot.selection().equals(probe.selection())
                        || !manager.equals(execution.securityContext())) throw denied();
                requireCandidateOwner(slot, manager);
                if (slot.routeId() == null) {
                    if (!slot.digest().equals(candidateDigest(slot.provider(), slot.protocol(), candidate, probe.selection()))
                            || !slot.credentialId().equals(candidate.credentialId())) throw denied();
                    deadline = earlier(candidate.deadline(), slot.candidateDeadline());
                } else {
                    if (!slot.routeId().equals(candidate.routeId())) throw denied();
                    deadline = candidate.deadline();
                }
            }
        }
        if (!slot.matches(binding) || !binding.id().equals(slot.bindingId())) throw denied();
        return new AppAdmission(slot.policy(), earlier(context.deadline(), deadline));
    }

    @Override
    public boolean mayRead(SecurityContext context, CredentialScope scope, Long id) {
        return resourceReference(context, scope, id) != null;
    }

    @Override
    public ResourceReference resourceReference(SecurityContext context, CredentialScope scope, Long id) {
        try {
            requireManager(context, scope, READ, false);
            return routes.slot(scope, id, false).filter(slot -> slot.routeId() != null)
                    .flatMap(slot -> routes.route(scope, slot.routeId(), false))
                    .map(route -> new ResourceReference(route.id(), route.code())).orElse(null);
        } catch (ApplicationException unavailable) {
            return null;
        }
    }

    private RuntimeAuthority runtime(RuntimeUse proof, boolean lock) {
        var request = proof.request();
        requireWireTarget(proof.selection().target(), proof.wire());
        var origin = sandboxExecution.require(request, proof.provider(), proof.reference(), lock);
        var route = origin.route();
        if (!routes.selection(route.provider(), route.snapshot()).equals(proof.selection())) throw denied();
        if (lock && request.jobProof().reconciliation() && "GET".equals(proof.wire().method())) {
            requireAdmittedReadback(proof, route, origin.operation(), origin.instance());
        }
        return new RuntimeAuthority(route, origin.job(), origin.context(), origin.deadline());
    }

    private void requireAdmittedReadback(RuntimeUse use, Route route, SandboxOperation operation, SandboxInstance instance) {
        boolean e2b = "e2b".equals(use.provider());
        String suffix = switch (operation.operationType()) {
            case SANDBOX_KILL -> "";
            case SANDBOX_PAUSE -> "/pause";
            case SANDBOX_RENEW -> e2b ? "/timeout" : "/renew-expiration";
            case SANDBOX_CONNECT -> e2b ? "/connect" : null;
            case SANDBOX_RESUME -> "/resume";
            case SNAPSHOT_CREATE -> e2b ? "/snapshots" : null;
            default -> null;
        };
        if (suffix == null) return;
        String physicalId = instance.providerInstanceReference().orElseThrow(ManagedSandboxControlCredentials::denied).value();
        String readback = use.selection().target().endpoint().getRawPath() + "/sandboxes/" + physicalId;
        String originalMethod = suffix.isEmpty() ? "DELETE" : "POST";
        boolean snapshot = operation.operationType() == SandboxOperationType.SNAPSHOT_CREATE;
        String expected = snapshot ? "/snapshots" : readback;
        String query = use.wire().uri().getRawQuery();
        boolean exactQuery = snapshot
                ? query != null && Arrays.asList(query.split("&")).contains("sandboxID=" + physicalId)
                : query == null;
        if (!expected.equals(use.wire().uri().getRawPath()) || !exactQuery) throw denied();
        if (!routes.hasMutation(use.request().scope(), operation.id(), mutationFingerprint(originalMethod, readback + suffix))
                && !hasLegacyReadbackEvidence(route, use.selection(), operation, instance, physicalId, snapshot)) throw denied();
    }

    private boolean hasLegacyReadbackEvidence(Route route, Selection selection, SandboxOperation operation,
            SandboxInstance instance, String physicalId, boolean snapshot) {
        // The exact old effect and adopted native pin authorize a read, without asserting an earlier dispatch.
        String physicalDigest = "sha256:" + Sha256Digests.bytes(physicalId.getBytes(StandardCharsets.UTF_8));
        var effect = operation.providerEffect();
        boolean recoveringEffect = effect.phase() == SandboxProviderEffectPhase.RECONCILING
                || effect.phase() == SandboxProviderEffectPhase.COMPLETE;
        boolean matchesEffect = snapshot
                ? effect.version() >= 3 && effect.providerReferenceDigest() != null
                        && !physicalDigest.equals(effect.providerReferenceDigest())
                : effect.version() >= 2 && physicalDigest.equals(effect.providerReferenceDigest());
        if (instance.providerInstanceReferenceDigest().filter(physicalDigest::equals).isEmpty()
                || !recoveringEffect || !matchesEffect) return false;

        Instant cutoff = routes.legacyReadbackCutoff(route, selection, operation).orElse(null);
        if (cutoff == null || !operation.createdAt().isBefore(cutoff)) return false;
        var scope = operation.scope();
        var prior = jobs.getObject().findByIdempotencyKey(ExecutionScope.APP, scope.tenantId(), scope.sourceAppId(),
                "sandbox-delivery-" + operation.id()).orElse(null);
        // Terminal delivery jobs can expire independently of an unresolved Sandbox operation.
        if (prior == null) return true;
        if (prior.attempts() < 1 || prior.startedAt() == null || prior.finishedAt() == null
                || prior.createdAt().isBefore(operation.createdAt()) || prior.startedAt().isAfter(prior.finishedAt())
                || !prior.finishedAt().isBefore(cutoff)
                || !SandboxAsyncJobSubmission.JOB_TYPE.equals(prior.jobType())
                || !SandboxAsyncJobSubmission.BIZ_TYPE.equals(prior.bizType()) || !operation.id().toString().equals(prior.bizId())
                || !SandboxAsyncJobSubmission.payloadFor(operation.id()).equals(prior.payload())) return false;
        return switch (prior.status()) {
            case SUCCEEDED -> operation.id().toString().equals(prior.resultPayload().get("operationId"))
                    && "UNKNOWN".equals(prior.resultPayload().get("operationStatus"));
            case FAILED, TIMEOUT, CANCELLED -> true;
            default -> false;
        };
    }

    private void claimMutation(RuntimeUse use) {
        if ("GET".equals(use.wire().method())) return;
        var job = use.request().jobProof();
        var operation = job.operation();
        String path = use.wire().uri().getRawPath();
        String method = use.wire().method();
        if (job.reconciliation()) {
            var reconnect = E2B_RECONNECT_PATH.matcher(path);
            if (!"e2b".equals(use.provider()) || operation.operationType() != SandboxOperationType.SANDBOX_CREATE
                    || !"POST".equals(method) || !reconnect.matches() || use.wire().uri().getRawQuery() != null) {
                throw denied();
            }
            var effect = operations.getObject().findById(use.request().scope(), operation.operationId())
                    .orElseThrow(ManagedSandboxControlCredentials::denied).providerEffect();
            if (effect.phase() != SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED
                    && effect.phase() != SandboxProviderEffectPhase.COMPLETE) throw denied();
            String expected = "sha256:" + Sha256Digests.bytes(reconnect.group(1).getBytes(StandardCharsets.UTF_8));
            if (!expected.equals(effect.providerReferenceDigest())
                    || !routes.claimCreateReconnect(use.request().scope(), operation.operationId(),
                            Sha256Digests.framed("sandbox-control-create-reconnect-v1"),
                            mutationFingerprint("POST", "/sandboxes"))) throw denied();
            return;
        }
        if ("e2b".equals(use.provider()) && operation.operationType() == SandboxOperationType.SANDBOX_CREATE
                && (!"POST".equals(method) || !"/sandboxes".equals(path) || use.wire().uri().getRawQuery() != null)) {
            throw denied();
        }
        if (!routes.claimMutation(use.request().scope(), operation.operationId(), mutationFingerprint(method, path))) {
            throw denied();
        }
    }

    private static String mutationFingerprint(String method, String path) {
        return Sha256Digests.framed("sandbox-control-mutation-v1", method, path);
    }

    private static void requireProbeWire(String provider, Target target, WireRequest wire) {
        requireWireTarget(target, wire);
        String path = "e2b".equals(provider) ? "/v2/sandboxes" : target.endpoint().getRawPath() + "/sandboxes";
        if (!"GET".equals(wire.method()) || !path.equals(wire.uri().getRawPath())) throw denied();
    }

    private static void requireWireTarget(Target target, WireRequest wire) {
        var endpoint = target.endpoint();
        var actual = wire.uri();
        if (!endpoint.getScheme().equalsIgnoreCase(actual.getScheme()) || !endpoint.getHost().equalsIgnoreCase(actual.getHost())
                || effectivePort(endpoint) != effectivePort(actual) || actual.getRawUserInfo() != null || actual.getRawFragment() != null
                || !actual.getRawPath().startsWith(endpoint.getRawPath() + "/")
                || !java.util.Set.of("GET", "POST", "DELETE").contains(wire.method())) throw denied();
    }

    private static int effectivePort(java.net.URI uri) {
        return uri.getPort() < 0 ? ("https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80) : uri.getPort();
    }

    private <T> T withMaterial(Slot slot, Proof proof, SecurityContext context, Instant deadline, Function<byte[], T> action) {
        var binding = requireActive(slot);
        var execution = new CredentialExecution.App(context, proof.reference(), proof);
        var use = new CredentialUseContext(slot.owner(), slot.owner(), slot.consumer(), PURPOSE, slot.policy(),
                deadline, execution, binding.bindingGeneration());
        return access.getObject().withMaterial(use, binding.id(), (material, permit) -> {
            if (!(material instanceof CredentialMaterial.ApiKey key)) throw denied();
            byte[] bytes = key.key().getBytes(StandardCharsets.UTF_8);
            try {
                permit.consume();
                return action.apply(bytes);
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        });
    }

    private void requireUsable(Slot slot) {
        var binding = requireActive(slot);
        var credential = requireCredential(slot.owner(), slot.credentialId(), true);
        if (!Objects.equals(binding.fixedMaterialVersion(), credential.currentVersion())) throw denied();
    }

    private CredentialBinding requireActive(Slot slot) {
        if (slot.bindingId() == null) throw denied();
        return bindings.find(slot.owner(), slot.bindingId()).filter(slot::matches)
                .filter(binding -> binding.status() == CredentialBinding.Status.ACTIVE)
                .orElseThrow(ManagedSandboxControlCredentials::denied);
    }

    private CredentialScope candidate(String provider, String protocol, Candidate candidate, Selection selection, boolean probe) {
        var manager = candidate.manager();
        var scope = owner(candidate.routeScope(), candidate.routeScope() == MetadataScope.APP ? manager.appId() : null);
        if (!protocol.equals(candidate.protocol()) || !clock.instant().isBefore(candidate.deadline())
                || !routes.selection(provider, candidate.snapshot()).equals(selection)) throw denied();
        requireManager(manager, scope, MANAGE, selection.reference() != null && probe || candidate.credentialId() != null);
        if (candidate.routeId() != null) {
            var route = requireCandidateRoute(scope, provider, protocol, candidate, false);
            if (selection.reference() != null) {
                var slot = requireSlot(route, selection, false);
                if (candidate.credentialId() != null && !slot.credentialId().equals(candidate.credentialId())) throw denied();
                requireActive(slot);
            } else if (candidate.credentialId() != null) throw denied();
        } else if (selection.reference() != null) {
            requireCredential(scope, candidate.credentialId(), false);
        } else if (candidate.credentialId() != null) throw denied();
        return scope;
    }

    private Route requireCandidateRoute(CredentialScope scope, String provider, String protocol, Candidate candidate, boolean lock) {
        return routes.route(scope, candidate.routeId(), lock).filter(route -> route.provider().equals(provider)
                && route.protocol().equals(protocol) && route.snapshot().equals(candidate.snapshot())
                && route.templateDigest().equals(candidate.templateDigest())).orElseThrow(ManagedSandboxControlCredentials::denied);
    }

    private Slot lockOwnedSlot(CredentialScope scope, Long id) {
        var first = routes.slot(scope, id, false).orElseThrow(ManagedSandboxControlCredentials::denied);
        if (first.routeId() != null) {
            var route = routes.route(scope, first.routeId(), true).orElseThrow(ManagedSandboxControlCredentials::denied);
            return requireSlot(route, routes.selection(route.provider(), route.snapshot()), true);
        }
        return routes.slot(scope, id, true).orElseThrow(ManagedSandboxControlCredentials::denied);
    }

    private Slot stage(SecurityContext manager, Slot slot) {
        routes.stage(slot);
        var record = requireCredential(slot.owner(), slot.credentialId(), false);
        var command = new BindCredentialCommand(slot.owner(), slot.credentialId(), slot.owner(), slot.consumer(), PURPOSE,
                slot.policy(), CredentialAuthenticationScheme.API_KEY, slot.routeId() == null ? null : record.currentVersion());
        var binding = bindingService.getObject().bindScoped(manager, command);
        routes.connect(slot, binding);
        return routes.slot(slot.owner(), slot.id(), false).orElseThrow(ManagedSandboxControlCredentials::denied);
    }

    private void retireCandidate(SecurityContext manager, Slot slot) {
        try {
            var binding = requireActive(slot);
            bindingService.getObject().unbindScoped(manager, slot.owner(), binding.id(), binding.versionNo());
        } catch (ApplicationException unavailable) {
            // The session or binding can be revoked during the probe. The candidate still expires at its original deadline.
        }
    }

    private io.saasforge.credential.core.model.CredentialRecord requireCredential(CredentialScope scope, Long id, boolean lock) {
        if (id == null || id <= 0) throw denied();
        return (lock ? records.findForUpdate(scope, id) : records.find(scope, id))
                .filter(record -> record.kind() == CredentialKind.API_KEY && record.status() == CredentialStatus.ACTIVE
                        && (record.expiresAt() == null || clock.instant().isBefore(record.expiresAt())))
                .orElseThrow(ManagedSandboxControlCredentials::denied);
    }

    private Slot requireSlot(Route route, Selection selection, boolean lock) {
        return routes.slot(route.owner(), route.id(), lock).filter(slot -> slot.matches(route, selection))
                .orElseThrow(ManagedSandboxControlCredentials::denied);
    }

    private void requireCandidateOwner(Slot slot, SecurityContext manager) {
        if (slot.routeId() != null) return;
        if (!manager.tenantId().equals(slot.candidateTenant()) || !manager.sessionId().equals(slot.candidateSession())
                || !manager.actor().actorId().equals(slot.candidateActor()) || !clock.instant().isBefore(slot.candidateDeadline())) throw denied();
    }

    private void requireManager(SecurityContext context, CredentialScope scope, String action, boolean material) {
        if (context == null || scope.ownerScope() == MetadataScope.APP && !scope.appId().equals(context.appId())) throw denied();
        String prefix = scope.ownerScope() == MetadataScope.GLOBAL ? "platform" : "app";
        var current = material
                ? users.require(context, action, "credential:" + prefix + "-binding:write", "credential:" + prefix + "-material:use")
                : users.require(context, action);
        if (material && !"ADMIN".equals(current.tenantContext().tenantType())) throw denied();
        if (!context.hasDataScope(CONFIG_RESOURCE, DataScopeType.ALL) || !current.hasDataScope(CONFIG_RESOURCE, DataScopeType.ALL)
                || scope.ownerScope() == MetadataScope.GLOBAL && (!context.isSuperAdmin() || !current.isSuperAdmin()
                        || !"ADMIN".equals(current.tenantContext().tenantType()))) throw denied();
    }

    private static Route route(SandboxProviderRouteRow route) {
        return new Route(route.id(), owner(route.scope(), route.appId()), route.code(), route.version(), route.providerCode(),
                route.protocolVersion(), route.routeDigest(), route.templateDigest(), route.routeSnapshot(), route.enabled());
    }

    private static String candidateDigest(String provider, String protocol, Candidate candidate, Selection selection) {
        return "sha256:" + Sha256Digests.framed("sandbox-probe-v1", provider, protocol, candidate.routeScope().name(),
                candidate.templateDigest(), candidate.snapshot(), selection.identity());
    }

    private static void requireControlPurpose(String provider, String purpose) {
        if (!SandboxControlRoutes.managed(provider) || !(provider + "-control").equals(purpose)) throw denied();
    }

    private static Instant earlier(Instant left, Instant right) { return left.isBefore(right) ? left : right; }

    private sealed interface Proof extends CredentialExecution.AppProof permits RuntimeUse, Probe {
        String reference();
    }

    private record RuntimeUse(SandboxProviderRequestContext request, String provider, Selection selection, WireRequest wire) implements Proof {
        @Override public String reference() {
            var proof = request.jobProof();
            return "sandbox:job:" + proof.jobId() + ":" + proof.attempt() + ":operation:" + proof.operation().operationId();
        }
    }

    private record Probe(Candidate candidate, Long slotId, Selection selection, WireRequest wire) implements Proof {
        @Override public String reference() { return "sandbox:probe:" + slotId; }
    }

    private record RuntimeAuthority(Route route, AsyncJob job, SecurityContext context, Instant deadline) { }

    private static CredentialException denied() {
        return new CredentialException(ErrorType.FORBIDDEN, "SANDBOX_CONTROL_CREDENTIAL_ACCESS_DENIED");
    }
}
