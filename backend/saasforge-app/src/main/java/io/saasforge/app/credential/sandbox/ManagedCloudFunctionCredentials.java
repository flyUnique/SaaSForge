package io.saasforge.app.credential.sandbox;

import io.saasforge.app.credential.sandbox.CloudFunctionCredentialSlots.Plane;
import io.saasforge.app.credential.sandbox.CloudFunctionCredentialSlots.Slot;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.app.credential.web.CredentialBindingReferenceReader;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.CredentialMaterialConsumer;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.managedfunction.application.ManagedFunctionControlPlaneProfile;
import io.saasforge.managedfunction.application.ManagedFunctionRouteBinding;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.port.ManagedFunctionControlPlaneCredentials;
import io.saasforge.managedfunction.port.ManagedFunctionSessionAuthority;
import io.saasforge.managedfunction.port.ManagedFunctionSessionAuthority.Action;
import io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.BearerGrant;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.cloudfunction.CloudFunctionCredentials;
import io.saasforge.sandbox.cloudfunction.CloudFunctionProviderBinding;
import io.saasforge.sandbox.cloudfunction.CloudFunctionProviderBindingCodec;
import io.saasforge.sandbox.cloudfunction.CloudFunctionSessionAffinity;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort.Candidate;
import io.saasforge.sandbox.provider.SandboxProviderReceipt;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderPreparationContext;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttempt;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttemptKind;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeCall;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.BiFunction;
import io.saasforge.sandbox.application.SandboxProviderRequestCodec;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortExposeRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxRenewProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderPortTarget;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeCodec;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeExchange;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeSessionReplacementRequest;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeSessionReplacementStage;
import io.saasforge.sandbox.cloudfunction.ManagedFunctionSandboxRuntimeTransport;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;

import static io.saasforge.app.credential.sandbox.CloudFunctionCredentialSlots.PROVIDER;
import static io.saasforge.app.credential.sandbox.CloudFunctionCredentialSlots.TYPE;
import static io.saasforge.app.credential.sandbox.CloudFunctionCredentialSlots.denied;

final class ManagedCloudFunctionCredentials implements CloudFunctionCredentials, ScopedCredentialConsumerPort, CredentialBindingReferenceReader {
    private final CloudFunctionCredentialSlots slots;
    private final SandboxControlRoutes routes;
    private final SandboxCredentialExecution executions;
    private final CredentialBindingRepository bindings;
    private final CredentialRepository credentials;
    private final ObjectProvider<CredentialAccessService> access;
    private final ObjectProvider<CredentialUnitOfWork> transactions;
    private final ObjectProvider<CloudFunctionCredentialMaintenance> maintenance;
    private final CurrentCredentialUser users;
    private final Clock clock;
    private final ObjectProvider<SandboxProviderRequestCodec> acceptedRequests;
    private final SandboxFunctionRuntimeCodec runtimeCodec = new SandboxFunctionRuntimeCodec(CloudFunctionCredentialSlots.JSON);
    private static final TypeReference<java.util.Map<String, Object>> RUNTIME_INPUT = new TypeReference<>() { };
    private final CloudFunctionSessionAffinity affinity = new CloudFunctionSessionAffinity();
    private final io.saasforge.sandbox.cloudfunction.CloudFunctionSessionMaterialCodec sessions =
            new io.saasforge.sandbox.cloudfunction.CloudFunctionSessionMaterialCodec(CloudFunctionCredentialSlots.JSON);

    ManagedCloudFunctionCredentials(CloudFunctionCredentialSlots slots, SandboxControlRoutes routes, SandboxCredentialExecution executions,
            CredentialBindingRepository bindings, CredentialRepository credentials, ObjectProvider<CredentialAccessService> access,
            ObjectProvider<CredentialUnitOfWork> transactions, ObjectProvider<CloudFunctionCredentialMaintenance> maintenance,
            CurrentCredentialUser users, Clock clock, ObjectProvider<SandboxProviderRequestCodec> acceptedRequests) {
        this.slots = slots;
        this.routes = routes;
        this.executions = executions;
        this.bindings = bindings;
        this.credentials = credentials;
        this.access = access;
        this.transactions = transactions;
        this.maintenance = maintenance;
        this.users = users;
        this.clock = clock;
        this.acceptedRequests = acceptedRequests;
    }

    @Override public String consumerType() { return TYPE; }

    @Override
    public void requirePrepared(SandboxProviderPreparationContext context, CloudFunctionProviderBinding binding) {
        var route = routes.preparedCloudRoute(context.scope().sourceAppId(), context.providerRouteDigest(), context.providerRouteSnapshot())
                .orElseThrow(CloudFunctionCredentialSlots::denied);
        if (!slots.publishedTarget(route.owner().appId(), route.id(), route.digest(), binding.managedFunction().target())) throw denied();
        for (var plane : Plane.values()) {
            var selected = slot(route, binding.managedFunction(), plane, false);
            requireBinding(selected);
        }
    }

    @Override
    public ManagedFunctionSessionAuthority control(SandboxProviderRequestContext context, CloudFunctionProviderBinding binding, long generation) {
        var proof = new RuntimeUse(context, binding, generation, Action.INSPECT, null, null, null, false);
        var origin = origin(proof, false);
        var slot = slot(origin.route(), binding.managedFunction(), Plane.CONTROL, false);
        return new ControlGrant(slot, (action, session) -> new RuntimeUse(context, binding, generation, action, session, null, null, false),
                origin.context(), origin.deadline());
    }

