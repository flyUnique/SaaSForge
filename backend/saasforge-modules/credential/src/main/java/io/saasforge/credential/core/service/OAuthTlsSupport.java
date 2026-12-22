package io.saasforge.credential.core.service;

import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialTlsIdentityReference;
import io.saasforge.credential.core.model.CredentialUseActor;
import io.saasforge.credential.core.model.CredentialUseLog;
import io.saasforge.credential.core.oauth.model.OAuthClientRegistration;
import io.saasforge.credential.core.oauth.model.OAuthTokenOperation;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.credential.port.CredentialMaterialCodec;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialTlsIdentityPort;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.error.ErrorType;
import javax.net.ssl.SSLContext;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.Supplier;

/** Native protocol TLS authority. The consumer is the persisted OAuth registration, never a fabricated business binding. */
public final class OAuthTlsSupport {
    private final CredentialRepository records;
    private final CredentialBindingRepository bindings;
    private final OAuthRepository oauth;
    private final CredentialCipherPort cipher;
    private final CredentialMaterialCodec codec;
    private final CredentialTlsIdentityPort identities;
    private final CredentialUnitOfWork transactions;
    private final Supplier<Long> ids;
    private final Clock clock;
    public OAuthTlsSupport(CredentialRepository records, CredentialBindingRepository bindings, OAuthRepository oauth,
            CredentialCipherPort cipher, CredentialMaterialCodec codec, CredentialTlsIdentityPort identities,
            CredentialUnitOfWork transactions, Supplier<Long> ids, Clock clock) {
        this.records=Objects.requireNonNull(records); this.bindings=Objects.requireNonNull(bindings); this.oauth=Objects.requireNonNull(oauth);
        this.cipher=Objects.requireNonNull(cipher); this.codec=Objects.requireNonNull(codec); this.identities=Objects.requireNonNull(identities);
        this.transactions=Objects.requireNonNull(transactions); this.ids=Objects.requireNonNull(ids); this.clock=Objects.requireNonNull(clock);
    }
    /** Call before acquiring any root/binding/registration lock in a native operation. A changed plan fails closed. */
    public void lock(CredentialScope scope, Long credentialId, Long resourceBindingId) { lock(scope,credentialId,resourceBindingId,null); }
    public void lockOperation(OAuthTokenOperation operation) {
        var registration=oauth.registration(operation.scope(),operation.key().credentialId(),false).orElseThrow(() -> denied("OAUTH_REGISTRATION_REQUIRED"));
        var selected=selectedBinding(operation,registration);
        lock(operation.scope(),operation.key().credentialId(),operation.key().bindingId(),selected==null?null:selected.id());
    }
    private void lock(CredentialScope scope, Long credentialId, Long resourceBindingId, Long nativeBindingId) {
        var plan=oauth.registration(scope,credentialId,false).orElseThrow(() -> denied("OAUTH_REGISTRATION_REQUIRED"));
        Long tlsId=plan.configuration().tokenPolicy().tlsBindingId();
        var tls=tlsId==null ? null : bindings.find(scope,tlsId).orElseThrow(() -> denied("CREDENTIAL_BINDING_NOT_FOUND"));
        var rootIds=new ArrayList<Long>(); rootIds.add(credentialId); if(tls!=null) rootIds.add(tls.credentialId());
        rootIds.stream().distinct().sorted().forEach(id -> records.findForUpdate(scope,id).orElseThrow(() -> denied("CREDENTIAL_NOT_FOUND")));
        var bindingIds=new ArrayList<Long>(); if(resourceBindingId!=null) bindingIds.add(resourceBindingId); if(tlsId!=null) bindingIds.add(tlsId); if(nativeBindingId!=null) bindingIds.add(nativeBindingId);
        bindingIds.stream().distinct().sorted().forEach(id -> {
            var current=bindings.findForUpdate(scope,id).orElseThrow(() -> denied("CREDENTIAL_BINDING_NOT_FOUND"));
            if(id.equals(tlsId) && !current.credentialId().equals(tls.credentialId())) throw denied("OAUTH_TLS_PLAN_CHANGED");
        });
        var current=oauth.registration(scope,credentialId,true).orElseThrow();
        if(current.versionNo()!=plan.versionNo() || !Objects.equals(tlsId,current.configuration().tokenPolicy().tlsBindingId())) throw denied("OAUTH_TLS_PLAN_CHANGED");
    }
    public String identity(CredentialScope scope, Long credentialId, boolean requireActive) {
        var registration=oauth.registration(scope,credentialId,false).orElseThrow(() -> denied("OAUTH_REGISTRATION_REQUIRED"));
        Long bindingId=registration.configuration().tokenPolicy().tlsBindingId();
        if(bindingId==null) return null;
        var binding=bindings.find(scope,bindingId).orElseThrow(() -> denied("CREDENTIAL_BINDING_NOT_FOUND"));
        var root=records.find(scope,binding.credentialId()).orElseThrow(() -> denied("CREDENTIAL_NOT_FOUND"));
        requireBinding(registration,binding,root,requireActive);
        var version=records.version(scope,root.id(),root.currentVersion()).orElseThrow(() -> denied("CREDENTIAL_SECRET_UNAVAILABLE"));
        return CredentialTlsIdentityReference.from(root,version.materialFacts().certificateFingerprint()).value();
    }
    private void requireBinding(OAuthClientRegistration registration, CredentialBinding binding, CredentialRecord root, boolean active) {
        requireBinding(registration,binding,root,active,"OAUTH_TOKEN_TLS",HttpsOrigins.canonical(registration.configuration().endpoints().token()));
    }
    private void requireBinding(OAuthClientRegistration registration, CredentialBinding binding, CredentialRecord root, boolean active,String purpose,String origin) {
        if(binding.scoped() || !binding.scope().equals(registration.scope()) || !root.scope().equals(registration.scope()) || root.kind()!=CredentialKind.CLIENT_CERTIFICATE
                || binding.scheme()!=CredentialAuthenticationScheme.TLS_CLIENT_CERTIFICATE || !binding.credentialId().equals(root.id())
                || !binding.consumer().type().equals("OAUTH_CLIENT_REGISTRATION") || !binding.consumer().id().equals(registration.id())
                || !binding.purpose().equals(purpose) || binding.policyGeneration()!=root.policyGeneration()
                || !binding.targetOrigin().equals(origin)
                || binding.status()!=CredentialBinding.Status.ACTIVE) throw denied("OAUTH_TLS_BINDING_MISMATCH");
        if(root.status()==CredentialStatus.REVOKED || active && (root.status()!=CredentialStatus.ACTIVE
                || root.expiresAt()!=null && !clock.instant().isBefore(root.expiresAt()))) throw denied("CREDENTIAL_INACTIVE");
    }
    private CredentialBinding selectedBinding(OAuthTokenOperation operation,OAuthClientRegistration registration) {
        Long primaryId=registration.configuration().tokenPolicy().tlsBindingId();
        if(primaryId==null)return null;
        var primary=bindings.find(operation.scope(),primaryId).orElseThrow(() -> denied("CREDENTIAL_BINDING_NOT_FOUND"));
        if(operation.kind()!=OAuthTokenOperation.Kind.REVOKE)return primary;
        String origin=HttpsOrigins.canonical(registration.configuration().endpoints().revocation());
        if(origin.equals(primary.targetOrigin()))return primary;
        var selected=bindings.forCredential(operation.scope(),primary.credentialId()).stream().filter(binding -> !binding.scoped() && binding.status()==CredentialBinding.Status.ACTIVE
                && binding.consumer().equals(primary.consumer()) && binding.purpose().equals("OAUTH_REVOCATION_TLS") && binding.targetOrigin().equals(origin)).toList();
        if(selected.size()!=1)throw denied("OAUTH_REVOCATION_TLS_BINDING_REQUIRED");
        return selected.getFirst();
    }
    public Lease open(OAuthTokenOperation operation) {
        transactions.requireNoTransaction();
        Long permitId=ids.get();
        var selection=transactions.required(() -> {
            lockOperation(operation);
            var registration=oauth.registration(operation.scope(),operation.key().credentialId(),false).orElseThrow();
            var selected=selectedBinding(operation,registration);
            if(selected==null) { if(operation.key().tlsIdentity()!=null) throw denied("OAUTH_TLS_IDENTITY_STALE"); return null; }
            var binding=selected;
            var root=records.find(operation.scope(),binding.credentialId()).orElseThrow();
            validate(operation,root,binding,registration);
            var secret=records.secret(operation.scope(),root.id(),root.currentVersion()).orElseThrow(() -> denied("CREDENTIAL_SECRET_UNAVAILABLE"));
            log(operation,root,binding,permitId,"ADMITTED");
            return new Selection(root,binding,secret);
        });
        if(selection==null) return new Lease(null,() -> { },() -> { });
        byte[] bytes=cipher.decrypt(operation.scope(),selection.root().id(),selection.root().currentVersion(),CredentialKind.CLIENT_CERTIFICATE.name(),CredentialPurpose.LONG_TERM,selection.secret().envelope());
        try {
            var identity=identities.create((CredentialMaterial.ClientCertificate)codec.decode(CredentialKind.CLIENT_CERTIFICATE,bytes));
            if(!CredentialTlsIdentityReference.from(selection.root(),identity.fingerprint()).value().equals(operation.key().tlsIdentity())) throw denied("OAUTH_TLS_IDENTITY_STALE");
            var permit=new CredentialUsePermit(permitId,operation.requestDeadline(),clock,() -> transactions.required(() -> {
                lockOperation(operation);
                var root=records.find(operation.scope(),selection.root().id()).orElseThrow();
                var binding=bindings.find(operation.scope(),selection.binding().id()).orElseThrow();
                validate(operation,root,binding,oauth.registration(operation.scope(),operation.key().credentialId(),false).orElseThrow());
                if(root.versionNo()!=selection.root().versionNo() || binding.versionNo()!=selection.binding().versionNo()) throw denied("OAUTH_TLS_IDENTITY_STALE");
                log(operation,root,binding,permitId,"DISPATCH_ADMITTED"); return null;
            }));
            return new Lease(identity.sslContext(),permit::consume,permit::close);
        } finally { Arrays.fill(bytes,(byte)0); }
    }
    private record Selection(CredentialRecord root, CredentialBinding binding, io.saasforge.credential.core.model.CredentialSecret secret) { }
    private void validate(OAuthTokenOperation operation, CredentialRecord root, CredentialBinding binding, OAuthClientRegistration registration) {
        CredentialUsePermit.requireUnexpired(operation.requestDeadline(),clock);
        var current=oauth.operation(operation.scope(),operation.id(),false).orElseThrow(() -> denied("OAUTH_OPERATION_NOT_FOUND"));
        if(current.state()!=OAuthTokenOperation.State.PREPARED || current.versionNo()!=operation.versionNo()
                || !registration.id().equals(operation.registrationId())) throw denied("OAUTH_FENCE_STALE");
        boolean separate=operation.kind()==OAuthTokenOperation.Kind.REVOKE
                && !HttpsOrigins.canonical(registration.configuration().endpoints().token()).equals(HttpsOrigins.canonical(registration.configuration().endpoints().revocation()));
        requireBinding(registration,binding,root,true,separate?"OAUTH_REVOCATION_TLS":"OAUTH_TOKEN_TLS",
                HttpsOrigins.canonical(operation.kind()==OAuthTokenOperation.Kind.REVOKE?registration.configuration().endpoints().revocation():registration.configuration().endpoints().token()));
        if(!Objects.equals(identity(operation.scope(),operation.key().credentialId(),true),operation.key().tlsIdentity())) throw denied("OAUTH_TLS_IDENTITY_STALE");

    }
    private void log(OAuthTokenOperation operation, CredentialRecord root, CredentialBinding binding, Long permitId, String phase) {
        bindings.appendUseLog(new CredentialUseLog(ids.get(),operation.scope(),root.id(),root.currentVersion(),binding.id(),binding.bindingGeneration(),permitId,binding.consumer(),phase,
                "CREDENTIAL_USE_ADMITTED",CredentialUseActor.system(operation.nativeExecutionReference()),operation.nativeExecutionReference(),clock.instant()));
    }
    public static final class Lease implements AutoCloseable {
        private SSLContext context; private Runnable admission; private Runnable cleanup;
        private Lease(SSLContext context,Runnable admission,Runnable cleanup) { this.context=context; this.admission=admission; this.cleanup=cleanup; }
        public SSLContext sslContext() { if(admission==null) throw new IllegalStateException("OAUTH_TLS_LEASE_CLOSED"); return context; }
        public void admit() { if(admission==null) throw new IllegalStateException("OAUTH_TLS_LEASE_CLOSED"); admission.run(); }
        @Override public void close() { if(admission!=null) { cleanup.run(); context=null; admission=null; cleanup=null; } }
        @Override public String toString() { return "OAuthTlsLease[REDACTED]"; }
    }
    private static CredentialException denied(String code) { return new CredentialException(ErrorType.CONFLICT,code); }
}
