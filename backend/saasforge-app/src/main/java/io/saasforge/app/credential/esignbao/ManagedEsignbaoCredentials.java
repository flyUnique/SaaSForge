package io.saasforge.app.credential.esignbao;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.app.credential.web.CredentialBindingReferenceReader;
import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.core.service.CredentialMaterialLease;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.esign.adapter.provider.esignbao.EsignbaoCallbackVerifier;
import io.saasforge.esign.adapter.provider.esignbao.EsignbaoRequestAuthorization;
import io.saasforge.esign.adapter.provider.esignbao.EsignbaoRequestSigner;
import io.saasforge.esign.application.EsignException;
import io.saasforge.esign.port.EsignProviderCallback;
import io.saasforge.esign.port.EsignProviderCallbackRequest;
import io.saasforge.esign.port.EsignProviderExecution;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantIds;
import org.springframework.beans.factory.ObjectProvider;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Objects;

import static io.saasforge.app.credential.esignbao.EsignbaoCredentialTarget.CALLBACK;
import static io.saasforge.app.credential.esignbao.EsignbaoCredentialTarget.GLOBAL;
import static io.saasforge.app.credential.esignbao.EsignbaoCredentialTarget.OUTBOUND;
import static io.saasforge.app.credential.esignbao.EsignbaoCredentialTarget.SCHEME;
import static io.saasforge.app.credential.esignbao.EsignbaoCredentialTarget.TYPE;
import static io.saasforge.app.credential.esignbao.EsignbaoExecutionAuthority.Call;
import static io.saasforge.app.credential.esignbao.JdbcEsignbaoCredentials.CallbackTarget;
import static io.saasforge.app.credential.esignbao.JdbcEsignbaoCredentials.Owner;
import static io.saasforge.app.credential.esignbao.JdbcEsignbaoCredentials.Operation;
import static io.saasforge.app.credential.esignbao.JdbcEsignbaoCredentials.Receipt;

final class ManagedEsignbaoCredentials implements ScopedCredentialConsumerPort, CredentialBindingReferenceReader {
    private final JdbcEsignbaoCredentials store;
    private final EsignbaoExecutionAuthority authority;
    private final CredentialBindingRepository bindings;
    private final ObjectProvider<CredentialAccessService> access;
    private final CurrentCredentialUser users;
    private final IamTenantService tenants;
    private final Clock clock;

    ManagedEsignbaoCredentials(JdbcEsignbaoCredentials store, EsignbaoExecutionAuthority authority,
            CredentialBindingRepository bindings, ObjectProvider<CredentialAccessService> access, CurrentCredentialUser users,
            IamTenantService tenants, Clock clock) {
        this.store = store;
        this.authority = authority;
        this.bindings = bindings;
        this.access = access;
        this.users = users;
        this.tenants = tenants;
        this.clock = clock;
    }

    EsignbaoCredentialTarget target(EsignProviderExecution execution) {
        Owner owner = EsignbaoExecutionAuthority.owner(execution);
        var pinned = store.pin(owner);
        if (pinned.isPresent()) return store.target(pinned.orElseThrow().revisionId(), false).orElseThrow(ManagedEsignbaoCredentials::denied);
        return store.selected(false).filter(revision -> store.grant(owner.sourceAppId(), revision.id(), false))
                .orElseThrow(ManagedEsignbaoCredentials::denied);
    }