    @Override
    public ManagedFunctionSessionAuthority probe(Candidate candidate, ManagedFunctionRouteBinding route) {
        if (candidate == null) throw denied();
        requireProbe(candidate);
        if (candidate.routeId() != null) {
            var proof = new Probe(candidate, route, null, null);
            return probeGrant(probeSlot(proof, false), proof);
        }

        var manager = candidate.manager();
        var selected = maintenance.getObject().draftControl(candidate, route, draftDigest(candidate, route));
        return new ManagedFunctionSessionAuthority() {
            @Override public ManagedFunctionControlPlaneProfile profile() { return selected.profile(); }
            @Override public String accountId() { return selected.accountId(); }

            @Override
            public <T> T use(Action action, ManagedFunctionTargetSnapshot target, String sessionId, WireAction<T> wire) throws Exception {
                if (action != Action.LIST || sessionId != null || !selected.target().equals(target)) throw denied();
                var unit = transactions.getObject();
                unit.requireNoTransaction();
                var maintenanceService = maintenance.getObject();
                maintenanceService.recoverExpiredDrafts(manager, selected);
                var existing = reusableDraftControl(selected);
                if (existing != null) {
                    return probeGrant(existing, new Probe(candidate, route, existing.id(), selected)).use(action, target, sessionId, wire);
                }
                var attached = unit.required(() -> {
                    requireProbe(candidate);
                    maintenanceService.requirePublishedTarget(candidate, route, true);
                    return maintenanceService.bind(manager, selected);
                });
                var binding = requireBinding(attached);
                try {
                    return probeGrant(attached, new Probe(candidate, route, attached.id(), selected)).use(action, target, sessionId, wire);
                } finally {
                    maintenanceService.retireDraft(manager, binding);
                }
            }
        };
    }

    private ControlGrant probeGrant(Slot slot, Probe proof) {
        return new ControlGrant(slot, (action, session) -> {
            if (action != Action.LIST || session != null) throw denied();
            return proof;
        }, proof.candidate().manager(), proof.candidate().deadline());
    }

    @Override
    public boolean controlWasAdmitted(SandboxProviderRequestContext context, CloudFunctionProviderBinding binding,
            String sessionId, long generation, Action action) {
        var proof = new RuntimeUse(context, binding, generation, action, sessionId, null, null, false);
        var origin = origin(proof, false);
        requirePhysicalSession(origin, proof);
        var type = origin.operation().operationType();
        boolean renewalControl = type == SandboxOperationType.SANDBOX_RENEW
                && (action == Action.PAUSE && isReplacement(origin, proof)
                    || action == Action.TERMINATE && !isReplacement(origin, proof));
        if (!context.jobProof().reconciliation() || !isRuntimeFirst(type, action) && !renewalControl) throw denied();
        var slot = slot(origin.route(), binding.managedFunction(), Plane.CONTROL, false);
        return routes.hasMutation(context.scope(), origin.operation().id(), mutation(proof, action))
                || slots.wasImportedBefore(slot, origin.operation().createdAt());
    }

    @Override
    public java.util.Optional<SandboxProviderReceipt> runtimeFirstRecovery(SandboxProviderRequestContext context,
            CloudFunctionProviderBinding binding, String sessionId, long generation, Action action) {
        var use = new RuntimeUse(context, binding, generation, action, sessionId, null, null, false);
        var origin = origin(use, false);
        requirePhysicalSession(origin, use);
        if (!context.jobProof().reconciliation() || !isRuntimeFirst(origin.operation().operationType(), action)) throw denied();
        if (!routes.hasMutation(context.scope(), origin.operation().id(), mutation(use, action))) return java.util.Optional.empty();
        return routes.confirmedRuntimeStep(context.scope(), origin.operation().id(), runtimeConfirmed(use, sessionId, ""))
                .map(SandboxControlRoutes.RuntimeStep::receipt);
    }

    @Override
    public ReplacementRecovery replacementRecovery(SandboxProviderRequestContext context, CloudFunctionProviderBinding binding,
            String replacementSessionId, long generation) {
        var use = new RuntimeUse(context, binding, generation, Action.CREATE, replacementSessionId, null, null, false);
        var origin = origin(use, false);
        if (!context.jobProof().reconciliation() || origin.operation().operationType() != SandboxOperationType.SANDBOX_RENEW
                || !isReplacement(origin, use)) throw denied();
        requirePhysicalSession(origin, use);
        if (routes.hasMutation(context.scope(), origin.operation().id(), mutation(use, Action.CREATE))) return ReplacementRecovery.CREATE_ADMITTED;
        if (slots.wasImportedBefore(slot(origin.route(), binding.managedFunction(), Plane.CONTROL, false), origin.operation().createdAt())) {
            return ReplacementRecovery.NOT_PROVEN;
        }
        if (prepareConfirmed(origin, use)) return ReplacementRecovery.PREPARED_NOT_SENT;
        return prepareAdmitted(origin, use) ? ReplacementRecovery.PREPARE_RECEIPT_REQUIRED : ReplacementRecovery.NOT_PROVEN;
    }

    @Override
    public java.util.Optional<PausedReplacementRecovery> pausedReplacementRecovery(SandboxProviderRequestContext context,
            CloudFunctionProviderBinding binding, String replacementSessionId, long generation) {
        var use = new RuntimeUse(context, binding, generation, Action.PAUSE, replacementSessionId, null, null, false);
        var origin = origin(use, false);
        requirePhysicalSession(origin, use);
        if (!context.jobProof().reconciliation() || origin.operation().operationType() != SandboxOperationType.SANDBOX_RENEW
                || !isReplacement(origin, use)) throw denied();
        var old = context.sessionMaterial().map(sessions::decode).orElseThrow(CloudFunctionCredentialSlots::denied);
        Long operationId = origin.operation().id();
        if (!"PAUSED".equals(old.providerState()) || !routes.hasMutation(context.scope(), operationId, mutation(use, Action.CREATE))
                || !routes.hasMutation(context.scope(), operationId, mutation(use, Action.PAUSE))) return java.util.Optional.empty();
        return routes.confirmedRuntimeStep(context.scope(), operationId,
                        runtimeConfirmed(use, replacementSessionId, ":runtime-replacement-activate"))
                .filter(step -> step.physicalSessionDigest() != null && !old.physicalSessionBinding().equals(step.physicalSessionDigest()))
                .map(step -> new PausedReplacementRecovery(step.receipt(), step.physicalSessionDigest()));
    }

