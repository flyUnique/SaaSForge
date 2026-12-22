package io.saasforge.app.credential.httpprovider;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialMaterial.CloudAccessKey;
import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.error.ErrorType;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.port.OcrNativeCredentials;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/** Explicit isolated registration. Uses the real vault and owner locks without activating a production route. */
public final class ControlledNativeOcrVault implements OcrNativeCredentials, ScopedCredentialConsumerPort {
    public static final String TYPE = "CONTROLLED_OCR_NATIVE_PROVIDER";
    private static final String PURPOSE = "OCR_NATIVE_RECOGNIZE";
    private final Map<Target, CredentialBinding> registrations = new ConcurrentHashMap<>();
    private final List<OwnerAdmission> admissions = new CopyOnWriteArrayList<>();
    private final AtomicReference<Runnable> beforeNextDispatch = new AtomicReference<>();
    private final AtomicReference<Runnable> beforeNextReturned = new AtomicReference<>();
    private final java.util.concurrent.atomic.AtomicBoolean production = new java.util.concurrent.atomic.AtomicBoolean();
    private final HttpProviderExecutions owners;
    private final ObjectProvider<ManagedNativeOcrCredentials> managed;
    private final ObjectProvider<CredentialAccessService> access;
    private final Clock clock;

    @TestConfiguration(proxyBeanMethods = false)
    public static class Configuration {
        @Bean
        @org.springframework.context.annotation.Primary
        ControlledNativeOcrVault controlledNativeOcrVault(HttpProviderExecutions owners,
                ObjectProvider<CredentialAccessService> access, ObjectProvider<ManagedNativeOcrCredentials> managed, Clock clock) {
            return new ControlledNativeOcrVault(owners, access, managed, clock);
        }
    }

    public record OwnerAdmission(Long tenantId, Long appId, String kind, Long ownerId, Long jobId, int jobAttempt, String effectKey) { }

    public List<OwnerAdmission> admissions() { return List.copyOf(admissions); }

    private record Proof(Request request, HttpProviderExecutions.Identity owner, CredentialBinding binding) implements CredentialExecution.AppProof { }

    private ControlledNativeOcrVault(HttpProviderExecutions owners, ObjectProvider<CredentialAccessService> access,
            ObjectProvider<ManagedNativeOcrCredentials> managed, Clock clock) {
        this.owners = owners;
        this.access = access;
        this.managed = managed;
        this.clock = clock;
    }

    public CredentialBinding register(SecurityContext maintainer, Target target, long providerId, CloudAccessKey key,
            CredentialManagementService credentials, CredentialBindingService bindings) {
        return registrations.computeIfAbsent(target, ignored -> {
            var scope = new CredentialScope(maintainer.appId(), maintainer.tenantId());
            var vendor = target.vendor();
            var credential = credentials.create(maintainer, new CreateCredentialCommand(scope,
                    "controlled-ocr-" + vendor.name().toLowerCase(java.util.Locale.ROOT), "Controlled OCR", key, key.expiresAt()));
            var scheme = switch (vendor) {
                case ALIYUN -> CredentialAuthenticationScheme.ALIYUN_ACCESS_KEY;
                case TENCENT -> CredentialAuthenticationScheme.TENCENT_ACCESS_KEY;
                default -> throw rejected();
            };
            String protocolVersion = vendor == CloudVendor.ALIYUN ? "2021-07-07" : "2018-11-19";
            var policy = new CredentialConsumerPolicy(CredentialTarget.nativeProvider(scheme, "OCR_NATIVE", protocolVersion,
                    List.of(target.origin())), 1L, Sha256Digests.framed("controlled-ocr-native", target.region(), target.origin().toString()));
            return bindings.bindScoped(maintainer, new BindCredentialCommand(scope, credential.id(), scope,
                    new CredentialConsumerRef(TYPE, providerId), PURPOSE, policy, scheme, credential.currentVersion()));
        });
    }

    public AutoCloseable beforeNextDispatch(Runnable action) {
        if (!beforeNextDispatch.compareAndSet(null, action)) throw new IllegalStateException("Controlled OCR dispatch already armed");
        return () -> beforeNextDispatch.compareAndSet(action, null);
    }

    public AutoCloseable beforeNextReturned(Runnable action) {
        if (!beforeNextReturned.compareAndSet(null, action)) throw new IllegalStateException("Controlled OCR result already armed");
        return () -> beforeNextReturned.compareAndSet(action, null);
    }

    public void requireProductionTarget(Target target) { managed.getObject().requireTarget(target); }

    public void requireProductionLegacyTargetAllowed(CloudVendor vendor) { managed.getObject().requireLegacyTargetAllowed(vendor); }

    public AutoCloseable useProduction() {
        if (!production.compareAndSet(false, true)) throw new IllegalStateException("Controlled production OCR already configured");
        return () -> production.set(false);
    }