    EsignbaoRequestAuthorization outbound(EsignProviderExecution execution, EsignbaoCredentialTarget target, Long signerId,
            String requestDigest) {
        return (uri, appId, method, path, body) -> {
            if (!target.providerAppId().equals(appId) || !target.apiOrigin().toASCIIString().equals(HttpsOrigins.canonical(uri))
                    || uri.getRawQuery() != null || !path.equals(uri.getRawPath())) throw denied();
            Call call = Call.identify(method, path);
            Owner owner = EsignbaoExecutionAuthority.owner(execution);
            Long resource = call == Call.SIGN_URL ? Objects.requireNonNull(signerId) : owner.id();
            String reference = "esignbao:" + owner.kind().name() + ":" + owner.id() + ":" + call.name() + ":" + resource;
            var binding = binding(target, OUTBOUND);
            var proof = new OutboundProof(execution, owner, target, call, path, signerId, resource,
                    EsignbaoExecutionAuthority.createFileReference(call, body), reference, requestDigest, null);
            CredentialMaterialLease lease = openOutbound(proof, binding, authority.requestedDeadline(execution));
            try {
                byte[] key = signingKey(lease);
                String signature;
                try {
                    signature = EsignbaoRequestSigner.signOnce(key, method, path, body);
                } finally {
                    Arrays.fill(key, (byte) 0);
                }
                return new EsignbaoRequestAuthorization.Lease() {
                    @Override
                    public String signature() { return signature; }

                    @Override
                    public Instant expiresAt() { return lease.permit().expiresAt(); }

                    @Override
                    public void admit() { lease.permit().consume(); }

                    @Override
                    public void observed(EsignbaoRequestAuthorization.Observation outcome, String providerResourceId) {
                        if (proof.effectId == null) throw EsignException.providerResultUnknown();
                        observed(outcome, providerResourceId, null, null);
                    }

                    @Override
                    public void observed(EsignbaoRequestAuthorization.Observation outcome, String providerResourceId,
                            URI sensitiveReceipt, Instant expiresAt) {
                        if (proof.effectId == null) throw EsignException.providerResultUnknown();
                        store.observe(owner, proof.effectId, proof.call.operation(), outcome, providerResourceId,
                                sensitiveReceipt == null ? null : new Receipt(sensitiveReceipt, expiresAt), clock.instant());
                    }

                    @Override
                    public void close() { lease.close(); }
                };
            } catch (RuntimeException exception) {
                lease.close();
                throw exception;
            }
        };
    }

    EsignProviderCallback callback(EsignProviderCallbackRequest request) {
        String appId = request.headers().entrySet().stream()
                .filter(entry -> entry.getKey().equalsIgnoreCase(EsignbaoCallbackVerifier.HEADER_APP_ID))
                .map(java.util.Map.Entry::getValue).reduce((left, right) -> { throw EsignException.callbackInvalid(); })
                .filter(value -> value.matches("[A-Za-z0-9_-]{1,128}")).orElseThrow(EsignException::callbackInvalid);
        for (var candidate : store.callbackTargets(appId, clock.instant(), false)) {
            try {
                return callback(request, candidate);
            } catch (CredentialException | EsignException rejected) {
                // The provider sends no key version. Try only the one explicitly authorized, still-live prior revision.
            }
        }
        throw EsignException.callbackInvalid();
    }

    private EsignProviderCallback callback(EsignProviderCallbackRequest request, CallbackTarget candidate) {
        var target = candidate.target();
        var binding = binding(target, CALLBACK);
        Long tenantId = TenantIds.DEFAULT_PLATFORM_TENANT_ID;
        String reference = "esignbao:callback:" + target.id() + ":" + MybatisPlusIdGenerator.nextId();
        var proof = new CallbackProof(candidate, reference);
        Instant deadline = clock.instant().plusSeconds(10);
        if (candidate.overlapUntil() != null && candidate.overlapUntil().isBefore(deadline)) deadline = candidate.overlapUntil();
        var context = new CredentialUseContext(GLOBAL, GLOBAL, target.consumer(), CALLBACK, target.policy(CALLBACK),
                deadline, new CredentialExecution.Platform(tenantId, reference, proof), binding.bindingGeneration());
        try (var lease = access.getObject().openMaterial(context, binding.id())) {
            lease.permit().consume();
            byte[] key = signingKey(lease);
            try {
                var verified = EsignbaoCallbackVerifier.verifyOnce(key, target.providerAppId(), clock, request);
                authority.requireCallbackOwner(verified, target, candidate.overlapUntil() != null);
                return verified;
            } finally {
                Arrays.fill(key, (byte) 0);
            }
        }
    }

    @Override
    public String consumerType() { return TYPE; }