    private void confirmRuntimeResult(RuntimeUse proof, SandboxFunctionRuntimeExchange exchange) {
        var context = proof.context();
        var type = context.operationIdentity().operationType();
        String replacementStage = type == SandboxOperationType.SANDBOX_RENEW
                ? callBody(proof).path("payload").path("sessionReplacementStage").asText() : "";
        String suffix = switch (replacementStage) {
            case "PREPARE" -> ":runtime-replacement-prepare";
            case "ACTIVATE" -> ":runtime-replacement-activate";
            default -> "";
        };
        if (proof.health() || suffix.isEmpty() && type != SandboxOperationType.SANDBOX_PAUSE && type != SandboxOperationType.SANDBOX_KILL) return;
        var origin = origin(proof, false);
        var request = acceptedRuntimeRequest(origin, proof);
        if (!(runtimeCodec.decode(context, request, exchange) instanceof SandboxProviderOperationResult.Completed completed)) return;
        completed.sessionUpdate().close();
        var originalSession = context.sessionMaterial().map(sessions::decode).orElseThrow(CloudFunctionCredentialSlots::denied);
        var expectedStatus = switch (type) {
            case SANDBOX_PAUSE -> SandboxInstanceStatus.PAUSED;
            case SANDBOX_KILL -> SandboxInstanceStatus.TERMINATED;
            case SANDBOX_RENEW -> "PREPARE".equals(replacementStage) ? SandboxInstanceStatus.ROTATING
                    : ((SandboxFunctionRuntimeSessionReplacementRequest) request).returnStatus();
            default -> throw denied();
        };
        if (!(completed.result() instanceof SandboxProviderInstanceView view)
                || !origin.instance().id().equals(view.logicalSandboxId())
                || !context.preparedBinding().providerScopeTag().equals(view.providerScopeTag())
                || !originalSession.runtimeInstanceId().equals(view.reference().value()) || view.status() != expectedStatus) throw denied();
        if ("ACTIVATE".equals(replacementStage)) {
            var operation = origin.operation();
            var attempt = new SandboxProviderResourceAttempt(SandboxProviderResourceAttemptKind.SESSION_REPLACEMENT,
                    operation.id(), operation.operationType(), operation.canonicalRequestDigest());
            if (!view.resourceAttempt().filter(attempt::equals).isPresent()) throw denied();
        }
        var receipt = completed.receipt();
        if (receipt.receiptId().length() > 255 || receipt.receiptId().chars().anyMatch(Character::isISOControl)) throw denied();
        transactions.getObject().required(() -> {
            var locked = origin(proof, true);
            requirePhysicalSession(locked, proof);
            requireExactRuntimeCall(locked, proof);
            if (routes.hasMutation(context.scope(), locked.operation().id(), runtimeMutation(proof))) {
                routes.recordConfirmedRuntimeStep(context.scope(), locked.operation().id(),
                        runtimeConfirmed(proof, proof.sessionId(), suffix), receipt,
                        "ACTIVATE".equals(replacementStage) ? proof.physicalSessionBinding() : null);
            }
            return null;
        });
    }

    @Override
    public SandboxFunctionRuntimeExchange useRuntime(SandboxProviderRequestContext context, CloudFunctionProviderBinding binding,
            String sessionId, String physicalSessionBinding, SandboxFunctionRuntimeCall call,
            BiFunction<BearerGrant, RuntimeIntent, SandboxFunctionRuntimeExchange> action) {
        var request = new RuntimeUse(context, binding, null, null, sessionId, call, physicalSessionBinding, false);
        var origin = origin(request, false);
        var slot = slot(origin.route(), binding.managedFunction(), Plane.RUNTIME, false);
        requireExactRuntimeCall(origin, request);
        boolean receiptRead = receiptReadRequired(origin, slot, request);
        var proof = new RuntimeUse(context, binding, null, null, sessionId, call, physicalSessionBinding, receiptRead);
        var dispatched = new java.util.concurrent.atomic.AtomicBoolean();
        var exchange = withMaterial(slot, proof, origin.context(), earlier(call.deadline(), origin.deadline()), (material, permit) -> {
            if (!(material instanceof CredentialMaterial.BearerToken bearer) || bearer.token().length() < 16) throw denied();
            return action.apply(new BearerGrant() {
                @Override public String token() { return bearer.token(); }
                @Override public Duration remaining() { return Duration.between(clock.instant(), permit.expiresAt()); }
                @Override public void dispatch() {
                    permit.consume();
                    dispatched.set(true);
                }
                @Override public void requireNoEcho(String value) {
                    if (value != null && value.contains(bearer.token())) throw denied();
                }
            }, receiptRead ? RuntimeIntent.READ_RECEIPT : RuntimeIntent.EXECUTE);
        });
        if (dispatched.get()) confirmRuntimeResult(proof, exchange);
        return exchange;
    }

    @Override
    public CredentialConsumerPolicy lockForBinding(SecurityContext manager, BindCredentialCommand command) {
        requireManager(manager, command.consumerScope(), true);
        var slot = lockOwned(command.consumerScope(), command.consumer().id());
        var credential = credentials.findForUpdate(slot.owner(), slot.credentialId()).orElseThrow(CloudFunctionCredentialSlots::denied);
        requireProbeOwner(slot, manager);
        Long version = slot.probeOwner() == null ? credential.currentVersion() : null;
        if (!slot.owner().equals(command.scope()) || !slot.consumer().equals(command.consumer())
                || !slot.plane().purpose().equals(command.purpose()) || slot.plane().scheme() != command.scheme()
                || !slot.credentialId().equals(command.credentialId()) || slot.bindingId() != null
                || !Objects.equals(version, command.fixedMaterialVersion())) throw denied();
        return slot.policy();
    }

    @Override
    public void lockForUnbinding(SecurityContext manager, CredentialBinding binding) {
        requireManager(manager, binding.consumerScope(), true);
        var slot = lockOwned(binding.consumerScope(), binding.consumer().id());
        if (!slot.matches(binding) || !binding.id().equals(slot.bindingId())) throw denied();
        if (slot.probeOwner() == null) {
            if (slots.executable(slot)) throw denied();
        } else if (clock.instant().isBefore(slot.probeOwner().deadline())) {
            requireProbeOwner(slot, manager);
        }
    }

    @Override
    public CredentialConsumerPolicy lockForAppUse(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) {
        return lockForAppAdmission(context, binding, execution).policy();
    }