    @Override public void pinAcceptedJob(Target target, AcceptedJob job) {
        if (production.get()) managed.getObject().pinAcceptedJob(target, job);
    }

    @Override public java.util.Optional<io.saasforge.ocr.domain.OcrProviderResult> recover(Recovery request) {
        return production.get() ? managed.getObject().recover(request) : java.util.Optional.empty();
    }

    @Override public void publishAcceptedJob(Recovery request, Runnable publish) {
        if (production.get()) managed.getObject().publishAcceptedJob(request, publish);
        else publish.run();
    }

    @Override public void settleArtifact(Recovery request, Long artifactId) {
        if (production.get()) managed.getObject().settleArtifact(request, artifactId);
    }

    @Override
    public <T> T use(Request request, Function<Lease, T> action) {
        if (production.get()) {
            if (beforeNextReturned.get() == null) return managed.getObject().use(request, action);
            return managed.getObject().use(request, lease -> action.apply(new Lease() {
                @Override public CloudAccessKey material() { return lease.material(); }
                @Override public Instant deadline() { return lease.deadline(); }
                @Override public void dispatch(URI endpoint) { lease.dispatch(endpoint); }
                @Override public void returned(Outcome outcome) { lease.returned(outcome); }
                @Override public OcrProviderResult persistReturned(OcrProviderResult result) {
                    Runnable beforeReturned = beforeNextReturned.getAndSet(null);
                    if (beforeReturned != null) beforeReturned.run();
                    return lease.persistReturned(result);
                }
            }));
        }
        try {
            var binding = registrations.get(request.target());
            if (binding == null) throw rejected();
            var identity = owners.identifyNativeSdkOcr(request);
            var context = owners.nativeSdkOcrContext(request, identity);
            var execution = new CredentialExecution.App(context, identity.reference(), new Proof(request, identity, binding));
            Instant deadline = HttpProviderExecutions.earlier(request.owner().deadline(), clock.instant().plus(request.timeout()));
            var use = new CredentialUseContext(binding.scope(), binding.consumerScope(), binding.consumer(), PURPOSE,
                    binding.consumerPolicy(), deadline, execution, binding.bindingGeneration());
            return access.getObject().withMaterial(use, binding.id(), (material, permit) -> {
                if (!(material instanceof CloudAccessKey key)) throw rejected();
                return action.apply(new Lease() {
                    @Override public CloudAccessKey material() { return key; }
                    @Override public Instant deadline() { return permit.expiresAt(); }
                    @Override public void dispatch(URI endpoint) {
                        if (!HttpsOrigins.canonical(endpoint).equals(request.target().origin().toString())) throw new Denied();
                        Runnable beforeDispatch = beforeNextDispatch.getAndSet(null);
                        if (beforeDispatch != null) beforeDispatch.run();
                        try { permit.consume(); } catch (CredentialException failure) { throw new Denied(); }
                    }
                    @Override public void returned(Outcome outcome) { }
                });
            });
        } catch (CredentialException failure) {
            throw new Denied();
        }
    }

    @Override public String consumerType() { return TYPE; }

    @Override public CredentialConsumerPolicy lockForBinding(SecurityContext context, BindCredentialCommand command) {
        if (!TYPE.equals(command.consumer().type()) || !PURPOSE.equals(command.purpose())) throw rejected();
        return command.consumerPolicy();
    }

    @Override public void lockForUnbinding(SecurityContext context, CredentialBinding binding) { throw rejected(); }

    @Override
    public CredentialConsumerPolicy lockForAppUse(CredentialUseContext context, CredentialBinding binding, CredentialExecution.App execution) {
        return lockForAppAdmission(context, binding, execution).policy();
    }

    @Override
    public AppAdmission lockForAppAdmission(CredentialUseContext context, CredentialBinding binding, CredentialExecution.App execution) {
        if (!(execution.proof() instanceof Proof proof) || !proof.binding().equals(binding)
                || !binding.equals(registrations.get(proof.request().target())) || !proof.owner().reference().equals(execution.reference())
                || !proof.request().owner().sourceAppId().equals(execution.sourceAppId())
                || !proof.request().owner().tenantId().equals(execution.tenantId())) throw rejected();
        var admitted = owners.lockNativeSdkOcr(proof.request());
        if (!admitted.identity().equals(proof.owner())) throw rejected();
        admissions.add(new OwnerAdmission(proof.request().owner().tenantId(), proof.request().owner().sourceAppId(),
                admitted.ownerKind(), admitted.ownerId(), admitted.identity().jobId(), admitted.identity().attempt(), admitted.effectKey()));
        return new AppAdmission(binding.consumerPolicy(), admitted.deadline());
    }

    private static CredentialException rejected() {
        return new CredentialException(ErrorType.FORBIDDEN, "CONTROLLED_NATIVE_OCR_DENIED");
    }
}