    @Override
    public boolean mayRead(SecurityContext context, CredentialScope owner, Long consumerId) {
        try {
            return resourceReference(context, owner, consumerId) != null;
        } catch (ApplicationException rejected) {
            return false;
        }
    }

    @Override
    public ResourceReference resourceReference(SecurityContext context, CredentialScope owner, Long consumerId) {
        if (!GLOBAL.equals(owner)) return null;
        users.requireRecord(context, GLOBAL, "read");
        return store.target(consumerId, false).map(target -> new ResourceReference(target.id(), target.providerAppId())).orElse(null);
    }

    @Override
    public CredentialConsumerPolicy lockForBinding(SecurityContext context, BindCredentialCommand command) {
        users.requireRecord(context, GLOBAL, "write");
        store.lockManagement();
        var target = store.target(command.consumer().id(), true).orElseThrow(ManagedEsignbaoCredentials::denied);
        if (!GLOBAL.equals(command.scope()) || !GLOBAL.equals(command.consumerScope()) || !target.consumer().equals(command.consumer())
                || command.scheme() != SCHEME || command.fixedMaterialVersion() == null
                || (!OUTBOUND.equals(command.purpose()) && !CALLBACK.equals(command.purpose()))) throw denied();
        return target.policy(command.purpose());
    }

    @Override
    public void lockForUnbinding(SecurityContext context, CredentialBinding binding) {
        users.requireRecord(context, GLOBAL, "write");
        store.lockManagement();
        var target = store.target(binding.consumer().id(), true).orElseThrow(ManagedEsignbaoCredentials::denied);
        if (!target.owns(binding, binding.purpose()) || store.referenced(target.id(), binding.id())) throw denied();
    }

    @Override
    public CredentialConsumerPolicy lockForAppUse(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) {
        return lockForAppAdmission(context, binding, execution).policy();
    }

    @Override
    public AppAdmission lockForAppAdmission(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) {
        if (!(execution.proof() instanceof OutboundProof proof) || !proof.reference.equals(execution.reference())
                || !proof.owner.tenantId().equals(execution.tenantId()) || !proof.owner.sourceAppId().equals(execution.sourceAppId())
                || !proof.target.owns(binding, OUTBOUND)) throw denied();
        var owned = authority.authorize(proof.execution, proof.call, proof.path, proof.signerId, proof.fileFromBody, context.deadline());
        var pin = store.pin(owned.owner());
        if (pin.isPresent()) {
            var exact = pin.orElseThrow();
            if (!proof.target.id().equals(exact.revisionId()) || !binding.id().equals(exact.bindingId())
                    || binding.bindingGeneration() != exact.generation()
                    || !store.target(exact.revisionId(), true).filter(proof.target::equals).isPresent()) throw denied();
        } else if (authority.requiresExistingPin(proof.execution, proof.call)
                || !store.selected(true).filter(proof.target::equals).isPresent()) {
            throw denied();
        }
        if (!store.grant(owned.owner().sourceAppId(), proof.target.id(), true)) throw denied();
        Instant deadline = owned.deadline();
        if (proof.call == Call.UPLOAD_PUT) {
            var allocation = store.effect(owned.owner(), Operation.UPLOAD_FILE, owned.owner().id())
                    .filter(JdbcEsignbaoCredentials.Effect::confirmed)
                    .filter(value -> value.equals(proof.originalAllocation) && proof.requestDigest.equals(value.requestDigest()))
                    .filter(value -> value.expiresAt() != null && clock.instant().isBefore(value.expiresAt()))
                    .orElseThrow(ManagedEsignbaoCredentials::denied);
            if (allocation.expiresAt().isBefore(deadline)) deadline = allocation.expiresAt();
        }
        proof.provenance = owned.provenance();
        return new AppAdmission(proof.target.policy(OUTBOUND), deadline);
    }

    @Override
    public void confirmAppDispatch(CredentialUseContext context, CredentialBinding binding, CredentialExecution.App execution) {
        if (!(execution.proof() instanceof OutboundProof proof) || proof.provenance == null) throw denied();
        store.pinIfAbsent(proof.owner, proof.target, binding, clock.instant());
        if (proof.call.operation() != null) {
            proof.effectId = store.admit(proof.owner, proof.target, binding, proof.call.operation(), proof.resource,
                    proof.requestDigest, proof.provenance, clock.instant());
        }
    }