    @Override
    public AppAdmission lockForAppAdmission(CredentialUseContext context, CredentialBinding binding, CredentialExecution.App execution) {
        if (!(execution.proof() instanceof Proof proof) || !proof.reference().equals(execution.reference())) throw denied();
        Slot slot;
        Instant cutoff;
        switch (proof) {
            case RuntimeUse runtime -> {
                var origin = origin(runtime, true);
                if (execution.securityContext().actor().actorType() != PrincipalType.SYSTEM
                        || !origin.job().sourceAppId().equals(execution.sourceAppId())
                        || !origin.job().tenantId().equals(execution.tenantId())) throw denied();
                requirePhysicalSession(origin, runtime);
                slot = slot(origin.route(), runtime.binding().managedFunction(), runtime.plane(), true);
                requireAction(origin, slot, runtime);
                cutoff = origin.deadline();
            }
            case Probe probe -> {
                slot = probeSlot(probe, true);
                if (!probe.candidate().manager().equals(execution.securityContext())) throw denied();
                cutoff = probe.candidate().deadline();
            }
        }
        if (!slot.matches(binding) || !binding.id().equals(slot.bindingId())) throw denied();
        return new AppAdmission(slot.policy(), earlier(cutoff, context.deadline()));
    }

    @Override
    public void confirmAppDispatch(CredentialUseContext context, CredentialBinding binding, CredentialExecution.App execution) {
        if (!(execution.proof() instanceof RuntimeUse use)) return;
        var operation = use.context().operationIdentity();
        var scope = use.context().scope();
        if (use.call() != null) {
            if (use.receiptRead() || use.health()) return;
            if (!routes.claimMutation(scope, operation.operationId(), runtimeMutation(use))) throw denied();
        } else if (use.action() != Action.INSPECT) {
            String fingerprint = mutation(use, use.action());
            if (!routes.claimMutation(scope, operation.operationId(), fingerprint)) throw denied();
        }
    }

    @Override
    public boolean mayRead(SecurityContext context, CredentialScope scope, Long id) {
        return resourceReference(context, scope, id) != null;
    }

    @Override
    public ResourceReference resourceReference(SecurityContext context, CredentialScope scope, Long id) {
        try {
            requireManager(context, scope, false);
            return slots.find(scope, id, false).filter(slot -> slot.probeOwner() == null)
                    .map(slot -> new ResourceReference(slot.sandboxRouteId(), slot.functionCode() + "." + slot.plane().name()))
                    .orElse(null);
        } catch (io.saasforge.error.ApplicationException refused) {
            return null;
        }
    }

    void requirePublicationManager(SecurityContext context, CredentialScope scope) {
        if (context == null || scope.ownerScope() != MetadataScope.APP || !scope.appId().equals(context.appId())) throw denied();
        var current = users.require(context, "sandbox:config:manage");
        if (!current.hasDataScope("sandbox:config", DataScopeType.ALL)) throw denied();
    }

    void requireManager(SecurityContext context, CredentialScope scope, boolean write) {
        if (context == null || scope.ownerScope() == MetadataScope.TENANT
                || scope.ownerScope() == MetadataScope.APP && !scope.appId().equals(context.appId())) throw denied();
        String prefix = scope.ownerScope() == MetadataScope.APP ? "app" : "platform";
        var current = write ? users.require(context, "sandbox:config:manage", "credential:" + prefix + "-binding:write",
                "credential:" + prefix + "-material:use") : users.require(context, "sandbox:config:read");
        if (!current.hasDataScope("sandbox:config", DataScopeType.ALL)
                || write && !"ADMIN".equals(current.tenantContext().tenantType())
                || scope.ownerScope() == MetadataScope.GLOBAL && (!current.isSuperAdmin() || !"ADMIN".equals(current.tenantContext().tenantType()))) {
            throw denied();
        }
    }

    private Slot lockOwned(CredentialScope owner, Long id) {
        var observed = slots.find(owner, id, false).orElseThrow(CloudFunctionCredentialSlots::denied);
        if (observed.probeOwner() != null) return slots.find(owner, id, true).orElseThrow(CloudFunctionCredentialSlots::denied);
        var route = routes.route(observed.owner(), observed.sandboxRouteId(), true).orElseThrow(CloudFunctionCredentialSlots::denied);
        return slots.find(owner, id, true).filter(slot -> slot.matches(route, observed.functionCode(), observed.target()))
                .orElseThrow(CloudFunctionCredentialSlots::denied);
    }

    private Slot probeSlot(Probe proof, boolean lock) {
        var candidate = proof.candidate();
        var owner = requireProbe(candidate);
        if (proof.draftSelection() != null) return lockDraftProbe(proof, owner, lock);
        var route = routes.route(owner, candidate.routeId(), lock).filter(row -> row.enabled() && PROVIDER.equals(row.provider())
                && candidate.protocol().equals(row.protocol()) && candidate.templateDigest().equals(row.templateDigest())
                && io.saasforge.sandbox.core.metadata.SandboxConfigurationJson.equivalent(candidate.snapshot(), row.snapshot()))
                .orElseThrow(CloudFunctionCredentialSlots::denied);
        if (!slots.publishedTarget(route.owner().appId(), route.id(), route.digest(), proof.route().target())) throw denied();
        return slot(route, proof.route(), Plane.CONTROL, lock);
    }

    private Slot reusableDraftControl(Slot selected) {
        return slots.publishedControls(selected).stream().filter(slot -> sameControlSelection(slot, selected))
                .filter(slot -> routes.route(slot.owner(), slot.sandboxRouteId(), false)
                        .filter(route -> route.enabled() && PROVIDER.equals(route.provider())
                                && slot.matches(route, selected.functionCode(), selected.target())).isPresent())
                .filter(slot -> bindings.find(slot.owner(), slot.bindingId()).filter(slot::matches)
                        .filter(binding -> binding.status() == CredentialBinding.Status.ACTIVE)
                        .filter(binding -> credentials.find(slot.owner(), slot.credentialId())
                                .filter(root -> Objects.equals(root.currentVersion(), binding.fixedMaterialVersion())).isPresent()).isPresent())
                .findFirst().orElse(null);
    }

    private Slot lockDraftProbe(Probe proof, CredentialScope owner, boolean lock) {
        var candidate = proof.candidate();
        var selected = proof.draftSelection();
        if (candidate.routeId() != null || !selected.owner().equals(owner)
                || !selected.routeDigest().equals(draftDigest(candidate, proof.route()))) throw denied();
        var observed = slots.find(owner, proof.draftSlotId(), false).orElseThrow(CloudFunctionCredentialSlots::denied);
        var published = observed.probeOwner() != null ? null : routes.route(owner, observed.sandboxRouteId(), lock)
                .filter(route -> route.enabled() && PROVIDER.equals(route.provider())).orElseThrow(CloudFunctionCredentialSlots::denied);
        maintenance.getObject().requirePublishedTarget(candidate, proof.route(), lock);
        var slot = slots.find(owner, observed.id(), lock).filter(row -> sameControlSelection(row, selected))
                .orElseThrow(CloudFunctionCredentialSlots::denied);
        if (published == null) {
            if (slot.probeOwner() == null || !selected.routeDigest().equals(slot.routeDigest())) throw denied();
            requireProbeOwner(slot, candidate.manager());
        } else {
            var root = (lock ? credentials.findForUpdate(owner, slot.credentialId()) : credentials.find(owner, slot.credentialId()))
                    .orElseThrow(CloudFunctionCredentialSlots::denied);
            if (!slot.matches(published, selected.functionCode(), selected.target())
                    || !Objects.equals(root.currentVersion(), requireBinding(slot).fixedMaterialVersion())) throw denied();
        }
        return slot;
    }

    private static boolean sameControlSelection(Slot first, Slot second) {
        return first.plane() == Plane.CONTROL && first.owner().equals(second.owner())
                && first.functionCode().equals(second.functionCode()) && first.target().equals(second.target())
                && first.profile().equals(second.profile()) && first.accountId().equals(second.accountId())
                && first.credentialId().equals(second.credentialId());
    }

    private CredentialScope requireProbe(Candidate candidate) {
        var owner = CredentialScope.app(candidate.manager().appId());
        requireManager(candidate.manager(), owner, true);
        if (candidate.routeScope() != MetadataScope.APP || !CloudFunctionProviderBindingCodec.PROTOCOL_VERSION.equals(candidate.protocol())
                || !clock.instant().isBefore(candidate.deadline())) throw denied();
        return owner;
    }

    private void requireProbeOwner(Slot slot, SecurityContext manager) {
        var probe = slot.probeOwner();
        if (probe != null && (!probe.tenantId().equals(manager.tenantId()) || !probe.actorId().equals(manager.actor().actorId())
                || !probe.sessionId().equals(manager.sessionId()) || !clock.instant().isBefore(probe.deadline()))) throw denied();
    }

    private static String draftDigest(Candidate candidate, ManagedFunctionRouteBinding route) {
        return "sha256:" + Sha256Digests.framed("cloud-function-probe-v1", candidate.protocol(), candidate.templateDigest(),
                candidate.snapshot(), String.valueOf(candidate.credentialId()), route.functionCode(), route.bindingDigest());
    }

    private SandboxCredentialExecution.Origin origin(RuntimeUse proof, boolean lock) {
        var request = proof.context();
        var origin = executions.require(request, PROVIDER, proof.reference(), lock);
        var pinned = CloudFunctionCredentialSlots.JSON.readValue(request.preparedBinding().canonicalPayload(), CloudFunctionProviderBinding.class);
        var route = origin.route();
        var fields = CloudFunctionCredentialSlots.fields(route.snapshot());
        if (!pinned.equals(proof.binding()) || !pinned.logicalSandboxId().equals(origin.instance().id())
                || !pinned.sourceAppId().equals(request.scope().sourceAppId()) || !pinned.tenantId().equals(request.scope().tenantId())
                || !pinned.providerRouteDigest().equals(route.digest()) || !pinned.providerScopeTag().equals(request.preparedBinding().providerScopeTag())
                || !pinned.runtimeCredentialReference().equals(fields.get("runtimeCredentialReference"))
                || !pinned.workspaceBinding().equals(fields.get("workspaceBinding"))) throw denied();
        CloudFunctionProviderBindingCodec.validateTarget(pinned.managedFunction());
        return origin;
    }

    private Slot slot(SandboxControlRoutes.Route route, ManagedFunctionRouteBinding managed, Plane plane, boolean lock) {
        if (!PROVIDER.equals(route.provider()) || route.owner().ownerScope() != MetadataScope.APP
                || managed.routeReference().scope() != MetadataScope.APP || !route.owner().appId().equals(managed.routeReference().appId())) throw denied();
        return slots.find(route.owner().appId(), route.id(), managed.functionCode(), managed.target(), plane, lock)
                .filter(slot -> slot.matches(route, managed.functionCode(), managed.target())).orElseThrow(CloudFunctionCredentialSlots::denied);
    }

    private void requirePhysicalSession(SandboxCredentialExecution.Origin origin, RuntimeUse use) {
        String persisted = origin.instance().providerInstanceReference().map(reference -> reference.value()).orElse(null);
        if (use.sessionId() == null) throw denied();
        var suppliedSession = use.context().sessionMaterial().orElse(null);
        Long generation = null;
        if (suppliedSession != null) {
            if (!origin.instance().providerSessionDigest().filter(suppliedSession.digest()::equals).isPresent()) throw denied();
            var material = sessions.decode(suppliedSession);
            material.requireBinding(use.context().preparedBinding().digest(), use.context().scope(), origin.instance().id(),
                    use.context().fencingToken());
            if (!material.providerSessionId().equals(persisted)) throw denied();
            generation = material.generation();
        }
        var operation = origin.operation();
        if (use.sessionId().equals(persisted) && generation != null) {
            if (use.generation() != null && !generation.equals(use.generation())) throw denied();
            if (use.call() != null && !sessions.decode(suppliedSession).physicalSessionBinding().equals(use.physicalSessionBinding())) throw denied();
            return;
        }
        if (generation == null && operation.operationType() != SandboxOperationType.SANDBOX_CREATE) throw denied();
        var kind = switch (operation.operationType()) {
            case SANDBOX_CREATE -> SandboxProviderResourceAttemptKind.INITIAL_CREATE;
            case SANDBOX_RENEW -> SandboxProviderResourceAttemptKind.SESSION_REPLACEMENT;
            default -> throw denied();
        };
        long expectedGeneration = kind == SandboxProviderResourceAttemptKind.INITIAL_CREATE ? 1
                : generation == null ? 0 : Math.addExact(generation, 1);
        if (expectedGeneration <= 0 || use.generation() != null && use.generation() != expectedGeneration) throw denied();
        var attempt = new SandboxProviderResourceAttempt(kind, operation.id(), operation.operationType(), operation.canonicalRequestDigest());
        if (!use.sessionId().equals(affinity.derive(use.context().scope(), use.binding(), operation.sandboxId(), attempt))) throw denied();
    }