    Long admitTransfer(EsignProviderExecution execution, EsignbaoCredentialTarget target,
            String requestDigest, Instant transferDeadline, JdbcEsignbaoCredentials.Effect originalAllocation) {
        Owner owner = EsignbaoExecutionAuthority.owner(execution);
        var binding = binding(target, OUTBOUND);
        String reference = "esignbao:" + owner.kind().name() + ":" + owner.id() + ":UPLOAD_PUT:" + owner.id();
        var proof = new OutboundProof(execution, owner, target, Call.UPLOAD_PUT, "/v3/files/file-upload-url",
                null, owner.id(), null, reference, requestDigest, originalAllocation);
        try (var lease = openOutbound(proof, binding, transferDeadline)) {
            lease.permit().consume();
            return Objects.requireNonNull(proof.effectId);
        }
    }

    private CredentialMaterialLease openOutbound(OutboundProof proof, CredentialBinding binding, Instant deadline) {
        var context = new CredentialUseContext(GLOBAL, GLOBAL, proof.target.consumer(), OUTBOUND, proof.target.policy(OUTBOUND),
                deadline, new CredentialExecution.App(authority.security(proof.execution, proof.reference), proof.reference, proof),
                binding.bindingGeneration());
        return access.getObject().openMaterial(context, binding.id());
    }

    @Override
    public CredentialConsumerPolicy lockForPlatformUse(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.Platform execution) {
        if (!(execution.proof() instanceof CallbackProof proof) || !proof.reference().equals(execution.reference())
                || !TenantIds.DEFAULT_PLATFORM_TENANT_ID.equals(execution.tenantId())) throw denied();
        var target = proof.candidate().target();
        if (!target.owns(binding, CALLBACK) || !store.callbackTargets(target.providerAppId(), clock.instant(), true)
                .contains(proof.candidate())) throw denied();
        tenants.requireActiveTenantContext(execution.tenantId());
        return target.policy(CALLBACK);
    }

    private CredentialBinding binding(EsignbaoCredentialTarget target, String purpose) {
        return bindings.findActiveConsumer(GLOBAL, target.consumer(), purpose)
                .filter(candidate -> target.owns(candidate, purpose)).orElseThrow(ManagedEsignbaoCredentials::denied);
    }

    private static byte[] signingKey(CredentialMaterialLease lease) {
        if (lease.material() instanceof CredentialMaterial.SigningKey key
                && key.algorithm() == CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256) {
            return Base64.getDecoder().decode(key.key());
        }
        throw denied();
    }

    private static CredentialException denied() {
        return new CredentialException(ErrorType.FORBIDDEN, "ESIGNBAO_CREDENTIAL_DENIED");
    }

    private record CallbackProof(CallbackTarget candidate, String reference) implements CredentialExecution.PlatformProof { }

    private static final class OutboundProof implements CredentialExecution.AppProof {
        private final EsignProviderExecution execution;
        private final Owner owner;
        private final EsignbaoCredentialTarget target;
        private final Call call;
        private final String path;
        private final Long signerId;
        private final Long resource;
        private final String fileFromBody;
        private final String reference;
        private final String requestDigest;
        private final JdbcEsignbaoCredentials.Effect originalAllocation;
        private JdbcEsignbaoCredentials.Provenance provenance;
        private Long effectId;

        private OutboundProof(EsignProviderExecution execution, Owner owner, EsignbaoCredentialTarget target, Call call,
                String path, Long signerId, Long resource, String fileFromBody, String reference, String requestDigest,
                JdbcEsignbaoCredentials.Effect originalAllocation) {
            this.execution = execution;
            this.owner = owner;
            this.target = target;
            this.call = call;
            this.path = path;
            this.signerId = signerId;
            this.resource = resource;
            this.fileFromBody = fileFromBody;
            this.reference = reference;
            this.requestDigest = requestDigest;
            this.originalAllocation = originalAllocation;
        }
    }
}