    private void requireAction(SandboxCredentialExecution.Origin origin, Slot slot, RuntimeUse use) {
        var operation = origin.operation();
        var context = use.context();
        var type = operation.operationType();
        if (use.call() != null) {
            requireExactRuntimeCall(origin, use);
            if (use.receiptRead() != receiptReadRequired(origin, slot, use)) throw denied();
            return;
        }
        if (use.action() == Action.INSPECT) {
            if (context.jobProof().reconciliation()) requireOriginalReadback(origin, use);
            return;
        }
        boolean replacementCreate = type == SandboxOperationType.SANDBOX_RENEW && use.action() == Action.CREATE;
        if (replacementCreate && (!isReplacement(origin, use) || !prepareConfirmed(origin, use))) throw denied();
        if (context.jobProof().reconciliation()) {
            boolean verifiedRuntimeFirst = isRuntimeFirst(type, use.action())
                    && confirmedRuntimeFirst(origin, use);
            boolean verifiedRenewalControl = type == SandboxOperationType.SANDBOX_RENEW && renewalLateControl(origin, use);
            if ((!verifiedRuntimeFirst && !replacementCreate && !verifiedRenewalControl)
                    || slots.wasImportedBefore(slot, operation.createdAt())) throw denied();
        }
        boolean allowed = switch (use.action()) {
            case CREATE -> type == SandboxOperationType.SANDBOX_CREATE || type == SandboxOperationType.SANDBOX_RENEW;
            case RENEW -> type == SandboxOperationType.SANDBOX_RENEW;
            case PAUSE -> type == SandboxOperationType.SANDBOX_PAUSE || type == SandboxOperationType.SANDBOX_RENEW;
            case RESUME -> type == SandboxOperationType.SANDBOX_RESUME || type == SandboxOperationType.SANDBOX_RENEW;
            case TERMINATE -> type == SandboxOperationType.SANDBOX_KILL || type == SandboxOperationType.SANDBOX_CREATE
                    || type == SandboxOperationType.SANDBOX_RENEW;
            default -> false;
        };
        if (!allowed) throw denied();
    }

    private void requireOriginalReadback(SandboxCredentialExecution.Origin origin, RuntimeUse use) {
        var operations = switch (origin.operation().operationType()) {
            case SANDBOX_CREATE -> java.util.Set.of(Action.CREATE);
            case SANDBOX_KILL -> java.util.Set.of(Action.TERMINATE);
            case SANDBOX_PAUSE -> java.util.Set.of(Action.PAUSE);
            case SANDBOX_RESUME -> java.util.Set.of(Action.RESUME);
            case SANDBOX_RENEW -> java.util.Set.of(Action.RENEW, Action.CREATE, Action.PAUSE, Action.RESUME, Action.TERMINATE);
            default -> java.util.Set.<Action>of();
        };
        if (operations.isEmpty()) return;
        if (operations.stream().anyMatch(action -> routes.hasMutation(use.context().scope(), origin.operation().id(), mutation(use, action)))) return;
        if (origin.operation().operationType() == SandboxOperationType.SANDBOX_RENEW
                && (isReplacement(origin, use) ? prepareConfirmed(origin, use) : prepareAdmitted(origin, use))) return;
        var selected = slot(origin.route(), use.binding().managedFunction(), Plane.CONTROL, true);
        String effectDigest = origin.operation().providerEffect().providerReferenceDigest();
        String physical = "sha256:" + Sha256Digests.bytes(use.sessionId().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        if (!slots.wasImportedBefore(selected, origin.operation().createdAt())
                || !physical.equals(effectDigest) && !legacyResumeUnsent(origin, use, false)) throw denied();
    }

    private boolean receiptReadRequired(SandboxCredentialExecution.Origin origin, Slot slot, RuntimeUse use) {
        if (use.health() || !use.context().jobProof().reconciliation()) return false;
        if (routes.hasMutation(use.context().scope(), origin.operation().id(), runtimeMutation(use))) return true;
        Action runtimeFirstControl = switch (origin.operation().operationType()) {
            case SANDBOX_PAUSE -> Action.PAUSE;
            case SANDBOX_KILL -> Action.TERMINATE;
            default -> null;
        };
        if (runtimeFirstControl != null && (routes.hasMutation(use.context().scope(), origin.operation().id(), mutation(use, runtimeFirstControl))
                || routes.hasMutation(use.context().scope(), origin.operation().id(), runtimeConfirmed(use, use.sessionId(), "")))) return true;
        if (slots.wasImportedBefore(slot, origin.operation().createdAt())) {
            return !legacyResumeUnsent(origin, use, true);
        }
        switch (origin.operation().operationType()) {
            case SANDBOX_CREATE, SANDBOX_RESUME -> requireOriginalReadback(origin, use);
            case SANDBOX_RENEW -> {
                if (!isPrepare(use)) {
                    requireOriginalReadback(origin, use);
                }
            }
            default -> { }
        }
        return false;
    }

    private void requireExactRuntimeCall(SandboxCredentialExecution.Origin origin, RuntimeUse use) {
        var context = use.context();
        var actual = use.call();
        var body = callBody(use);
        SandboxFunctionRuntimeCall expected;
        if (use.health()) {
            if (actual.deadline().isAfter(context.deadline())) throw denied();
            expected = runtimeCodec.encodeHealth(context.scope(), context.preparedBinding(), actual.deadline());
        } else {
            var request = acceptedRuntimeRequest(origin, use);
            expected = runtimeCodec.encode(context, request);
        }
        var input = ManagedFunctionSandboxRuntimeTransport.bindRuntimeAffinity(
                CloudFunctionCredentialSlots.JSON.readValue(expected.body(), RUNTIME_INPUT), use.binding(), use.physicalSessionBinding());
        if (!expected.operationType().equals(actual.operationType()) || !expected.deadline().equals(actual.deadline())
                || !expected.canonicalRequestDigest().equals(actual.canonicalRequestDigest()) || !expected.traceParent().equals(actual.traceParent())
                || !CloudFunctionCredentialSlots.JSON.valueToTree(input).equals(body)) throw denied();
    }

    private SandboxProviderRequest acceptedRuntimeRequest(SandboxCredentialExecution.Origin origin, RuntimeUse use) {
        var context = use.context();
        var actual = use.call();
        var body = callBody(use);
        var operation = origin.operation();
        var type = operation.operationType();
        if (context.operationIdentity().operationType() != type || !type.name().equals(actual.operationType())) throw denied();
        var codec = acceptedRequests.getObject();
        var request = codec.decode(type, executions.persistedRequest(context));
        var digest = "sha256:" + Sha256Digests.bytes(codec.encode(type, request).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        if (!digest.equals(operation.canonicalRequestDigest())) throw denied();
        var session = context.sessionMaterial().map(sessions::decode).orElse(null);
        if (request instanceof SandboxPortExposeRequest expose) {
            if (session == null || !session.providerSessionId().equals(expose.target().instance().value())) throw denied();
            request = new SandboxPortExposeRequest(new SandboxProviderPortTarget(new SandboxProviderInstanceReference(
                    session.runtimeInstanceId()), expose.target().port(), expose.target().protocol()), expose.policy());
        } else if (request instanceof SandboxRenewProviderRequest renew) {
            if (session == null) throw denied();
            boolean isOld = use.sessionId().equals(session.providerSessionId());
            var stageValue = body.path("payload").path("sessionReplacementStage");
            if (stageValue.isMissingNode()) {
                if (!isOld) throw denied();
            } else {
                var stage = switch (stageValue.asText()) {
                    case "PREPARE" -> SandboxFunctionRuntimeSessionReplacementStage.PREPARE;
                    case "ACTIVATE" -> SandboxFunctionRuntimeSessionReplacementStage.ACTIVATE;
                    default -> throw denied();
                };
                var profile = slot(origin.route(), use.binding().managedFunction(), Plane.CONTROL, false).profile();
                if (isOld != (stage == SandboxFunctionRuntimeSessionReplacementStage.PREPARE)
                        || !renew.expiresAt().isAfter(session.providerCreatedAt().plus(profile.maximumSessionTtl()))) throw denied();
                var status = "PAUSED".equals(session.providerState()) ? SandboxInstanceStatus.PAUSED : SandboxInstanceStatus.RUNNING;
                request = new SandboxFunctionRuntimeSessionReplacementRequest(new SandboxProviderInstanceReference(session.runtimeInstanceId()),
                        renew.expiresAt(), stage, Math.addExact(session.generation(), 1), use.binding().workspaceBinding(), status);
            }
        }
        return request;
    }

    private boolean legacyResumeUnsent(SandboxCredentialExecution.Origin origin, RuntimeUse use, boolean requireReadback) {
        return origin.operation().operationType() == SandboxOperationType.SANDBOX_RESUME
                && routes.originalResumeRuntimeUnsent(use.context().scope(), origin.operation().id(),
                "sha256:" + Sha256Digests.bytes(use.sessionId().getBytes(java.nio.charset.StandardCharsets.UTF_8)), requireReadback);
    }

    private static boolean isPrepare(RuntimeUse use) {
        return use.call() != null && "PREPARE".equals(callBody(use).path("payload").path("sessionReplacementStage").asText());
    }

    private boolean isReplacement(SandboxCredentialExecution.Origin origin, RuntimeUse use) {
        return use.sessionId().equals(replacementSession(origin, use));
    }

    private String replacementSession(SandboxCredentialExecution.Origin origin, RuntimeUse use) {
        var operation = origin.operation();
        var attempt = new SandboxProviderResourceAttempt(SandboxProviderResourceAttemptKind.SESSION_REPLACEMENT,
                operation.id(), operation.operationType(), operation.canonicalRequestDigest());
        return affinity.derive(use.context().scope(), use.binding(), operation.sandboxId(), attempt);
    }

    private boolean renewalLateControl(SandboxCredentialExecution.Origin origin, RuntimeUse use) {
        if (use.action() != Action.PAUSE && use.action() != Action.TERMINATE) return false;
        var old = use.context().sessionMaterial().map(sessions::decode).orElseThrow(CloudFunctionCredentialSlots::denied);
        String replacement = replacementSession(origin, use);
        if (routes.confirmedRuntimeStep(use.context().scope(), origin.operation().id(),
                runtimeConfirmed(use, replacement, ":runtime-replacement-activate")).isEmpty()) return false;
        if (use.action() == Action.PAUSE) return replacement.equals(use.sessionId()) && "PAUSED".equals(old.providerState());
        String physical = "sha256:" + Sha256Digests.bytes(replacement.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return old.providerSessionId().equals(use.sessionId())
                && origin.operation().providerEffect().phase() == SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED
                && physical.equals(origin.operation().providerEffect().providerReferenceDigest());
    }

    private boolean prepareConfirmed(SandboxCredentialExecution.Origin origin, RuntimeUse use) {
        var old = use.context().sessionMaterial().map(sessions::decode).orElseThrow(CloudFunctionCredentialSlots::denied);
        return routes.confirmedRuntimeStep(use.context().scope(), origin.operation().id(),
                runtimeConfirmed(use, old.providerSessionId(), ":runtime-replacement-prepare")).isPresent();
    }

    private boolean prepareAdmitted(SandboxCredentialExecution.Origin origin, RuntimeUse use) {
        var old = use.context().sessionMaterial().map(sessions::decode).orElseThrow(CloudFunctionCredentialSlots::denied);
        return routes.hasMutation(use.context().scope(), origin.operation().id(), runtimeMutation(use, old.providerSessionId(),
                use.context().operationIdentity().idempotencyKey() + ":runtime-replacement-prepare"));
    }

    private boolean confirmedRuntimeFirst(SandboxCredentialExecution.Origin origin, RuntimeUse use) {
        String confirmed = runtimeConfirmed(use, use.sessionId(), "");
        return routes.confirmedRuntimeStep(use.context().scope(), origin.operation().id(), confirmed).isPresent();
    }

    private static boolean isRuntimeFirst(SandboxOperationType type, Action action) {
        return type == SandboxOperationType.SANDBOX_PAUSE && action == Action.PAUSE
                || type == SandboxOperationType.SANDBOX_KILL && action == Action.TERMINATE;
    }

    private static String runtimeConfirmed(RuntimeUse use, String sessionId, String suffix) {
        var operation = use.context().operationIdentity();
        return Sha256Digests.framed("cloud-function-runtime-confirmed-v1", sessionId, operation.idempotencyKey() + suffix,
                operation.canonicalRequestDigest());
    }

    private static String runtimeMutation(RuntimeUse use) {
        return runtimeMutation(use, use.sessionId(), callBody(use).path("idempotencyKey").asText());
    }

    private static String runtimeMutation(RuntimeUse use, String sessionId, String key) {
        return Sha256Digests.framed("cloud-function-runtime-v1", sessionId, key,
                use.context().operationIdentity().canonicalRequestDigest());
    }

    private static JsonNode callBody(RuntimeUse use) {
        return CloudFunctionCredentialSlots.JSON.readTree(use.call().body());
    }

    private static String mutation(RuntimeUse use, Action action) {
        return Sha256Digests.framed("aliyun-fc-session-control-v1", action.name(), use.sessionId(),
                use.context().operationIdentity().canonicalRequestDigest());
    }

    private <T> T withMaterial(Slot slot, Proof proof, SecurityContext context, Instant deadline,
            CredentialMaterialConsumer<T> action) {
        var binding = requireBinding(slot);
        var use = new CredentialUseContext(slot.credentialOwner(), slot.credentialOwner(), slot.consumer(), slot.plane().purpose(), slot.policy(), deadline,
                new CredentialExecution.App(context, proof.reference(), proof), binding.bindingGeneration());
        return access.getObject().withMaterial(use, binding.id(), action);
    }

    private CredentialBinding requireBinding(Slot slot) {
        if (slot.bindingId() == null) throw denied();
        return bindings.find(slot.credentialOwner(), slot.bindingId()).filter(slot::matches)
                .filter(binding -> binding.status() == CredentialBinding.Status.ACTIVE)
                .orElseThrow(CloudFunctionCredentialSlots::denied);
    }

    private sealed interface Proof extends CredentialExecution.AppProof permits RuntimeUse, Probe {
        String reference();
    }

    private record RuntimeUse(SandboxProviderRequestContext context, CloudFunctionProviderBinding binding, Long generation, Action action,
            String sessionId, SandboxFunctionRuntimeCall call, String physicalSessionBinding, boolean receiptRead) implements Proof {
        Plane plane() { return call == null ? Plane.CONTROL : Plane.RUNTIME; }
        boolean health() { return "HEALTH".equals(call.operationType()); }
        @Override public String reference() {
            var job = context.jobProof();
            if (job == null) throw denied();
            return "sandbox:job:" + job.jobId() + ":" + job.attempt() + ":operation:" + job.operation().operationId();
        }
    }

    private record Probe(Candidate candidate, ManagedFunctionRouteBinding route, Long draftSlotId, Slot draftSelection) implements Proof {
        @Override public String reference() {
            return draftSlotId == null ? "cloud-function:probe:" + candidate.routeId() : "cloud-function:probe:draft:" + draftSlotId;
        }
    }

    private final class ControlGrant implements ManagedFunctionSessionAuthority {
        private final Slot slot;
        private final java.util.function.BiFunction<Action, String, Proof> proof;
        private final SecurityContext context;
        private final Instant deadline;

        ControlGrant(Slot slot, java.util.function.BiFunction<Action, String, Proof> proof, SecurityContext context, Instant deadline) {
            this.slot = slot;
            this.proof = proof;
            this.context = context;
            this.deadline = deadline;
        }

        @Override public ManagedFunctionControlPlaneProfile profile() { return slot.profile(); }
        @Override public String accountId() { return slot.accountId(); }

        @Override
        public <T> T use(Action action, ManagedFunctionTargetSnapshot target, String sessionId, WireAction<T> wire) throws Exception {
            if (!slot.target().equals(target)) throw denied();
            try {
                return withMaterial(slot, proof.apply(action, sessionId), context, deadline, (material, permit) -> {
                    if (!(material instanceof CredentialMaterial.CloudAccessKey keys)
                            || keys.vendor() != CredentialMaterial.CloudVendor.ALIYUN) throw denied();
                    char[] id = keys.accessKeyId().toCharArray();
                    char[] secret = keys.secretAccessKey().toCharArray();
                    char[] token = keys.sessionToken() == null ? null : keys.sessionToken().toCharArray();
                    try (var opened = new ManagedFunctionControlPlaneCredentials(accountId(), id, secret, token)) {
                        return wire.apply(opened, permit.expiresAt(), permit::consume);
                    } catch (RuntimeException failure) {
                        throw failure;
                    } catch (Exception failure) {
                        throw new WireFailure(failure);
                    } finally {
                        Arrays.fill(id, '\0');
                        Arrays.fill(secret, '\0');
                        if (token != null) Arrays.fill(token, '\0');
                    }
                });
            } catch (WireFailure checked) {
                throw (Exception) checked.getCause();
            }
        }
    }

    private static final class WireFailure extends RuntimeException {
        private WireFailure(Exception failure) { super(failure); }
    }

    private static Instant earlier(Instant first, Instant second) {
        return first.isBefore(second) ? first : second;
    }
}
